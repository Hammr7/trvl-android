package com.trvl.app.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StereoNoteTest {
    @Test fun `warns only when surround meets a stereo HDMI output`() {
        assertTrue(reducedToStereo(6, 2))
        assertFalse(reducedToStereo(2, 2))
        assertFalse(reducedToStereo(6, 8))
        assertFalse("HDMI doesn't say", reducedToStereo(6, null))
    }
}
