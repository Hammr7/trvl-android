package com.trvl.app.data

import android.graphics.Color
import android.graphics.Typeface
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.common.util.UnstableApi

/**
 * How subtitles look: the same options, presets and defaults as Replayer's (size, font, text and box colour
 * and opacity). Every value is one of the presets below.
 */
data class SubtitleStyle(
    val size: Int = 100,
    val text: String = "white",
    val textOpacity: Int = 100,
    val background: String = "black",
    val backgroundOpacity: Int = 50,
    val font: String = "default",
) {
    val textArgb: Int get() = argb(text, textOpacity)
    val backgroundArgb: Int get() = argb(background, backgroundOpacity)

    /** Text height as a fraction of the picture height, for `SubtitleView.setFractionalTextSize`. */
    val fraction: Float get() = DEFAULT_FRACTION * size / 100f

    /** The player's style: the user's colours win over any inside the subtitle file (SSA/ASS). */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun toCaptionStyle(): CaptionStyleCompat = CaptionStyleCompat(
        textArgb, backgroundArgb, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.WHITE,
        Typeface.create(FONTS[font] ?: "sans-serif", Typeface.NORMAL),
    )

    companion object {
        /** Media3's SubtitleView.DEFAULT_TEXT_SIZE_FRACTION (an unstable API, so repeated here). */
        const val DEFAULT_FRACTION = 0.0533f

        /** Percent of the player's default subtitle size. */
        val SIZES = listOf(50, 60, 75, 90, 100, 115, 130, 150, 175, 200)

        /** Colour id → RGB, in menu order. */
        val COLOURS: Map<String, Int> = linkedMapOf(
            "white" to 0xFFFFFF, "yellow" to 0xFFEB3B, "cyan" to 0x4DD0E1, "green" to 0x66BB6A,
            "magenta" to 0xE040FB, "red" to 0xEF5350, "blue" to 0x42A5F5, "black" to 0x000000,
        )

        /** Font id → Android font family name (system fonts, on every device). */
        val FONTS: Map<String, String> = linkedMapOf(
            "default" to "sans-serif", "condensed" to "sans-serif-condensed", "serif" to "serif", "mono" to "monospace", "casual" to "casual",
        )
        val TEXT_OPACITIES = listOf(25, 50, 75, 100)
        val BACKGROUND_OPACITIES = listOf(0, 25, 50, 75, 100)

        fun argb(colour: String, opacity: Int): Int = ((opacity * 255 / 100) shl 24) or (COLOURS[colour] ?: 0xFFFFFF)
    }
}
