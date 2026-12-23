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

fun isTv(context: android.content.Context): Boolean = when (interfaceMode.value) {
    InterfaceMode.TV -> true
    InterfaceMode.TOUCH -> false
    // Once per process: these are system-service calls, and every card asks.
    InterfaceMode.AUTO -> tvDevice ?: detectTv(context).also { tvDevice = it }
}

/** Which interface to show: worked out from the device, or the user's choice when that gets it wrong. */
enum class InterfaceMode { AUTO, TV, TOUCH }

/** The mode in use ([com.trvl.app.data.UserPrefs.interfaceMode]): Compose state, so a change redraws the app at once. */
val interfaceMode = androidx.compose.runtime.mutableStateOf(InterfaceMode.AUTO)

private var tvDevice: Boolean? = null

private fun detectTv(context: android.content.Context): Boolean {
    val features = context.packageManager
    return looksLikeTv(
        tvMode = (context.getSystemService(android.content.Context.UI_MODE_SERVICE) as android.app.UiModeManager).currentModeType ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION,
        tvFeature = TV_FEATURES.any(features::hasSystemFeature),
        computerOrCar = OTHER_FEATURES.any(features::hasSystemFeature),
        // The screens really connected: cheap boxes declare the touchscreen feature without having one.
        touchscreen = android.view.InputDevice.getDeviceIds().any { id ->
            android.view.InputDevice.getDevice(id)?.supportsSource(android.view.InputDevice.SOURCE_TOUCHSCREEN) == true
        },
    )
}

private val TV_FEATURES = listOf("android.software.leanback", "android.hardware.type.television", "amazon.hardware.fire_tv")
private val OTHER_FEATURES = listOf("android.hardware.type.pc", "org.chromium.arc", "android.hardware.type.automotive")

/** Many TV boxes run a tablet's Android and never say they are TVs, but a phone or tablet always has a touchscreen. */
internal fun looksLikeTv(tvMode: Boolean, tvFeature: Boolean, computerOrCar: Boolean, touchscreen: Boolean): Boolean =
    tvMode || tvFeature || (!touchscreen && !computerOrCar)

/** TVs may crop the picture edges: keep content inside the overscan-safe area there (docs/ui.md). */
@Composable
fun Modifier.tvOverscan(): Modifier =
    if (isTv()) padding(horizontal = Tokens.overscanH, vertical = Tokens.overscanV) else this

/** Right and bottom safe margins for tabs that don't scroll a grid to the edge. */
@Composable
fun Modifier.tvEndMargins(): Modifier = if (isTv()) padding(end = Tokens.railMarginTv - Tokens.s1, bottom = Tokens.overscanV) else this

/**
 * A phone, either way up: by its shorter side, because one on its side is as wide as a tablet but far too low for a
 * tablet's layout.
 */
@androidx.compose.runtime.Composable
fun isPhone(): Boolean = !isTv() && androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp < 600

/** A phone on its side with room for two columns: a bar at the left instead of the bottom, and no header of its own on the title page. */
@androidx.compose.runtime.Composable
fun isPhoneSideways(): Boolean {
    val c = androidx.compose.ui.platform.LocalConfiguration.current
    return isPhone() && c.screenWidthDp >= 600 && c.screenWidthDp > c.screenHeightDp
}
