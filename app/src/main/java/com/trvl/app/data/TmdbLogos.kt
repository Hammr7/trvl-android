package com.trvl.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import com.trvl.app.catalog.MediaType
import com.trvl.app.net.httpGet
import org.json.JSONObject

/**
 * TMDB clearlogos for the Home hero and the title page, in place of the text title when one exists.
 * Needs the user's own TMDB API key (Settings; [Secrets.tmdbKey]); without one this is a no-op everywhere.
 * Lazy and cached: one request per title, the first time it is focused, then kept (and negative results
 * kept too, so a title with no logo is not requested again) in a small SharedPreferences file next to the
 * catalog's own prefs, never inside the read-only catalog DB. docs/title-logos.md.
 */
object TmdbLogos {
    private const val BASE = "https://api.themoviedb.org/3"
    private const val IMG = "https://image.tmdb.org/t/p/w500"
    private const val SIX_MONTHS_MS = 1000L * 60 * 60 * 24 * 182
    private const val NONE = "" // cached "no logo" marker

    private lateinit var prefs: android.content.SharedPreferences
    private val memory = mutableStateMapOf<String, String?>()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("tmdb_logos_v2", Context.MODE_PRIVATE)
    }

    /** The logo image URL for this title, or null if there is none, it hasn't been fetched yet, or no key is set. */
    fun url(type: MediaType, tmdbId: Long): String? = memory["${type.db}:$tmdbId"]?.takeIf { it.isNotEmpty() }?.let(::raster)

    /** Some logos are SVG, which Coil can't decode here; TMDB's CDN serves the same file as PNG when asked for `.png`. */
    private fun raster(url: String): String = if (url.endsWith(".svg")) url.removeSuffix(".svg") + ".png" else url

    /**
     * Fetches and caches the logo for this title if it is not already known and fresh. Blocking (one HTTP call):
     * call from a background dispatcher. Safe to call every time a card gains focus.
     */
    fun ensure(type: MediaType, tmdbId: Long) {
        val id = "${type.db}:$tmdbId"
        if (tmdbId <= 0 || memory.containsKey(id)) return
        val key = Playback.secrets.tmdbKey() ?: return
        val stored = prefs.getString(id, null)
        val at = prefs.getLong("$id.at", 0)
        if (stored != null && System.currentTimeMillis() - at < SIX_MONTHS_MS) {
            memory[id] = stored
            return
        }
        val result = fetch(type, tmdbId, key) ?: return // request failed: don't cache, retry next focus
        memory[id] = result
        prefs.edit { putString(id, result); putLong("$id.at", System.currentTimeMillis()) }
    }

    /** Null means the request itself failed (network, auth...) and should be retried later, not cached.
     *  [NONE] means TMDB answered but this title has no logo — that negative result is cached. */
    internal fun request(type: MediaType, tmdbId: Long, key: String, path: String): JSONObject? {
        val kind = if (type == MediaType.SERIES) "tv" else "movie"
        val result = runCatching { get("$BASE/$kind/$tmdbId$path", key) }
            .getOrNull()?.takeIf { it.status in 200..299 } ?: return null
        return runCatching { JSONObject(String(result.body)) }.getOrNull()
    }

    private fun get(url: String, key: String): com.trvl.app.net.HttpResult {
        // A v3 API key is a 32-char hex string and must go as a query param; a v4 token is a long JWT sent as a Bearer header.
        val isV3Key = key.length == 32 && key.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
        val headers = if (isV3Key) mapOf("Accept" to "application/json") else mapOf("Authorization" to "Bearer $key", "Accept" to "application/json")
        val full = if (isV3Key) url + (if ('?' in url) "&" else "?") + "api_key=" + key else url
        return httpGet(full, maxBytes = 1 shl 20, headers = headers, followRedirects = false)
    }

    /** TMDB's HTTP status for [key] alone: 401 when it is refused. */
    internal fun status(key: String): Int = get("$BASE/authentication", key).status

    private fun fetch(type: MediaType, tmdbId: Long, key: String): String? {
        val logos = request(type, tmdbId, key, "/images?include_image_language=es,en,null")?.optJSONArray("logos") ?: return null
        var best: JSONObject? = null
        var bestScore = -1.0
        for (i in 0 until logos.length()) {
            val l = logos.optJSONObject(i) ?: continue
            val lang = l.optString("iso_639_1", null)
            val langScore = when (lang) { "es" -> 2.0; null, "" -> 1.0; "en" -> 0.5; else -> 0.0 }
            val score = langScore * 1000 + l.optDouble("vote_average", 0.0)
            if (score > bestScore) { bestScore = score; best = l }
        }
        val file = best?.optString("file_path")?.takeIf { it.isNotBlank() } ?: return NONE
        return IMG + file
    }
}
