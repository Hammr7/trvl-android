package com.trvl.app.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import dev.jdtech.mpv.MPVLib
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicLong

/**
 * mpv's `trvl://<n>` protocol: mpv reads the video through [ParallelHttpDataSource] over [videoHttpFactory], the same
 * path as ExoPlayer (parallel ranges, http only for video, timeouts), instead of FFmpeg opening the URL. The native
 * side (native/mpvstream) registers the protocol with `mpv_stream_cb_add_ro` and calls the `cb*` methods below from
 * mpv's threads. `<n>` is an opaque number: the URL never reaches mpv, its properties or its log.
 */
@UnstableApi
internal object MpvStream {
    private const val SCHEME = "trvl://"

    /** One URL mpv was told to play; [failed] once a read of it broke (the player then asks for a fresh link). */
    class Entry(val url: String, val usenet: com.trvl.app.usenet.UsenetStream? = null, traffic: Traffic? = null) {
        val http by lazy { ParallelHttpDataSource.Factory(videoHttpFactory().setTransferListener(traffic)) }
        @Volatile var failed = false
        @Volatile var released = false
        /** The stream being opened, so [release] can give up on it. */
        @Volatile var opening: Session? = null
    }

    private val entries = ConcurrentHashMap<Long, Entry>()
    private val nextEntry = AtomicLong()
    private val sessions = ConcurrentHashMap<Long, Session>()
    private val nextSession = AtomicLong()

    /**
     * Registers `trvl://` on [mpv]'s core. libmpv-android's wrapper keeps its native state in the private field
     * `nativeInstance`, whose first word is the `mpv_handle*` (version 1.1.0, pinned; checked by disassembling
     * `libplayer.so`'s nativeInit on every ABI). Re-check both if the dependency is bumped. False if anything is missing.
     */
    fun register(mpv: MPVLib): Boolean = runCatching {
        System.loadLibrary("trvl_mpvstream")
        val field = MPVLib::class.java.getDeclaredField("nativeInstance").apply { isAccessible = true }
        nativeRegister(field.getLong(mpv)) >= 0
    }.onFailure { Log.w("trvl.mpv", "stream protocol unavailable: $it") }.getOrDefault(false)

    /** The `trvl://` URI mpv opens for [url]. */
    fun uriFor(url: String, usenet: com.trvl.app.usenet.UsenetStream? = null, traffic: Traffic? = null): String {
        val id = nextEntry.incrementAndGet()
        entries[id] = Entry(url, usenet, traffic)
        return "$SCHEME$id"
    }

    fun entry(uri: String?): Entry? = idOf(uri)?.let { entries[it] }

    /** Drops a URI mpv no longer needs (a new file or release). Streams already open finish on their own. */
    fun forget(uri: String?) { idOf(uri)?.let { entries.remove(it) } }

    /**
     * The player is going away: also gives up on a connection still being opened, which mpv can't cancel itself (it
     * has no stream yet) and would otherwise wait for, up to the HTTP timeouts. Open streams are closed by mpv.
     */
    fun release(uri: String?) {
        val entry = entry(uri) ?: return
        forget(uri)
        entry.released = true
        entry.opening?.abandonOpen()
    }

    /** The number in `trvl://<n>`, or null for anything else. */
    fun idOf(uri: String?): Long? {
        if (uri == null || !uri.startsWith(SCHEME)) return null
        val n = uri.substring(SCHEME.length)
        if (n.isEmpty() || n.length > 18 || !n.all { it in '0'..'9' }) return null
        return n.toLong()
    }

    private fun open(entry: Entry): Session {
        val session = Session(onFailure = { entry.failed = true }) { position ->
            val source = entry.usenet?.let { com.trvl.app.usenet.UsenetDataSource(it) } ?: entry.http.createDataSource()
            val length = source.open(DataSpec.Builder().setUri(Uri.parse(entry.url)).setPosition(position).build())
            source to length
        }
        entry.opening = session
        try {
            if (entry.released) throw IOException("released")
            session.start()
        } finally {
            entry.opening = null
        }
        return session
    }

    // Called from native code on mpv's threads. Never throw, never log the URL.
    @JvmStatic fun cbOpen(uri: String): Long {
        val entry = entry(uri) ?: return -1
        return runCatching { open(entry) }
            .onFailure { entry.failed = true }
            .map { s -> nextSession.incrementAndGet().also { sessions[it] = s } }
            .getOrDefault(-1)
    }

    @JvmStatic fun cbRead(id: Long, out: ByteBuffer): Long = sessions[id]?.read(out)?.toLong() ?: -1
    @JvmStatic fun cbSeek(id: Long, position: Long): Long = sessions[id]?.seek(position) ?: -1
    @JvmStatic fun cbSize(id: Long): Long = sessions[id]?.size ?: -1
    @JvmStatic fun cbCancel(id: Long) { sessions[id]?.cancel() }
    @JvmStatic fun cbClose(id: Long) { sessions.remove(id)?.close() }

    @JvmStatic private external fun nativeRegister(instance: Long): Int

    /**
     * One stream mpv has open: a position, and a [DataSource] opened there lazily. mpv calls read/seek/size/close from
     * one thread at a time (synchronized anyway); [cancel] comes from any thread while a read may be blocked, so it
     * takes no lock and closes the source under the read, which then fails. Connecting can't be interrupted, so it runs
     * on its own thread and a cancel stops waiting for it; the connection is closed when it does arrive.
     */
    class Session(
        private val onFailure: () -> Unit = {},
        private val opener: (position: Long) -> Pair<DataSource, Long>,
    ) {
        @Volatile private var source: DataSource? = null
        @Volatile private var opening: CompletableFuture<Pair<DataSource, Long>>? = null
        @Volatile private var cancelled = false
        private var position = 0L
        private val buffer = ByteArray(BUFFER)

        /** Total length in bytes, or -1 when the server didn't say. */
        var size = -1L
            private set

        /** Opens at 0, so an expired or missing link fails at open (mpv: loading failed) rather than at the first read. */
        @Synchronized fun start() {
            val (s, length) = connect(0)
            source = s
            size = if (length == C.LENGTH_UNSET.toLong()) -1 else length
        }

        /** Bytes put into [out], 0 at the end, -1 on error or after [cancel]. */
        @Synchronized fun read(out: ByteBuffer): Int {
            if (cancelled) return -1
            if (size >= 0 && position >= size) return 0
            val want = minOf(out.remaining(), buffer.size)
            if (want == 0) return 0
            return try {
                val s = source ?: connect(position).first.also { source = it }
                if (cancelled) return -1
                val n = s.read(buffer, 0, want)
                if (n == C.RESULT_END_OF_INPUT) return 0
                out.put(buffer, 0, n)
                position += n
                n
            } catch (e: Exception) {
                closeSource()
                if (!cancelled) onFailure()
                -1
            }
        }

        /** Moves to [to]; the next read reopens there. Returns the new position, or -1 if it is out of range. */
        @Synchronized fun seek(to: Long): Long {
            if (cancelled || to < 0 || (size >= 0 && to > size)) return -1
            if (to != position) { closeSource(); position = to }
            return to
        }

        fun cancel() { cancelled = true; opening?.cancel(false); closeSource() }

        /** Like [cancel] but only stops waiting for a connection, with no I/O: safe on the main thread. */
        fun abandonOpen() { cancelled = true; opening?.cancel(false) }

        private fun connect(at: Long): Pair<DataSource, Long> {
            val result = CompletableFuture<Pair<DataSource, Long>>()
            opening = result
            if (cancelled) throw IOException("cancelled")
            Thread({
                try {
                    val opened = opener(at)
                    if (!result.complete(opened)) runCatching { opened.first.close() }
                } catch (e: Exception) {
                    result.completeExceptionally(e)
                }
            }, "trvl-mpv-open").apply { isDaemon = true; start() }
            try {
                return result.get()
            } catch (e: ExecutionException) {
                throw e.cause as? Exception ?: e
            } finally {
                opening = null
            }
        }

        @Synchronized fun close() { cancelled = true; closeSource() }

        private fun closeSource() {
            val s = source ?: return
            source = null
            runCatching { s.close() }
        }

        private companion object { const val BUFFER = 256 * 1024 }
    }
}
