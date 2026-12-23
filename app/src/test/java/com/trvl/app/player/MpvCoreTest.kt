package com.trvl.app.player

import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvCoreTest {
    private fun millis(block: () -> Unit): Long { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1_000_000 }

    @Test fun callsRunInOrderAndCloseIsTheLast() {
        val core = MpvCore()
        val ran = mutableListOf<Int>()
        repeat(50) { n -> core.send { ran += n } }
        core.close { ran += 50 }
        core.send { ran += 99 }
        assertEquals((0..50).toList(), ran)
    }

    @Test fun aFailedCallDoesNotStopTheNext() {
        val core = MpvCore()
        var ran = false
        core.send { error("mpv") }
        core.sendAndWait { ran = true }
        assertTrue(ran)
    }

    /** The freeze of 2026-12-23: a write that never returns must not hold the caller, nor closing the player. */
    @Test fun aHungCoreNeverHoldsTheCallerForLong() {
        val core = MpvCore()
        val never = CountDownLatch(1)
        assertTrue(millis { core.send { never.await() }; core.send {} } < 500)
        assertTrue(millis { core.close {} } < MpvCore.WAIT_MS + 1_000)
        never.countDown()
    }

    @Test fun aHungCoreIsNoticedAndThenNotWaitedFor() {
        val core = MpvCore()
        val never = CountDownLatch(1)
        core.send { never.await() }
        repeat(MpvCore.MAX_UNANSWERED) { assertFalse(core.check {}) }
        assertTrue(core.check {})
        assertTrue(millis { core.close {} } < 500)
        never.countDown()
    }

    @Test fun anAnswerStartsTheCountAgain() {
        val core = MpvCore()
        repeat(MpvCore.MAX_UNANSWERED * 3) { assertFalse(core.check {}); core.sendAndWait {} }
        core.close {}
    }
}
