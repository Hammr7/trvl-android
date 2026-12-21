package com.trvl.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameRateTest {
    private val film = 24 / 1.001

    private fun uhd(id: Int, hz: Double) = ScreenMode(id, 3840, 2160, hz)
    private val at60 = uhd(1, 60.0)
    private val tv = listOf(at60, uhd(2, 59.94006), uhd(3, 50.0), uhd(4, 30.0), uhd(5, 29.97003), uhd(6, 25.0), uhd(7, 24.0), uhd(8, 23.976025))

    @Test
    fun ratesSnapToTheStandardOnes() {
        assertEquals(film, standardFrameRate(23.976)!!, 1e-9)
        assertEquals(film, standardFrameRate(23.98)!!, 1e-9)
        assertEquals("MKV's DefaultDuration", film, standardFrameRate(1e9 / 41_708_333)!!, 1e-9)
        assertEquals(24.0, standardFrameRate(24.0)!!, 0.0)
        assertEquals(30 / 1.001, standardFrameRate(29.97)!!, 1e-9)
        assertEquals(60 / 1.001, standardFrameRate(59.94)!!, 1e-9)
        for (odd in listOf(null, 0.0, -24.0, 12.0, 23.5, 24.5, 1000.0, Double.NaN, Double.POSITIVE_INFINITY)) assertNull("$odd", standardFrameRate(odd))
    }

    @Test
    fun exactRateFirst() {
        assertEquals("23.976 is not 24", 8, modeFor(film, at60, tv)!!.id)
        assertEquals(7, modeFor(24.0, at60, tv)!!.id)
        assertEquals(6, modeFor(25.0, at60, tv)!!.id)
    }

    @Test
    fun thenTheLowestMultiple() {
        assertEquals(3, modeFor(25.0, at60, listOf(at60, uhd(3, 50.0), uhd(9, 100.0)))!!.id)
        assertEquals(2, modeFor(30 / 1.001, at60, listOf(at60, uhd(2, 59.94006)))!!.id)
        assertEquals(9, modeFor(film, at60, listOf(at60, uhd(7, 24.0), uhd(9, 119.88012), uhd(10, 120.0)))!!.id)
    }

    @Test
    fun aRateThatAlreadyFitsStays() {
        assertEquals(1, modeFor(30.0, at60, tv)!!.id)
        assertEquals(1, modeFor(60.0, at60, tv)!!.id)
        assertEquals("next episode at the same rate", 8, modeFor(film, tv[7], tv)!!.id)
    }

    @Test
    fun nothingFitsOrOnlyAtAnotherResolution() {
        assertNull(modeFor(film, at60, listOf(at60, uhd(3, 50.0))))
        assertNull("24 Hz would drift", modeFor(film, at60, listOf(at60, uhd(7, 24.0))))
        assertNull(modeFor(film, at60, listOf(at60, ScreenMode(20, 1920, 1080, 23.976025))))
    }

    @Test
    fun fullHdVideoGoesOutAtFullHd() {
        val hd60 = ScreenMode(20, 1920, 1080, 60.0)
        val hdFilm = ScreenMode(21, 1920, 1080, 23.976025)
        val modes = tv + hd60 + hdFilm
        assertEquals("rate unknown or not matched", hd60, sizedMode(true, at60, at60, modes))
        assertEquals("both in one switch", hdFilm, modeFor(film, sizedMode(true, at60, at60, modes), modes))
        assertEquals("next episode, the same", hdFilm, modeFor(film, sizedMode(true, hdFilm, at60, modes), modes))
        assertEquals("then a 4K one", 8, modeFor(film, sizedMode(false, hdFilm, at60, modes), modes)!!.id)
        assertEquals("4K stays", at60, sizedMode(false, at60, at60, modes))
        assertEquals("no such mode", at60, sizedMode(true, at60, at60, tv))
        val hdOnly = ScreenMode(30, 1280, 720, 60.0)
        assertEquals("never raised", hdOnly, sizedMode(true, hdOnly, hdOnly, modes + hdOnly))
    }

    /** Times as MKV stores them (whole milliseconds), in decoding order: each P frame before its two B frames. */
    private fun mkvTimes(fps: Double, frames: Int) =
        (0 until frames).map { if (it % 3 == 0) it else if (it % 3 == 1) it + 1 else it - 1 }.map { Math.round(it * 1000 / fps) * 1000 }

    @Test
    fun rateFromFrameTimes() {
        for (fps in listOf(film, 24.0, 25.0, 30 / 1.001, 30.0, 50.0, 60 / 1.001, 60.0)) {
            assertEquals(fps, frameRateOf(mkvTimes(fps, (fps * 4.5).toInt()))!!, 1e-9)
        }
        assertNull("too little to tell 23.976 from 24", frameRateOf(mkvTimes(film, 40)))
        assertNull(frameRateOf(emptyList()))
        assertNull("variable", frameRateOf((0 until 120).runningFold(0L) { t, i -> t + if (i % 5 == 0) 80_000 else 33_000 }))
    }
}
