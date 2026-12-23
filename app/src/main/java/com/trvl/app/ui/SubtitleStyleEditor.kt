package com.trvl.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trvl.app.R
import com.trvl.app.data.SubtitleStyle

/** Settings → Subtitles: the style editor with its live preview, on the app's [LocalPrefs]. */
@Composable
fun SubtitleStyleSettings() {
    val prefs = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    SubtitleStyleEditor(prefs.subtitleStyle, { prefs.subtitleStyle = it })
}

/**
 * Size, font, and text and box colour and opacity; a change applies at once. In one column Left/Right (or the
 * arrows, by touch) step through the presets. With room for it, 3 rows of 2: there a remote's Left/Right move
 * between the columns, so OK opens a cell for them to change and OK or Back closes it. [compact] (the player's narrow sheet) is always one column and drops the
 * sample line, since the video behind shows the result.
 */
@Composable
fun SubtitleStyleEditor(
    style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit, modifier: Modifier = Modifier,
    firstFocus: FocusRequester? = null, compact: Boolean = false,
) {
    val colours = SubtitleStyle.COLOURS.keys.toList()
    BoxWithConstraints(modifier) {
        val grid = !compact && maxWidth >= Specs.SubtitleEditor.twoColumnsFrom
        val cells = listOf<@Composable (Modifier) -> Unit>(
            { m -> StepRow(stringResource(R.string.subtitle_size), "${style.size} %", SubtitleStyle.SIZES, style.size, { onChange(style.copy(size = it)) }, compact, grid, m, focusRequester = firstFocus) },
            { m -> StepRow(stringResource(R.string.subtitle_font), fontName(style.font), SubtitleStyle.FONTS.keys.toList(), style.font, { onChange(style.copy(font = it)) }, compact, grid, m) },
            { m -> StepRow(stringResource(R.string.subtitle_text_colour), colourName(style.text), colours, style.text, { onChange(style.copy(text = it)) }, compact, grid, m, swatch = style.text) },
            { m -> StepRow(stringResource(R.string.subtitle_text_opacity), "${style.textOpacity} %", SubtitleStyle.TEXT_OPACITIES, style.textOpacity, { onChange(style.copy(textOpacity = it)) }, compact, grid, m) },
            { m -> StepRow(stringResource(R.string.subtitle_background_colour), colourName(style.background), colours, style.background, { onChange(style.copy(background = it)) }, compact, grid, m, swatch = style.background) },
            { m -> StepRow(stringResource(R.string.subtitle_background_opacity), "${style.backgroundOpacity} %", SubtitleStyle.BACKGROUND_OPACITIES, style.backgroundOpacity, { onChange(style.copy(backgroundOpacity = it)) }, compact, grid, m) },
        )
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            if (!compact) SubtitlePreview(style)
            if (grid) cells.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) { pair.forEach { it(Modifier.weight(1f)) } }
            } else cells.forEach { it(Modifier.fillMaxWidth()) }
            ResetRow(enabled = style != SubtitleStyle()) { onChange(SubtitleStyle()) }
        }
    }
}

/** A sample line at the size the player would draw it (its default is 5.33 % of the screen height). */
@Composable
private fun SubtitlePreview(style: SubtitleStyle) {
    // The picture is landscape: on a portrait phone it is as tall as a 16:9 frame the width of the screen.
    val config = LocalConfiguration.current
    val height = minOf(config.screenHeightDp, config.screenWidthDp * 9 / 16)
    // dp and sp match at the default font scale; the player ignores the font scale too.
    val size = (height * SubtitleStyle.DEFAULT_FRACTION * style.size / 100f).sp
    Box(
        Modifier.fillMaxWidth().heightIn(min = (height * SubtitleStyle.DEFAULT_FRACTION * 2.2f).dp)
            .background(Tokens.sampleArt, Tokens.shapePanel).padding(Tokens.s1),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.subtitle_sample),
            color = Color(style.textArgb), fontFamily = fontFamily(style.font), fontSize = size, lineHeight = size * 1.15f, textAlign = TextAlign.Center,
            modifier = Modifier.background(Color(style.backgroundArgb)).padding(horizontal = Specs.SubtitleEditor.samplePad),
        )
    }
}

/** Always focusable: disabling it on press would throw the remote's focus to the top of the screen. */
@Composable
private fun ResetRow(enabled: Boolean, onReset: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Text(
        stringResource(R.string.subtitle_reset),
        color = if (focused) Tokens.onFocus else if (enabled) Tokens.textPrimary else Tokens.textMuted,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.fillMaxWidth()
            .background(if (focused) Tokens.focus else Color.Transparent, Tokens.shapePanel)
            .border(Tokens.hairline, if (focused) Color.Transparent else Tokens.outline, Tokens.shapePanel)
            .clickable(interactionSource = source, indication = null, onClick = onReset)
            .padding(horizontal = Tokens.s2, vertical = Tokens.sMid),
    )
}

@Composable
private fun <T> StepRow(
    label: String, value: String, options: List<T>, current: T, onPick: (T) -> Unit, compact: Boolean, grid: Boolean,
    modifier: Modifier, swatch: String? = null, focusRequester: FocusRequester? = null,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val i = options.indexOf(current).coerceAtLeast(0)
    fun step(by: Int) = onPick(options[(i + by).mod(options.size)])
    val fg = if (focused) Tokens.onFocus else Tokens.textPrimary
    // On a TV's grid Left/Right move between the columns until OK opens the cell; the arrows show when they step.
    val opens = grid && isTv()
    var editing by remember { mutableStateOf(false) }
    if (!focused && editing) editing = false
    BackHandler(enabled = editing) { editing = false }
    val arrows = !opens || editing
    val selector: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (arrows) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null, tint = fg, modifier = Modifier.size(Specs.SubtitleEditor.arrow).clickable { step(-1) })
            if (swatch != null) Box(
                Modifier.padding(end = Tokens.sHalf).size(Specs.SubtitleEditor.swatch)
                    .background(Color(0xFF000000.toInt() or (SubtitleStyle.COLOURS[swatch] ?: 0)), CircleShape)
                    .border(Tokens.hairline, if (focused) Tokens.onFocus else Tokens.outline, CircleShape),
            )
            Text(value, color = fg, style = MaterialTheme.typography.titleSmall)
            if (arrows) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = fg, modifier = Modifier.size(Specs.SubtitleEditor.arrow).clickable { step(1) })
        }
    }
    val box = modifier
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onPreviewKeyEvent { e ->
            val by = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
            if (by == 0 || (opens && !editing)) false else { if (e.type == KeyEventType.KeyDown) step(by); true }
        }
        .background(if (focused) Tokens.focus else Tokens.surfaceHigh, Tokens.shapePanel)
        .clickable(interactionSource = source, indication = null) { if (opens) editing = !editing else step(1) }
    // Compact (the player's narrow sheet): label above the selector.
    if (compact) Column(box.padding(horizontal = Tokens.s2, vertical = Tokens.s1)) {
        Text(label, color = fg, style = MaterialTheme.typography.titleSmall)
        selector()
    } else Row(box.padding(start = Tokens.s2, end = if (arrows) Tokens.s1 else Tokens.s2, top = Tokens.s1, bottom = Tokens.s1).heightIn(min = Specs.SubtitleEditor.rowHeight), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = fg, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        selector()
    }
}

@Composable
private fun fontName(id: String): String = stringResource(
    when (id) {
        "condensed" -> R.string.font_condensed
        "serif" -> R.string.font_serif
        "mono" -> R.string.font_mono
        "casual" -> R.string.font_casual
        else -> R.string.font_default
    },
)

private fun fontFamily(id: String): FontFamily =
    FontFamily(android.graphics.Typeface.create(SubtitleStyle.FONTS[id] ?: "sans-serif", android.graphics.Typeface.NORMAL))

@Composable
private fun colourName(id: String): String = stringResource(
    when (id) {
        "yellow" -> R.string.colour_yellow
        "cyan" -> R.string.colour_cyan
        "green" -> R.string.colour_green
        "magenta" -> R.string.colour_magenta
        "red" -> R.string.colour_red
        "blue" -> R.string.colour_blue
        "black" -> R.string.colour_black
        else -> R.string.colour_white
    },
)
