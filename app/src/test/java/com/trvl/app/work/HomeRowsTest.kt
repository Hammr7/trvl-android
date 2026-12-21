package com.trvl.app.work

import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.Quality
import com.trvl.app.catalog.TitleCard
import com.trvl.app.data.Playing
import com.trvl.app.data.ResumePoint
import com.trvl.app.data.Watching
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class HomeRowsTest {
    private fun card(tmdb: Long, type: MediaType = MediaType.MOVIE, backdrop: String? = "/b.jpg") =
        TitleCard(0, tmdb, type, "T$tmdb", 2020, "/p.jpg", backdrop, 7.5, Quality.UHD, true)

    private fun watching(tmdb: Long, positionMs: Long = 60_000, at: Long = 1_000) =
        Watching("m:$tmdb", Playing(card(tmdb), "nebula://a"), ResumePoint(positionMs, 100_000), Instant.ofEpochMilli(at))

    private fun published(id: Long, p: HomeProgram, browsable: Boolean = true) = PublishedProgram(id, p.key, p.hashCode(), browsable)

    @Test
    fun onlyChangedCardsAreTouched() {
        val (a, b) = watchNextPrograms(listOf(watching(1), watching(2)))
        val moved = watchNextPrograms(listOf(watching(2, positionMs = 70_000, at = 2_000))).single()
        val changes = homeChanges(listOf(published(10, a), published(11, b)), listOf(a, moved))
        assertEquals(HomeChanges(update = listOf(11L to moved)), changes)
    }

    @Test
    fun finishedAndDuplicateCardsGo() {
        val (a, b) = watchNextPrograms(listOf(watching(1), watching(2)))
        val changes = homeChanges(listOf(published(10, a), published(11, a), published(12, b), PublishedProgram(13, null, 0, true)), listOf(a))
        assertEquals(HomeChanges(delete = listOf(11, 12, 13)), changes)
    }

    @Test
    fun aCardTheUserRemovedComesBackOnlyWhenPlayedAgain() {
        val a = watchNextPrograms(listOf(watching(1))).single()
        assertEquals(HomeChanges(), homeChanges(listOf(published(10, a, browsable = false)), listOf(a)))
        val again = a.copy(positionMs = 80_000)
        assertEquals(HomeChanges(delete = listOf(10), insert = listOf(again)), homeChanges(listOf(published(10, a, browsable = false)), listOf(again)))
    }

    @Test
    fun aCardTheLauncherDeletedCountsAsRemoved() {
        val a = watchNextPrograms(listOf(watching(1))).single()
        val published = withRemoved(emptyList(), mapOf(a.key to a.hashCode()))
        assertEquals(HomeChanges(), homeChanges(published, listOf(a)))
        val again = a.copy(positionMs = 80_000)
        assertEquals(HomeChanges(insert = listOf(again)), homeChanges(published, listOf(again)))
        assertEquals("still there", listOf(published(10, a)), withRemoved(listOf(published(10, a)), mapOf(a.key to 1)))
    }

    @Test
    fun aRemovedRecommendationStaysAwayWhenItsPlaceChanges() {
        val a = recommendedPrograms(listOf(card(1)), emptyList()) { false }.single()
        val changes = homeChanges(listOf(published(10, a, browsable = false)), listOf(a.copy(order = 9)), sticky = true)
        assertEquals(HomeChanges(), changes)
    }

    @Test
    fun recommendationsAlternateAndSkipWhatIsWatched() {
        val movies = listOf(card(1), card(2), card(3))
        val series = listOf(card(1, MediaType.SERIES), card(5, MediaType.SERIES))
        val out = recommendedPrograms(movies, series) { it.type == MediaType.MOVIE && it.tmdbId == 1L }
        assertEquals(listOf(2L, 1L, 3L, 5L), out.map { it.tmdbId })
        assertEquals("a film and a series may share a TMDB id", 4, out.map { it.key }.toSet().size)
        assertTrue(out.zipWithNext().all { (x, y) -> x.order > y.order })
    }

    @Test
    fun thePosterStandsInForAMissingBackdrop() {
        val p = recommendedPrograms(listOf(card(1, backdrop = null)), emptyList()) { false }.single()
        assertEquals(false, p.wideArt)
        assertTrue(p.art!!.endsWith("/p.jpg"))
    }
}
