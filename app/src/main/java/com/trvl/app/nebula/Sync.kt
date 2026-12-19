package com.trvl.app.nebula

import com.trvl.app.net.checkInterrupted

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class SyncSummary(val updated: Boolean, val counts: CatalogCounts)

/** Sync steps, for the UI to show (and localise). */
sealed interface SyncProgress {
    data object Checking : SyncProgress
    data object FetchingCode : SyncProgress
    data object DownloadingPack : SyncProgress
    data class Downloading(val percent: Int) : SyncProgress
    data class ApplyingChanges(val percent: Int) : SyncProgress
    data object Saving : SyncProgress
}

/**
 * Brings the local catalog (`<dataDir>/nebula.sqlite`) up to date with the signed Nebula catalog: a port of the
 * original app's `nebula/sync.rs`, which reads the same format as the Kodi addon.
 *
 * Unlike the original, the live database is never written to: every sync builds `nebula.sqlite.tmp` (a fresh file,
 * or a copy of the live one for an incremental update) and swaps it in with one atomic rename. A crash, a kill or
 * a failed download leaves the previous catalog untouched.
 *
 * Blocking: run it off the main thread; cancel it by interrupting that thread (`runInterruptible`).
 */
class NebulaSync(private val transport: Transport, private val dataDir: File) {
    val dbFile = File(dataDir, "nebula.sqlite")
    private val tmpFile = File(dataDir, "nebula.sqlite.tmp")
    private val cacheDir = File(dataDir, "pack")

    fun refresh(boot: Boot, progress: (SyncProgress) -> Unit = {}): SyncSummary {
        dataDir.mkdirs()
        val fetcher = Fetcher(transport, boot.mirrors, cacheDir)
        try {
            return refresh(boot, fetcher, progress)
        } finally {
            fetcher.clearCache()
            tmpFile.delete()
        }
    }

    private fun refresh(boot: Boot, fetcher: Fetcher, progress: (SyncProgress) -> Unit): SyncSummary {
        progress(SyncProgress.Checking)
        var fetchedCode = boot.code.isEmpty()
        var code = if (fetchedCode) {
            progress(SyncProgress.FetchingCode)
            fetchCode(boot)
        } else {
            boot.code
        }
        val manifest = try {
            readManifest(fetcher, boot.fingerprint, code)
        } catch (e: NebulaException) {
            if (e.error != NebulaError.CODE_REVOKED || fetchedCode || boot.keyUrls.isEmpty()) throw e
            progress(SyncProgress.FetchingCode)
            code = fetchCode(boot)
            fetchedCode = true
            readManifest(fetcher, boot.fingerprint, code)
        }
        val head = manifest.head
        val body = manifest.body

        val local = if (dbFile.isFile) CatalogDb.open(dbFile).use { it.readMeta() } else emptyMap()
        val ours = local["source_type"] == "nbx" && local["nbx_fpr"] == boot.fingerprint
        // Never go back to an older catalog (a stale or replayed mirror).
        if (ours && jsonLong(head.opt("t")) < (local["nbx_t"]?.toLongOrNull() ?: 0)) return unchanged()

        val schema = tablesOf(body)
        val same = ours && local["nbx_gen"] == jsonString(body.opt("g")) && local["nbx_v"] == jsonString(body.opt("v"))
        val localSegs: MutableMap<String, String> = if (same) stringMap(local["nbx_segs"]) else HashMap()
        val dirty: Set<String> = if (same) stringSet(local["nbx_dirty"]) else emptySet()
        val localComp = if (same) local["nbx_comp"]?.toLongOrNull() ?: -1 else -1
        val localQ = if (same) local["nbx_q"]?.toLongOrNull() ?: 0 else 0

        val want = LinkedHashMap<String, JSONObject>()
        body.optJSONArray("seg")?.let { segs ->
            for (i in 0 until segs.length()) {
                val s = segs.getJSONObject(i)
                want["${jsonLong(s.opt("t"))}:${jsonLong(s.opt("k"))}"] = s
            }
        }
        val allDeltas = body.optJSONArray("dl")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
        val comp = jsonLong(body.opt("c"))
        val compacted = comp != localComp
        // After a compaction, segments patched by deltas ("dirty") are downloaded again and every delta is re-applied.
        val need = want.filter { (key, s) -> localSegs[key] != s.optString("n") || (compacted && key in dirty) }
        val drop = localSegs.keys.filter { it !in want }
        val deltas = (if (compacted) allDeltas else allDeltas.filter { jsonLong(it.opt("q")) > localQ })
            .sortedBy { jsonLong(it.opt("q")) }
        val newDirty: MutableSet<String> = if (compacted) HashSet() else dirty.toMutableSet()

        if (same && need.isEmpty() && deltas.isEmpty() && drop.isEmpty()) return unchanged()

        if (need.size + deltas.size >= 5) {
            progress(SyncProgress.DownloadingPack)
            fetcher.prefetchArchive()
        }

        tmpFile.delete()
        if (same) dbFile.copyTo(tmpFile, overwrite = true)
        val counts = CatalogDb.open(tmpFile).use { db ->
            db.scratchMode()
            db.transaction {
                db.createTables(schema)
                for (key in drop) {
                    val (ti, k) = key.split(':').map { it.toLongOrNull() ?: 0 }
                    schema.getOrNull(ti.toInt())?.let { db.deleteSegment(it, k) }
                    localSegs.remove(key)
                }
            }
            val total = maxOf(need.size + deltas.size, 1)
            var done = 0
            // Fetching, decrypting, unzipping and parsing a segment is CPU work that doesn't touch the database:
            // it runs on every core, a few segments ahead, while this thread writes them in order (on the
            // Streamer one core spent 38 s here for a first sync).
            val workers = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
            try {
                val ahead = ArrayDeque<java.util.concurrent.Future<Segment>>()
                val queue = need.entries.toList()
                var next = 0
                fun fill() {
                    while (next < queue.size && ahead.size < PARSE_AHEAD) {
                        val s = queue[next++].value
                        ahead += workers.submit<Segment> { SegmentParser.parse(openPlain(fetcher, manifest.keys, s)) }
                    }
                }
                for ((key, s) in queue) {
                    checkInterrupted()
                    progress(SyncProgress.Downloading(done++ * 100 / total))
                    fill()
                    val obj = try {
                        ahead.removeFirst().get()
                    } catch (e: java.util.concurrent.ExecutionException) {
                        throw e.cause ?: e
                    }
                    db.transaction { db.applySegment(schema, obj) }
                    localSegs[key] = s.optString("n")
                    newDirty.remove(key)
                }
            } finally {
                workers.shutdownNow()
            }
            for (d in deltas) {
                checkInterrupted()
                progress(SyncProgress.ApplyingChanges(done++ * 100 / total))
                val obj = openObject(fetcher, manifest.keys, d)
                db.transaction { db.applyDelta(schema, obj, newDirty) }
            }

            progress(SyncProgress.Saving)
            val meta = HashMap<String, String>(if (same) local else emptyMap())
            meta["titles_table"] = schema[0].name
            meta["movie_links_table"] = schema[1].name
            meta["episode_links_table"] = schema[2].name
            meta["imported_at"] = (System.currentTimeMillis() / 1000).toString()
            meta["source_type"] = "nbx"
            meta["nbx_fpr"] = boot.fingerprint
            meta["nbx_code"] = code
            meta["nbx_v"] = jsonString(body.opt("v"))
            meta["nbx_gen"] = jsonString(body.opt("g"))
            meta["nbx_comp"] = jsonString(body.opt("c"))
            meta["nbx_q"] = jsonString(body.opt("q"))
            meta["nbx_t"] = jsonLong(head.opt("t")).toString()
            meta["nbx_segs"] = JSONObject(localSegs as Map<*, *>).toString()
            meta["nbx_dirty"] = JSONArray(newDirty.sorted()).toString()
            val extra = body.optJSONArray("m")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            meta["nbx_mirrors"] = JSONArray((boot.mirrors + extra.filter { it.startsWith("https://") }).distinct()).toString()
            meta["nbx_published_at"] = jsonString(body.opt("at"))
            db.transaction { db.createIndexes(schema) }
            meta["titles_table"]?.takeIf { it.isNotEmpty() }?.let(db::rebuildSearch)
            db.writeMeta(meta)
            db.counts()
        }
        checkInterrupted()
        Files.move(tmpFile.toPath(), dbFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return SyncSummary(updated = true, counts = counts)
    }

    /** The catalog as it is now, without touching the network. Null if there is none yet. */
    fun localCounts(): CatalogCounts? = if (dbFile.isFile) CatalogDb.open(dbFile).use { it.counts() } else null

    private fun unchanged() = SyncSummary(updated = false, counts = localCounts() ?: CatalogCounts(0, 0, 0))

    private class Manifest(val head: JSONObject, val body: JSONObject, val keys: BoxKeys)

    /** The newest valid manifest among the mirrors, opened with the day [code]. */
    private fun readManifest(fetcher: Fetcher, fpr: String, code: String): Manifest {
        var best: Pair<JSONObject, String>? = null
        var last = NebulaException(NebulaError.NETWORK, "cannot download the catalog index")
        for (base in fetcher.bases.toList()) {
            checkInterrupted()
            val head = try {
                NbxCrypto.verifySigned(fetcher.getOne(base, fpr, Fetcher.MAX_MANIFEST_BYTES), fpr)
            } catch (e: NebulaException) {
                last = e
                continue
            }
            val prev = best?.first
            if (prev == null || newer(head, prev)) best = head to base
        }
        val (head, base) = best ?: throw last
        fetcher.promote(base)
        val (slot, slotKeys) = NbxCrypto.slotKeys(code)
        val wrap = head.optJSONObject("w")?.optString(slot).orEmpty()
        if (wrap.isEmpty()) throw NebulaException(NebulaError.CODE_REVOKED, "day code not valid for this catalog (expired or revoked)")
        val keys = NbxCrypto.derive(NbxCrypto.openBox(slotKeys, NbxCrypto.b64(wrap)))
        val plain = NbxCrypto.unpack(NbxCrypto.openBox(keys, NbxCrypto.b64(head.optString("b"))))
        val body = try {
            JSONObject(String(plain, Charsets.UTF_8))
        } catch (e: Exception) {
            throw NebulaException(NebulaError.CORRUPT, "catalog index is not JSON", e)
        }
        return Manifest(head, body, keys)
    }

    private fun newer(a: JSONObject, b: JSONObject): Boolean {
        val at = jsonLong(a.opt("t"))
        val bt = jsonLong(b.opt("t"))
        return at > bt || (at == bt && jsonLong(a.opt("q")) > jsonLong(b.opt("q")))
    }

    /** Today's code from the newest valid signed key document. */
    private fun fetchCode(boot: Boot): String {
        if (boot.keyUrls.isEmpty()) throw NebulaException(NebulaError.BAD_CONFIG, "no day code and no URL to fetch it from")
        val stamp = System.currentTimeMillis() / 60_000
        var best: Pair<String, Long>? = null
        var last = NebulaException(NebulaError.NETWORK, "cannot fetch the day code")
        for (raw in boot.keyUrls) {
            checkInterrupted()
            val url = raw + (if ('?' in raw) "&" else "?") + "_=$stamp"
            val payload = try {
                NbxCrypto.verifySigned(transport.get(url, Fetcher.MAX_KEY_DOC_BYTES), boot.fingerprint)
            } catch (e: NebulaException) {
                last = e
                continue
            }
            val code = NbxCrypto.normalizeCode(payload.optString("c"))
            if (!NbxCrypto.isValidCode(code)) {
                last = NebulaException(NebulaError.CORRUPT, "the key document carries an invalid code")
                continue
            }
            val ts = jsonLong(payload.opt("ts"))
            if (best == null || ts > best.second) best = code to ts
        }
        return best?.first ?: throw last
    }

    private fun openPlain(fetcher: Fetcher, keys: BoxKeys, ref: JSONObject): ByteArray {
        val name = ref.optString("n")
        if (name.isEmpty()) throw NebulaException(NebulaError.CORRUPT, "object without a name")
        return NbxCrypto.unpack(NbxCrypto.openBox(keys, fetcher.getObject(name, ref.optString("h"))))
    }

    private fun openObject(fetcher: Fetcher, keys: BoxKeys, ref: JSONObject): JSONObject {
        val name = ref.optString("n")
        val plain = openPlain(fetcher, keys, ref)
        return try {
            JSONObject(String(plain, Charsets.UTF_8))
        } catch (e: Exception) {
            throw NebulaException(NebulaError.CORRUPT, "catalog object $name is not JSON", e)
        }
    }

    companion object {
        /** Segments prepared ahead of the writer: bounds memory to a few parsed segments. */
        private const val PARSE_AHEAD = 6

        fun tablesOf(body: JSONObject): List<Table> {
            val arr = body.optJSONArray("schema") ?: throw NebulaException(NebulaError.CORRUPT, "the index has no schema")
            val out = (0 until arr.length()).map { i ->
                val t = arr.getJSONObject(i)
                val cols = t.optJSONArray("cols")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                val name = t.optString("name")
                if (name.isEmpty() || cols.isEmpty() || cols.any { it.isEmpty() }) {
                    throw NebulaException(NebulaError.CORRUPT, "incomplete catalog schema")
                }
                CatalogDb.quote(name)
                cols.forEach(CatalogDb::quote)
                Table(name, cols, maxOf(jsonLong(t.opt("seg")), 1))
            }
            if (out.size < 3) throw NebulaException(NebulaError.CORRUPT, "the catalog does not have the three expected tables")
            return out
        }

        private fun stringMap(json: String?): MutableMap<String, String> = try {
            val o = JSONObject(json ?: "{}")
            o.keys().asSequence().associateWith { o.optString(it) }.toMutableMap()
        } catch (e: Exception) {
            HashMap()
        }

        private fun stringSet(json: String?): Set<String> = try {
            val a = JSONArray(json ?: "[]")
            (0 until a.length()).map { a.optString(it) }.toSet()
        } catch (e: Exception) {
            emptySet()
        }
    }
}
