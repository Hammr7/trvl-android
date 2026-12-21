package com.trvl.app.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch

@UnstableApi
class MpvStreamTest {
    private val data = ByteArray(1000) { it.toByte() }

    /** Serves [data] from a position; fails reads once [failAfter] bytes have been served in total. */
    private inner class Fake(private val from: Long, private val shared: IntArray, private val failAfter: Int) : DataSource {
        private var pos = from.toInt()
        @Volatile var closed = false
        override fun addTransferListener(transferListener: TransferListener) {}
        override fun open(dataSpec: DataSpec) = data.size - from
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (closed) throw IOException("closed")
            if (shared[0] >= failAfter) throw IOException("expired")
            if (pos >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length, data.size - pos, 100)
            System.arraycopy(data, pos, buffer, offset, n)
            pos += n; shared[0] += n
            return n
        }
        override fun getUri(): Uri? = null
        override fun close() { closed = true }
    }

    private val opens = mutableListOf<Long>()
    private var failed = false
    private fun session(failAfter: Int = Int.MAX_VALUE): MpvStream.Session {
        val served = IntArray(1)
        return MpvStream.Session(onFailure = { failed = true }) { p -> opens += p; Fake(p, served, failAfter) to data.size - p }
            .apply { start() }
    }

    private fun readAll(s: MpvStream.Session): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteBuffer.allocate(64)
        while (true) {
            buf.clear()
            val n = s.read(buf)
            if (n <= 0) return out.toByteArray()
            out.write(buf.array(), 0, n)
        }
    }

    @Test fun idsRoundTripAndRejectAnythingElse() {
        val uri = MpvStream.uriFor("https://example.invalid/v.mkv")
        assertTrue(uri.startsWith("trvl://"))
        assertFalse(uri.contains("example"))
        assertEquals("https://example.invalid/v.mkv", MpvStream.entry(uri)?.url)
        MpvStream.forget(uri)
        assertNull(MpvStream.entry(uri))
        for (bad in listOf(null, "", "trvl://", "trvl://-1", "trvl://1a", "trvl://../1", "http://1", "trvl://1234567890123456789")) {
            assertNull(bad, MpvStream.idOf(bad))
        }
        assertEquals(42L, MpvStream.idOf("trvl://42"))
    }

    @Test fun readsWholeFileAndReportsSize() {
        val s = session()
        assertEquals(1000L, s.size)
        assertTrue(readAll(s).contentEquals(data))
        assertEquals(listOf(0L), opens)
    }

    @Test fun seekReopensLazilyAtNewPosition() {
        val s = session()
        assertEquals(500L, s.seek(500))
        assertEquals(500L, s.seek(500)) // same place: no reopen
        val rest = readAll(s)
        assertTrue(rest.contentEquals(data.copyOfRange(500, 1000)))
        assertEquals(listOf(0L, 500L), opens)
        assertEquals(-1L, s.seek(-1))
        assertEquals(-1L, s.seek(1001))
        assertEquals(1000L, s.seek(1000))
        assertEquals(0, s.read(ByteBuffer.allocate(10)))
    }

    @Test fun brokenReadFailsAndFlagsLink() {
        val s = session(failAfter = 200)
        val buf = ByteBuffer.allocate(1000)
        assertEquals(100, s.read(buf)); assertEquals(100, s.read(buf))
        assertEquals(-1, s.read(buf))
        assertTrue(failed)
    }

    @Test fun cancelStopsReadsWithoutFlaggingLink() {
        val s = session()
        s.cancel()
        assertEquals(-1, s.read(ByteBuffer.allocate(10)))
        assertEquals(-1L, s.seek(10))
        assertFalse(failed)
        s.close()
    }

    /** A connection that hangs until [gate] opens, then yields [late]. */
    private fun slowSession(gate: CountDownLatch, started: CountDownLatch, late: Fake, slowFrom: Long) =
        MpvStream.Session(onFailure = { failed = true }) { p ->
            if (p < slowFrom) Fake(p, IntArray(1), Int.MAX_VALUE) to data.size - p
            else { started.countDown(); gate.await(); late to data.size - p }
        }

    private fun awaitClosed(f: Fake) {
        val end = System.nanoTime() + 5_000_000_000
        while (!f.closed && System.nanoTime() < end) Thread.sleep(5)
        assertTrue(f.closed)
    }

    @Test(timeout = 10_000) fun releaseDoesNotWaitForAPendingOpen() {
        val gate = CountDownLatch(1); val started = CountDownLatch(1)
        val late = Fake(0, IntArray(1), Int.MAX_VALUE)
        val s = slowSession(gate, started, late, slowFrom = 0)
        var error: Throwable? = null
        val opener = Thread { error = runCatching { s.start() }.exceptionOrNull() }.apply { start() }
        started.await()
        s.abandonOpen()
        opener.join() // returns while the connection still hangs
        assertTrue(error is CancellationException)
        gate.countDown()
        awaitClosed(late)
    }

    @Test(timeout = 10_000) fun cancelDoesNotWaitForAReopenAfterSeek() {
        val gate = CountDownLatch(1); val started = CountDownLatch(1)
        val late = Fake(500, IntArray(1), Int.MAX_VALUE)
        val s = slowSession(gate, started, late, slowFrom = 500).apply { start() }
        s.seek(500)
        var read = 0
        val reader = Thread { read = s.read(ByteBuffer.allocate(10)) }.apply { start() }
        started.await()
        s.cancel()
        reader.join()
        assertEquals(-1, read)
        assertFalse(failed)
        gate.countDown()
        awaitClosed(late)
    }
}
