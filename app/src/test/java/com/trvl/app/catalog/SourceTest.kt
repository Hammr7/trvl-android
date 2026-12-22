package com.trvl.app.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceTest {
    @Test
    fun languagesAreNormalised() {
        assertEquals(listOf("es"), SourceInfo.languages("esp"))
        assertEquals(listOf("es", "en"), SourceInfo.languages("spa, eng"))
        assertEquals(listOf("es"), SourceInfo.languages("spa AAC"))
        assertEquals(emptyList<String>(), SourceInfo.languages("mp2"))
        val probe = """{"audio":[{"lang":"eng","codec":"eac3","channels":6},{"lang":"spa"}],"video":{"codec":"HEVC"}}"""
        assertEquals("mediainfo wins over the audio text", listOf("en", "es"), SourceInfo.languages("spa", probe))
        assertEquals(6, SourceInfo.probe(probe)!!.channels)
        assertEquals("hevc", SourceInfo.probe(probe)!!.videoCodec)
        assertNull(SourceInfo.probe(probe)!!.fps)
        assertEquals(23.976, SourceInfo.probe("""{"video":{"fps":23.976}}""")!!.fps!!, 0.0)
        assertNull(SourceInfo.probe("""{"video":{"fps":"?"}}"""))
        assertNull(SourceInfo.probe("{}")?.channels)
        assertNull(SourceInfo.probe("not json"))
    }

    @Test
    fun codecsArePrettified() {
        assertEquals(listOf("DTS-HD MA", "DD"), SourceInfo.audioCodecs("DTSHD-MA,AC3"))
        assertEquals(listOf("TrueHD Atmos"), SourceInfo.audioCodecs("TrueHD Atmos"))
        assertEquals(listOf("AAC", "MP3", "FLAC"), SourceInfo.audioCodecs("aac,mp3,flac,opus"))
        assertEquals(emptyList<String>(), SourceInfo.audioCodecs(""))
    }

    @Test
    fun qualityParsing() {
        assertEquals(Quality.UHD, Quality.of("4K"))
        assertEquals(Quality.HD, Quality.of("HD"))
        assertEquals(Quality.UNKNOWN, Quality.of(""))
        assertEquals(Quality.FHD, Quality.of("1080p WEB-DL"))
        assertEquals(Quality.UHD, Quality.of("2160p HDR"))
        assertEquals(Quality.UHD, Quality.of("UHD"))
        assertEquals(Quality.FHD, Quality.of("FullHD"))
        assertEquals(Quality.HD, Quality.of("720p"))
        assertEquals(Quality.SD, Quality.of("DVDRip 480p"))
        assertEquals(Quality.UNKNOWN, Quality.of("WEB-DL"))
    }

    private fun src(id: Long, q: Quality, langs: List<String> = listOf("es"), hdr: Boolean = false, atmos: Boolean = false,
                    remux: Boolean = false, size: Long = 1) =
        Source(id, "nebula://$id", q, hdr, remux, langs, emptyList(), atmos, size)

    private fun best(vararg s: Source, prefs: PlaybackPrefs = PlaybackPrefs(), caps: DeviceCaps = DeviceCaps()) =
        SourcePicker.best(s.toList(), prefs, caps)!!.linkId

    @Test
    fun languageComesFirst() {
        assertEquals(2L, best(src(1, Quality.UHD, listOf("en")), src(2, Quality.HD)))
        assertEquals("unknown beats a known other language", 2L, best(src(1, Quality.UHD, listOf("en")), src(2, Quality.HD, emptyList())))
    }

    @Test
    fun anUnlabelledFileCountsAsSpanish() {
        assertEquals("4K without a language beats a labelled 1080p", 1L, best(src(1, Quality.UHD, emptyList()), src(2, Quality.FHD)))
        assertEquals("the labelled one wins at the same resolution", 2L, best(src(1, Quality.UHD, emptyList()), src(2, Quality.UHD)))
        val english = PlaybackPrefs(combos = listOf(TrackCombo("en"), TrackCombo("es")))
        assertEquals(2L, best(src(1, Quality.UHD, emptyList()), src(2, Quality.FHD, listOf("en")), prefs = english))
    }

    @Test
    fun aJapaneseTitlePicksItsJapaneseFileButADubDoesNot() {
        val anime = PlaybackPrefs(combos = listOf(TrackCombo("ja", onlyOriginal = true, subtitles = "es"), TrackCombo("es")), original = "ja")
        val dual = src(1, Quality.FHD, listOf("ja", "es"))
        val dubbed = src(2, Quality.UHD)
        assertEquals(1L, best(dubbed, dual, prefs = anime))
        assertEquals("made in English", 2L, best(dubbed, dual, prefs = anime.copy(original = "en")))
        assertEquals("nobody knows", 2L, best(dubbed, dual, prefs = anime.copy(original = null)))
        val read = dual.copy(subtitles = listOf("en"))
        assertEquals("read, and without the subtitles", 2L, best(dubbed, read, prefs = anime))
    }

    @Test
    fun qualityIsCappedByDeviceAndUser() {
        assertEquals(1L, best(src(1, Quality.UHD), src(2, Quality.FHD)))
        assertEquals(2L, best(src(1, Quality.UHD), src(2, Quality.FHD), caps = DeviceCaps(maxQuality = Quality.FHD)))
        assertEquals(2L, best(src(1, Quality.UHD), src(2, Quality.FHD), prefs = PlaybackPrefs(maxQuality = Quality.FHD)))
        assertEquals("over cap still plays when it is all there is", 1L, best(src(1, Quality.UHD), caps = DeviceCaps(maxQuality = Quality.HD)))
    }

    @Test
    fun hdrFollowsTheScreenThenAtmosRemuxSize() {
        assertEquals(2L, best(src(1, Quality.UHD, hdr = true), src(2, Quality.UHD)))
        assertEquals(1L, best(src(1, Quality.UHD, hdr = true), src(2, Quality.UHD), caps = DeviceCaps(hdr = true)))
        assertEquals(2L, best(src(1, Quality.UHD), src(2, Quality.UHD, atmos = true)))
        assertEquals(2L, best(src(1, Quality.UHD, size = 9), src(2, Quality.UHD, remux = true)))
        assertEquals(1L, best(src(1, Quality.UHD, size = 9), src(2, Quality.UHD, size = 3)))
    }
}
