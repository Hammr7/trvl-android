package com.trvl.app.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.SubtitleParser
import com.trvl.app.nebula.ResolvedLink
import com.trvl.app.usenet.UsenetDataSource
import java.io.EOFException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The video's frame rate read from the start of the file, before any engine opens it: what the container declares
 * (Media3 reads it from MP4 but drops MKV's), else the spacing of the first seconds of frames. Null when it can't be
 * told in [LIMIT_MS] or [LIMIT_BYTES]. A Usenet file is read through the stream the engine then plays from.
 */
@OptIn(UnstableApi::class)
internal suspend fun probeFrameRate(link: ResolvedLink): Double? {
    val source = link.usenet?.let { UsenetDataSource(it) }
        ?: videoHttpFactory().setConnectTimeoutMs(SOCKET_TIMEOUT_MS).setReadTimeoutMs(SOCKET_TIMEOUT_MS).createDataSource()
    // The probe checks its own deadline between reads; this one also ends a read that never comes back (a missing article).
    return withTimeoutOrNull(LIMIT_MS + 1_000) { runInterruptible(Dispatchers.IO) { probe(link.url, source) } }
}

@OptIn(UnstableApi::class)
private fun probe(url: String, source: DataSource): Double? = try {
    Probe(url, source).run()
} catch (e: Exception) {
    // The engine opens the same link next and reports what is wrong with it. The message could hold the URL.
    Log.w("trvl.display", "frame rate not read: ${e.javaClass.simpleName}")
    null
}

private const val LIMIT_MS = 8_000L
private const val LIMIT_BYTES = 32L * 1024 * 1024
private const val SOCKET_TIMEOUT_MS = 4_000
/** Past what [frameRateOf] needs once it has dropped the last few. */
private const val ENOUGH_US = 4_500_000L

@OptIn(UnstableApi::class)
private class Probe(url: String, private val source: DataSource) : ExtractorOutput {
    private val uri = url.toUri()
    private val deadline = System.nanoTime() + LIMIT_MS * 1_000_000
    private var declared: Double? = null
    private var videoTrack: Int? = null
    private val times = mutableListOf<Long>()
    private var firstUs = Long.MAX_VALUE
    private var lastUs = Long.MAX_VALUE
    private var received = 0L

    fun run(): Double? {
        val extractors = arrayOf<Extractor>(MkvRate()) + DefaultExtractorsFactory().createExtractors()
        try {
            var input = open(0)
            val extractor = extractors.firstOrNull { sniffs(it, input) } ?: return null
            extractor.init(this)
            val seek = PositionHolder()
            while (true) {
                when (extractor.read(input, seek)) {
                    Extractor.RESULT_END_OF_INPUT -> break
                    Extractor.RESULT_SEEK -> { source.close(); input = open(seek.position) }
                }
            }
        } catch (_: Enough) {
        } finally {
            source.close()
        }
        return standardFrameRate(declared) ?: frameRateOf(times)
    }

    private class Enough : IOException()

    private fun open(position: Long): ExtractorInput {
        val length = source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
        // Checked on every network read, so a long stretch without frames (fonts attached to an MKV) can't hold playback up.
        val reader = DataReader { buffer, offset, size ->
            if (standardFrameRate(declared) != null || lastUs - firstUs >= ENOUGH_US || received >= LIMIT_BYTES || System.nanoTime() >= deadline) throw Enough()
            source.read(buffer, offset, size).also { if (it > 0) received += it }
        }
        return DefaultExtractorInput(reader, position, if (length == C.LENGTH_UNSET.toLong()) length else position + length)
    }

    private fun sniffs(e: Extractor, input: ExtractorInput): Boolean = try {
        e.sniff(input)
    } catch (_: EOFException) {
        false
    } finally {
        input.resetPeekPosition()
    }

    override fun track(id: Int, type: Int): TrackOutput {
        if (type != C.TRACK_TYPE_VIDEO || (videoTrack ?: id) != id) return DiscardingTrackOutput()
        videoTrack = id
        return object : TrackOutput by DiscardingTrackOutput() {
            override fun format(format: Format) { if (format.frameRate > 0) declared = format.frameRate.toDouble() }
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                if (times.isEmpty()) { firstUs = timeUs; lastUs = timeUs }
                times += timeUs
                lastUs = maxOf(lastUs, timeUs)
            }
        }
    }

    override fun endTracks() {}
    override fun seekMap(seekMap: SeekMap) {}

    /** Media3 parses MKV's DefaultDuration (nanoseconds per frame) without passing it on: taken here, exact. */
    private inner class MkvRate : MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, FLAG_DISABLE_SEEK_FOR_CUES or FLAG_EMIT_RAW_SUBTITLE_DATA) {
        private var type = 0L
        private var frameNs = 0L

        override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) {
            if (id == TRACK_ENTRY) { type = 0; frameNs = 0 }
            super.startMasterElement(id, contentPosition, contentSize)
        }

        override fun integerElement(id: Int, value: Long) {
            when (id) { TRACK_TYPE -> type = value; DEFAULT_DURATION -> frameNs = value }
            super.integerElement(id, value)
        }

        override fun endMasterElement(id: Int) {
            if (id == TRACK_ENTRY && type == VIDEO && frameNs > 0 && declared == null) declared = 1e9 / frameNs
            super.endMasterElement(id)
        }
    }

    // Matroska element ids and the video track type (RFC 9559).
    private companion object {
        const val TRACK_ENTRY = 0xAE
        const val TRACK_TYPE = 0x83
        const val DEFAULT_DURATION = 0x23E383
        const val VIDEO = 1L
    }
}
