package com.trvl.app.data

import com.trvl.app.debrid.DebridException
import com.trvl.app.usenet.NntpException
import com.trvl.app.usenet.NntpLoginRefused
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceCheckTest {
    /** The answers the services gave to a made-up key (2026-12-23): only these keep a key from being saved. */
    @Test fun aRefusedKeyIsToldFromEverythingElse() {
        for (e in listOf(DebridException("AUTH_BAD_APIKEY", null), DebridException("AUTH_MISSING_APIKEY", null), DebridException("BAD_TOKEN", null), DebridException("NO_AUTH", null), NntpLoginRefused())) {
            assertEquals("$e", ServiceCheck.REFUSED, ServiceChecks.of { throw e })
        }
        for (e in listOf(DebridException("NETWORK", "SocketTimeoutException"), DebridException("HTTP_503", null), NntpException("busy"), IOException(), IllegalArgumentException())) {
            assertEquals("$e", ServiceCheck.UNKNOWN, ServiceChecks.of { throw e })
        }
    }

    @Test fun httpStatus() {
        assertEquals(ServiceCheck.OK, ServiceChecks.ofStatus(200))
        for (s in listOf(401, 403)) assertEquals(ServiceCheck.REFUSED, ServiceChecks.ofStatus(s))
        for (s in listOf(302, 404, 429, 500, 503)) assertEquals("$s", ServiceCheck.UNKNOWN, ServiceChecks.ofStatus(s))
    }
}
