package com.trvl.app.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
