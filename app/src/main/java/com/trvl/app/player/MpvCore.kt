package com.trvl.app.player

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The one thread that writes to mpv. Every mpv call waits for mpv's core, and the core can hang inside a device's video
 * decoder (Streamer, 2026-12-20 and 2026-12-23): from the main thread that froze the whole app. Calls run in order;
 * the main thread only ever waits for them a limited time, and not at all once the core is known to be stuck.
 */
internal class MpvCore {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "trvl-mpv-core").apply { isDaemon = true } }
    private val unanswered = AtomicInteger()
    @Volatile private var closed = false
    /** The core stopped answering. It never recovers: only a new player does. */
    @Volatile var stuck = false
        private set

    fun send(call: () -> Unit) {
        if (!closed) executor.execute { runCatching(call) }
    }

    /** [send], waiting up to [WAIT_MS] for it to finish: for what must be over before the caller goes on. */
    fun sendAndWait(call: () -> Unit) {
        if (closed) return
        val done = CountDownLatch(1)
        executor.execute { runCatching(call); done.countDown() }
        if (!stuck) done.await(WAIT_MS, TimeUnit.MILLISECONDS)
    }

    /** The last call; nothing sent later runs. */
    fun close(call: () -> Unit) {
        sendAndWait(call)
        closed = true
        executor.shutdown()
    }

    /**
     * To be called at a steady pace with something that asks mpv a question. True once [MAX_UNANSWERED] in a row have
     * had no answer. Counted in calls, not time, so a device that slept doesn't look like a hang.
     */
    fun check(ask: () -> Unit): Boolean {
        if (unanswered.get() >= MAX_UNANSWERED) stuck = true
        else { unanswered.incrementAndGet(); send { ask(); unanswered.set(0) } }
        return stuck
    }

    companion object {
        const val WAIT_MS = 1_500L
        const val MAX_UNANSWERED = 3
    }
}
