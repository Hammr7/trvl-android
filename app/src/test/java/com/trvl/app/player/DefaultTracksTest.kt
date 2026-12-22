package com.trvl.app.player

import com.trvl.app.catalog.SourceInfo
import com.trvl.app.data.TrackTraits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DefaultTracksTest {
    private fun t(language: String?, label: String? = null, forced: Boolean = false) = TrackTraits(language, label, forced)
    private val prefs = TrackDefaults(audio = listOf("es", "en"), subtitles = listOf("es", "de"))

    @Test fun spanishIsSpainsUnlessTheFileSaysOtherwise() {
        fun of(tag: String?, label: String? = null) = SourceInfo.trackLanguage(tag, label)
        for (es in listOf(of("es"), of("spa"), of("es-ES"), of("spa", "Castellano"), of(null, "Castellano"), of("und", "Español 5.1"))) assertEquals("es", es)
        for (latin in listOf(of("es-419"), of("es-MX"), of("lat"), of("spa", "Latino"), of("es", "Spanish (Latin America)"), of("es", "Español LAT"))) assertEquals("es-419", latin)
        assertEquals("en", of("eng", "Latin subtitles burned in"))
        assertNull(of(null, "Audio por defecto"))
        assertNull(of("und"))
    }

    @Test fun audioFollowsTheOrder() {
        assertEquals(1, defaultAudio(listOf(t("en"), t("es")), prefs))
        assertEquals(0, defaultAudio(listOf(t("en"), t("es")), prefs.copy(audio = listOf("en", "es"))))
        assertEquals("a commentary is no answer", 1, defaultAudio(listOf(t("es", "Comentarios del director"), t("en")), prefs))
        assertEquals("Latin American is another language", 1, defaultAudio(listOf(t("es", "Latino"), t("en")), prefs))
        assertEquals(1, defaultAudio(listOf(t("es", "Latino"), t("es")), prefs))
    }

    @Test fun otherwiseTheOriginal() {
        val only = prefs.copy(audio = listOf("es"), original = "ja")
        assertEquals(1, defaultAudio(listOf(t("en"), t("ja")), only))
        assertNull(defaultAudio(listOf(t("en"), t("fr")), only))
        assertNull(defaultAudio(listOf(t("en"), t("ja")), only.copy(original = null)))
        assertEquals("nothing labelled: Spanish, as when picking the file", listOf("es", null), spoken(listOf(t(null), t("und"))))
    }

    @Test fun wantedAudioOnlyGetsItsForcedSubtitles() {
        val subs = listOf(t("es"), t("en", forced = true), t("es", forced = true))
        assertEquals(2, defaultSubtitle("es", subs, prefs))
        assertEquals(1, defaultSubtitle("en", subs, prefs))
        assertNull(defaultSubtitle("es", subs, prefs.copy(forced = false)))
        assertNull(defaultSubtitle("es", listOf(t("es")), prefs))
    }

    @Test fun otherAudioGetsFullSubtitlesByOrder() {
        assertEquals(2, defaultSubtitle("ja", listOf(t("de"), t("es", forced = true), t("es")), prefs))
        assertEquals("forced ones don't translate the film", 0, defaultSubtitle("ja", listOf(t("de"), t("es", forced = true)), prefs))
        assertEquals(1, defaultSubtitle("ja", listOf(t("es", "Español SDH"), t("es")), prefs))
        assertEquals(0, defaultSubtitle(null, listOf(t("es")), prefs))
        assertNull(defaultSubtitle("ja", listOf(t("fr")), prefs))
    }
}
