package com.trvl.app.data

import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.Quality
import com.trvl.app.catalog.TitleCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private var stored: String? = null
    private fun lib(json: String? = stored) = Library(json) { stored = it }

    private fun card(tmdb: Long, type: MediaType = MediaType.MOVIE) =
        TitleCard(0, tmdb, type, "T$tmdb", 2020, "/p.jpg", null, 7.5, Quality.UHD, true)

    @Test
    fun resumeThenWatched() {
        val l = lib()
        l.notePlaying(movieKey(1), Playing(card(1), "nebula://a"))
        l.savePosition(movieKey(1), 10_000, 100_000)
        assertNull("too early to resume", l.resumePoint(movieKey(1)))
        l.savePosition(movieKey(1), 40_000, 100_000)
        assertEquals(0.4f, l.resumePoint(movieKey(1))!!.fraction)
        assertEquals("nebula://a", l.watching().single().playing.uri)
        l.savePosition(movieKey(1), 95_000, 100_000)
        assertTrue(l.isWatched(movieKey(1)))
        assertTrue(l.watching().isEmpty())
    }

    @Test
    fun aSeriesShowsOnlyItsLatestEpisode() {
        val l = lib()
        val show = card(7, MediaType.SERIES)
        for (ep in 1..2) {
            l.notePlaying(episodeKey(7, 1, ep), Playing(show, "nebula://e$ep", 1, ep))
            l.savePosition(episodeKey(7, 1, ep), 60_000, 0)
            Thread.sleep(2)
        }
        assertEquals(2, l.watching().single().playing.episode)
        l.setWatched(episodeKey(7, 1, 1), true)
        assertEquals(setOf(1 to 1), l.watchedEpisodes(7))
    }

    @Test
    fun everythingSurvivesARestart() {
        val l = lib()
        l.notePlaying(episodeKey(7, 2, 3), Playing(card(7, MediaType.SERIES), "nebula://x", 2, 3))
        l.savePosition(episodeKey(7, 2, 3), 60_000, 600_000)
        l.setInMyList(card(1), true)
        l.saveTracks("nebula://x", audio = "2")
        l.saveTracks("nebula://x", subtitle = "off")
        l.saveTracks("nebula://x", subtitleDelayMs = -300)

        val again = lib()
        val w = again.watching().single()
        assertEquals(Playing(card(7, MediaType.SERIES), "nebula://x", 2, 3), w.playing)
        assertEquals(ResumePoint(60_000, 600_000), w.point)
        assertEquals(listOf(card(1)), again.myList())
        assertTrue(again.inMyList(MediaType.MOVIE, 1))
        assertFalse(again.inMyList(MediaType.SERIES, 1))
        assertEquals(TrackPick("2", "off", -300), again.tracksFor("nebula://x"))
    }

    @Test
    fun aFinishedEpisodeLeavesTheNextOneInContinueWatching() {
        val l = lib()
        val show = card(7, MediaType.SERIES)
        l.notePlaying(episodeKey(7, 1, 1), Playing(show, "nebula://e1", 1, 1))
        l.savePosition(episodeKey(7, 1, 1), 95_000, 100_000)
        l.upNext(episodeKey(7, 1, 2), Playing(show, "nebula://e2", 1, 2))
        assertEquals(2, l.watching().single().playing.episode)
        assertNull("starts from the beginning", l.resumePoint(episodeKey(7, 1, 2)))
        assertEquals(2, lib().watching().single().playing.episode)
        // A real resume point is never replaced.
        l.savePosition(episodeKey(7, 1, 2), 60_000, 100_000)
        l.upNext(episodeKey(7, 1, 2), Playing(show, "nebula://e2", 1, 2))
        assertEquals(60_000L, l.resumePoint(episodeKey(7, 1, 2))!!.positionMs)
    }

    @Test
    fun aWholeSeriesIsMarkedWatchedAndBack() {
        val l = lib()
        val show = card(7, MediaType.SERIES)
        val all = listOf(1 to 1, 1 to 2, 2 to 1)
        l.notePlaying(episodeKey(7, 1, 2), Playing(show, "nebula://e2", 1, 2))
        l.savePosition(episodeKey(7, 1, 2), 60_000, 100_000)
        assertFalse(l.isSeriesWatched(7, all))
        l.setSeriesWatched(7, all, true)
        assertTrue(l.isSeriesWatched(7, all))
        assertTrue("out of Continue watching", l.watching().isEmpty())
        l.setSeriesWatched(7, all, false)
        assertTrue(l.watchedEpisodes(7).isEmpty())
        assertFalse(l.isSeriesWatched(7, emptyList()))
    }

    @Test
    fun badDataStartsEmpty() {
        assertTrue(lib("not json").myList().isEmpty())
        assertTrue(lib("""{"myList":[{"card":{"tmdbId":-1}}],"resume":{"m:1":{"updated":"x"}}}""").watching().isEmpty())
    }
}
