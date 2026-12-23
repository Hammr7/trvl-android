package com.trvl.app.debrid

import com.trvl.app.net.httpGet
import com.trvl.app.net.httpPost
import org.json.JSONObject
import java.net.URLEncoder

/**
 * TorBox web downloads (api-docs.torbox.app): `webdl/createwebdownload` → `webdl/mylist` until finished →
 * `webdl/requestdl` for the CDN URL. Auth by `Authorization: Bearer`, except `requestdl`, which the docs say takes
 * the key as the `token` query parameter: that URL is never logged or shown. Blocking.
 */
class TorBox(private val apiKey: String, private val userAgent: String, private val base: String = "https://api.torbox.app/v1/api") : Unlocker {
    override fun unlock(link: String): String {
        require(link.startsWith("https://") || link.startsWith("http://")) { "not a link" }
        val created = check(net { httpPost("$base/webdl/createwebdownload", mapOf("link" to link), MAX_BYTES, headers()) })
        val id = created.optJSONObject("data")?.optLong("webdownload_id")?.takeIf { it > 0 } ?: throw DebridException("BAD_RESPONSE", "no id")
        val file = waitFinished(id)
        val url = check(get("webdl/requestdl?token=${enc(apiKey)}&web_id=$id&file_id=$file")).optString("data")
        if (!(url.startsWith("https://") || url.startsWith("http://"))) throw DebridException("LINK_EMPTY", null)
        return url
    }

    // Its answer also has a plan, not looked at: which plans unlock links hasn't been checked with a real account.
    override fun account(): Boolean { check(get("user/me")); return true }

    /** Polls until TorBox has the file; returns the id of its biggest video file. */
    private fun waitFinished(id: Long): Long {
        repeat(MAX_POLLS) { n ->
            if (n > 0) Thread.sleep(POLL_MS)
            val item = check(get("webdl/mylist?id=$id&bypass_cache=true")).optJSONObject("data") ?: throw DebridException("BAD_RESPONSE", "no item")
            val state = item.optString("download_state")
            if (item.optBoolean("download_finished") || state.equals("cached", true) || state.equals("completed", true)) {
                val files = item.optJSONArray("files") ?: throw DebridException("LINK_EMPTY", null)
                val all = (0 until files.length()).mapNotNull { files.optJSONObject(it) }
                val pick = all.filter { f -> VIDEO.any { f.optString("name").lowercase().endsWith(it) } }.maxByOrNull { it.optLong("size") }
                    ?: all.maxByOrNull { it.optLong("size") } ?: throw DebridException("LINK_EMPTY", null)
                return pick.optLong("id")
            }
            if (state.contains("error", ignoreCase = true)) throw DebridException("DOWNLOAD_ERROR", state)
        }
        throw DebridException("TIMEOUT", null)
    }

    private fun get(pathAndQuery: String) = net { httpGet("$base/$pathAndQuery", MAX_BYTES, headers()) }

    private fun <T> net(call: () -> T): T = try {
        call()
    } catch (e: InterruptedException) {
        throw e
    } catch (e: Exception) {
        // Only the class name: the request URL may carry the key.
        throw DebridException("NETWORK", e.javaClass.simpleName)
    }

    private fun headers() = mapOf("Authorization" to "Bearer $apiKey", "User-Agent" to userAgent)

    /** `{success, error, detail, data}`; the code is in `error`, the human text in `detail`. */
    private fun check(r: com.trvl.app.net.HttpResult): JSONObject {
        val json = runCatching { JSONObject(String(r.body)) }.getOrNull() ?: throw DebridException("BAD_RESPONSE", "HTTP ${r.status}")
        if (r.status !in 200..299 || !json.optBoolean("success")) {
            val code = json.optString("error").takeIf { it.isNotEmpty() && it != "null" }
                ?: if (r.status == 401) "BAD_TOKEN" else "HTTP_${r.status}"
            throw DebridException(code, json.optString("detail").ifEmpty { null }, unsupported = code in UNSUPPORTED)
        }
        return json
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object {
        val UNSUPPORTED = setOf("UNSUPPORTED_SITE", "URL_NOT_ALLOWED", "PLAN_RESTRICTED_FEATURE", "DOWNLOAD_LIMIT_REACHED")
        val VIDEO = listOf(".mkv", ".mp4", ".m4v", ".avi", ".ts", ".m2ts", ".mov", ".webm")
        const val MAX_BYTES = 1L shl 20
        const val POLL_MS = 4_000L
        const val MAX_POLLS = 75
    }
}
