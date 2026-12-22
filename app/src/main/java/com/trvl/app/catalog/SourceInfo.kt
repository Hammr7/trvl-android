package com.trvl.app.catalog

import org.json.JSONObject

/**
 * Reads what the catalog says about a file. Its `audio` column is free text ("esp", "spa, eng", "esp,eng",
 * "spa AAC", "mp2"), `info` lists codecs ("EAC3 Atmos,EAC3", "DTSHD-MA,AC3"), and `mediainfo` is either `{}` or
 * an ffprobe summary that, when present, is the more reliable source.
 */
object SourceInfo {
    const val LATIN_AMERICAN = "es-419"
    private val UNKNOWN = setOf("und", "mis", "mul", "zxx")

    /** ISO 639-2 (both B and T forms), English names and the Spanish words the catalog uses → ISO 639-1. */
    private val LANGUAGES = mapOf(
        "es" to "es", "esp" to "es", "spa" to "es", "spanish" to "es", "castellano" to "es", "cast" to "es", "español" to "es",
        // Releases write LAT for Latin American Spanish, never for Latin.
        "lat" to LATIN_AMERICAN, "la" to LATIN_AMERICAN, "latino" to LATIN_AMERICAN,
        "en" to "en", "eng" to "en", "english" to "en", "ingles" to "en",
        "fr" to "fr", "fra" to "fr", "fre" to "fr", "french" to "fr",
        "it" to "it", "ita" to "it", "italian" to "it",
        "de" to "de", "deu" to "de", "ger" to "de", "german" to "de",
        "pt" to "pt", "por" to "pt", "portuguese" to "pt",
        "ja" to "ja", "jpn" to "ja", "japanese" to "ja",
        "ko" to "ko", "kor" to "ko", "korean" to "ko",
        "zh" to "zh", "chi" to "zh", "zho" to "zh", "chinese" to "zh", "cn" to "zh",
        "ru" to "ru", "rus" to "ru", "russian" to "ru",
        "ca" to "ca", "cat" to "ca", "catalan" to "ca",
        "eu" to "eu", "eus" to "eu", "baq" to "eu", "basque" to "eu",
        "gl" to "gl", "glg" to "gl", "galician" to "gl",
        "nl" to "nl", "nld" to "nl", "dut" to "nl",
        "sv" to "sv", "swe" to "sv", "da" to "da", "dan" to "da", "no" to "no", "nor" to "no", "fi" to "fi", "fin" to "fi",
        "pl" to "pl", "pol" to "pl", "tr" to "tr", "tur" to "tr", "hi" to "hi", "hin" to "hi", "ar" to "ar", "ara" to "ar",
        "he" to "he", "heb" to "he", "th" to "th", "tha" to "th", "el" to "el", "ell" to "el", "gre" to "el",
        "cs" to "cs", "ces" to "cs", "cze" to "cs", "hu" to "hu", "hun" to "hu", "ro" to "ro", "ron" to "ro", "rum" to "ro",
    )

    /** What Settings offers for audio and subtitles; plain "es" is Spain's. */
    val CHOICES = listOf("es", LATIN_AMERICAN, "en", "ca", "gl", "eu", "fr", "de", "it", "pt", "ja", "ko", "zh")

    private val LATIN_LABEL = Regex("latin|\\blat(am)?\\b|hispanoam|m[eé]xic|\\b419\\b", RegexOption.IGNORE_CASE)

    /**
     * A track's language from its tag, or from its name when it has no tag. Spanish is Spain's ("es") unless the tag's
     * region or the name says it is Latin American. Null: it doesn't say.
     */
    fun trackLanguage(tag: String?, label: String?): String? {
        val parts = tag.orEmpty().lowercase().split('-', '_')
        val code = parts[0].takeUnless { it.isEmpty() || it in UNKNOWN }
        val language = if (code != null) LANGUAGES[code] ?: code
            // Full names only: short codes are everyday words too ("por").
            else label.orEmpty().lowercase().split(Regex("[^\\p{L}]+")).firstNotNullOfOrNull { w -> LANGUAGES[w].takeIf { w.length >= 5 } }
        val american = parts.drop(1).any { it != "es" && (it == "419" || it.length == 2) } || label?.let(LATIN_LABEL::containsMatchIn) == true
        return if (language == "es" && american) LATIN_AMERICAN else language
    }

    fun languages(audio: String, mediainfo: String = ""): List<String> {
        probe(mediainfo)?.audioLanguages?.takeIf { it.isNotEmpty() }?.let { return it }
        return audio.lowercase().split(Regex("[^a-z]+")).mapNotNull { LANGUAGES[it] }.distinct()
    }

    /** "EAC3 Atmos,EAC3" → ["DD+ Atmos", "DD+"]. Unknown codecs are kept as written. */
    fun audioCodecs(info: String): List<String> =
        info.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map(::prettyCodec).distinct().take(3)

    fun hasAtmos(info: String) = "atmos" in info.lowercase()

    private fun prettyCodec(raw: String): String {
        val atmos = "atmos" in raw.lowercase()
        val base = raw.replace(Regex("(?i)\\s*atmos"), "").trim().uppercase()
        val name = when (base) {
            "EAC3", "E-AC3", "E-AC-3", "DDP", "DD+" -> "DD+"
            "AC3", "AC-3", "DD" -> "DD"
            "DTSHD-MA", "DTS-HD MA", "DTS-HD-MA", "DTSHDMA" -> "DTS-HD MA"
            "DTSHD-HRA", "DTS-HD HRA" -> "DTS-HD HRA"
            "DTS-X", "DTSX", "DTS:X" -> "DTS:X"
            "TRUEHD", "TRUE-HD" -> "TrueHD"
            "PCM", "LPCM" -> "PCM"
            "OPUS" -> "Opus"
            "VORBIS" -> "Vorbis"
            "AAC", "MP3", "MP2", "FLAC", "DTS" -> base
            else -> raw.replace(Regex("(?i)\\s*atmos"), "").trim()
        }
        return if (atmos) "$name Atmos" else name
    }

    class Probe(val audioLanguages: List<String>, val channels: Int?, val videoCodec: String?, val fps: Double?)

    /** The catalog's ffprobe summary, or null for `{}` / anything unreadable. */
    fun probe(mediainfo: String): Probe? {
        if (mediainfo.length < 3) return null
        val o = runCatching { JSONObject(mediainfo) }.getOrNull() ?: return null
        val audio = o.optJSONArray("audio")
        val langs = (0 until (audio?.length() ?: 0)).mapNotNull { i -> LANGUAGES[audio!!.optJSONObject(i)?.optString("lang").orEmpty().lowercase()] }
            .distinct()
        val channels = audio?.optJSONObject(0)?.optInt("channels", 0)?.takeIf { it > 0 }
        val video = o.optJSONObject("video")?.optString("codec").orEmpty().lowercase().ifEmpty { null }
        val fps = o.optJSONObject("video")?.optDouble("fps")?.takeIf { it > 0 }
        if (langs.isEmpty() && channels == null && video == null && fps == null) return null
        return Probe(langs, channels, video, fps)
    }
}
