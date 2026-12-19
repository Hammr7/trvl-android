package com.trvl.app.catalog

import com.trvl.app.nebula.CatalogDb
import com.trvl.app.nebula.NebulaError
import com.trvl.app.nebula.NebulaException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** Synthetic rows in the real catalog's column set (rb_titles, rb_movie_links, rb_episode_links). */
class CatalogRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var file: File
    private lateinit var repo: CatalogRepository
    private val recent = LocalDate.now().minusMonths(2).toString()

    private val linkCols = "id INTEGER PRIMARY KEY, title_id INTEGER, tmdb_id TEXT, url TEXT, fragment TEXT, file_size INTEGER, " +
        "filename TEXT, quality TEXT, raw_quality TEXT, hdr INTEGER, remux INTEGER, audio TEXT, info TEXT, mediainfo TEXT, " +
        "previous_url TEXT, created_at TEXT"

    @Before
    fun setUp() {
        file = File(tmp.root, "nebula.sqlite")
        CatalogDb.open(file).use { db ->
            db.exec(
                "CREATE TABLE rb_titles (id INTEGER PRIMARY KEY, media_type TEXT, tmdb_id TEXT, imdb_id TEXT, title TEXT, " +
                    "original_title TEXT, year INTEGER, release_date TEXT, category TEXT, genres TEXT, overview TEXT, poster TEXT, " +
                    "backdrop TEXT, rating REAL, popularity REAL, duration_sec INTEGER, collection TEXT, seasons TEXT, links INTEGER)",
            )
            db.exec("CREATE TABLE rb_movie_links ($linkCols)")
            db.exec("CREATE TABLE rb_episode_links ($linkCols, season INTEGER, episode INTEGER)")
            fun title(id: Int, type: String, name: String, orig: String, year: Int, date: String, cat: String, genres: String,
                      rating: Double, pop: Double, coll: String = "", seasons: String = "[]") = db.exec(
                "INSERT INTO rb_titles VALUES ($id, '$type', '${9000 + id}', 'tt$id', '$name', '$orig', $year, '$date', '$cat', " +
                    "'$genres', 'Overview $id', '/p$id.jpg', '/b$id.jpg', $rating, $pop, 7200, '$coll', '$seasons', 1)",
            )
            title(1, "movie", "Acción total", "Total Action", 2001, "2001-05-01", "Película", "Acción, Drama", 6.0, 100.0, "Total - Colección")
            title(2, "movie", "Acción total 2", "Total Action 2", 2004, "2004-05-01", "Película", "Acción", 8.0, 50.0, "Total - Colección")
            title(3, "movie", "Nuevo estreno", "Brand New", 2026, recent, "Anime", "Animación", 7.0, 80.0)
            title(4, "movie", "Sin ficheros", "No Files", 2020, "2020-01-01", "Película", "Drama", 9.9, 999.0)
            title(5, "series", "Serie larga", "Long Show", 2010, "2010-01-01", "Película", "Drama", 8.5, 70.0,
                seasons = """[{"name":"Temporada 1","number":1,"poster":"/s1.jpg","air_date":"2010-01-01","episode_count":10}]""")
            // Old shows: 6 has a new season, 7 only new specials (season 0), which don't count as a release.
            title(6, "series", "Serie renovada", "Renewed Show", 2005, "2005-01-01", "Película", "Drama", 7.0, 60.0,
                seasons = """[{"number":1,"air_date":"2005-01-01"},{"number":9,"air_date":"$recent"}]""")
            title(7, "series", "Solo especiales", "Specials Only", 2005, "2005-01-01", "Película", "Drama", 7.0, 50.0,
                seasons = """[{"number":0,"air_date":"$recent"},{"number":1,"air_date":"2005-01-01"}]""")
            for (t in 6..7) db.exec(
                "INSERT INTO rb_episode_links VALUES (${40 + t}, $t, '', 'nebula://x$t', '', 5, 'x', '1080p', '1080p', 0, 0, 'spa', " +
                    "'', '', '', '2026-01-01 10:00:00', 1, 1)",
            )
            fun movie(id: Int, title: Int, q: String, hdr: Int, remux: Int, audio: String, info: String, size: Long, at: String) = db.exec(
                "INSERT INTO rb_movie_links VALUES ($id, $title, '', 'nebula://m$id', '', $size, 'x', '$q', '$q', $hdr, $remux, " +
                    "'$audio', '$info', '{}', '', '$at')",
            )
            movie(10, 1, "1080p", 0, 0, "spa", "AC3", 1, "2026-12-01 10:00:00")
            movie(11, 1, "4K", 1, 1, "spa, eng", "EAC3 Atmos,EAC3", 2, "2026-12-02 10:00:00")
            movie(12, 2, "720p", 0, 0, "eng", "AAC", 3, "2026-12-14 10:00:00")
            movie(13, 3, "HD", 0, 0, "jpn", "", 4, "2026-12-10 10:00:00")
            for (ep in 1..2) db.exec(
                "INSERT INTO rb_episode_links VALUES (${20 + ep}, 5, '', 'nebula://e$ep', '', 5, 'x', '1080p', '1080p', 0, 0, 'spa', " +
                    "'DTSHD-MA', '', '', '2026-12-05 10:00:00', 1, $ep)",
            )
            db.exec("INSERT INTO rb_episode_links VALUES (30, 5, '', 'nebula://s2', '', 5, 'x', '720p', '720p', 0, 0, 'spa', '', '', '', '2026-12-05', 2, 1)")
            db.writeMeta(mapOf("titles_table" to "rb_titles", "movie_links_table" to "rb_movie_links", "episode_links_table" to "rb_episode_links"))
            db.rebuildSearch("rb_titles")
        }
        repo = CatalogRepository.open(file)!!
    }

    @After fun tearDown() = repo.close()

    private fun ids(cards: List<TitleCard>) = cards.map { it.titleId }

    @Test
    fun rowsListOnlyPlayableTitles() {
        assertEquals(listOf(1L, 3L, 2L), ids(repo.row(RowKind.POPULAR, MediaType.MOVIE)))
        assertEquals(listOf(2L, 3L, 1L), ids(repo.row(RowKind.TOP_RATED, MediaType.MOVIE)))
        assertEquals(listOf(3L), ids(repo.row(RowKind.NEW_RELEASES, MediaType.MOVIE)))
        assertEquals(listOf(2L, 3L, 1L), ids(repo.row(RowKind.RECENTLY_ADDED, MediaType.MOVIE)))
        assertEquals(listOf(5L, 6L, 7L), ids(repo.row(RowKind.POPULAR, MediaType.SERIES)))
    }

    @Test
    fun seriesReleasesAreRecentSeasons() {
        assertEquals(listOf(6L), ids(repo.row(RowKind.NEW_RELEASES, MediaType.SERIES)))
    }

    @Test
    fun cardsCarryTheBestQuality() {
        val c = repo.card(1)!!
        assertEquals(Quality.UHD, c.best)
        assertTrue(c.hasHdr)
        assertEquals(9001L, c.tmdbId)
        assertEquals(Quality.FHD, repo.card(5)!!.best)
        assertEquals(Quality.HD, repo.card(3)!!.best)
        assertEquals(1L, repo.card(MediaType.MOVIE, 9001)!!.titleId)
        assertNull("not playable", repo.card(MediaType.MOVIE, 9004))
        assertNull("wrong type", repo.card(MediaType.SERIES, 9001))
    }

    @Test
    fun browseFiltersAndSorts() {
        assertEquals(listOf(1L, 2L), ids(repo.browse(BrowseFilter(MediaType.MOVIE, genre = "Acción"), 0, 10)))
        assertEquals(listOf(1L), ids(repo.browse(BrowseFilter(MediaType.MOVIE, genre = "Drama"), 0, 10)))
        assertEquals(listOf(1L), ids(repo.browse(BrowseFilter(MediaType.MOVIE, uhdOnly = true), 0, 10)))
        assertEquals(listOf(3L, 2L), ids(repo.browse(BrowseFilter(MediaType.MOVIE, minYear = 2002), 0, 10)))
        assertEquals(listOf(3L, 2L, 1L), ids(repo.browse(BrowseFilter(MediaType.MOVIE, sort = Sort.NEWEST), 0, 10)))
        assertEquals(listOf(3L), ids(repo.browse(BrowseFilter(MediaType.MOVIE, sort = Sort.NEWEST), 0, 1)))
        assertEquals(listOf(2L), ids(repo.browse(BrowseFilter(MediaType.MOVIE, sort = Sort.NEWEST), 1, 1)))
        assertTrue(repo.browse(BrowseFilter(MediaType.MOVIE, genre = "%"), 0, 10).isEmpty())
    }

    @Test
    fun genresCategoriesAndCollections() {
        assertEquals("Acción", repo.genres(MediaType.MOVIE).first())
        assertTrue("Drama" in repo.genres(MediaType.SERIES))
        assertEquals(listOf("Película", "Anime"), repo.categories())
        assertEquals(listOf(3L), ids(repo.category("Anime")))
        val coll = repo.collections(0, 10).single()
        assertEquals("Total", coll.displayName)
        assertEquals(2, coll.count)
        assertEquals("/p1.jpg", coll.posterPath)
        assertEquals(listOf(1L, 2L), ids(repo.collection(coll.name)))
    }

    @Test
    fun searchIgnoresAccentsAndMatchesPrefixes() {
        assertEquals(listOf(1L, 2L), ids(repo.search("accion")))
        assertEquals(listOf(2L), ids(repo.search("acc tot 2")))
        assertEquals(listOf(3L), ids(repo.search("brand")))
        assertTrue(repo.search("files").isEmpty())
        assertTrue(repo.search("\"*)(").isEmpty())
        assertTrue(repo.search("  ").isEmpty())
    }

    @Test
    fun detailAndSources() {
        val d = repo.detail(1)!!
        assertEquals("Total Action", d.originalTitle)
        assertEquals(listOf("Acción", "Drama"), d.genres)
        assertEquals(7200, d.durationSec)
        val s = repo.movieSources(1).associateBy { it.linkId }
        assertEquals(listOf("es", "en"), s.getValue(11).languages)
        assertEquals(listOf("DD+ Atmos", "DD+"), s.getValue(11).audioCodecs)
        assertTrue(s.getValue(11).atmos && s.getValue(11).remux && s.getValue(11).hdr)
        assertNull(repo.detail(99))
    }

    @Test
    fun seasonsMergeMetadataWithFiles() {
        val seasons = repo.detail(5)!!.seasons
        assertEquals(listOf(1, 2), seasons.map { it.number })
        assertEquals("Temporada 1", seasons[0].name)
        assertEquals(10, seasons[0].episodeCount)
        assertEquals(1, seasons[1].episodeCount)
        val eps = repo.episodes(5, 1)
        assertEquals(listOf(1, 2), eps.map { it.episode })
        assertEquals("nebula://e2", eps[1].sources.single().uri)
        assertEquals(listOf("DTS-HD MA"), eps[0].sources.single().audioCodecs)
    }

    @Test
    fun noCatalogYetIsNull() {
        assertNull(CatalogRepository.open(File(tmp.root, "missing.sqlite")))
    }

    @Test
    fun anUnknownFormatIsRefused() {
        CatalogDb.open(file).use { it.exec("ALTER TABLE rb_titles DROP COLUMN seasons") }
        try {
            CatalogRepository.open(file)
            fail("expected CORRUPT")
        } catch (e: NebulaException) {
            assertEquals(NebulaError.CORRUPT, e.error)
        }
    }
}
