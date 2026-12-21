package com.trvl.app.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import dev.jdtech.mpv.MPVLib
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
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
    class Entry(val url: String) { @Volatile var failed = false }

    private val entries = ConcurrentHashMap<Long, Entry>()
    private val nextEntry = AtomicLong()
    private val sessions = ConcurrentHashMap<Long, Session>()
    private val nextSession = AtomicLong()
    private val factory by lazy { ParallelHttpDataSource.Factory(videoHttpFactory()) }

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
    fun uriFor(url: String): String {
        val id = nextEntry.incrementAndGet()
        entries[id] = Entry(url)
        return "$SCHEME$id"
    }

    fun entry(uri: String?): Entry? = idOf(uri)?.let { entries[it] }

    /** Drops a URI mpv no longer needs (a new file or release). Streams already open finish on their own. */
    fun forget(uri: String?) { idOf(uri)?.let { entries.remove(it) } }

    /** The number in `trvl://<n>`, or null for anything else. */
    fun idOf(uri: String?): Long? {
        if (uri == null || !uri.startsWith(SCHEME)) return null
        val n = uri.substring(SCHEME.length)
        if (n.isEmpty() || n.length > 18 || !n.all { it in '0'..'9' }) return null
        return n.toLong()
    }

    private fun open(entry: Entry): Session {
        val session = Session(onFailure = { entry.failed = true }) { position ->
            val source = factory.createDataSource()
            val length = source.open(DataSpec.Builder().setUri(Uri.parse(entry.url)).setPosition(position).build())
            source to length
        }
        session.start()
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
     * takes no lock and closes the source under the read, which then fails.
     */
    class Session(
        private val onFailure: () -> Unit = {},
        private val opener: (position: Long) -> Pair<DataSource, Long>,
    ) {
        @Volatile private var source: DataSource? = null
        @Volatile private var cancelled = false
        private var position = 0L
        private val buffer = ByteArray(BUFFER)

        /** Total length in bytes, or -1 when the server didn't say. */
        var size = -1L
            private set

        /** Opens at 0, so an expired or missing link fails at open (mpv: loading failed) rather than at the first read. */
        @Synchronized fun start() {
            val (s, length) = opener(0)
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
                val s = source ?: opener(position).first.also { source = it }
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

        fun cancel() { cancelled = true; closeSource() }

        @Synchronized fun close() { cancelled = true; closeSource() }

        private fun closeSource() {
            val s = source ?: return
            source = null
            runCatching { s.close() }
        }

        private companion object { const val BUFFER = 256 * 1024 }
    }
}
