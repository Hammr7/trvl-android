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
        assertEquals("+0.3 s", formatSubtitleDelay(300, java.util.Locale.ROOT))
        assertEquals("-1.5 s", formatSubtitleDelay(-1500, java.util.Locale.ROOT))
        assertEquals("0.0 s", formatSubtitleDelay(0, java.util.Locale.ROOT))
    }

    @Test fun shiftsPositionExceptAtTheEnd() {
        assertEquals(9_700_000L, shiftedTextPositionUs(10_000_000, 0, 300_000, 100_000_000))
        assertEquals(10_300_000L, shiftedTextPositionUs(10_000_000, 0, -300_000, C.TIME_UNSET))
        assertEquals(99_500_000L, shiftedTextPositionUs(99_500_000, 0, 5_000_000, 100_000_000))
        assertEquals(5L, shiftedTextPositionUs(5, 0, 0, 100))
    }

    /** Media3 renderer positions start at 10^12 µs: the end check must use stream time, or nothing is ever shifted. */
    @Test fun usesStreamTimeForTheEndCheck() {
        val offset = 1_000_000_000_000L
        assertEquals(offset + 9_700_000L, shiftedTextPositionUs(offset + 10_000_000, offset, 300_000, 100_000_000))
        assertEquals(offset + 99_500_000L, shiftedTextPositionUs(offset + 99_500_000, offset, 300_000, 100_000_000))
    }
}
