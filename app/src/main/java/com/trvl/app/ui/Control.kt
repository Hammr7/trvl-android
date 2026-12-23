package com.trvl.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

/**
 * How everything that is pressed looks: filled with the focus colour while the remote is on it, else with its own fill and line.
 * Cards and file rows, which hold a picture or many colours, get a ring instead ([focusCard]). Nothing else draws focus.
 */
class Control(val source: MutableInteractionSource, val focused: Boolean, private val rest: Color, private val fill: Color, private val line: Color) {
    /** What is written or drawn on it; [unfocused] for a part with a colour of its own. */
    fun content(unfocused: Color = rest): Color = if (focused) Tokens.onFocus else unfocused

    fun look(shape: Shape): Modifier = Modifier.clip(shape).background(if (focused) Tokens.focus else fill)
        .then(if (!focused && line != Color.Transparent) Modifier.border(Tokens.hairline, line, shape) else Modifier)

    fun pressable(shape: Shape, enabled: Boolean = true, onClick: () -> Unit): Modifier =
        look(shape).clickable(source, null, enabled, onClick = onClick)
}

@Composable
fun rememberControl(rest: Color = Tokens.textPrimary, fill: Color = Color.Transparent, line: Color = Color.Transparent): Control {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    return Control(source, focused, rest, fill, line)
}
