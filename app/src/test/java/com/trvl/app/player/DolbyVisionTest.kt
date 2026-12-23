package com.trvl.app.player

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DolbyVisionTest {
    private val p7Device = DolbyVisionDevice(profile7 = true, profile8 = true, display = true)
    private val p8Device = DolbyVisionDevice(profile7 = false, profile8 = true, display = true)

    @Test fun parsesCodecs() {
        assertEquals(DvCodec("dvhe", 7, 6), DvCodec.parse("dvhe.07.06"))
        assertEquals("dvhe.08.06", DvCodec.parse("dvhe.07.06")!!.asProfile8())
        assertNull(DvCodec.parse("hvc1.2.4.L153.B0"))
        assertNull(DvCodec.parse(null))
        assertNull(DvCodec.parse("dvhe.x.06"))
    }

    @Test fun decision() {
        assertEquals(DvDecision.NOT_NEEDED, dolbyVisionDecision("dvhe.08.06", p8Device, true))
        assertEquals(DvDecision.NOT_NEEDED, dolbyVisionDecision("hvc1.2.4.L153.B0", p8Device, true))
        assertEquals(DvDecision.NOT_NEEDED, dolbyVisionDecision("dvhe.07.06", p7Device, true))
        assertEquals(DvDecision.CONVERT, dolbyVisionDecision("dvhe.07.06", p8Device, true))
        assertEquals(DvDecision.UNAVAILABLE, dolbyVisionDecision("dvhe.07.06", p8Device, false))
        assertEquals(DvDecision.UNSUPPORTED, dolbyVisionDecision("dvhe.07.06", p8Device.copy(profile8 = false), true))
        assertEquals(DvDecision.UNSUPPORTED, dolbyVisionDecision("dvhe.07.06", p8Device.copy(display = false), true))
    }

    private fun nal(type: Int, vararg body: Int) = byteArrayOf((type shl 1).toByte(), 1) + body.map { it.toByte() }
    private fun annexB(vararg nals: ByteArray) = nals.fold(ByteArray(0)) { acc, n -> acc + byteArrayOf(0, 0, 0, 1) + n }

    @Test fun splitsNalsWithThreeAndFourByteStartCodes() {
        val data = byteArrayOf(0, 0, 0, 1) + nal(1, 0xAA) + byteArrayOf(0, 0, 1) + nal(62, 0xBB, 0x80)
        val found = mutableListOf<ByteArray>()
        forEachNal(data, data.size) { s, e -> found += data.copyOfRange(s, e) }
        assertEquals(2, found.size)
        assertArrayEquals(nal(1, 0xAA), found[0])
        assertArrayEquals(nal(62, 0xBB, 0x80), found[1])
    }

    @Test fun dropsElAndConvertsRpu() {
        val vcl = nal(1, 0x11, 0x22)
        val rpu = nal(62, 0x07)
        val el = nal(63, 0x33, 0x44)
        val sample = annexB(nal(35, 0x50), vcl, el, rpu)
        val r = filterProfile7Sample(sample, sample.size) { nal(62, 0x08) }
        assertArrayEquals(annexB(nal(35, 0x50), vcl, nal(62, 0x08)), r.data)
        assertEquals(1, r.droppedEl)
        assertEquals(1, r.convertedRpu)
        assertEquals(0, r.failedRpu)
    }

    @Test fun refusedRpuIsDropped() {
        val sample = annexB(nal(1, 0x11), nal(62, 0x07))
        val r = filterProfile7Sample(sample, sample.size) { null }
        assertArrayEquals(annexB(nal(1, 0x11)), r.data)
        assertEquals(1, r.failedRpu)
    }

    /** What the player would get: every byte written, and each sample cut out of them as Media3 does. */
    private class Sink : TrackOutput {
        var bytes = ByteArray(0)
        val samples = mutableListOf<ByteArray>()
        override fun format(format: Format) {}
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int = error("unused")
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            bytes += data.data.copyOfRange(data.position, data.position + length)
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            samples += bytes.copyOfRange(bytes.size - offset - size, bytes.size - offset)
        }
    }

    private fun int(n: Int) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    private fun converting(sink: Sink) = Profile7TrackOutput(sink, { nal(62, 0x08) }, { DvDecision.CONVERT }, {})
        .apply { format(Format.Builder().setCodecs("dvhe.07.06").build()) }
    private fun TrackOutput.write(b: ByteArray, part: Int = TrackOutput.SAMPLE_DATA_PART_MAIN) {
        if (b.isNotEmpty()) sampleData({ buffer, offset, _ -> b.copyInto(buffer, offset); b.size }, b.size, false, part)
    }

    private val picture = annexB(nal(1, 0x11, 0x22), nal(63, 0x33, 0x44), nal(62, 0x07))
    private val converted = annexB(nal(1, 0x11, 0x22), nal(62, 0x08))

    /** A track declared with extra data (HDR10+) crashed on its first frame: Media3 counts a 4-byte size in the sample. */
    @Test fun convertsSamplesOfATrackWithExtraData() {
        val sink = Sink()
        val out = converting(sink)
        for (extra in listOf(ByteArray(0), byteArrayOf(9, 8, 7))) {
            out.write(int(picture.size), TrackOutput.SAMPLE_DATA_PART_SUPPLEMENTAL)
            out.write(picture)
            out.write(extra, TrackOutput.SAMPLE_DATA_PART_SUPPLEMENTAL)
            out.sampleMetadata(0, C.BUFFER_FLAG_KEY_FRAME or C.BUFFER_FLAG_HAS_SUPPLEMENTAL_DATA, 4 + picture.size + extra.size, 0, null)
            assertArrayEquals(int(converted.size) + converted + extra, sink.samples.last())
        }
        assertArrayEquals(sink.samples[0] + sink.samples[1], sink.bytes)
    }

    @Test fun convertsSamplesWrittenTogether() {
        val sink = Sink()
        val out = converting(sink)
        out.write(picture); out.write(picture)
        out.sampleMetadata(0, 0, picture.size, picture.size, null)
        out.sampleMetadata(1, 0, picture.size, 0, null)
        assertEquals(2, sink.samples.size)
        sink.samples.forEach { assertArrayEquals(converted, it) }
    }

    @Test fun aSampleThatDoesNotMatchItsSizeIsAReadError() {
        val out = converting(Sink())
        out.write(picture)
        assertThrows(ParserException::class.java) { out.sampleMetadata(0, 0, picture.size + 4, 0, null) }
    }
}
