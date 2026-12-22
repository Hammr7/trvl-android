package com.trvl.app.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.trvl.app.R
import com.trvl.app.usenet.UsenetStream
import java.util.concurrent.atomic.AtomicLong

/**
 * What one playback downloads, for the info panel: listens to the video's HTTP connections (Usenet has its own, which
 * count for themselves) and keeps the last minute of the running total, [sample]d once a second while playing.
 */
@OptIn(UnstableApi::class)
class Traffic : TransferListener {
    private val received = AtomicLong()
    @Volatile private var httpFileBytes = 0L
    @Volatile private var usenet: UsenetStream? = null

    private class Sample(val atNs: Long, val bytes: Long)
    private val samples = ArrayDeque<Sample>()

    /** Highest 5 s average so far, in Mbps: the buffer hasn't always room, so the averages alone don't show what the connection can do. */
    @get:Synchronized var maxMbps: Double? = null
        private set

    /** Size of the whole file, 0 until known. */
    val fileBytes: Long get() = usenet?.totalSize ?: httpFileBytes

    fun sample(link: UsenetStream?) {
        usenet = link
        record(link?.received?.get() ?: received.get(), System.nanoTime())
    }

    @Synchronized internal fun record(bytes: Long, atNs: Long) {
        // A fresh link starts its count again.
        if (samples.isNotEmpty() && bytes < samples.last().bytes) samples.clear()
        samples.addLast(Sample(atNs, bytes))
        // Keep one sample at least a minute old, to measure the full minute from.
        while (samples.size > 1 && atNs - samples[1].atNs >= LONGEST_S * NS) samples.removeFirst()
        mbps(SHORTEST_S)?.let { maxMbps = maxOf(maxMbps ?: 0.0, it) }
    }

    /** Average over the last [seconds]; null until that long has been measured. */
    @Synchronized fun mbps(seconds: Int): Double? {
        val last = samples.lastOrNull() ?: return null
        val first = samples.lastOrNull { last.atNs - it.atNs >= seconds * NS } ?: return null
        return (last.bytes - first.bytes) * 8 / ((last.atNs - first.atNs) / 1e9) / 1e6
    }

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (source !is HttpDataSource) return
        val headers = source.responseHeaders
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
        fileSize(header("Content-Range"), header("Content-Length"), dataSpec.position)?.let { httpFileBytes = it }
    }
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork) received.addAndGet(bytesTransferred.toLong())
    }
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}

    private companion object {
        const val NS = 1_000_000_000L
        const val SHORTEST_S = 5
        const val LONGEST_S = 60
    }
}

/** The whole file's size: from `Content-Range: bytes 0-99/1234`, or the length of an answer that starts at 0. */
internal fun fileSize(contentRange: String?, contentLength: String?, position: Long): Long? =
    (if (contentRange != null) contentRange.substringAfterLast('/').trim().toLongOrNull()
    else contentLength?.trim()?.toLongOrNull()?.takeIf { position == 0L })?.takeIf { it > 0 }

/** What the file takes on average, picture and every audio track together; null when size or duration isn't known. */
internal fun neededMbps(fileBytes: Long, durationMs: Long): Double? =
    if (fileBytes <= 0 || durationMs == C.TIME_UNSET || durationMs <= 0) null else fileBytes * 8.0 / durationMs / 1000

/** Whole numbers from 10 up: decimals there only make the row harder to read. */
internal fun mbpsLabel(mbps: Double?): String = when {
    mbps == null -> "—"
    mbps < 9.95 -> "%.1f".format(mbps)
    else -> "%.0f".format(mbps)
}

/** The Needs and Speed rows, the same on both engines. */
@OptIn(UnstableApi::class)
internal fun trafficRows(ctx: Context, traffic: Traffic, durationMs: Long): List<Pair<String, String>> = listOfNotNull(
    neededMbps(traffic.fileBytes, durationMs)?.let { ctx.getString(R.string.info_needs) to ctx.getString(R.string.info_needs_value, mbpsLabel(it)) },
    ctx.getString(R.string.info_speed) to ctx.getString(
        R.string.info_speed_value, mbpsLabel(traffic.mbps(1)), mbpsLabel(traffic.mbps(5)), mbpsLabel(traffic.mbps(30)), mbpsLabel(traffic.mbps(60)), mbpsLabel(traffic.maxMbps),
    ),
)
