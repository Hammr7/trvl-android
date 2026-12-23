package com.trvl.app.player

import androidx.media3.common.Timeline
import androidx.media3.exoplayer.analytics.AnalyticsListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackFactsTest {
    private val now = AnalyticsListener.EventTime(0, Timeline.EMPTY, 0, null, 0, Timeline.EMPTY, 0, null, 0, 0)
    private val facts = PlaybackFacts()

    @Test fun `a released audio decoder is forgotten`() {
        facts.onAudioDecoderInitialized(now, "ffmpeg7.1-dca", 0, 0)
        facts.onAudioDecoderReleased(now, "ffmpeg7.1-dca")
        assertNull(facts.audio)
    }

    @Test fun `releasing the previous decoder late keeps the new one`() {
        facts.onAudioDecoderInitialized(now, "ffmpeg7.1-dca", 0, 0)
        facts.onAudioDecoderInitialized(now, "c2.android.aac.decoder", 0, 0)
        facts.onAudioDecoderReleased(now, "ffmpeg7.1-dca")
        assertEquals("c2.android.aac.decoder", facts.audio)
    }
}
