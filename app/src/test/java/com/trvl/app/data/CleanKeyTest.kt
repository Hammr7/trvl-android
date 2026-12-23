package com.trvl.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CleanKeyTest {
    /** A key saved with a line break inside made every film fail with "NETWORK: IllegalArgumentException". */
    @Test fun dropsWhatPastingAdds() {
        for (pasted in listOf("abc123", " abc123\n", "abc\n123", "abc\r\n123", "abc 123", "abc\t123", "abc\u00a0123", "\ufeffabc123", "abc123\u200b", "abc\u0000123")) {
            assertEquals("abc123", cleanKey(pasted))
        }
    }

    @Test fun keepsEverythingElse() {
        val token = "eyJhbGciOi.J9_a-b.C+/="
        assertEquals(token, cleanKey(token))
    }

    @Test fun nothingLeftMeansNoKey() {
        assertEquals("", cleanKey(null))
        assertEquals("", cleanKey(" \n"))
    }
}
