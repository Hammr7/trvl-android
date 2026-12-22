package com.trvl.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrafficTest {
    private val second = 1_000_000_000L
    /** [mbps] for each second in turn. */
    private fun Traffic.run(from: Int, bytes: Long, vararg mbps: Int): Long {
        var total = bytes
        mbps.forEachIndexed { i, m -> total += m * 125_000L; record(total, (from + i) * second) }
        return total
    }

    @Test fun `each average waits for its own time`() {
        val t = Traffic()
        t.record(0, 0)
        val total = t.run(1, 0, 10, 10, 10, 10)
        assertNull(t.mbps(5))
        t.run(5, total, 10)
        assertEquals(10.0, t.mbps(5)!!, 0.001)
        assertNull(t.mbps(30))
    }

    @Test fun `averages cover their window and the maximum stays`() {
        val t = Traffic()
        t.record(0, 0)
        t.run(1, 0, *IntArray(5) { 100 }, *IntArray(60) { if (it < 55) 20 else 10 })
        assertEquals(10.0, t.mbps(5)!!, 0.001)
        assertEquals((25 * 20 + 5 * 10) / 30.0, t.mbps(30)!!, 0.001)
        assertEquals((55 * 20 + 5 * 10) / 60.0, t.mbps(60)!!, 0.001)
        assertEquals(100.0, t.maxMbps!!, 0.001)
    }

    @Test fun `a count that starts again is not a negative speed`() {
        val t = Traffic()
        t.record(0, 0)
        t.run(1, 0, 50, 50, 50, 50, 50)
        t.record(0, 6 * second)
        assertNull(t.mbps(5))
        assertEquals(50.0, t.maxMbps!!, 0.001)
    }

    @Test fun `file size`() {
        assertEquals(1234L, fileSize("bytes 100-199/1234", "100", 100))
        assertEquals(1234L, fileSize(null, "1234", 0))
        assertNull(fileSize(null, "1134", 100))
        assertNull(fileSize("bytes 0-99/*", "100", 0))
        assertNull(fileSize(null, null, 0))
    }

    @Test fun `what the file needs`() {
        assertEquals(16.0, neededMbps(7_200_000_000, 3_600_000)!!, 0.001)
        assertNull(neededMbps(0, 3_600_000))
        assertNull(neededMbps(7_200_000_000, androidx.media3.common.C.TIME_UNSET))
    }
}
