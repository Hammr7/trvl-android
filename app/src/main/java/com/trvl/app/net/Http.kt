package com.trvl.app.net

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

/** The app's only HTTP code path. Blocking: call off the main thread; cancel by interrupting the thread. */

class HttpResult(val status: Int, val body: ByteArray)

/** A response was bigger than its cap. */
class TooLargeException(what: String) : IOException("response too large: $what")

/**
 * Plain HTTP is refused unless [allowHttp] (only the video player sets it: some file hosts serve http).
 * Header values with CR or LF are refused (header injection).
 */
fun httpRequest(
    url: String,
    out: OutputStream,
    maxBytes: Long,
    headers: Map<String, String> = emptyMap(),
    noProxy: Boolean = false,
    allowHttp: Boolean = false,
    /** URL-encoded form body: sends a POST instead of a GET. */
    form: Map<String, String>? = null,
    followRedirects: Boolean = true,
): Int {
    val u = URL(url)
    val okScheme = u.protocol == "https" || (allowHttp && u.protocol == "http")
    require(okScheme) { "scheme not allowed: ${u.protocol}" }
    for ((k, v) in headers) require('\r' !in k + v && '\n' !in k + v) { "invalid header $k" }
    val c = (if (noProxy) u.openConnection(Proxy.NO_PROXY) else u.openConnection()) as HttpURLConnection
    c.connectTimeout = 10_000
    c.readTimeout = 60_000
    c.instanceFollowRedirects = followRedirects
    headers.forEach(c::setRequestProperty)
    try {
        if (form != null) {
            val body = form.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }.toByteArray()
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
        }
        val status = c.responseCode
        // A redirect may not leave https (HttpURLConnection never follows https → http, but stay explicit).
        if (c.url.protocol != "https" && !(allowHttp && c.url.protocol == "http")) throw IOException("redirected to ${c.url.protocol}")
        val stream = (if (status >= 400) c.errorStream else c.inputStream) ?: return status
        stream.use { copyCapped(it, out, maxBytes, "${u.host}${u.path}") }
        return status
    } finally {
        c.disconnect()
    }
}

/** [httpRequest] into memory. */
fun httpGet(url: String, maxBytes: Long, headers: Map<String, String> = emptyMap(), noProxy: Boolean = false, followRedirects: Boolean = true): HttpResult {
    val out = java.io.ByteArrayOutputStream()
    val status = httpRequest(url, out, maxBytes, headers, noProxy, followRedirects = followRedirects)
    return HttpResult(status, out.toByteArray())
}

/** [httpRequest] with a form body (POST) into memory. */
fun httpPost(url: String, form: Map<String, String>, maxBytes: Long, headers: Map<String, String> = emptyMap()): HttpResult {
    val out = java.io.ByteArrayOutputStream()
    val status = httpRequest(url, out, maxBytes, headers, form = form)
    return HttpResult(status, out.toByteArray())
}

private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

/** Copies at most [maxBytes], checking for cancellation between chunks. */
fun copyCapped(input: InputStream, out: OutputStream, maxBytes: Long, what: String) {
    val chunk = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        checkInterrupted()
        val n = input.read(chunk)
        if (n < 0) return
        total += n
        if (total > maxBytes) throw TooLargeException(what)
        out.write(chunk, 0, n)
    }
}

fun checkInterrupted() {
    if (Thread.currentThread().isInterrupted) throw InterruptedException("cancelled")
}
