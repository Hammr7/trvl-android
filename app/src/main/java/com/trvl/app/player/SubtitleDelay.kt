package com.trvl.app.player

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import java.util.Locale

/** Subtitle delay: Media3 has no offset, so the text renderer is rendered at a shifted position (see [DelayedTextRenderer]). */
const val SUBTITLE_DELAY_STEP_MS = 100
const val SUBTITLE_DELAY_MAX_MS = 30_000

/** One step in [direction] (-1 earlier, +1 later), kept within ±[SUBTITLE_DELAY_MAX_MS]. */
fun stepSubtitleDelay(currentMs: Int, direction: Int): Int =
    (currentMs + direction * SUBTITLE_DELAY_STEP_MS).coerceIn(-SUBTITLE_DELAY_MAX_MS, SUBTITLE_DELAY_MAX_MS)

/** "+0.3 s", "-1.5 s", "0.0 s". */
fun formatSubtitleDelay(ms: Int): String = String.format(Locale.ROOT, if (ms > 0) "+%.1f s" else "%.1f s", ms / 1000.0)

/**
 * The position the text renderer is asked to render for a playback position: a cue that should show [delayUs] later
 * is looked up [delayUs] earlier. Within the stream's last [TAIL_US] the real position is used: the renderer reads
 * the end-of-stream marker only when close to the end, and a delayed position would never get there, so the
 * player would never end.
 */
fun shiftedTextPositionUs(positionUs: Long, delayUs: Long, durationUs: Long): Long =
    if (delayUs == 0L || (durationUs != C.TIME_UNSET && positionUs >= durationUs - TAIL_US)) positionUs else positionUs - delayUs

private const val TAIL_US = 1_000_000L

/** Wraps Media3's (final) TextRenderer, which serves text, SSA/ASS, CEA and bitmap (PGS/DVB) subtitles alike. */
@UnstableApi
class DelayedTextRenderer(inner: Renderer, private val delayMs: () -> Int) : ForwardingRenderer(inner) {
    private var durationUs = C.TIME_UNSET

    override fun setTimeline(timeline: Timeline) {
        super.setTimeline(timeline)
        durationUs = if (timeline.isEmpty) C.TIME_UNSET else timeline.getWindow(0, Timeline.Window()).durationUs
    }

    @Throws(ExoPlaybackException::class)
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) =
        super.render(shiftedTextPositionUs(positionUs, delayMs() * 1000L, durationUs), elapsedRealtimeUs)
}
