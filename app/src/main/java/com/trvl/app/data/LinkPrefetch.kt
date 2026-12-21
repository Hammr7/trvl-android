package com.trvl.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Resolves the file that is likely to play next, so Play finds its link ready (docs/ui.md, "Prefetch"). One
 * resolution at a time and only the newest request survives, as with Replayer's focused-release prefetch; nothing
 * runs while the player is open, which gets the whole connection. Failures are dropped: Play asks again and shows them.
 */
object LinkPrefetch {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile var paused = false

    /** Ahead of an autoplay: one resolution is cheap enough to run while the player has the connection. */
    fun now(uri: String) {
        if (uri.startsWith("reborn:") || Playback.isCached(uri)) return
        scope.launch { runCatching { Playback.resolveCached(uri) } }
    }

    /** [dwellMs]: how long it must stay the newest request before it is resolved (0 for the title's best file). */
    fun request(uri: String, dwellMs: Long = 0) {
        if (uri.startsWith("reborn:") || paused || Playback.isCached(uri)) return
        job?.cancel()
        job = scope.launch {
            delay(dwellMs)
            if (!paused) runCatching { Playback.resolveCached(uri) }
        }
    }
}
