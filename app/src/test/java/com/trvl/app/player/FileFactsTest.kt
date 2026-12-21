package com.trvl.app.player

import androidx.media3.common.MimeTypes
import com.trvl.app.catalog.AudioTrack
import com.trvl.app.catalog.byLanguage
import com.trvl.app.catalog.Quality
import com.trvl.app.catalog.Source
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FileFactsTest {
    private val facts = FileFacts(Quality.UHD, "DV 8", listOf("TrueHD 7.1", "DD 5.1"), listOf("es", "en"), listOf("es"), playable = false,
        tracks = listOf(AudioTrack("en", "TrueHD 7.1"), AudioTrack("es", "DD 5.1"), AudioTrack("en", "DD 5.1"), AudioTrack("en", "DD 5.1"), AudioTrack(null, "AAC 2.0")))
    private val listed = Source(1, "nebula://1", Quality.FHD, false, true, listOf("fr"), listOf("DTS"), true, 5)

    @Test fun survivesStorage() {
        for (f in listOf(facts, facts.copy(hdr = null, playable = true), facts.copy(tracks = null))) assertEquals(f, FileFacts.parse(JSONObject(f.toJson().toString())))
    }

    @Test fun theHeaderWinsOverTheCatalog() {
        val s = facts.applyTo(listed)
        assertEquals(Quality.UHD, s.quality)
        assertEquals("DV 8", s.hdrFormat)
        assertEquals(facts.audio, s.audioCodecs)
        assertFalse(s.playable)
        assertEquals(listOf("fr"), facts.copy(languages = emptyList()).applyTo(listed).languages)
    }

    @Test fun audioIsGroupedByLanguage() {
        assertEquals(
            listOf("en" to listOf("TrueHD 7.1", "DD 5.1"), "es" to listOf("DD 5.1"), null to listOf("AAC 2.0")),
            facts.applyTo(listed).audioTracks.byLanguage().toList(),
        )
    }

    @Test fun names() {
        assertEquals("DD+ Atmos 5.1", audioName(MimeTypes.AUDIO_E_AC3_JOC, 6))
        assertEquals("DTS", audioName(MimeTypes.AUDIO_DTS, -1))
        assertEquals(Quality.UHD, qualityOf(3840, 1600))
        assertEquals(Quality.FHD, qualityOf(1920, 800))
        assertEquals(Quality.UNKNOWN, qualityOf(-1, -1))
    }
}
