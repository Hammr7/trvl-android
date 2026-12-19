package com.trvl.app.player

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFitTest {
    private fun assertScale(x: Float, y: Float, actual: Pair<Float, Float>) {
        assertEquals(x, actual.first, 0.005f)
        assertEquals(y, actual.second, 0.005f)
    }

    @Test fun sameAspectOnlyCinemaChangesAnything() {
        // A 16:9 file on a 16:9 TV: fit, zoom and stretch are the same picture.
        assertScale(1f, 1f, videoScale(VideoFit.FIT, 1920, 1080, 1920, 1080))
        assertScale(1f, 1f, videoScale(VideoFit.ZOOM, 1920, 1080, 1920, 1080))
        assertScale(1f, 1f, videoScale(VideoFit.STRETCH, 1920, 1080, 1920, 1080))
        assertScale(1.344f, 1.344f, videoScale(VideoFit.CINEMA, 1920, 1080, 1920, 1080))
    }

    @Test fun wideFileOnTvZoomsToHeight() {
        // A real 2.39:1 file fitted on a 16:9 TV: zoom and cinema both fill the height.
        assertScale(1.328f, 1.328f, videoScale(VideoFit.ZOOM, 1920, 803, 1920, 1067))
        assertScale(1.328f, 1.328f, videoScale(VideoFit.CINEMA, 1920, 803, 1920, 1067))
        assertScale(1f, 1.328f, videoScale(VideoFit.STRETCH, 1920, 803, 1920, 1067))
    }

    @Test fun widePhoneLandscape() {
        // 16:9 file with baked bars on a 20:9 phone: fitted 1920×1080 inside 2400×1080.
        assertScale(1.25f, 1.25f, videoScale(VideoFit.ZOOM, 1920, 1080, 2400, 1080))
        assertScale(1.344f, 1.344f, videoScale(VideoFit.CINEMA, 1920, 1080, 2400, 1080))
    }

    @Test fun phonePortrait() {
        // 16:9 file across a 1080×2400 portrait screen.
        assertScale(3.95f, 3.95f, videoScale(VideoFit.ZOOM, 1080, 608, 1080, 2400))
        assertScale(1f, 1f, videoScale(VideoFit.FIT, 1080, 608, 1080, 2400))
    }

    @Test fun unknownSizeLeavesPicture() {
        assertScale(1f, 1f, videoScale(VideoFit.CINEMA, 0, 0, 1920, 1080))
    }
}
