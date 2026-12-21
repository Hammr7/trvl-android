package com.trvl.app.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteRequestTest {
    @Test
    fun onlyRequestsOfAKnownAndSmallSizeAreRead() {
        assertTrue(bodySizeOk("0"))
        assertTrue(bodySizeOk("$MAX_BODY_BYTES"))
        for (bad in listOf(null, "", "abc", "-1", "${MAX_BODY_BYTES + 1}", "99999999999999999999")) assertFalse("$bad", bodySizeOk(bad))
    }

    @Test
    fun aMalformedRequestIsRefusedWithoutRepeatingIt() {
        val e = assertThrows(SettingsRejected::class.java) { parseSettings("""{"tmdb": {"key": "my-secret" oops""") }
        assertFalse(e.message!!.contains("my-secret"))
        assertEquals("no cause to log either", null, e.cause)
    }

    @Test
    fun sectionsMustBeObjects() {
        assertThrows(SettingsRejected::class.java) { parseSettings("""{"provider": "x"}""") }
        assertThrows(SettingsRejected::class.java) { parseSettings(null) }
        assertEquals("ñ", parseSettings("""{"tmdb": {"key": "ñ"}}""").getJSONObject("tmdb").getString("key"))
    }
}
