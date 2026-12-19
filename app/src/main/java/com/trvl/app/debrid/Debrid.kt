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
fun interface Unlocker {
    fun unlock(link: String): String
}

/**
 * A debrid service refused or failed. [code]: the service's own error code (e.g. `LINK_DOWN`), or NETWORK /
 * BAD_RESPONSE. [unsupported]: this service can't handle the link, so the next one may.
 */
class DebridException(val code: String, message: String?, val unsupported: Boolean = false, cause: Throwable? = null) :
    Exception("$code${message?.let { ": $it" } ?: ""}", cause)
