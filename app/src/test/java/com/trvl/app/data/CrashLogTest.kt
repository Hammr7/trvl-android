package com.trvl.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class CrashLogTest {
    @Test fun `addresses and keys are left out`() {
        val text = CrashLog.redact("GET https://host.example/x?apikey=abc from 10.1.2.3 with a1b2c3d4e5f6a7b8c9d0e1f2 failed")
        assertEquals("GET […] from […] with […] failed", text)
        assertEquals("java.lang.IllegalStateException: Key MOVIE:42 was already used", CrashLog.redact("java.lang.IllegalStateException: Key MOVIE:42 was already used"))
    }

    @Test fun `a network error keeps its place but not what it says`() {
        val text = CrashLog.describe(IllegalStateException("bad state", IOException("Unable to resolve host \"private.example\"")))
        assertTrue(text.startsWith("java.lang.IllegalStateException: bad state\n  at com.trvl.app.data.CrashLogTest"))
        assertTrue("Caused by java.io.IOException\n" in text)
        assertFalse("private.example" in text)
    }

    @Test fun `an error Android also recorded is shown once`() {
        val own = Closing(1_000_000, ClosingReason.ERROR, "own")
        val same = Closing(1_000_900, ClosingReason.ERROR, "android")
        val native = Closing(1_001_000, ClosingReason.NATIVE, "native")
        assertEquals(listOf(native, own), CrashLog.merge(listOf(own), listOf(same, native)))
    }

    @Test fun `a frozen app shows its main thread`() {
        val trace = "\"worker\" tid=9\n  at a.B.c\n\n\"main\" prio=5 tid=1\n  | group=x\n  at com.trvl.App.run\n  - locked y\n  at z.Q\n\n\"other\"\n  at no.No"
        assertEquals("at com.trvl.App.run\nat z.Q", CrashLog.mainThread(trace))
    }

    @Test fun `a native crash shows the crashed thread`() {
        fun thread(id: Int, name: String, file: String) = msg(16, num(1, id) + msg(2, num(1, id) + str(2, name) + msg(4, num(1, 0x1f0) + str(4, "decode") + str(6, file))))
        val tombstone = num(6, 7) + msg(10, num(1, 11) + str(2, "SIGSEGV") + str(4, "SEGV_MAPERR")) + thread(3, "main", "/a/libother.so") + thread(7, "Codec", "/x/libmpv.so")
        assertEquals("SIGSEGV SEGV_MAPERR thread Codec\n  at libmpv.so decode +0x1f0", NativeCrash.describe(tombstone))
        assertEquals(null, NativeCrash.describe(byteArrayOf(1, 2, 3)))
    }

    private fun varint(n: Int) = ByteArrayOutputStream().apply {
        var v = n
        while (v > 0x7f) { write(v and 0x7f or 0x80); v = v ushr 7 }
        write(v)
    }.toByteArray()
    private fun num(field: Int, v: Int) = varint(field shl 3) + varint(v)
    private fun msg(field: Int, b: ByteArray) = varint(field shl 3 or 2) + varint(b.size) + b
    private fun str(field: Int, s: String) = msg(field, s.toByteArray())
}
