package com.trvl.app.remote

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import com.trvl.app.ui.AppTheme

/** The app's theme as the phone page's CSS variables ([RemotePage]). */
internal fun pageTheme(t: AppTheme): Map<String, String> = mapOf(
    "--bg" to t.palette.background.css(),
    "--surface" to t.palette.surface.css(),
    "--field" to t.palette.surfaceHigh.css(),
    "--line" to t.palette.outline.css(),
    "--text" to t.palette.text.css(),
    "--accent-fill" to t.palette.accentFill.css(),
    "--on-accent" to t.palette.onAccent.css(),
    "--accent-text" to t.palette.accentText.css(),
    "--error" to t.palette.danger.css(),
    "--ok" to t.palette.success.css(),
    "--scheme" to if (t.light) "light" else "dark",
    "--r-card" to t.corners.m.css(),
    "--r-field" to t.corners.s.css(),
    "--r-button" to if (t.corners.pill is RoundedCornerShape) "999px" else "0px",
    "--font" to when (t.font) {
        FontFamily.Monospace -> "ui-monospace, monospace"
        FontFamily.Serif -> "Georgia, serif"
        else -> "system-ui, sans-serif"
    },
)

private fun Color.css() = "#%06x".format(toArgb() and 0xFFFFFF)
private fun Dp.css() = "${value.toInt()}px"
