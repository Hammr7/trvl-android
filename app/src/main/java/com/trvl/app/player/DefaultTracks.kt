package com.trvl.app.player

import com.trvl.app.catalog.SourceInfo
import com.trvl.app.catalog.TrackCombo
import com.trvl.app.data.TrackTraits

/** Settings → Playback → Audio and subtitles, plus the title's original language, for a file never set by hand. */
data class TrackDefaults(val combos: List<TrackCombo> = emptyList(), val forced: Boolean = true, val original: String? = null)

private val COMMENTARY = Regex("comment|comentario|descripti|descripci|audiodesc", RegexOption.IGNORE_CASE)
private val HEARING = Regex("\\bsdh\\b|\\bcc\\b|\\bhoh\\b|hearing|sordos", RegexOption.IGNORE_CASE)

internal fun TrackTraits.commentary() = label?.let { COMMENTARY.containsMatchIn(it) } == true

/** What each track speaks. In a file that says nothing at all the first one counts as Spanish, as in SourcePicker. */
internal fun spoken(audios: List<TrackTraits>): List<String?> {
    val said = audios.map { SourceInfo.trackLanguage(it.language, it.label) }
    return if (said.all { it == null }) said.mapIndexed { i, _ -> if (i == 0) "es" else null } else said
}

/** The plain ones before those for the hard of hearing; never a commentary's. */
private fun find(subtitles: List<TrackTraits>, language: String, forced: Boolean): Int? = subtitles.indices
    .filter { i -> subtitles[i].let { it.forced == forced && !it.commentary() && SourceInfo.trackLanguage(it.language, it.label) == language } }
    .minByOrNull { if (subtitles[it].label?.let(HEARING::containsMatchIn) == true) 1 else 0 }

/**
 * The audio of the first combination the file has whole; else of the first whose audio it has; else the original
 * language. Never a commentary. Null: keep the file's default.
 */
internal fun defaultAudio(audios: List<TrackTraits>, subtitles: List<TrackTraits>, d: TrackDefaults): Int? {
    val spoken = spoken(audios)
    fun audio(c: TrackCombo) = c.languages(d.original).firstNotNullOfOrNull { l -> audios.indices.firstOrNull { spoken[it] == l && !audios[it].commentary() } }
    return d.combos.filter { it.subtitles == null || find(subtitles, it.subtitles, false) != null }.firstNotNullOfOrNull(::audio)
        ?: d.combos.firstNotNullOfOrNull(::audio)
        ?: audio(TrackCombo(TrackCombo.ORIGINAL))
}

/**
 * The subtitles for audio in [audio], picked by [defaultAudio] or by hand: those of the first combination it fits (its
 * own forced ones, if that says none); else the first the file has of any combination, the other Spanish standing in for
 * a missing one. Null: no subtitles.
 */
internal fun defaultSubtitle(audio: String?, subtitles: List<TrackTraits>, d: TrackDefaults): Int? {
    for (c in d.combos) if (audio != null && audio in c.languages(d.original)) {
        if (c.subtitles == null) return if (d.forced) find(subtitles, audio, true) else null
        find(subtitles, c.subtitles, false)?.let { return it }
    }
    val wanted = d.combos.mapNotNull { it.subtitles }
    // The other Spanish reads well enough to beat no subtitles at all.
    val spanish = listOf("es", SourceInfo.LATIN_AMERICAN).takeIf { s -> wanted.any { it in s } }.orEmpty()
    return (wanted + spanish).firstNotNullOfOrNull { find(subtitles, it, false) }
}
