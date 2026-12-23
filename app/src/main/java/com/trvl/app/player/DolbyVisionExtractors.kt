package com.trvl.app.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import java.nio.ByteBuffer

/**
 * Wraps the default extractors so that a Dolby Vision profile 7 video track reaches the decoder as profile 8.1:
 * codecs string rewritten (dvhe.07.xx → dvhe.08.xx), enhancement layer dropped, RPUs converted. Only tracks for
 * which [decide] answers [DvDecision.CONVERT] are touched; every other track and sample passes through unchanged.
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
 *
 * A track with extra data per block (MKV BlockAdditions, e.g. HDR10+) comes as `u32 size of the picture | picture |
 * extra data`, all three counted in the sample's size. Every part is buffered, so they stay in that order, and the
 * size is rewritten for the filtered picture.
 */
@UnstableApi
internal class Profile7TrackOutput(
    private val delegate: TrackOutput,
    private val converter: RpuConverter,
    private val decide: (codecs: String?) -> DvDecision,
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) : TrackOutput {
    private var active = false
    private var pending = ByteArray(1 shl 20)
    private var size = 0
    private var logged = false

    override fun format(format: Format) {
        val decision = decide(format.codecs)
        active = decision == DvDecision.CONVERT
        val dv = DvCodec.parse(format.codecs)
        log("video codecs=${format.codecs} profile=${dv?.profile} decision=$decision")
        delegate.format(if (active && dv != null) format.buildUpon().setCodecs(dv.asProfile8()).build() else format)
    }

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        if (!active) return delegate.sampleData(input, length, allowEndOfInput, sampleDataPart)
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
        if (!active) return delegate.sampleData(data, length, sampleDataPart)
        ensure(length)
        data.readBytes(pending, size, length)
        size += length
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, sampleSize: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        if (!active) return delegate.sampleMetadata(timeUs, flags, sampleSize, offset, cryptoData)
        if (cryptoData != null) {
            // Encrypted: give up on this track rather than corrupt it. Bytes already buffered go out as they came.
            active = false
            if (size > 0) write(pending.copyOf(size))
            size = 0
            return delegate.sampleMetadata(timeUs, flags, sampleSize, offset, cryptoData)
        }
        // The sample is pending[size - offset - sampleSize, size - offset); bytes after it belong to the next one.
        val end = size - offset
        val start = end - sampleSize
        val extra = flags and C.BUFFER_FLAG_HAS_SUPPLEMENTAL_DATA != 0
        val picture = if (extra) start + SIZE_PREFIX else start
        if (start < 0 || picture > end) throw mismatch()
        val pictureEnd = if (extra) picture + ByteBuffer.wrap(pending, start, SIZE_PREFIX).getInt() else end
        if (pictureEnd !in picture..end) throw mismatch()
        val sample = pending.copyOfRange(picture, pictureEnd)
        val filtered = filterProfile7Sample(sample, sample.size, converter)
        if (!logged) {
            logged = true
            log("first sample: ${sample.size} → ${filtered.data.size} bytes, EL NALs dropped=${filtered.droppedEl} " +
                "RPU converted=${filtered.convertedRpu} failed=${filtered.failedRpu} extra data=${if (extra) end - pictureEnd else null}")
        }
        var written = filtered.data.size
        if (extra) { write(ByteBuffer.allocate(SIZE_PREFIX).putInt(filtered.data.size).array()); written += SIZE_PREFIX }
        write(filtered.data)
        if (pictureEnd < end) { write(pending.copyOfRange(pictureEnd, end)); written += end - pictureEnd }
        // What follows waits here for its own metadata, so the sample just written is the delegate's last: offset 0.
        pending.copyInto(pending, 0, end, size)
        size -= end
        delegate.sampleMetadata(timeUs, flags, written, 0, null)
    }

    override fun durationUs(durationUs: Long) = delegate.durationUs(durationUs)

    private fun mismatch() = ParserException.createForMalformedContainer("Dolby Vision sample does not match its size", null)

    private fun write(bytes: ByteArray) = delegate.sampleData(ParsableByteArray(bytes), bytes.size)

    private fun ensure(extra: Int) {
        if (size + extra > pending.size) pending = pending.copyOf(maxOf(pending.size * 2, size + extra))
    }

    private companion object {
        const val TAG = "trvl.dv"
        const val SIZE_PREFIX = 4
    }
}
