package com.trvl.app.player

import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.Quality
import com.trvl.app.catalog.TitleCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerSessionTest {
    private val card = TitleCard(1, 2, MediaType.SERIES, "Dark", 2017, "/p.jpg", "/b.jpg", null, Quality.FHD, false)
    private val secret = "https://cdn.example/dl/token123/file.mkv"

    @Test fun episodeShowsSeriesAndNumber() {
        val info = sessionInfo(PlayRequest(card, secret, season = 1, episode = 3))
        assertEquals(SessionInfo("Dark", "S01E03", "https://image.tmdb.org/t/p/w1280/b.jpg"), info)
    }

    @Test fun filmShowsYearAndFallsBackToPoster() {
        val info = sessionInfo(PlayRequest(card.copy(type = MediaType.MOVIE, backdropPath = null), secret))
        assertEquals(SessionInfo("Dark", "2017", "https://image.tmdb.org/t/p/w500/p.jpg"), info)
    }

    @Test fun untrustedImagePathsAndTheFileUrlNeverLeak() {
        val info = sessionInfo(PlayRequest(card.copy(backdropPath = "https://evil/x.jpg", posterPath = null, year = null), secret))
        assertNull(info.artworkUrl)
        assertNull(info.subtitle)
        assertFalse(info.toString().contains("token123"))
    }
}
