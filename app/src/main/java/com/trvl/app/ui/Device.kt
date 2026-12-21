package com.trvl.app.ui

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Phones draw edge to edge: the system bars' heights, for bars and lists to pad themselves by. Zero elsewhere. */
/** Side margins a wide screen's grid tabs apply inside the grid and bar, so the fade bars bleed to the screen edges. */
val LocalContentStart = androidx.compose.runtime.compositionLocalOf { 0.dp }
val LocalContentEnd = androidx.compose.runtime.compositionLocalOf { 0.dp }
/** Phones: room at the bottom of a grid for the nav pill, which fades over it instead of cutting the grid off. */
val LocalBottomInset = androidx.compose.runtime.compositionLocalOf { 0.dp }
val LocalStatusInset = androidx.compose.runtime.compositionLocalOf { 0.dp }
val LocalNavInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

@Composable
fun isTv(): Boolean = isTv(androidx.compose.ui.platform.LocalContext.current)

fun isTv(context: android.content.Context): Boolean =
    // Once per process: it's a system-service call, and every card asks.
    tvDevice ?: ((context.getSystemService(android.content.Context.UI_MODE_SERVICE) as android.app.UiModeManager).currentModeType ==
        android.content.res.Configuration.UI_MODE_TYPE_TELEVISION).also { tvDevice = it }

private var tvDevice: Boolean? = null

/** TVs may crop the picture edges: keep content inside the overscan-safe area there (docs/ui.md). */
@Composable
fun Modifier.tvOverscan(): Modifier =
    if (isTv()) padding(horizontal = Tokens.overscanH, vertical = Tokens.overscanV) else this

/** Right and bottom safe margins for tabs that don't scroll a grid to the edge. */
@Composable
fun Modifier.tvEndMargins(): Modifier = if (isTv()) padding(end = Tokens.railMarginTv - Tokens.s1, bottom = Tokens.overscanV) else this
