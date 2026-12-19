package com.trvl.app.player

import com.trvl.app.data.SubtitleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvOptionsTest {
    private fun props(style: SubtitleStyle, controls: Boolean = false) = mpvSubtitleProperties(style, controls, "Roboto").toMap()

    @Test fun defaultStyleMatchesExoPlayer() {
        val p = props(SubtitleStyle())
        // 720 scaled px × Media3's 0.0533 default fraction.
        assertEquals("38", p["sub-font-size"])
        assertEquals("1.00", p["sub-scale"])
        assertEquals("#FFFFFFFF", p["sub-color"])
        // Black at 50 %: alpha 127.
        assertEquals("#7F000000", p["sub-back-color"])
        assertEquals("background-box", p["sub-border-style"])
        assertEquals("0", p["sub-outline-size"])
        assertEquals("Roboto", p["sub-font"])
    }

    @Test fun sizeAndColoursFollowTheStyle() {
        val p = props(SubtitleStyle(size = 150, text = "yellow", textOpacity = 75, background = "blue", backgroundOpacity = 0))
        assertEquals("1.50", p["sub-scale"])
        assertEquals("#BFFFEB3B", p["sub-color"])
        assertEquals("#0042A5F5", p["sub-back-color"])
    }

    @Test fun assKeepsItsStylesButTakesTheSize() {
        assertEquals("scale", props(SubtitleStyle())["sub-ass-override"])
    }

    @Test fun subtitlesRiseAboveTheControls() {
        assertEquals("58", props(SubtitleStyle())["sub-margin-y"])
        assertEquals("216", props(SubtitleStyle(), controls = true)["sub-margin-y"])
    }

    @Test fun fitModes() {
        assertEquals(mapOf("keepaspect" to "yes", "panscan" to "0.0", "video-zoom" to "0"), mpvFitProperties(VideoFit.FIT).toMap())
        assertEquals("1.0", mpvFitProperties(VideoFit.ZOOM).toMap()["panscan"])
        assertEquals("no", mpvFitProperties(VideoFit.STRETCH).toMap()["keepaspect"])
        // 2^0.4269 = 1.344: the same scale as ExoPlayer's Cinema on a 16:9 screen.
        assertEquals("0.4269", mpvFitProperties(VideoFit.CINEMA).toMap()["video-zoom"])
    }

    @Test fun codecsMapToMedia3Mimes() {
        assertEquals("audio/eac3", mpvCodecMime("audio", "eac3"))
        assertEquals("audio/true-hd", mpvCodecMime("audio", "truehd"))
        assertEquals("audio/vnd.dts", mpvCodecMime("audio", "dts", "DTS"))
        assertEquals("audio/vnd.dts.hd", mpvCodecMime("audio", "dts", "DTS-HD MA"))
        assertEquals("video/hevc", mpvCodecMime("video", "hevc"))
        assertEquals("text/x-ssa", mpvCodecMime("sub", "ass"))
        assertEquals("application/pgs", mpvCodecMime("sub", "hdmv_pgs_subtitle"))
        assertNull(mpvCodecMime("audio", null))
    }

    @Test fun spdifListsOnlyWhatTheOutputTakes() {
        assertEquals("ac3,eac3", mpvSpdif { it == "ac3" || it == "eac3" })
        assertEquals("", mpvSpdif { false })
    }

    @Test fun onlyHttpReachesMpv() {
        assertTrue(isPlayableUrl("https://cdn.example/v.mkv"))
        assertTrue(isPlayableUrl("http://cdn.example/v.mkv"))
        assertFalse(isPlayableUrl("file:///sdcard/x.mkv"))
        assertFalse(isPlayableUrl("concat:a|b"))
    }

    @Test fun fontsFallBackToRoboto() {
        val present = listOf("Roboto-Regular.ttf", "NotoSerif-Regular.ttf", "CutiveMono.ttf", "Other.ttf")
        assertEquals(setOf("Roboto-Regular.ttf", "NotoSerif-Regular.ttf", "CutiveMono.ttf"), MpvFonts.pick(present))
        val linked = MpvFonts.pick(present).toList()
        assertEquals("Noto Serif", MpvFonts.family("serif", linked))
        assertEquals("Cutive Mono", MpvFonts.family("mono", linked))
        assertEquals("Roboto", MpvFonts.family("casual", linked))
        assertEquals("Roboto", MpvFonts.family("unknown", linked))
    }

    @Test fun engineFallsBackOnceBeforeStartingOnly() {
        assertEquals(EngineKind.MPV, fallbackEngine(EngineKind.EXO, everReady = false, alreadyFellBack = false, linkFailure = false))
        assertEquals(EngineKind.EXO, fallbackEngine(EngineKind.MPV, everReady = false, alreadyFellBack = false, linkFailure = false))
        assertNull(fallbackEngine(EngineKind.EXO, everReady = true, alreadyFellBack = false, linkFailure = false))
        assertNull(fallbackEngine(EngineKind.EXO, everReady = false, alreadyFellBack = true, linkFailure = false))
        assertNull(fallbackEngine(EngineKind.EXO, everReady = false, alreadyFellBack = false, linkFailure = true))
    }

    @Test fun mpvTracksBecomeMedia3Tracks() {
        val tracks = MpvPlayer.mediaTracks(listOf(
            MpvTrack(1, "audio", 2, "spa", "Castellano", "eac3", null, true, false, true, 6, 48000, null, null, null),
            MpvTrack(3, "sub", 4, "eng", null, "ass", null, false, true, false, null, null, null, null, null),
            MpvTrack(9, "unknown", null, null, null, null, null, false, false, false, null, null, null, null, null),
        ))
        assertEquals(2, tracks.groups.size)
        val audio = tracks.groups[0]
        assertEquals("mpv:audio:1", audio.mediaTrackGroup.id)
        assertEquals("2", audio.getTrackFormat(0).id)
        assertEquals(6, audio.getTrackFormat(0).channelCount)
        assertTrue(audio.isTrackSelected(0))
        assertEquals("mpv:sub:3", tracks.groups[1].mediaTrackGroup.id)
        assertFalse(tracks.groups[1].isSelected)
    }
}
