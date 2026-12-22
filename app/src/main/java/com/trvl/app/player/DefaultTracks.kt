package com.trvl.app.player

import com.trvl.app.catalog.SourceInfo
import com.trvl.app.data.TrackTraits

/** Settings → Playback and Subtitles, plus the title's original language (null: unknown), for a file never set by hand. */
data class TrackDefaults(
    val audio: List<String> = emptyList(),
    val subtitles: List<String> = emptyList(),
    val forced: Boolean = true,
    val original: String? = null,
)

private val COMMENTARY = Regex("comment|comentario|descripti|descripci|audiodesc", RegexOption.IGNORE_CASE)
private val HEARING = Regex("\\bsdh\\b|\\bcc\\b|\\bhoh\\b|hearing|sordos", RegexOption.IGNORE_CASE)

internal fun TrackTraits.commentary() = label?.let { COMMENTARY.containsMatchIn(it) } == true

/** What each track speaks. In a file that says nothing at all the first one counts as Spanish, as in SourcePicker. */
internal fun spoken(audios: List<TrackTraits>): List<String?> {
    val said = audios.map { SourceInfo.trackLanguage(it.language, it.label) }
    return if (said.all { it == null }) said.mapIndexed { i, _ -> if (i == 0) "es" else null } else said
}

/** The first wanted language the file has, else the original one; commentaries never. Null: keep the file's default. */
internal fun defaultAudio(audios: List<TrackTraits>, d: TrackDefaults): Int? {
    val spoken = spoken(audios)
    return (d.audio + listOfNotNull(SourceInfo.trackLanguage(d.original, null))).firstNotNullOfOrNull { l ->
        audios.indices.firstOrNull { spoken[it] == l && !audios[it].commentary() }
    }
}

/**
 * Null: no subtitles. Audio in a wanted language needs none but its own forced ones; any other gets full subtitles in
 * the first wanted language the file has, the plain ones before those for the hard of hearing.
 */
internal fun defaultSubtitle(audio: String?, subtitles: List<TrackTraits>, d: TrackDefaults): Int? {
    fun find(language: String, forced: Boolean) = subtitles.indices
        .filter { i -> subtitles[i].let { it.forced == forced && !it.commentary() && SourceInfo.trackLanguage(it.language, it.label) == language } }
        .minByOrNull { if (subtitles[it].label?.let(HEARING::containsMatchIn) == true) 1 else 0 }
    if (audio != null && audio in d.audio) return if (d.forced) find(audio, true) else null
    return d.subtitles.firstNotNullOfOrNull { find(it, false) }
}
