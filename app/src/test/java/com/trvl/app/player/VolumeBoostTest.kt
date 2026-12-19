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
}
