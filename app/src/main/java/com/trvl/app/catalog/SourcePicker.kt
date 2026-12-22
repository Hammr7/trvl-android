package com.trvl.app.catalog

/** What the screen and decoder can show. Filled from the Android display's modes and HDR capabilities. */
data class DeviceCaps(val maxQuality: Quality = Quality.UHD, val hdr: Boolean = false)

/** The user's choices for "best source" (Settings). */
data class PlaybackPrefs(
    /** Most wanted first. */
    val combos: List<TrackCombo> = TrackCombo.defaults("es"),
    /** The title's original language, ISO 639-1; null when unknown. */
    val original: String? = null,
    /** Never pick above this, even if the device could; null = what the device supports. */
    val maxQuality: Quality? = null,
    val preferAtmos: Boolean = true,
    val preferRemux: Boolean = true,
)

/**
 * Orders a title's files, best first, for the Play button. Files known not to play here go last; then, by importance:
 * 1. Audio and subtitles: the first combination beats the second (subtitles only count against a file that was read and
 *    lacks them), and Spanish and English come before the rest; a file that does not say counts as Spanish (the
 *    catalog is), so a 4K file isn't passed over for a labelled 1080p one; other languages last.
 * 2. Resolution: the highest that does not exceed the device (and the user's cap); above-cap files go last.
 * 3. At the same resolution, a file that says it has the language before one that does not say.
 * 4. HDR when the screen supports it, SDR when it does not.
 * 5. Atmos, then remux (if preferred), then the bigger file.
 */
object SourcePicker {
    fun rank(sources: List<Source>, prefs: PlaybackPrefs, caps: DeviceCaps): List<Source> {
        val cap = minOf(caps.maxQuality.rank, prefs.maxQuality?.rank ?: Int.MAX_VALUE)
        val wanted = prefs.combos.map { it.languages(prefs.original) to it.subtitles } + listOf(listOf("es") to null, listOf("en") to null)
        fun language(s: Source): Int {
            val spoken = s.languages.ifEmpty { listOf("es") }
            val i = wanted.indexOfFirst { (audio, subtitles) ->
                audio.any { it in spoken } && (subtitles == null || s.subtitles.isEmpty() || subtitles in s.subtitles)
            }
            return if (i >= 0) i else wanted.size
        }
        return sources.sortedWith(
            compareBy<Source> { !it.playable }
                .thenBy { language(it) }
                .thenBy { if (it.quality.rank > cap) 1 else 0 }
                .thenByDescending { it.quality.rank }
                .thenBy { it.languages.isEmpty() }
                .thenByDescending { it.hdr == caps.hdr }
                .thenByDescending { prefs.preferAtmos && it.atmos }
                .thenByDescending { prefs.preferRemux && it.remux }
                .thenByDescending { it.sizeBytes }
                .thenBy { it.uri.hashCode() },
        )
    }

    fun best(sources: List<Source>, prefs: PlaybackPrefs, caps: DeviceCaps): Source? = rank(sources, prefs, caps).firstOrNull()
}
