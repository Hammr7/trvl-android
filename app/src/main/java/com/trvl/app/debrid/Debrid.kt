package com.trvl.app.debrid

/** The debrid services the app can unlock hoster links with, in the order Play tries them. */
enum class Debrid(val label: String, val pref: String, val keyPage: String) {
    ALLDEBRID("AllDebrid", "alldebrid.key", "alldebrid.com/apikeys"),
    TORBOX("TorBox", "torbox.key", "torbox.app/settings"),
    ;

    fun client(apiKey: String, userAgent: String): Unlocker = when (this) {
        ALLDEBRID -> AllDebrid(apiKey, userAgent)
        TORBOX -> TorBox(apiKey, userAgent)
    }
}

/** Turns a hoster link (e.g. 1fichier) into a direct, streamable URL. Blocking. */
interface Unlocker {
    fun unlock(link: String): String
    /** Asks the service about the account: throws [DebridException] if it refuses the key. False: it can't unlock (no premium). */
    fun account(): Boolean
}

/**
 * A debrid service refused or failed. [code]: the service's own error code (e.g. `LINK_DOWN`), or NETWORK /
 * BAD_RESPONSE. [unsupported]: this service can't handle the link, so the next one may.
 */
class DebridException(val code: String, message: String?, val unsupported: Boolean = false, cause: Throwable? = null) :
    Exception("$code${message?.let { ": $it" } ?: ""}", cause) {
    /** The service answered that the API key is no good: only another key fixes it. */
    val badKey: Boolean get() = code.startsWith("AUTH_") || code == "BAD_TOKEN" || code == "NO_AUTH"
}
