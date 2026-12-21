package com.trvl.app.nebula

import com.trvl.app.net.HttpResult
import com.trvl.app.net.TooLargeException
import com.trvl.app.net.httpGet
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/**
 * How trvl talks to a Nebula resolver. [baseUrl] and [secret] come from the provider the user adds, empty by default;
 * the identity (User-Agent, client/version headers) is trvl's own, never another client's. With [baseUrl] empty the
 * resolver is off and `nebula://` links cannot be played. [secret] is stored sealed by the Keystore, never logged.
 */
data class ResolverConfig(
    val baseUrl: String = "",
    /** Sent as User-Agent; blank sends trvl's own. */
    val userAgent: String = "",
    /** `X-Nebula-Client`; blank omits the header. */
    val client: String = "",
    /** `X-Nebula-Version`; blank omits the header. */
    val version: String = "",
    /** HMAC-SHA256 key for `X-Nebula-Ts`/`X-Nebula-Sig`; blank sends no signature. */
    val secret: String = "",
) {
    val isConfigured: Boolean get() = baseUrl.isNotBlank()

    override fun toString() = "ResolverConfig(baseUrl=$baseUrl, userAgent=$userAgent, client=$client, version=$version, secret=${if (secret.isEmpty()) "" else "<set>"})"
}

enum class ResolveError {
    /** No resolver URL in Settings. */
    NOT_CONFIGURED,

    /** The link is not `nebula://<id>` with a safe id. */
    BAD_LINK,

    /** 404: the file is gone; a catalog sync may bring a new link. */
    NOT_AVAILABLE,

    /** 429: the resolver's unlock limit. */
    RATE_LIMITED,

    /** 401/403: the resolver refused this client (identity or signature). */
    REJECTED,

    /** Any other HTTP error. */
    SERVER,

    NETWORK,

    /** 2xx without a usable `url`, or not JSON. */
    BAD_RESPONSE,
}

/** [serverMessage]: the resolver's own `error`/`status` text, shortened, for the UI to show as is. */
class ResolveException(val error: ResolveError, val serverMessage: String? = null, cause: Throwable? = null) :
    Exception("${error.name}${serverMessage?.let { ": $it" } ?: ""}", cause)

data class ResolvedLink(
    /** HTTP(S) for remote links, or an opaque local URI for a Usenet stream. */
    val url: String,
    val filename: String?,
    /** The debrid service that unlocked it, if one did ("AllDebrid"). */
    val via: String? = null,
    /** Owned by the player screen, never cached by the HTTP resolver. */
    val usenet: com.trvl.app.usenet.UsenetStream? = null,
)

/**
 * Turns `nebula://<id>` into a playable URL: `GET <base>/api/v1/public/resolve/<id>`, JSON `{url, filename}` or
 * `{error|status}`. Same protocol as the original app's `nebula/resolver.rs`. Direct connection (no system proxy):
 * the original notes the server rejects proxied requests. Blocking; call off the main thread.
 */
class NebulaResolver(
    private val config: ResolverConfig,
    private val ownUserAgent: String,
    private val get: (url: String, headers: Map<String, String>) -> HttpResult = { url, headers ->
        httpGet(url, MAX_RESPONSE_BYTES, headers, noProxy = true)
    },
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
    private val language: () -> String = { Locale.getDefault().toLanguageTag() },
) {
    fun resolve(uri: String): ResolvedLink {
        if (!config.isConfigured) throw ResolveException(ResolveError.NOT_CONFIGURED)
        val base = config.baseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://")) throw ResolveException(ResolveError.NOT_CONFIGURED, "resolver URL must be https")
        val id = publicId(uri) ?: throw ResolveException(ResolveError.BAD_LINK)

        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = config.userAgent.trim().ifEmpty { ownUserAgent }
        headers["Accept"] = "application/json"
        headers["Accept-Language"] = language()
        config.client.trim().takeIf { it.isNotEmpty() }?.let { headers["X-Nebula-Client"] = it }
        config.version.trim().takeIf { it.isNotEmpty() }?.let { headers["X-Nebula-Version"] = it }
        if (config.secret.isNotEmpty()) {
            val ts = clockSeconds().toString()
            headers["X-Nebula-Ts"] = ts
            headers["X-Nebula-Sig"] = signature(config.secret, ts, id)
        }

        val response = try {
            get("$base/api/v1/public/resolve/$id", headers)
        } catch (e: TooLargeException) {
            throw ResolveException(ResolveError.BAD_RESPONSE, "response too large", e)
        } catch (e: IllegalArgumentException) {
            throw ResolveException(ResolveError.NOT_CONFIGURED, e.message, e)
        } catch (e: IOException) {
            throw ResolveException(ResolveError.NETWORK, e.message, e)
        }
        val json = try {
            JSONObject(String(response.body, Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
        if (response.status in 200..299) {
            val url = json?.optString("url").orEmpty().trim()
            if (!(url.startsWith("https://") || url.startsWith("http://"))) {
                throw ResolveException(ResolveError.BAD_RESPONSE, if (url.isEmpty()) "no url" else "unsupported link")
            }
            val filename = json?.optString("filename").orEmpty().trim().take(255).ifEmpty { null }
            return ResolvedLink(url, filename)
        }
        val message = (json?.optString("error")?.takeIf { it.isNotBlank() } ?: json?.optString("status"))
            ?.trim()?.take(200)?.ifEmpty { null } ?: "HTTP ${response.status}"
        throw ResolveException(
            when (response.status) {
                404 -> ResolveError.NOT_AVAILABLE
                429 -> ResolveError.RATE_LIMITED
                401, 403 -> ResolveError.REJECTED
                else -> ResolveError.SERVER
            },
            message,
        )
    }

    companion object {
        const val SCHEME = "nebula://"
        const val MAX_RESPONSE_BYTES = 64L * 1024
        // URL path-safe characters only: the id goes into the request path.
        private val PUBLIC_ID = Regex("[A-Za-z0-9._~-]{1,256}")

        fun isNebulaLink(uri: String) = uri.trim().startsWith(SCHEME)

        /** `nebula://<id>` → `<id>`, or null when it is not a safe Nebula link. */
        fun publicId(uri: String): String? {
            val rest = uri.trim().removePrefix(SCHEME).takeIf { uri.trim().startsWith(SCHEME) } ?: return null
            val id = rest.trim('/')
            return id.takeIf { PUBLIC_ID.matches(it) && it != "." && it != ".." }
        }

        /** hex(HMAC-SHA256(secret, "<ts>:<id>")), as the original. */
        fun signature(secret: String, ts: String, id: String): String =
            NbxCrypto.hex(NbxCrypto.hmac(secret.toByteArray(), "$ts:$id".toByteArray()))
    }
}
