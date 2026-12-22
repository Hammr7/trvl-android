package com.trvl.app.catalog

import org.json.JSONArray
import org.json.JSONObject

/**
 * How a video may be played: its audio, and the subtitles that go with it (null: none but the forced ones). The user
 * keeps them in order of preference; the first one a file has is what plays.
 */
data class TrackCombo(
    /** One of [SourceInfo.CHOICES], or [ORIGINAL]: whatever the title was made in. */
    val audio: String,
    /** Counts only where [audio] is the title's original language, so not for a dub. */
    val onlyOriginal: Boolean = false,
    val subtitles: String? = null,
) {
    /** The audio languages it accepts for a title made in [original] (ISO 639-1; null: unknown). */
    fun languages(original: String?): List<String> {
        val made = SourceInfo.trackLanguage(original, null)
        return when {
            // TMDB doesn't say which Spanish.
            audio == ORIGINAL -> if (made == "es") listOf("es", SourceInfo.LATIN_AMERICAN) else listOfNotNull(made)
            onlyOriginal && made != audio.substringBefore('-') -> emptyList()
            else -> listOf(audio)
        }
    }

    fun toJson(): JSONObject = JSONObject().put("audio", audio).put("onlyOriginal", onlyOriginal).put("subtitles", subtitles ?: "")

    companion object {
        const val ORIGINAL = "original"

        /** For people who chose nothing but [language]: it, without subtitles; anything else as made, with them. */
        fun defaults(language: String) = listOf(TrackCombo(language), TrackCombo(ORIGINAL, subtitles = language))

        /** Null if any of them is not a valid combination or comes twice. */
        fun parse(a: JSONArray): List<TrackCombo>? {
            val list = (0 until a.length()).map { i ->
                val o = a.optJSONObject(i) ?: return null
                val audio = o.opt("audio") as? String ?: return null
                val only = o.opt("onlyOriginal") as? Boolean ?: return null
                val subtitles = o.opt("subtitles") as? String ?: return null
                if (audio != ORIGINAL && audio !in SourceInfo.CHOICES || subtitles.isNotEmpty() && subtitles !in SourceInfo.CHOICES) return null
                TrackCombo(audio, only && audio != ORIGINAL, subtitles.ifEmpty { null })
            }
            return list.takeIf { it.distinct().size == it.size }
        }
    }
}
