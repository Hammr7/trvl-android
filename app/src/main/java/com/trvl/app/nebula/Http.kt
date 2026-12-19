package com.trvl.app.nebula

import com.trvl.app.net.TooLargeException
import com.trvl.app.net.httpRequest
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** How the sync reaches the network. Tests swap in an in-memory one; production uses [HttpsTransport]. */
interface Transport {
    /** GET [url] into memory. Throws [NebulaException] (NETWORK on HTTP errors, TOO_LARGE past [maxBytes]). */
    fun get(url: String, maxBytes: Long): ByteArray

    /** GET [url] straight to [dest], for bodies too big for RAM. Same errors as [get]. */
    fun download(url: String, dest: File, maxBytes: Long)
}

/** The sync's GETs over the app's single HTTP path (`net/Http.kt`): https only, size caps, own User-Agent. */
class HttpsTransport(private val userAgent: String) : Transport {
    override fun get(url: String, maxBytes: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fetch(url, out, maxBytes)
        return out.toByteArray()
    }

    override fun download(url: String, dest: File, maxBytes: Long) {
        try {
            dest.outputStream().use { fetch(url, it, maxBytes) }
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
    }

    private fun fetch(url: String, out: OutputStream, maxBytes: Long) {
        val status = try {
            httpRequest(url, out, maxBytes, mapOf("User-Agent" to userAgent))
        } catch (e: TooLargeException) {
            throw NebulaException(NebulaError.TOO_LARGE, e.message.orEmpty(), e)
        } catch (e: IllegalArgumentException) {
            throw NebulaException(NebulaError.BAD_CONFIG, "only https is allowed: $url", e)
        } catch (e: IOException) {
            throw NebulaException(NebulaError.NETWORK, "download failed: ${e.message}", e)
        }
        if (status != 200) throw NebulaException(NebulaError.NETWORK, "HTTP $status from $url")
    }
}
