package com.trvl.app.player

import com.trvl.app.R

/**
 * How the picture fills the screen. The content frame always lays out with Media3's FIT, and every other mode is a
 * scale on top of it, so the subtitles (which Media3 puts inside that frame) can be scaled back to the fitted box.
 */
enum class VideoFit(val label: Int) {
    /** The whole picture. */
    FIT(R.string.fit_fit),
    /** Fill the screen keeping proportions, cropping the picture's edges. */
    ZOOM(R.string.fit_zoom),
    /** Crop black bars baked into the file: a 2.39:1 film inside a 16:9 picture fills a 16:9 screen (×1.33). */
    CINEMA(R.string.fit_cinema),
    /** Fill the screen, distorting proportions. */
    STRETCH(R.string.fit_fill),
}

/** Scope films (2.39:1, often written 2.40:1): the widest common aspect baked into 16:9 files. */
const val CINEMA_ASPECT = 2.39f

/**
 * Scale (x, y) applied to the video, centred, given the picture's fitted size [frameW]×[frameH] and the screen area
 * [viewW]×[viewH]. Unknown sizes (0) leave the picture as it is.
 */
fun videoScale(fit: VideoFit, frameW: Int, frameH: Int, viewW: Int, viewH: Int): Pair<Float, Float> {
    if (frameW <= 0 || frameH <= 0 || viewW <= 0 || viewH <= 0) return 1f to 1f
    val sx = viewW.toFloat() / frameW
    val sy = viewH.toFloat() / frameH
    return when (fit) {
        VideoFit.FIT -> 1f to 1f
        VideoFit.ZOOM -> maxOf(sx, sy).let { it to it }
        VideoFit.STRETCH -> sx to sy
        VideoFit.CINEMA -> {
            // The film inside the picture: full width, and the height a 2.39:1 image takes (never more than the picture).
            val contentH = minOf(frameH.toFloat(), frameW / CINEMA_ASPECT)
            maxOf(sx, viewH / contentH).let { it to it }
        }
    }
}
