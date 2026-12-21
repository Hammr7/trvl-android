package com.trvl.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeBoostTest {
    @Test fun cyclesLevels() {
        assertEquals(125, nextBoost(100))
        assertEquals(150, nextBoost(125))
        assertEquals(100, nextBoost(150))
        assertEquals(100, nextBoost(173))
    }

    @Test fun mapsToMillibels() {
        assertEquals(0, boostGainMb(100))
        assertEquals(322, boostGainMb(125))
        assertEquals(585, boostGainMb(150))
        assertEquals(0, boostGainMb(50))
    }

    @Test fun onlyOnDecodedAudio() {
        assertTrue(boostAvailable(bitstream = false, effect = true))
        assertFalse(boostAvailable(bitstream = true, effect = true))
        assertFalse(boostAvailable(bitstream = null, effect = true))
        assertFalse(boostAvailable(bitstream = false, effect = false))
    }

    @Test fun mpvVolumeMatchesTheGain() {
        assertEquals(100, mpvBoostVolume(100))
        assertEquals(113, mpvBoostVolume(125))
        assertEquals(125, mpvBoostVolume(150))
        // Cubic curve: 60·log10(v/100) dB within 0.1 dB of the LoudnessEnhancer target.
        for (l in BOOST_LEVELS) assertEquals(boostGainMb(l) / 100.0, 60 * kotlin.math.log10(mpvBoostVolume(l) / 100.0), 0.1)
        assertTrue(mpvBoostVolume(150) <= MPV_VOLUME_MAX)
    }

    @Test fun mpvPassthroughFromOutputFormat() {
        assertEquals(null, mpvOutputBitstream(null))
        assertEquals(null, mpvOutputBitstream(""))
        assertEquals(true, mpvOutputBitstream("spdif-eac3"))
        assertEquals(false, mpvOutputBitstream("floatp"))
        assertEquals(false, mpvOutputBitstream("s16"))
    }
}
