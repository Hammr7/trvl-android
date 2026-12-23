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

    private fun decide(codecs: String, device: DolbyVisionDevice, convert: Boolean = true, available: Boolean = true) =
        dolbyVisionDecision(codecs, device, convert, available)

    @Test fun onlyProfile7IsEverChanged() {
        for (codecs in listOf("dvhe.08.06", "dvhe.05.06", "dvhe.04.06", "dav1.10.09", "hvc1.2.4.L153.B0")) {
            assertEquals(codecs, DvDecision.NOT_NEEDED, decide(codecs, DolbyVisionDevice(false, false, false), convert = false))
        }
    }

    @Test fun layersStayWhereTheHardwareTakesThem() {
        assertEquals(DvDecision.NOT_NEEDED, decide("dvhe.07.06", p7Device))
        assertEquals(DvDecision.NOT_NEEDED, decide("dvhe.07.06", p7Device, convert = false))
        assertEquals(DvDecision.CONVERT, decide("dvhe.07.06", p8Device))
    }

    /** Media3 has no way to play profile 7 without a decoder for it: these used to end in "format not supported". */
    @Test fun otherwiseTheHdr10BasePlays() {
        assertEquals(DvDecision.BASE_NO_DISPLAY, decide("dvhe.07.06", p8Device.copy(display = false)))
        assertEquals(DvDecision.BASE_NO_DISPLAY, decide("dvhe.07.06", p7Device.copy(display = false)))
        assertEquals(DvDecision.BASE_NO_DECODER, decide("dvhe.07.06", p8Device.copy(profile8 = false)))
        assertEquals(DvDecision.BASE_SWITCHED_OFF, decide("dvhe.07.06", p8Device, convert = false))
        assertEquals(DvDecision.BASE_NO_CONVERTER, decide("dvhe.07.06", p8Device, available = false))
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
        val r = filterProfile7Sample(sample, sample.size, rpu(nal(62, 0x08)))
        assertArrayEquals(annexB(nal(35, 0x50), vcl, nal(62, 0x08)), r.data)
        assertEquals(1, r.droppedEl)
        assertEquals(1, r.convertedRpu)
        assertEquals(0, r.failedRpu)
    }

    @Test fun refusedRpuIsDropped() {
        val sample = annexB(nal(1, 0x11), nal(62, 0x07))
        val r = filterProfile7Sample(sample, sample.size, rpu(null))
        assertArrayEquals(annexB(nal(1, 0x11)), r.data)
        assertEquals(1, r.failedRpu)
    }

    /** What the player would get: every byte written, and each sample cut out of them as Media3 does. */
    private class Sink : TrackOutput {
        var bytes = ByteArray(0)
        val samples = mutableListOf<ByteArray>()
        var format: Format? = null
        override fun format(format: Format) { this.format = format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val b = ByteArray(length)
            return input.read(b, 0, length).also { bytes += b.copyOf(it) }
        }
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            bytes += data.data.copyOfRange(data.position, data.position + length)
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            samples += bytes.copyOfRange(bytes.size - offset - size, bytes.size - offset)
        }
    }

    private fun int(n: Int) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    private fun rpu(converted: ByteArray?) = object : RpuConverter {
        override fun toProfile81(nal: ByteArray) = converted
        override fun layer(nal: ByteArray) = DvLayer.FEL
    }
    private var track: DvTrack? = null
    private fun converting(sink: Sink, decision: DvDecision = DvDecision.CONVERT, converted: ByteArray? = nal(62, 0x08)) =
        Profile7TrackOutput(sink, rpu(converted), { decision }, { track = it }, {})
            .apply { format(Format.Builder().setSampleMimeType("video/dolby-vision").setCodecs("dvhe.07.06").build()) }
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

    private fun Profile7TrackOutput.sample() { write(picture); sampleMetadata(0, 0, picture.size, 0, null) }

    @Test fun theBaseIsPlainHevc() {
        val sink = Sink()
        converting(sink, DvDecision.BASE_NO_DISPLAY).sample()
        assertEquals("video/hevc", sink.format!!.sampleMimeType)
        assertNull(sink.format!!.codecs)
        assertArrayEquals(annexB(nal(1, 0x11, 0x22)), sink.samples.single())
        assertEquals(DvTrack("dvhe.07.06", DvDecision.BASE_NO_DISPLAY, DvLayer.FEL), track)
    }

    @Test fun aTrackTheDevicePlaysIsUntouchedAndStillDescribed() {
        val sink = Sink()
        val out = converting(sink, DvDecision.NOT_NEEDED)
        repeat(3) { out.sample() }
        assertEquals("dvhe.07.06", sink.format!!.codecs)
        assertEquals(3, sink.samples.size)
        sink.samples.forEach { assertArrayEquals(picture, it) }
        assertEquals("Dolby Vision 7.6 (FEL) · dvhe.07.06", dvFileLabel(track!!))
    }

    @Test fun framesThatCouldNotBeConvertedAreCounted() {
        val out = converting(Sink(), converted = null)
        repeat(2) { out.sample() }
        assertEquals(2, track!!.failedFrames)
    }
}
