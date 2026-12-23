package com.trvl.app.player

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepScreenOnTest {
    @Test fun onWhilePlayingOrLoading() {
        assertTrue(keepsScreenOn(true, Player.STATE_READY, failed = false))
        assertTrue(keepsScreenOn(true, Player.STATE_BUFFERING, failed = false))
    }

    /** A paused film kept the screen on for ever, and no screen saver could start. */
    @Test fun offWhenPausedEndedOrFailed() {
        assertFalse(keepsScreenOn(false, Player.STATE_READY, failed = false))
        assertFalse(keepsScreenOn(true, Player.STATE_ENDED, failed = false))
        assertFalse(keepsScreenOn(true, Player.STATE_IDLE, failed = true))
    }
}
