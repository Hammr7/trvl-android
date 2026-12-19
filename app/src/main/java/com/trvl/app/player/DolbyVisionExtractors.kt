package com.trvl.app.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput

/**
 * Wraps the default extractors so that a Dolby Vision profile 7 video track reaches the decoder as profile 8.1:
 * codecs string rewritten (dvhe.07.xx → dvhe.08.xx), enhancement layer dropped, RPUs converted. Only tracks for
 * which [decide] answers [DvDecision.CONVERT] are touched; every other track and sample passes through unchanged.
 * Not wired into the player yet: there is no [RpuConverter] until libdovi is built (docs/dolby-vision.md).
 */
@UnstableApi
internal class DolbyVisionExtractorsFactory(
    private val delegate: ExtractorsFactory,
    private val converter: RpuConverter,
    private val decide: (codecs: String?) -> DvDecision,
) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = delegate.createExtractors().map(::wrap).toTypedArray()

    override fun createExtractors(uri: android.net.Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        delegate.createExtractors(uri, responseHeaders).map(::wrap).toTypedArray()

    private fun wrap(e: Extractor): Extractor = object : Extractor by e {
        override fun init(output: ExtractorOutput) = e.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput {
                val track = output.track(id, type)
                return if (type == C.TRACK_TYPE_VIDEO) Profile7TrackOutput(track, converter, decide) else track
            }
            override fun endTracks() = output.endTracks()
            override fun seekMap(seekMap: SeekMap) = output.seekMap(seekMap)
        })
    }
}

/**
 * Buffers each sample of a profile 7 track, filters it with [filterProfile7Sample] and hands the result on. Samples
 * are Annex-B access units; encrypted samples are never converted (the track passes through untouched).
 */
@UnstableApi
internal class Profile7TrackOutput(
    private val delegate: TrackOutput,
    private val converter: RpuConverter,
    private val decide: (codecs: String?) -> DvDecision,
) : TrackOutput {
    private var active = false
    private var pending = ByteArray(1 shl 20)
    private var size = 0
    private var logged = false

    override fun format(format: Format) {
        val decision = decide(format.codecs)
        active = decision == DvDecision.CONVERT
        val dv = DvCodec.parse(format.codecs)
        Log.i(TAG, "video codecs=${format.codecs} profile=${dv?.profile} decision=$decision")
        delegate.format(if (active && dv != null) format.buildUpon().setCodecs(dv.asProfile8()).build() else format)
    }

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        if (!active || sampleDataPart != TrackOutput.SAMPLE_DATA_PART_MAIN) {
            return delegate.sampleData(input, length, allowEndOfInput, sampleDataPart)
        }
        ensure(length)
        val read = input.read(pending, size, length)
        if (read == C.RESULT_END_OF_INPUT) {
            if (allowEndOfInput) return C.RESULT_END_OF_INPUT
            throw java.io.EOFException()
        }
        size += read
        return read
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        if (!active || sampleDataPart != TrackOutput.SAMPLE_DATA_PART_MAIN) return delegate.sampleData(data, length, sampleDataPart)
        ensure(length)
        data.readBytes(pending, size, length)
        size += length
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, sampleSize: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        if (!active) return delegate.sampleMetadata(timeUs, flags, sampleSize, offset, cryptoData)
        if (cryptoData != null) {
            // Encrypted: give up on this track rather than corrupt it. Bytes already buffered go out as they came.
            active = false
            flush(size)
            return delegate.sampleMetadata(timeUs, flags, sampleSize, offset, cryptoData)
        }
        // The sample is pending[size - offset - sampleSize, size - offset); bytes after it belong to the next one.
        val end = size - offset
        val start = end - sampleSize
        val sample = pending.copyOfRange(start, end)
        val filtered = filterProfile7Sample(sample, sample.size, converter)
        if (!logged) {
            logged = true
            Log.i(TAG, "first sample: ${sample.size} → ${filtered.data.size} bytes, EL NALs dropped=${filtered.droppedEl} " +
                "RPU converted=${filtered.convertedRpu} failed=${filtered.failedRpu}")
        }
        val head = ParsableByteArray(filtered.data)
        delegate.sampleData(head, filtered.data.size)
        val rest = size - end
        if (rest > 0) {
            delegate.sampleData(ParsableByteArray(pending.copyOfRange(end, size)), rest)
        }
        size = 0
        delegate.sampleMetadata(timeUs, flags, filtered.data.size, offset, null)
    }

    override fun durationUs(durationUs: Long) = delegate.durationUs(durationUs)

    private fun flush(n: Int) {
        if (n > 0) delegate.sampleData(ParsableByteArray(pending.copyOf(n)), n)
        size = 0
    }

    private fun ensure(extra: Int) {
        if (size + extra > pending.size) pending = pending.copyOf(maxOf(pending.size * 2, size + extra))
    }

    private companion object {
        const val TAG = "trvl.dv"
    }
}
