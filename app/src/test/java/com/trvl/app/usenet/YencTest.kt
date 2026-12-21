package com.trvl.app.usenet

import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class YencTest {
    private fun decode(data: ByteArray, checksum: String): ByteArray {
        val out = ByteArray(data.size)
        val decoder = YencDecoder(out)
        fun line(bytes: ByteArray) = decoder.accept(bytes, 0, bytes.size)
        line("=ybegin part=2 line=128 size=${data.size + 10} name=a b.mkv".toByteArray())
        line("=ypart begin=11 end=${data.size + 10}".toByteArray())
        val body = data.flatMap { b ->
            val v = (b + 42).toByte()
            if (v.toInt() in listOf(0, 10, 13, 61)) listOf<Byte>(61, (v + 64).toByte()) else listOf(v)
        }
        line(body.toByteArray())
        line("=yend size=${data.size} pcrc32=$checksum".toByteArray())
        assertEquals(DecodedPart(data.size + 10L, 10, data.size), decoder.finish())
        return out
    }

    private fun crc(data: ByteArray) = CRC32().apply { update(data) }.value

    @Test fun decodesEveryByte() {
        val data = ByteArray(256) { it.toByte() }
        assertArrayEquals(data, decode(data, "%08x".format(crc(data))))
    }

    @Test fun acceptsChecksumsWithoutLeadingZeros() {
        val data = (0..100_000).asSequence().map { it.toString().toByteArray() }.first { crc(it) < 0x1000_0000 }
        assertArrayEquals(data, decode(data, crc(data).toString(16)))
    }

    @Test fun rejectsWrongOrEmptyChecksums() {
        val data = "fixture".toByteArray()
        for (bad in listOf("%08x".format(crc(data) xor 1), "")) {
            assertThrows(IllegalArgumentException::class.java) { decode(data, bad) }
        }
    }
}
