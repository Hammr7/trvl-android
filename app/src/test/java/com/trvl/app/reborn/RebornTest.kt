package com.trvl.app.reborn

import com.trvl.app.catalog.*
import com.trvl.app.usenet.NzbFile
import org.junit.Assert.*
import org.junit.Test

class RebornTest {
    @Test fun bases() {
        assertTrue(validBase("https://example.org/api"))
        listOf("http://example.org", "https://user@example.org", "https://example.org/#token",
            "https://example.org/?key=x", "https://example.org/../a").forEach { assertFalse(validBase(it)) }
    }

    @Test fun newznab() {
        val data = """<rss xmlns:n="urn:newznab"><channel><item><guid>abc</guid><title>Fixture</title>
            <n:attr name="category" value="5040"/><n:attr name="metasource" value="tmdb"/>
            <n:attr name="tmdbid" value="42"/><n:attr name="resolution" value="2160p"/>
            <n:attr name="language" value="eng,spa"/><n:attr name="season" value="S03"/>
            <n:attr name="episode" value="E11"/></item><item><guid>../bad</guid></item></channel></rss>"""
        val r = releases(data.toByteArray()).single()
        assertEquals(42L, r.tmdb)
        assertEquals(MediaType.SERIES, r.type)
        val f = r.source(0)
        assertEquals(Quality.UHD, f.quality)
        assertEquals(listOf("en", "es"), f.languages)
        assertEquals(3, f.season)
        assertEquals(11, f.episode)
        assertNull(releases(data.replace("value=\"tmdb\"", "value=\"tvdb\"").toByteArray()).single().tmdb)
    }

    @Test(expected = IllegalArgumentException::class)
    fun noEntities() { releases("<!DOCTYPE x><rss/>".toByteArray()) }

    @Test fun packSelection() {
        val files = listOf("show.s02e03.mkv", "show.2x03.mp4", "show.s02e030.mkv").map { NzbFile(it, emptyList(), 0) }
        assertEquals(files.take(2), matchingVideos(files, 2, 3))
        assertTrue(matchingVideos(files, 3, 3).isEmpty())
        assertEquals(files, matchingVideos(files, null, null))
    }

    @Test fun identityIncludesMediaType() {
        fun card(id: Long, type: MediaType) = TitleCard(id, id, type, "Same", null, null, null, null, Quality.UNKNOWN, false)
        val m = card(1, MediaType.MOVIE)
        val s = card(1, MediaType.SERIES)
        val other = card(2, MediaType.MOVIE)
        assertEquals(listOf(m, s, other), mergeRanks(listOf(m, other), listOf(s, m)))
    }
}
