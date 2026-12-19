package com.trvl.app.nebula

import com.trvl.app.net.checkInterrupted

import java.io.EOFException
import java.io.File
import java.io.InputStream

/**
 * Extracts the catalog objects from a GitLab repository archive (`.tar.gz`).
 *
 * A minimal POSIX ustar/pax reader instead of a dependency: GitLab archives are plain ustar with a pax global
 * header. Only regular files whose path, after the archive's top folder, is exactly `o/<name>` with `<name>` made
 * of `[A-Za-z0-9_-]` are written, and only to `<destDir>/o/<name>`: no `..`, no slashes, no links. That closes the
 * path traversal ("zip-slip") the original app had, where any path starting with `o/` was written.
 * The archive is not trusted for content either: every object is hash-checked when it is used.
 */
object CatalogArchive {
    private val OBJECT_NAME = Regex("[A-Za-z0-9_-]{1,128}")
    private const val BLOCK = 512

    // OutputStream.nullOutputStream() is API 33+; minSdk is 29.
    private val DISCARD = object : java.io.OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }

    /** Returns the number of objects written. [maxEntry] caps one file, [maxTotal] all extracted bytes. */
    fun extractObjects(tarGz: InputStream, destDir: File, maxEntry: Long, maxTotal: Long): Int {
        val objDir = File(destDir, "o").apply { mkdirs() }
        val input = java.util.zip.GZIPInputStream(tarGz.buffered(), 64 * 1024)
        val header = ByteArray(BLOCK)
        var paxPath: String? = null
        var longName: String? = null
        var written = 0
        var total = 0L
        while (true) {
            checkInterrupted()
            if (!readBlock(input, header)) return written
            if (header.all { it.toInt() == 0 }) return written // end-of-archive marker
            val size = parseSize(header, 124, 12)
            val type = header[156].toInt().toChar()
            when (type) {
                'x' -> { paxPath = parsePaxPath(readData(input, size, maxEntry)); continue }
                'L' -> { longName = readData(input, size, maxEntry).toString(Charsets.UTF_8).trimEnd('\u0000'); continue }
                'g' -> { skipData(input, size); continue }
            }
            val path = paxPath ?: longName ?: ustarPath(header)
            paxPath = null
            longName = null
            val regular = type == '0' || type == '\u0000'
            val name = objectName(path)
            if (!regular || name == null) {
                skipData(input, size)
                continue
            }
            if (size > maxEntry) throw NebulaException(NebulaError.TOO_LARGE, "archive entry too large: $path")
            total += size
            if (total > maxTotal) throw NebulaException(NebulaError.TOO_LARGE, "archive expands beyond the size cap")
            File(objDir, name).outputStream().use { out ->
                copyExactly(input, out, size)
            }
            skipPadding(input, size)
            written++
        }
    }

    /** `<top>/o/<name>` → `<name>`, or null when the entry is anything else. */
    internal fun objectName(path: String): String? {
        if (path.startsWith("/")) return null // GitLab never writes absolute paths
        val parts = path.split('/')
        if (parts.size != 3 || parts[1] != "o") return null
        return parts[2].takeIf { OBJECT_NAME.matches(it) }
    }

    private fun ustarPath(h: ByteArray): String {
        val name = field(h, 0, 100)
        val magic = field(h, 257, 6)
        val prefix = if (magic.startsWith("ustar")) field(h, 345, 155) else ""
        return if (prefix.isEmpty()) name else "$prefix/$name"
    }

    private fun parsePaxPath(data: ByteArray): String? {
        // Records are "<len> <key>=<value>\n".
        var i = 0
        val text = data.toString(Charsets.UTF_8)
        while (i < text.length) {
            val sp = text.indexOf(' ', i)
            if (sp < 0) break
            val len = text.substring(i, sp).toIntOrNull() ?: break
            if (len <= 0 || i + len > text.length) break
            val record = text.substring(sp + 1, i + len).trimEnd('\n')
            if (record.startsWith("path=")) return record.removePrefix("path=")
            i += len
        }
        return null
    }

    private fun field(h: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && h[end].toInt() != 0) end++
        return String(h, off, end - off, Charsets.UTF_8)
    }

    /** Octal ASCII, or GNU base-256 when the top bit of the first byte is set. */
    internal fun parseSize(h: ByteArray, off: Int, len: Int): Long {
        if (h[off].toInt() and 0x80 != 0) {
            var v = (h[off].toLong() and 0x7f)
            for (i in off + 1 until off + len) v = (v shl 8) or (h[i].toLong() and 0xff)
            if (v < 0) throw NebulaException(NebulaError.CORRUPT, "bad tar size")
            return v
        }
        val s = field(h, off, len).trim()
        if (s.isEmpty()) return 0
        return s.toLongOrNull(8) ?: throw NebulaException(NebulaError.CORRUPT, "bad tar size field")
    }

    private fun readBlock(input: InputStream, buf: ByteArray): Boolean {
        var read = 0
        while (read < buf.size) {
            val n = input.read(buf, read, buf.size - read)
            if (n < 0) {
                if (read == 0) return false
                throw NebulaException(NebulaError.CORRUPT, "truncated tar header")
            }
            read += n
        }
        return true
    }

    private fun readData(input: InputStream, size: Long, max: Long): ByteArray {
        if (size > max) throw NebulaException(NebulaError.TOO_LARGE, "tar metadata entry too large")
        val out = java.io.ByteArrayOutputStream(size.toInt())
        copyExactly(input, out, size)
        skipPadding(input, size)
        return out.toByteArray()
    }

    private fun copyExactly(input: InputStream, out: java.io.OutputStream, size: Long) {
        val buf = ByteArray(64 * 1024)
        var left = size
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) throw NebulaException(NebulaError.CORRUPT, "truncated tar entry", EOFException())
            out.write(buf, 0, n)
            left -= n
        }
    }

    private fun skipData(input: InputStream, size: Long) {
        copyExactly(input, DISCARD, size)
        skipPadding(input, size)
    }

    private fun skipPadding(input: InputStream, size: Long) {
        val pad = ((BLOCK - size % BLOCK) % BLOCK)
        copyExactly(input, DISCARD, pad)
    }
}
