package com.trvl.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAheadTest {
    private val mb = 1L shl 20

    @Test fun `a roomy heap keeps the full read-ahead`() {
        assertEquals(8 * mb, ReadAhead.of(512 * mb).chunkBytes.toLong())
        assertNull(ReadAhead.of(512 * mb).playerBytes)
    }

    @Test fun `a small heap never gives the video half of it`() {
        for (heap in listOf(64L, 128L, 192L, 256L, 384L, 447L)) {
            val r = ReadAhead.of(heap * mb)
            assertTrue("$heap MB", r.chunkBytes * 12L + r.playerBytes!! < heap * mb / 2)
        }
    }
}
