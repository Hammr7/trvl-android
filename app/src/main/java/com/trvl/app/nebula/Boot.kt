package com.trvl.app.nebula

import org.json.JSONArray
import org.json.JSONObject

/**
 * Where the Nebula catalog lives: the fingerprint of its signing key, the mirrors that serve its files and the
 * URLs of the signed day-code document. Same shape as the original app's `boot.json` / `sync.json`
 * (`f`, `m`, `ku`, optional `c`). The embedded default can be replaced in Settings.
 */
data class Boot(
    /** First 8 bytes of SHA-256 of the Ed25519 public key, lower-case hex. Also the manifest's file name. */
    val fingerprint: String,
    /** Base URLs (https) that serve `<fingerprint>` and `o/<name>`. */
    val mirrors: List<String>,
    /** URLs (https) of the signed document carrying today's code. May be empty if [code] is set by hand. */
    val keyUrls: List<String>,
    /** A day code typed by the user, normalised; empty to fetch it from [keyUrls]. */
    val code: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("f", fingerprint)
        .put("m", JSONArray(mirrors))
        .put("ku", JSONArray(keyUrls))
        .apply { if (code.isNotEmpty()) put("c", code) }

    companion object {
        private val FINGERPRINT = Regex("[0-9a-f]{16}")

        /** Validates a boot document (external input: an imported sync.json or the phone page). */
        fun parse(json: JSONObject): Boot {
            val fpr = json.optString("f").trim().lowercase()
            if (!FINGERPRINT.matches(fpr)) throw NebulaException(NebulaError.BAD_CONFIG, "\"f\" must be 16 hex characters")
            val mirrors = httpsList(json.optJSONArray("m"), "m")
            if (mirrors.isEmpty()) throw NebulaException(NebulaError.BAD_CONFIG, "\"m\" needs at least one mirror")
            val keyUrls = httpsList(json.optJSONArray("ku"), "ku")
            val code = NbxCrypto.normalizeCode(json.optString("c"))
            if (code.isNotEmpty() && !NbxCrypto.isValidCode(code)) {
                throw NebulaException(NebulaError.BAD_CONFIG, "\"c\" is not a valid day code")
            }
            if (code.isEmpty() && keyUrls.isEmpty()) {
                throw NebulaException(NebulaError.BAD_CONFIG, "needs a day code (\"c\") or where to fetch it (\"ku\")")
            }
            return Boot(fpr, mirrors, keyUrls, code)
        }

        private fun httpsList(arr: JSONArray?, key: String): List<String> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotEmpty() }.onEach {
                if (!it.startsWith("https://")) throw NebulaException(NebulaError.BAD_CONFIG, "\"$key\" entries must be https: $it")
            }.distinct()
        }
    }
}
