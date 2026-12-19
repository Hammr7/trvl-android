package com.trvl.app.nebula

import com.trvl.app.net.checkInterrupted

import java.io.File

/**
 * Downloads catalog files from the mirrors. The mirror that last answered moves to the front. GitLab raw URLs
 * are rate-limited (one request per 350 ms, as the original did) so a first sync does not hammer GitLab.
 */
internal class Fetcher(
    private val transport: Transport,
    mirrors: List<String>,
    private val cacheDir: File,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val bases: MutableList<String> = mirrors.map { if (it.endsWith("/")) it else "$it/" }.toMutableList()
    private var lastGitlabHit = 0L

    fun getOne(base: String, path: String, maxBytes: Long): ByteArray {
        // Segments are fetched from several threads: the GitLab gap is kept across all of them.
        if (gitlabArchiveUrl(base) != null) synchronized(this) {
            val wait = GITLAB_GAP_MS - (clock() - lastGitlabHit)
            if (wait > 0) sleep(wait)
            lastGitlabHit = clock()
        }
        return transport.get(base + path, maxBytes)
    }

    @Synchronized
    fun promote(base: String) {
        if (bases.remove(base)) bases.add(0, base)
    }

    @Synchronized
    private fun mirrorsNow(): List<String> = bases.toList()

    /**
     * Object `o/<name>` whose box must hash to [expectHash] (first 16 bytes of SHA-256, hex). A cached copy from
     * the archive is used if it matches; otherwise each mirror in turn, so one damaged mirror does not fail the sync.
     */
    fun getObject(name: String, expectHash: String): ByteArray {
        if (!OBJECT_NAME.matches(name)) throw NebulaException(NebulaError.CORRUPT, "invalid object name")
        val cached = File(File(cacheDir, "o"), name)
        if (cached.isFile) {
            val bytes = cached.readBytes()
            if (hashOf(bytes) == expectHash) return bytes
            cached.delete()
        }
        var last: NebulaException = NebulaException(NebulaError.NETWORK, "no mirrors")
        for (base in mirrorsNow()) {
            checkInterrupted()
            val bytes = try {
                getOne(base, "o/$name", MAX_OBJECT_BYTES)
            } catch (e: NebulaException) {
                last = e
                continue
            }
            if (hashOf(bytes) != expectHash) {
                last = NebulaException(NebulaError.CORRUPT, "object $name from $base does not match its hash (damaged mirror)")
                continue
            }
            promote(base)
            return bytes
        }
        throw last
    }

    /** First GitLab mirror whose archive downloads and unpacks; returns how many objects it cached (0 if none). */
    fun prefetchArchive(): Int {
        for (base in bases.toList()) {
            val url = gitlabArchiveUrl(base) ?: continue
            val tmp = File(cacheDir, "archive.tar.gz")
            try {
                cacheDir.deleteRecursively()
                cacheDir.mkdirs()
                transport.download(url, tmp, MAX_ARCHIVE_BYTES)
                val n = tmp.inputStream().use {
                    CatalogArchive.extractObjects(it, cacheDir, MAX_OBJECT_BYTES, MAX_ARCHIVE_BYTES * 4)
                }
                if (n > 0) {
                    promote(base)
                    return n
                }
            } catch (e: NebulaException) {
                // Not fatal: the objects are fetched one by one instead.
            } finally {
                tmp.delete()
            }
        }
        return 0
    }

    fun clearCache() {
        cacheDir.deleteRecursively()
    }

    companion object {
        const val GITLAB_GAP_MS = 350L
        const val MAX_MANIFEST_BYTES = 16L * 1024 * 1024
        const val MAX_KEY_DOC_BYTES = 256L * 1024
        const val MAX_OBJECT_BYTES = 64L * 1024 * 1024
        const val MAX_ARCHIVE_BYTES = 1024L * 1024 * 1024
        private val OBJECT_NAME = Regex("[A-Za-z0-9_-]{1,128}")

        fun hashOf(box: ByteArray): String = NbxCrypto.hex(NbxCrypto.sha256(box).copyOf(16))

        /** `https://gitlab.com/<ns>/<repo>/-/raw/<branch>/` → `…/<repo>/-/archive/<branch>/<repo>-<branch>.tar.gz`. */
        fun gitlabArchiveUrl(base: String): String? {
            val trimmed = base.trim().trimEnd('/')
            val idx = trimmed.indexOf("/-/raw/").takeIf { it >= 0 } ?: return null
            val prefix = trimmed.substring(0, idx)
            val branch = trimmed.substring(idx + "/-/raw/".length).substringBefore('/')
            val repo = prefix.substringAfterLast('/')
            if (branch.isEmpty() || repo.isEmpty()) return null
            return "$prefix/-/archive/$branch/$repo-$branch.tar.gz"
        }
    }
}
