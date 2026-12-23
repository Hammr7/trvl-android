package com.trvl.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogoKindTest {
    private val default = LogoKind.entries

    /** Home Alone: a Mexican logo with more votes put "Mi pobre angelito" on the page of "Solo en casa". */
    @Test fun spainGoesBeforeLatinAmericaWhateverTheVotes() {
        val logos = logosByKind(listOf(Logo("mx", "es", "MX", 3.3), Logo("es2", "es", "ES", 1.8), Logo("es1", "es", "ES", 2.3), Logo("en", "en", "US", 5.0)), "en")
        assertEquals("es1", LogoKind.pick(logos, default))
        assertEquals("mx", LogoKind.pick(logos, listOf(LogoKind.LATIN_AMERICA) + (default - LogoKind.LATIN_AMERICA)))
    }

    @Test fun theOriginalComesNext() {
        assertEquals("ja", LogoKind.pick(logosByKind(listOf(Logo("mx", "es", "MX", 9.0), Logo("en", "en", null, 9.0), Logo("ja", "ja", "JP", 0.0)), "ja"), default))
        assertEquals("a logo without language counts as original", "any", LogoKind.pick(logosByKind(listOf(Logo("any", null, null, 0.0), Logo("en", "en", null, 9.0)), "ja"), default))
        assertEquals("a Mexican film's own logo", "mx", logosByKind(listOf(Logo("mx", "es", "MX", 0.0)), "es")[LogoKind.ORIGINAL])
    }

    @Test fun nothingAfterTheTextIsUsed() {
        val logos = logosByKind(listOf(Logo("en", "en", null, 1.0)), "ja")
        assertEquals("en", LogoKind.pick(logos, default))
        assertNull(LogoKind.pick(logos, listOf(LogoKind.SPAIN, LogoKind.TEXT, LogoKind.ENGLISH, LogoKind.ORIGINAL, LogoKind.LATIN_AMERICA)))
        assertNull(LogoKind.pick(emptyMap(), default))
    }

    @Test fun anOrderHasEveryKindOnce() {
        assertEquals(default.reversed(), LogoKind.parse(default.reversed().map { it.name }))
        assertNull(LogoKind.parse(listOf("SPAIN")))
        assertNull(LogoKind.parse(listOf("SPAIN", "SPAIN", "ORIGINAL", "ENGLISH", "TEXT")))
        assertNull(LogoKind.parse(default.map { it.name } + "OTHER"))
    }
}
