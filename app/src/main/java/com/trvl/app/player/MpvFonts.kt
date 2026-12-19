package com.trvl.app.player

/**
 * trvl's subtitle fonts (SubtitleStyle.FONTS ids) as system font files for libass, which mpv on Android can't find
 * by itself (no fontconfig setup). File names are those Android ships in /system/fonts; the first one present wins,
 * and Roboto is always linked so libass has a fallback for SSA/ASS fonts that are neither embedded nor here.
 */
object MpvFonts {
    private class Choice(val files: List<String>, val family: String)

    private val ROBOTO = Choice(listOf("Roboto-Regular.ttf", "RobotoStatic-Regular.ttf"), "Roboto")

    private val CHOICES: Map<String, List<Choice>> = mapOf(
        "default" to listOf(ROBOTO),
        "condensed" to listOf(Choice(listOf("RobotoCondensed-Regular.ttf"), "Roboto Condensed"), ROBOTO),
        "serif" to listOf(Choice(listOf("NotoSerif-Regular.ttf"), "Noto Serif"), ROBOTO),
        "mono" to listOf(Choice(listOf("DroidSansMono.ttf"), "Droid Sans Mono"), Choice(listOf("CutiveMono.ttf"), "Cutive Mono"), ROBOTO),
        "casual" to listOf(Choice(listOf("ComingSoon.ttf"), "Coming Soon"), ROBOTO),
    )

    /** The files to link, out of the [available] system font file names: one per font id, plus Roboto. */
    fun pick(available: List<String>): Set<String> =
        CHOICES.values.flatten().mapNotNull { c -> c.files.firstOrNull { it in available } }.toSet()

    /** The family to give mpv's `sub-font` for [id], given the [linked] files. */
    fun family(id: String, linked: List<String>): String =
        (CHOICES[id] ?: CHOICES.getValue("default")).firstOrNull { c -> c.files.any { it in linked } }?.family ?: ROBOTO.family
}
