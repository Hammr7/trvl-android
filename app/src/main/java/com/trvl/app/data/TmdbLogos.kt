package com.trvl.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import com.trvl.app.R
import com.trvl.app.catalog.MediaType
import com.trvl.app.net.httpGet
import org.json.JSONObject

/** Where a title's logo can come from; the user puts them in order. */
enum class LogoKind(@androidx.annotation.StringRes val label: Int) {
    SPAIN(R.string.logo_spain),
    /** In the title's original language, or with no language. */
    ORIGINAL(R.string.logo_original),
    LATIN_AMERICA(R.string.logo_latin),
    ENGLISH(R.string.logo_english),
    /** No logo: the title is written. There always is one, so what comes after it is never used. */
    TEXT(R.string.logo_text);

    companion object {
        /** A stored or received order, or null if it isn't every kind exactly once. */
        fun parse(names: List<String>): List<LogoKind>? =
            names.mapNotNull { n -> entries.firstOrNull { it.name == n } }.takeIf { names.size == entries.size && it.toSet().size == entries.size }

        fun pick(logos: Map<LogoKind, String>, order: List<LogoKind>): String? = order.takeWhile { it != TEXT }.firstNotNullOfOrNull { logos[it] }
    }
}

/** One of TMDB's logos; [country] tells Spain's Spanish from the rest. */
internal class Logo(val file: String, val language: String?, val country: String?, val votes: Double)

/** The best logo of each kind, the most voted first. [original]: the title's original language. */
internal fun logosByKind(logos: List<Logo>, original: String?): Map<LogoKind, String> {
    val sorted = logos.sortedByDescending { it.votes }
    fun best(ok: (Logo) -> Boolean) = sorted.firstOrNull(ok)?.file
    val spain = best { it.language == "es" && it.country == "ES" } ?: best { it.language == "es" && it.country == null }
    val latin = best { it.language == "es" && it.country != null && it.country != "ES" }
    val own = if (original == "es") spain ?: latin else original?.let { o -> best { it.language == o } }
    return buildMap {
        spain?.let { put(LogoKind.SPAIN, it) }
        (own ?: best { it.language == null })?.let { put(LogoKind.ORIGINAL, it) }
        latin?.let { put(LogoKind.LATIN_AMERICA, it) }
        best { it.language == "en" }?.let { put(LogoKind.ENGLISH, it) }
    }
}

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
    /** The original language isn't known until the answer comes, so the likely ones are all asked for: about 60 KB. */
    private const val LANGUAGES = "es,en,null,ja,ko,zh,cn,fr,de,it,pt,ca,gl,eu,hi,ru,sv,da,no,fi,nl,tr,pl,th"

    private lateinit var prefs: android.content.SharedPreferences
    private val memory = mutableStateMapOf<String, Map<LogoKind, String>>()

    fun init(context: Context) {
        context.deleteSharedPreferences("tmdb_logos_v2") // one logo per title, whatever its country
        prefs = context.getSharedPreferences("tmdb_logos_v3", Context.MODE_PRIVATE)
    }

    /** The logo image URL for this title, the first in [order] it has; null if none, not fetched yet, or no key is set. */
    fun url(type: MediaType, tmdbId: Long, order: List<LogoKind>): String? = memory["${type.db}:$tmdbId"]?.let { LogoKind.pick(it, order) }?.let { raster(IMG + it) }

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
            val o = runCatching { JSONObject(stored) }.getOrNull()
            if (o != null) { memory[id] = LogoKind.entries.filter { o.has(it.name) }.associateWith { o.getString(it.name) }; return }
        }
        val result = fetch(type, tmdbId, key) ?: return // request failed: don't cache, retry next focus
        memory[id] = result
        prefs.edit { putString(id, JSONObject(result.mapKeys { it.key.name }).toString()); putLong("$id.at", System.currentTimeMillis()) }
    }

    /** Null means the request itself failed (network, auth...) and should be retried later, not cached. */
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

    /** Empty: TMDB answered but this title has no logo, which is cached too. */
    private fun fetch(type: MediaType, tmdbId: Long, key: String): Map<LogoKind, String>? {
        val data = request(type, tmdbId, key, "?append_to_response=images&include_image_language=$LANGUAGES") ?: return null
        val logos = data.optJSONObject("images")?.optJSONArray("logos") ?: return null
        fun JSONObject.text(name: String) = if (isNull(name)) null else optString(name).ifBlank { null }
        return logosByKind(
            (0 until logos.length()).mapNotNull { logos.optJSONObject(it) }.mapNotNull { o ->
                o.text("file_path")?.let { Logo(it, o.text("iso_639_1"), o.text("iso_3166_1"), o.optDouble("vote_average", 0.0)) }
            },
            data.text("original_language"),
        )
    }
}
