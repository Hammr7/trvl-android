package com.trvl.app.nebula

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private val rng = SecureRandom()

fun randomBytes(n: Int) = ByteArray(n).also(rng::nextBytes)

/** The publisher side of NBX, which the app never needs: seal, pack, sign. */
object Publish {
    fun seal(keys: BoxKeys, plain: ByteArray): ByteArray {
        val iv = randomBytes(16)
        val c = Cipher.getInstance("AES/CTR/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.enc, "AES"), IvParameterSpec(iv))
        val ct = c.doFinal(plain)
        return iv + ct + NbxCrypto.hmac(keys.mac, iv, ct).copyOf(16)
    }

    fun pack(json: String): ByteArray {
        val d = Deflater()
        d.setInput(json.toByteArray())
        d.finish()
        val z = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!d.finished()) z.write(buf, 0, d.deflate(buf))
        d.end()
        val body = z.toByteArray()
        val n = body.size
        val len = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
        return len + body + randomBytes(rng.nextInt(16)) // padding, as the publisher adds
    }

    fun sign(priv: Ed25519PrivateKeyParameters, payload: JSONObject, pubOverride: ByteArray? = null): ByteArray {
        val p = payload.toString().toByteArray()
        val s = Ed25519Signer().apply { init(true, priv); update(p, 0, p.size) }.generateSignature()
        val k = pubOverride ?: priv.generatePublicKey().encoded
        val b64 = Base64.getEncoder()
        return JSONObject().put("p", b64.encodeToString(p)).put("s", b64.encodeToString(s)).put("k", b64.encodeToString(k))
            .toString().toByteArray()
    }
}

/** Serves URLs from memory; records every request (query string ignored for lookup). */
class FakeTransport : Transport {
    val files = HashMap<String, ByteArray>()
    val requests = ArrayList<String>()

    override fun get(url: String, maxBytes: Long): ByteArray {
        requests += url
        val body = files[url.substringBefore('?')] ?: throw NebulaException(NebulaError.NETWORK, "HTTP 404 from $url")
        if (body.size > maxBytes) throw NebulaException(NebulaError.TOO_LARGE, "too large: $url")
        return body
    }

    override fun download(url: String, dest: File, maxBytes: Long) = dest.writeBytes(get(url, maxBytes))

    fun objectRequests() = requests.filter { "/o/" in it }
}

/**
 * A complete, cryptographically real catalog: titles, movie links and episode links in segments of [SEG] ids,
 * optional deltas, a signed manifest per mirror and a signed day-code document.
 */
class FakeCatalog(val code: String = "J2XGBJQNSZTOURA32O5S") {
    val priv = Ed25519PrivateKeyParameters(rng)
    val fingerprint = NbxCrypto.hex(NbxCrypto.sha256(priv.generatePublicKey().encoded).copyOf(8))
    private val dataKey = randomBytes(32)
    val keys = NbxCrypto.derive(dataKey)
    val keyUrl = "https://keys.test/key.json"

    val schema = JSONArray()
        .put(table("titles", "id", "tmdb_id", "media_type", "title"))
        .put(table("movie_links", "id", "title_id", "tmdb_id", "url", "quality", "hdr", "audio", "file_size", "filename"))
        .put(table("episode_links", "id", "title_id", "tmdb_id", "season", "episode", "url", "quality", "file_size", "filename"))

    /** "t:k" → rows of that segment. */
    val segments = LinkedHashMap<String, JSONArray>()
    val deltas = ArrayList<Pair<Long, JSONObject>>()
    var t = 100L
    var q = 0L
    var comp = 1L
    var gen = "g1"
    var version = "1"
    var codesInManifest: List<String> = listOf(code)

    /** Name → box, so republishing an unchanged object keeps its name and bytes, like the real publisher. */
    private val boxes = HashMap<String, ByteArray>()

    init {
        segments["0:0"] = JSONArray()
            .put(JSONArray(listOf(1, 603, "movie", "The Matrix")))
            .put(JSONArray(listOf(2, 1399, "series", "Game of Thrones")))
            .put(JSONArray(listOf(3, 27205, "movie", "Inception")))
        segments["1:0"] = JSONArray()
            .put(JSONArray(listOf(10, 1, 603, "nebula://abc", "2160p", "HDR10", "Castellano 5.1", 64_424_509_440L, "The.Matrix.2160p.mkv")))
            .put(JSONArray(listOf(11, 1, 603, "nebula://abd", "1080p", "SDR", "Dual", 10_737_418_240L, "The.Matrix.1080p.mkv")))
            .put(JSONArray(listOf(12, 3, 27205, "nebula://inc", "1080p", "SDR", "VO", 5_368_709_120L, "Inception.1080p.mkv")))
        segments["2:0"] = JSONArray()
            .put(JSONArray(listOf(20, 2, 1399, 1, 1, "nebula://got101", "1080p", 2_147_483_648L, "GoT.S01E01.mkv")))
            .put(JSONArray(listOf(21, 2, 1399, 1, 2, "nebula://got102", "1080p", 2_147_483_648L, "GoT.S01E02.mkv")))
    }

    private fun table(name: String, vararg cols: String) =
        JSONObject().put("name", name).put("cols", JSONArray(cols.toList())).put("seg", SEG)

    private fun store(plainJson: String): Pair<String, String> {
        val name = NbxCrypto.hex(NbxCrypto.sha256(plainJson.toByteArray()).copyOf(8))
        val box = boxes.getOrPut(name) { Publish.seal(keys, Publish.pack(plainJson)) }
        return name to Fetcher.hashOf(box)
    }

    fun box(name: String) = boxes.getValue(name)

    fun body(): JSONObject {
        val seg = JSONArray()
        for ((key, rows) in segments) {
            val (ti, k) = key.split(':').map(String::toLong)
            val (n, h) = store(JSONObject().put("t", ti).put("k", k).put("r", rows).toString())
            seg.put(JSONObject().put("t", ti).put("k", k).put("n", n).put("h", h))
        }
        val dl = JSONArray()
        for ((dq, delta) in deltas) {
            val (n, h) = store(delta.toString())
            dl.put(JSONObject().put("q", dq).put("n", n).put("h", h))
        }
        return JSONObject().put("schema", schema).put("seg", seg).put("dl", dl)
            .put("c", comp).put("g", gen).put("v", version).put("q", q).put("at", "2026-12-15T20:00:00Z")
    }

    fun manifest(): ByteArray {
        val w = JSONObject()
        for (c in codesInManifest) {
            val (slot, slotKeys) = NbxCrypto.slotKeys(c)
            w.put(slot, Base64.getEncoder().encodeToString(Publish.seal(slotKeys, dataKey)))
        }
        val b = Base64.getEncoder().encodeToString(Publish.seal(keys, Publish.pack(body().toString())))
        return Publish.sign(priv, JSONObject().put("t", t).put("q", q).put("w", w).put("b", b))
    }

    fun keyDoc(c: String = code, ts: Long = t) = Publish.sign(priv, JSONObject().put("c", c).put("ts", ts))

    /** Puts manifest + every object on [mirror], and the key document on [keyUrl]. */
    fun publishTo(transport: FakeTransport, mirror: String = MIRROR) {
        transport.files[mirror + fingerprint] = manifest()
        for ((name, box) in boxes) transport.files["${mirror}o/$name"] = box
        transport.files[keyUrl] = keyDoc()
    }

    /** The repository as GitLab's archive endpoint serves it: `<repo>-<branch>-<sha>/o/<name>`. */
    fun archive(): ByteArray {
        manifest() // makes sure every object exists
        return TarGz.build(boxes.map { (name, box) -> TarGz.Entry("repo-main-0123abcd/o/$name", box) })
    }

    fun boot(mirrors: List<String> = listOf(MIRROR), withCode: Boolean = false) =
        Boot(fingerprint, mirrors, listOf(keyUrl), if (withCode) code else "")

    companion object {
        const val SEG = 100
        const val MIRROR = "https://mirror.test/catalog/"
    }
}

/** Writes ustar archives for the tests, including pax headers, GNU long names, links and hostile paths. */
object TarGz {
    class Entry(val path: String, val data: ByteArray = ByteArray(0), val type: Char = '0', val viaPax: Boolean = false,
                val viaGnuLong: Boolean = false, val prefix: String = "")

    fun build(entries: List<Entry>, gzip: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        for (e in entries) {
            when {
                e.viaPax -> {
                    val rec = paxRecord("path", e.path)
                    writeEntry(out, "PaxHeaders/x", rec, 'x')
                    writeEntry(out, "placeholder", e.data, e.type)
                }
                e.viaGnuLong -> {
                    writeEntry(out, "././@LongLink", e.path.toByteArray() + 0.toByte(), 'L')
                    writeEntry(out, "placeholder", e.data, e.type)
                }
                else -> writeEntry(out, e.path, e.data, e.type, e.prefix)
            }
        }
        out.write(ByteArray(1024))
        val tar = out.toByteArray()
        if (!gzip) return tar
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(tar) }
        return gz.toByteArray()
    }

    private fun paxRecord(key: String, value: String): ByteArray {
        val body = " $key=$value\n"
        var len = body.length + 1
        while ((len.toString() + body).length != len) len = (len.toString() + body).length
        return (len.toString() + body).toByteArray()
    }

    private fun writeEntry(out: ByteArrayOutputStream, name: String, data: ByteArray, type: Char, prefix: String = "") {
        val h = ByteArray(512)
        fun put(off: Int, s: String) = s.toByteArray().copyInto(h, off)
        put(0, name.take(100))
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, "%011o\u0000".format(data.size))
        put(136, "00000000000\u0000")
        put(148, "        ")
        h[156] = type.code.toByte()
        put(257, "ustar\u0000")
        put(263, "00")
        if (prefix.isNotEmpty()) put(345, prefix)
        val sum = h.sumOf { it.toInt() and 0xff }
        put(148, "%06o\u0000 ".format(sum))
        out.write(h)
        out.write(data)
        out.write(ByteArray((512 - data.size % 512) % 512))
    }
}
