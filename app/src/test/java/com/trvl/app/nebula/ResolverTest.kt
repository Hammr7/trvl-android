package com.trvl.app.nebula

import com.trvl.app.net.HttpResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class ResolverTest {
    private var lastUrl = ""
    private var lastHeaders: Map<String, String> = emptyMap()
    private var reply: () -> HttpResult = { HttpResult(200, """{"url":"https://cdn.test/v.mkv","filename":"v.mkv"}""".toByteArray()) }

    private fun resolver(config: ResolverConfig) = NebulaResolver(
        config, ownUserAgent = "trvl-android/0.1.0",
        get = { url, headers -> lastUrl = url; lastHeaders = headers; reply() },
        clockSeconds = { 1_797_364_905 }, language = { "es-ES" },
    )

    private val configured = ResolverConfig(baseUrl = "https://resolver.test/")

    private fun expect(error: ResolveError, config: ResolverConfig = configured, uri: String = "nebula://abc123") {
        try {
            resolver(config).resolve(uri)
            fail("expected $error")
        } catch (e: ResolveException) {
            assertEquals(e.message, error, e.error)
        }
    }

    @Test
    fun emptyByDefaultSoNothingIsSent() {
        expect(ResolveError.NOT_CONFIGURED, ResolverConfig())
        assertEquals("", lastUrl)
    }

    @Test
    fun resolverUrlMustBeHttps() = expect(ResolveError.NOT_CONFIGURED, ResolverConfig(baseUrl = "http://resolver.test"))

    @Test
    fun resolvesAndSendsOnlyOwnIdentityByDefault() {
        val link = resolver(configured).resolve("nebula://abc123/")
        assertEquals("https://cdn.test/v.mkv", link.url)
        assertEquals("v.mkv", link.filename)
        assertEquals("https://resolver.test/api/v1/public/resolve/abc123", lastUrl)
        assertEquals("trvl-android/0.1.0", lastHeaders["User-Agent"])
        assertEquals("es-ES", lastHeaders["Accept-Language"])
        for (h in listOf("X-Nebula-Client", "X-Nebula-Version", "X-Nebula-Ts", "X-Nebula-Sig")) assertFalse(h, h in lastHeaders)
    }

    @Test
    fun configuredIdentityAndSignatureAreSent() {
        val cfg = configured.copy(userAgent = "SomeClient/1.0", client = "c", version = "9", secret = "s3cret")
        resolver(cfg).resolve("nebula://abc123")
        assertEquals("SomeClient/1.0", lastHeaders["User-Agent"])
        assertEquals("c", lastHeaders["X-Nebula-Client"])
        assertEquals("9", lastHeaders["X-Nebula-Version"])
        assertEquals("1797364905", lastHeaders["X-Nebula-Ts"])
        // Independent computation of hex(HMAC-SHA256(secret, "ts:id")).
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec("s3cret".toByteArray(), "HmacSHA256")) }
        val want = mac.doFinal("1797364905:abc123".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(want, lastHeaders["X-Nebula-Sig"])
    }

    @Test
    fun theSecretNeverAppearsInToString() {
        val s = configured.copy(secret = "s3cret").toString()
        assertFalse(s.contains("s3cret"))
        assertTrue(s.contains("<set>"))
    }

    @Test
    fun plainHttpLinksAreAcceptedForThePlayer() {
        reply = { HttpResult(200, """{"url":"http://host.test/v.mkv"}""".toByteArray()) }
        assertEquals("http://host.test/v.mkv", resolver(configured).resolve("nebula://x").url)
    }

    @Test
    fun unusableSuccessResponsesAreRefused() {
        for (body in listOf("""{"filename":"a"}""", """{"url":"javascript:alert(1)"}""", """{"url":"file:///etc/passwd"}""", "not json")) {
            reply = { HttpResult(200, body.toByteArray()) }
            expect(ResolveError.BAD_RESPONSE)
        }
    }

    @Test
    fun httpErrorsMapToReasonsWithTheServerMessage() {
        val cases = mapOf(404 to ResolveError.NOT_AVAILABLE, 429 to ResolveError.RATE_LIMITED, 403 to ResolveError.REJECTED,
            401 to ResolveError.REJECTED, 500 to ResolveError.SERVER)
        for ((status, error) in cases) {
            reply = { HttpResult(status, """{"error":"limite de desbloqueos"}""".toByteArray()) }
            try {
                resolver(configured).resolve("nebula://x")
                fail("$status")
            } catch (e: ResolveException) {
                assertEquals(error, e.error)
                assertEquals("limite de desbloqueos", e.serverMessage)
            }
        }
        reply = { HttpResult(502, ByteArray(0)) }
        try {
            resolver(configured).resolve("nebula://x")
        } catch (e: ResolveException) {
            assertEquals("HTTP 502", e.serverMessage)
        }
    }

    @Test
    fun networkFailureIsReported() {
        reply = { throw IOException("timeout") }
        expect(ResolveError.NETWORK)
    }

    @Test
    fun linksThatCouldBendTheRequestPathAreRefused() {
        for (bad in listOf("nebula://", "nebula://a/b", "nebula://../admin", "nebula://..", "nebula://a?x=1", "nebula://a#f",
            "nebula://a%2Fb", "magnet:?xt=urn", "https://x.test/a")) {
            expect(ResolveError.BAD_LINK, uri = bad)
        }
        assertEquals("abc-1_2.3~", NebulaResolver.publicId("nebula://abc-1_2.3~"))
        assertNull(NebulaResolver.publicId("nebula:/abc"))
    }
}
