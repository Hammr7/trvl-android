package com.trvl.app.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleDelayTest {
    @Test fun stepsAndClamps() {
        assertEquals(100, stepSubtitleDelay(0, 1))
        assertEquals(-100, stepSubtitleDelay(0, -1))
        assertEquals(SUBTITLE_DELAY_MAX_MS, stepSubtitleDelay(SUBTITLE_DELAY_MAX_MS, 1))
        assertEquals(-SUBTITLE_DELAY_MAX_MS, stepSubtitleDelay(-SUBTITLE_DELAY_MAX_MS, -1))
    }

    @Test fun formats() {
        assertEquals("+0.3 s", formatSubtitleDelay(300))
        assertEquals("-1.5 s", formatSubtitleDelay(-1500))
        assertEquals("0.0 s", formatSubtitleDelay(0))
    }

    @Test fun shiftsPositionExceptAtTheEnd() {
        assertEquals(9_700_000L, shiftedTextPositionUs(10_000_000, 300_000, 100_000_000))
        assertEquals(10_300_000L, shiftedTextPositionUs(10_000_000, -300_000, C.TIME_UNSET))
        assertEquals(99_500_000L, shiftedTextPositionUs(99_500_000, 5_000_000, 100_000_000))
        assertEquals(5L, shiftedTextPositionUs(5, 0, 100))
    }
}
