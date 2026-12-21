package com.trvl.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineChoiceTest {
    @Test fun hdrFromCatalogAlwaysStartsOnExo() {
        assertEquals(EngineChoice(EngineKind.EXO, EngineReason.HDR), startEngine(EngineKind.MPV, catalogHdr = true))
        assertEquals(EngineChoice(EngineKind.EXO, EngineReason.CHOSEN), startEngine(EngineKind.EXO, catalogHdr = true))
    }

    @Test fun sdrStartsOnTheChosenEngine() {
        assertEquals(EngineChoice(EngineKind.MPV, EngineReason.CHOSEN), startEngine(EngineKind.MPV, catalogHdr = false))
        assertEquals(EngineChoice(EngineKind.EXO, EngineReason.CHOSEN), startEngine(EngineKind.EXO, catalogHdr = false))
    }

    @Test fun mpvHandsHdrStreamsToExo() {
        val mpv = EngineChoice(EngineKind.MPV, EngineReason.CHOSEN)
        assertTrue(hdrHandover(mpv, "pq"))
        assertTrue(hdrHandover(mpv, "HLG"))
        assertFalse(hdrHandover(mpv, "bt.1886"))
        assertFalse(hdrHandover(mpv, "srgb"))
        assertFalse(hdrHandover(mpv, null))
    }

    @Test fun mpvAsFallbackKeepsHdr() {
        assertFalse(hdrHandover(EngineChoice(EngineKind.MPV, EngineReason.FALLBACK), "pq"))
    }

    @Test fun exoNeverHandsOver() {
        assertFalse(hdrHandover(EngineChoice(EngineKind.EXO, EngineReason.CHOSEN), "pq"))
    }

    @Test fun softwareDecodingStopsAt1080p() {
        assertTrue(softwareDecodable(1920, 1080))
        assertFalse(softwareDecodable(3840, 2160))
        assertFalse(softwareDecodable(3840, 1600))
    }
}
