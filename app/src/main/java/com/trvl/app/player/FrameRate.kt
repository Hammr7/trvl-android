package com.trvl.app.player

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

/** The rates video is made in; the /1.001 ones are NTSC's and are not the same as the whole ones next to them. */
private val STANDARD_RATES = listOf(24 / 1.001, 24.0, 25.0, 30 / 1.001, 30.0, 48.0, 50.0, 60 / 1.001, 60.0)

/** Relative. Half the 0.1 % between 23.976 and 24, so no value can ever count as both. */
private const val RATE_TOLERANCE = 0.0005

/** [fps] as the standard rate it stands for (23.98 → 23.976…), or null when it is none of them (variable, bogus). */
fun standardFrameRate(fps: Double?): Double? = fps?.let { f -> STANDARD_RATES.firstOrNull { abs(f - it) <= it * RATE_TOLERANCE } }

// Enough video for a container that rounds times to 1 ms (MKV) to still tell 23.976 from 24.
private const val MIN_SPAN_US = 3_900_000L
/** Samples come in decoding order: the last ones may be missing neighbours that are shown before them. */
private const val REORDER_MARGIN = 8
private const val MAX_JITTER_US = 1_500.0

/** The standard rate of video whose first frames are shown at [timesUs] (any order); null if too few or uneven. */
fun frameRateOf(timesUs: List<Long>): Double? {
    val times = timesUs.sorted().dropLast(REORDER_MARGIN)
    if (times.size < 2 || times.last() - times.first() < MIN_SPAN_US) return null
    val frame = (times.last() - times.first()).toDouble() / (times.size - 1)
    if (times.zipWithNext().any { (a, b) -> abs(b - a - frame) > MAX_JITTER_US }) return null
    return standardFrameRate(1_000_000 / frame)
}

/** [Display.Mode] without Android, for the tests. */
data class ScreenMode(val id: Int, val width: Int, val height: Int, val refreshRate: Double)

/**
 * The mode to show [fps] video in: [current] if it already fits (each frame shown the same number of times), else, at
 * the same resolution, the rate itself or its lowest whole multiple. Null when the screen has nothing that fits.
 */
fun modeFor(fps: Double, current: ScreenMode, modes: List<ScreenMode>): ScreenMode? {
    fun multiple(m: ScreenMode): Int? = (m.refreshRate / fps).roundToInt()
        .takeIf { it >= 1 && abs(m.refreshRate - it * fps) <= m.refreshRate * RATE_TOLERANCE }
    if (multiple(current) != null) return current
    return modes.filter { it.width == current.width && it.height == current.height && multiple(it) != null }.minByOrNull { multiple(it)!! }
}

const val FULL_HD_WIDTH = 1920
const val FULL_HD_HEIGHT = 1080

/**
 * [from], or the mode nearest to its rate, at the resolution to show the video in: 1920x1080 for one that fits in it
 * ([fullHd]), so the TV does the upscaling, else the screen's own ([original]), which is never raised.
 */
fun sizedMode(fullHd: Boolean, from: ScreenMode, original: ScreenMode, modes: List<ScreenMode>): ScreenMode {
    fun at(width: Int, height: Int) = (listOf(from) + modes).filter { it.width == width && it.height == height }
        .minByOrNull { abs(it.refreshRate - from.refreshRate) }
    val lower = if (fullHd && original.height > FULL_HD_HEIGHT) at(FULL_HD_WIDTH, FULL_HD_HEIGHT) else null
    return lower ?: at(original.width, original.height) ?: original
}

/**
 * Switches the screen's refresh rate and resolution to the video's (docs/ui.md, Player). One per activity, kept across episodes and
 * engines so the next video at the same rate doesn't switch again. Main thread only.
 */
class DisplayRate(private val activity: Activity) {
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private val display: Display? get() = activity.window.decorView.display
    /** The mode asked for while the player is open; 0 = the system's own. */
    private var wanted = 0
    /** The mode the screen was in before the first switch. */
    private var original = 0

    val changed: Boolean get() = wanted != 0

    /** Whether the screen has another rate at this resolution at all. */
    fun switchable(): Boolean {
        val d = display ?: return false
        val now = d.mode
        return d.supportedModes.any { it.modeId != now.modeId && it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
    }

    /** Whether the screen shows more than 1920x1080 and could show that. */
    fun canShowFullHd(): Boolean {
        val d = display ?: return false
        return d.supportedModes.any { it.physicalWidth == FULL_HD_WIDTH && it.physicalHeight == FULL_HD_HEIGHT } &&
            (wanted != 0 || d.mode.physicalHeight > FULL_HD_HEIGHT)
    }

    /**
     * Matches the screen to [fps] and, for a [fullHd] video, to 1920x1080, in one switch, returning once it has settled, or gave up waiting. With null, or a rate the screen
     * can't show evenly, it goes back to the original mode if an earlier video changed it.
     */
    suspend fun match(fps: Double?, fullHd: Boolean) {
        val d = display ?: return
        val now = d.mode
        val modes = d.supportedModes.map { it.toScreenMode() }
        val own = modes.firstOrNull { wanted != 0 && it.id == original } ?: now.toScreenMode()
        val target = fps?.let { modeFor(it, sizedMode(fullHd, now.toScreenMode(), own, modes), modes) }
            ?: sizedMode(fullHd, own, own, modes).takeIf { it.id != own.id }
        if (target == null && wanted == 0) return
        if (wanted == 0) original = now.modeId
        val expected = target?.id ?: original
        Log.i(TAG, "video ${fps ?: "?"} fps, screen ${now.physicalHeight}p ${now.refreshRate} Hz → ${target?.let { "${it.height}p ${it.refreshRate}" } ?: "original"} (mode ${now.modeId} → $expected)")
        // Even when it is the current mode: the screen may still be on its way back from the previous video.
        request(target?.id ?: 0)
        if (now.modeId == expected) return
        if (withTimeoutOrNull(SWITCH_TIMEOUT_MS) { awaitMode(d, expected) } == null) {
            Log.w(TAG, "the screen did not switch")
            // Withdrawn, or it might still switch in the middle of the film.
            request(0)
        } else delay(SETTLE_MS)
    }

    /** The app went to the background: the screen goes back at once, and [resume] asks again. */
    fun suspend() = apply(0)
    fun resume() = apply(wanted)

    /** The player closed. */
    fun restore() = request(0)

    private fun request(id: Int) { wanted = id; apply(id) }

    private fun apply(id: Int) {
        val window = activity.window
        if (window.attributes.preferredDisplayModeId == id) return
        window.attributes = window.attributes.apply { preferredDisplayModeId = id }
    }

    private suspend fun awaitMode(d: Display, id: Int) = suspendCancellableCoroutine { waiting ->
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != d.displayId || d.mode.modeId != id || !waiting.isActive) return
                displays.unregisterDisplayListener(this)
                waiting.resume(Unit)
            }
        }
        displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        waiting.invokeOnCancellation { displays.unregisterDisplayListener(listener) }
        // It may have switched before the listener was there.
        listener.onDisplayChanged(d.displayId)
    }

    private fun Display.Mode.toScreenMode() = ScreenMode(modeId, physicalWidth, physicalHeight, refreshRate.toDouble())

    private companion object {
        const val TAG = "trvl.display"
        const val SWITCH_TIMEOUT_MS = 5_000L
        /** Android's advice after the mode change is reported: the TV is still black, and HDMI audio may be away. */
        const val SETTLE_MS = 2_000L
    }
}
