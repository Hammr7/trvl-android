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

    @Test
    fun removedFromContinueWatchingKeepsWatchedMarks() {
        val l = lib()
        val show = card(7, MediaType.SERIES)
        l.setWatched(episodeKey(7, 1, 1), true)
        for (ep in 2..3) {
            l.notePlaying(episodeKey(7, 1, ep), Playing(show, "nebula://e$ep", 1, ep))
            l.savePosition(episodeKey(7, 1, ep), 60_000, 600_000)
        }
        l.notePlaying(movieKey(7), Playing(card(7), "nebula://film"))
        l.savePosition(movieKey(7), 60_000, 600_000)
        l.removeFromWatching(show)
        assertEquals("the film with the same id stays", "nebula://film", lib().watching().single().playing.uri)
        assertTrue(l.isWatched(episodeKey(7, 1, 1)))
        l.removeFromWatching(card(7))
        assertTrue(lib().watching().isEmpty())
    }

    @Test
    fun aSeriesRemembersItsTracks() {
        val l = lib()
        l.saveSeriesTracks(7) { it.copy(audio = TrackTraits("ja", null)) }
        l.saveSeriesTracks(7) { it.copy(subtitle = TrackTraits("es", "Completos")) }
        assertEquals(SeriesTracks(TrackTraits("ja", null), TrackTraits("es", "Completos")), lib().seriesTracksFor(7))
        l.saveSeriesTracks(7) { it.copy(subtitle = null, subtitleOff = true) }
        assertEquals(SeriesTracks(TrackTraits("ja", null), null, true), lib().seriesTracksFor(7))
        assertNull(l.seriesTracksFor(8))
    }

    @Test
    fun softwareAudioIsPerTitle() {
        val film = card(7); val series = card(7, MediaType.SERIES)
        lib().saveSoftwareAudio(film, true)
        assertEquals(true, lib().softwareAudioFor(film))
        assertNull("same TMDB number, another title", lib().softwareAudioFor(series))
        lib().saveSoftwareAudio(film, null)
        assertNull(lib().softwareAudioFor(film))
    }

    @Test
    fun tracksMatchAcrossEpisodes() {
        val forced = TrackTraits("es", "Forzados", true)
        val full = TrackTraits("es", "Completos")
        val sdh = TrackTraits("es", "SDH")
        val tracks = listOf(forced, full, sdh, TrackTraits("en", "Full"), TrackTraits(null, "Fansub"))
        assertEquals("label first", 2, matchTrack(sdh, tracks))
        assertEquals("else the language", 1, matchTrack(TrackTraits("es", "Otro"), tracks))
        assertEquals("forced stays forced", 0, matchTrack(TrackTraits("es", null, true), tracks))
        assertNull("never full for forced", matchTrack(TrackTraits("en", null, true), tracks))
        assertNull("no such language", matchTrack(TrackTraits("fr", "Full"), tracks))
        assertEquals("no language: by label", 4, matchTrack(TrackTraits(null, "Fansub"), tracks))
        assertNull(matchTrack(TrackTraits(null, "Other"), tracks))
    }
}
