package com.trvl.app.nebula

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class BootTest {
    private fun refused(json: String) {
        try {
            Boot.parse(JSONObject(json))
            fail("accepted $json")
        } catch (e: NebulaException) {
            assertEquals(NebulaError.BAD_CONFIG, e.error)
        }
    }

    @Test
    fun roundTripsThroughJson() {
        val b = Boot("0011223344556677", listOf("https://a.test/"), emptyList(), "J2XGBJQNSZTOURA32O5S")
        assertEquals(b, Boot.parse(b.toJson()))
    }

    @Test
    fun handTypedCodeIsNormalised() {
        val b = Boot.parse(JSONObject("""{"f":"0011223344556677","m":["https://a.test/"],"c":"j2xg-bjqn-szto-ura3-2o5s"}"""))
        assertEquals("J2XGBJQNSZTOURA32O5S", b.code)
    }

    @Test
    fun invalidDocumentsAreRefused() {
        refused("""{"m":["https://a.test/"],"ku":["https://k.test/"]}""")
        refused("""{"f":"xyz","m":["https://a.test/"],"ku":["https://k.test/"]}""")
        refused("""{"f":"0011223344556677","m":[],"ku":["https://k.test/"]}""")
        refused("""{"f":"0011223344556677","m":["http://a.test/"],"ku":["https://k.test/"]}""")
        refused("""{"f":"0011223344556677","m":["https://a.test/"],"ku":["http://k.test/"]}""")
        refused("""{"f":"0011223344556677","m":["https://a.test/"]}""")
        refused("""{"f":"0011223344556677","m":["https://a.test/"],"c":"TOO-SHORT"}""")
    }
}
