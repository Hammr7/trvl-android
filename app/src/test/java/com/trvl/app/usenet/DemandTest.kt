package com.trvl.app.usenet

import org.junit.Assert.assertEquals
import org.junit.Test

class DemandTest {
    @Test fun respectsMemoryAndAccountCeilings() {
        val low = 32 * 1024 * 1024
        assertEquals(4, workerCount(low, MAX_ARTICLE, 16))
        assertEquals(16, workerCount(low, 512 * 1024, 16))
        assertEquals(8, workerCount(low, 512 * 1024, 8))
        assertEquals(12, workerCount(low * 3, MAX_ARTICLE, 16))
        assertEquals(16, workerCount(low * 3, 700_000, 16))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizeProbe() { workerCount(96 * 1024 * 1024, MAX_ARTICLE + 1, 16) }

    @Test fun followsBufferPressureWithinLimits() {
        assertEquals(2, demand(1, 2, 8, 16))
        assertEquals(3, demand(3, 0, 8, 3))
        assertEquals(3, demand(3, 4, 8, 16))
        assertEquals(2, demand(3, 6, 8, 16))
        assertEquals(1, demand(1, 8, 8, 16))
    }

    @Test fun backupListedFirstStillComesLast() {
        val backup = UsenetAccount("example.org", "a", "fixture", role = ServerRole.BACKUP)
        val active = UsenetAccount("example.org", "b", "fixture")
        val other = UsenetAccount("example.org", "c", "fixture")
        assertEquals(listOf(listOf(active, other), listOf(backup)), serverTiers(listOf(backup, active, other)))
    }
}
