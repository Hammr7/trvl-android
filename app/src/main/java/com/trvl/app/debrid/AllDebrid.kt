package com.trvl.app.debrid

import com.trvl.app.net.httpPost
import org.json.JSONObject

/**
 * AllDebrid hoster unlock: `link/unlock`, then `link/delayed` while the hoster prepares big files. Auth by
 * `Authorization: Bearer` (docs.alldebrid.com); the key is never put in a URL or logged. Blocking.
 */
class AllDebrid(private val apiKey: String, private val userAgent: String, private val base: String = "https://api.alldebrid.com/v4") : Unlocker {
    /** The direct URL for a hoster link (e.g. 1fichier). */
    override fun unlock(link: String): String {
        require(link.startsWith("https://") || link.startsWith("http://")) { "not a link" }
        var data = call("link/unlock", mapOf("link" to link))
        if (data.optString("link").isEmpty() && data.has("delayed")) data = waitDelayed(data.get("delayed").toString())
        val url = data.optString("link")
        if (!(url.startsWith("https://") || url.startsWith("http://"))) throw DebridException("LINK_EMPTY", null)
        return url
    }

    override fun account(): Boolean {
        val user = call("user", emptyMap()).optJSONObject("user") ?: throw DebridException("BAD_RESPONSE", "no user")
        return user.optBoolean("isPremium", true) || user.optBoolean("isTrial")
    }

    /** Status 1 = processing, 2 = ready, 3 = failed. The docs ask for polls 5 s or more apart. */
    private fun waitDelayed(id: String): JSONObject {
        repeat(MAX_DELAYED_POLLS) {
            Thread.sleep(DELAYED_POLL_MS)
            val data = call("link/delayed", mapOf("id" to id))
            when (data.optInt("status")) {
                2 -> return data
                3 -> throw DebridException("DELAYED_FAILED", null)
            }
        }
        throw DebridException("DELAYED_TIMEOUT", null)
    }

    private fun call(path: String, form: Map<String, String>): JSONObject {
        val r = try {
            httpPost("$base/$path", form, MAX_BYTES, mapOf("Authorization" to "Bearer $apiKey", "User-Agent" to userAgent))
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            throw DebridException("NETWORK", e.javaClass.simpleName, cause = e)
        }
        val json = runCatching { JSONObject(String(r.body)) }.getOrNull() ?: throw DebridException("BAD_RESPONSE", "HTTP ${r.status}")
        if (json.optString("status") != "success") {
            val err = json.optJSONObject("error")
            val code = err?.optString("code")?.ifEmpty { null } ?: "HTTP_${r.status}"
            throw DebridException(code, err?.optString("message"), unsupported = code in UNSUPPORTED)
        }
        return json.optJSONObject("data") ?: throw DebridException("BAD_RESPONSE", "no data")
    }

    private companion object {
        val UNSUPPORTED = setOf("LINK_HOST_NOT_SUPPORTED", "LINK_NOT_SUPPORTED", "LINK_HOST_UNAVAILABLE")
        const val MAX_BYTES = 1L shl 20
        const val DELAYED_POLL_MS = 5_000L
        const val MAX_DELAYED_POLLS = 12
    }
}
