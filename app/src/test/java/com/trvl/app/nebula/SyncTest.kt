package com.trvl.app.nebula

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncTest {
    @get:Rule val tmp = TemporaryFolder()

    private val net = FakeTransport()
    private val cat = FakeCatalog()
    private val sync by lazy { NebulaSync(net, tmp.newFolder("data")) }

    /** The synced title with this TMDB id: its name and media type, and its files in id order. */
    private fun title(tmdb: Long): SyncedTitle? {
        val conn = BundledSQLiteDriver().open(sync.dbFile.path)
        try {
            val head = conn.prepare("SELECT id, title, media_type FROM titles WHERE tmdb_id = ?").use { st ->
                st.bindLong(1, tmdb)
                if (st.step()) Triple(st.getLong(0), st.getText(1), st.getText(2)) else null
            } ?: return null
            fun files(sql: String, episodes: Boolean) = conn.prepare(sql).use { st ->
                st.bindLong(1, head.first)
                buildList {
                    while (st.step()) add(
                        SyncedFile(
                            st.getText(0), st.getText(1), st.getText(2), st.getText(3), st.getLong(4),
                            if (episodes) st.getLong(5).toInt() else null, if (episodes) st.getLong(6).toInt() else null,
                        ),
                    )
                }
            }
            val sources = files("SELECT url, filename, quality, hdr, file_size FROM movie_links WHERE title_id = ? ORDER BY id", false) +
                files("SELECT url, filename, quality, '', file_size, season, episode FROM episode_links WHERE title_id = ? ORDER BY id", true)
            return SyncedTitle(head.second, head.third, sources)
        } finally {
            conn.close()
        }
    }

    private data class SyncedFile(val uri: String, val label: String, val quality: String, val hdr: String, val sizeBytes: Long, val season: Int?, val episode: Int?)
    private data class SyncedTitle(val title: String, val mediaType: String, val sources: List<SyncedFile>)
    private fun meta() = CatalogDb.open(sync.dbFile).use { it.readMeta() }

    private fun expect(error: NebulaError, block: () -> Unit) {
        try {
            block()
            fail("expected $error")
        } catch (e: NebulaException) {
            assertEquals(e.message, error, e.error)
        }
    }

    @Test
    fun firstSyncBuildsTheCatalog() {
        cat.publishTo(net)
        val r = sync.refresh(cat.boot())
        assertTrue(r.updated)
        assertEquals(CatalogCounts(movies = 2, series = 1, links = 5), r.counts)

        val matrix = title(603)!!
        assertEquals("The Matrix", matrix.title)
        assertEquals("movie", matrix.mediaType)
        assertEquals(listOf("nebula://abc", "nebula://abd"), matrix.sources.map { it.uri })
        val uhd = matrix.sources[0]
        assertEquals("The.Matrix.2160p.mkv", uhd.label)
        assertEquals("2160p", uhd.quality)
        assertEquals("HDR10", uhd.hdr)
        assertEquals(64_424_509_440L, uhd.sizeBytes)
        assertNull(uhd.season)

        val got = title(1399)!!
        assertEquals(listOf(1 to 1, 1 to 2), got.sources.map { it.season to it.episode })
        assertNull(title(999))
        assertFalse("no scratch file left", java.io.File(sync.dbFile.parentFile, "nebula.sqlite.tmp").exists())
    }

    @Test
    fun theDayCodeIsFetchedFromTheSignedKeyDocument() {
        cat.publishTo(net)
        sync.refresh(cat.boot(withCode = false))
        assertTrue(net.requests.any { it.startsWith(cat.keyUrl + "?_=") })
        assertEquals(cat.code, meta()["nbx_code"])
    }

    @Test
    fun nothingNewDownloadsNoObjects() {
        cat.publishTo(net)
        sync.refresh(cat.boot())
        net.requests.clear()
        val again = sync.refresh(cat.boot())
        assertFalse(again.updated)
        assertEquals(5L, again.counts.links)
        assertTrue(net.objectRequests().isEmpty())
    }

    @Test
    fun onlyChangedSegmentsAreDownloaded() {
        cat.publishTo(net)
        sync.refresh(cat.boot())
        cat.segments["1:0"]!!.put(JSONArray(listOf(13, 3, 27205, "nebula://inc4k", "2160p", "DV", "VO", 1L, "Inception.2160p.mkv")))
        cat.t++
        cat.publishTo(net)
        net.requests.clear()

        val r = sync.refresh(cat.boot())
        assertTrue(r.updated)
        assertEquals(6L, r.counts.links)
        assertEquals("one segment changed, one object fetched", 1, net.objectRequests().size)
        assertEquals(2, title(27205)!!.sources.size)
    }

    @Test
    fun deltasAddAndDeleteRowsAndMarkSegmentsDirty() {
        cat.publishTo(net)
        sync.refresh(cat.boot())
        cat.q = 1
        cat.t++
        cat.deltas += 1L to JSONObject()
            .put("u", JSONArray().put(JSONArray().put(1).put(JSONArray().put(JSONArray(listOf(14, 3, 27205, "nebula://new", "720p", "SDR", "VO", 1L, "Inception.720p.mkv"))))))
            .put("d", JSONArray().put(JSONArray().put(1).put(JSONArray(listOf(11)))))
        cat.publishTo(net)

        val r = sync.refresh(cat.boot())
        assertTrue(r.updated)
        assertEquals(listOf("nebula://abc"), title(603)!!.sources.map { it.uri })
        assertEquals(listOf("nebula://inc", "nebula://new"), title(27205)!!.sources.map { it.uri })
        assertEquals("""["1:0"]""", meta()["nbx_dirty"])
        assertEquals("1", meta()["nbx_q"])
    }

    @Test
    fun compactionRedownloadsDirtySegments() {
        cat.publishTo(net)
        sync.refresh(cat.boot())
        cat.q = 1
        cat.t++
        cat.deltas += 1L to JSONObject().put("d", JSONArray().put(JSONArray().put(1).put(JSONArray(listOf(12)))))
        cat.publishTo(net)
        sync.refresh(cat.boot())

        // The publisher folds the delta into the segments and bumps the compaction counter.
        cat.segments["1:0"] = JSONArray().put(cat.segments["1:0"]!!.getJSONArray(0)).put(cat.segments["1:0"]!!.getJSONArray(1))
        cat.deltas.clear()
        cat.comp++
        cat.t++
        cat.publishTo(net)
        net.requests.clear()

        val r = sync.refresh(cat.boot())
        assertTrue(r.updated)
        assertEquals(4L, r.counts.links)
        assertEquals("[]", meta()["nbx_dirty"])
        assertEquals(1, net.objectRequests().size)
    }

    @Test
    fun anOlderManifestNeverReplacesANewerCatalog() {
        cat.publishTo(net)
        sync.refresh(cat.boot())
        cat.segments.remove("2:0")
        cat.t = 50 // a stale or replayed mirror
        cat.publishTo(net)
        val r = sync.refresh(cat.boot())
        assertFalse(r.updated)
        assertEquals(5L, r.counts.links)
    }

    @Test
    fun theNewestManifestAmongMirrorsWins() {
        val other = "https://mirror2.test/catalog/"
        cat.publishTo(net, FakeCatalog.MIRROR)
        cat.segments.remove("2:0")
        cat.t = 200
        cat.publishTo(net, other)
        val r = sync.refresh(cat.boot(listOf(FakeCatalog.MIRROR, other)))
        assertEquals(3L, r.counts.links)
    }

    @Test
    fun aDamagedMirrorFallsBackToTheNextOne() {
        val other = "https://mirror2.test/catalog/"
        cat.publishTo(net, FakeCatalog.MIRROR)
        cat.publishTo(net, other)
        net.files.keys.filter { it.startsWith(FakeCatalog.MIRROR + "o/") }.forEach { k ->
            net.files[k] = net.files[k]!!.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        }
        assertTrue(sync.refresh(cat.boot(listOf(FakeCatalog.MIRROR, other))).updated)
    }

    @Test
    fun anExpiredHandTypedCodeIsReplacedFromTheKeyDocument() {
        cat.publishTo(net)
        val stale = cat.boot().copy(code = "AAAAAAAAAAAAAAAAAAAA")
        assertTrue(sync.refresh(stale).updated)
        assertEquals(cat.code, meta()["nbx_code"])
    }

    @Test
    fun anExpiredCodeWithoutKeyUrlFails() {
        cat.publishTo(net)
        expect(NebulaError.CODE_REVOKED) {
            sync.refresh(cat.boot().copy(code = "AAAAAAAAAAAAAAAAAAAA", keyUrls = emptyList()))
        }
    }

    @Test
    fun aManifestFromAnotherCatalogIsRefused() {
        // A mirror serves another catalog's (validly signed) manifest under our fingerprint's file name.
        val ours = "0011223344556677"
        cat.publishTo(net)
        net.files[FakeCatalog.MIRROR + ours] = cat.manifest()
        expect(NebulaError.NOT_THIS_CATALOG) { sync.refresh(cat.boot(withCode = true).copy(fingerprint = ours)) }
    }

    @Test
    fun aFailedSyncKeepsThePreviousCatalog() {
        cat.publishTo(net)
        sync.refresh(cat.boot())
        cat.segments["2:0"]!!.put(JSONArray(listOf(22, 2, 1399, 1, 3, "nebula://got103", "1080p", 1L, "GoT.S01E03.mkv")))
        cat.t++
        cat.publishTo(net)
        net.files.keys.filter { "/o/" in it }.forEach { net.files.remove(it) } // every object is gone

        expect(NebulaError.NETWORK) { sync.refresh(cat.boot()) }
        assertEquals(2, title(1399)!!.sources.size)
        assertFalse(java.io.File(sync.dbFile.parentFile, "nebula.sqlite.tmp").exists())
    }

    @Test
    fun aCancelledSyncKeepsThePreviousCatalog() {
        cat.publishTo(net)
        sync.refresh(cat.boot())
        cat.t++
        cat.segments["1:0"]!!.put(JSONArray(listOf(15, 1, 603, "nebula://x", "720p", "SDR", "VO", 1L, "x.mkv")))
        cat.publishTo(net)
        Thread.currentThread().interrupt()
        try {
            sync.refresh(cat.boot())
            fail("expected cancellation")
        } catch (e: InterruptedException) {
            // expected
        } finally {
            Thread.interrupted()
        }
        assertEquals(5L, sync.localCounts()!!.links)
    }

    @Test
    fun aBigFirstSyncUsesTheGitlabArchive() {
        val gitlab = "https://gitlab.com/ns/repo/-/raw/main/"
        for (k in 1..5) cat.segments["0:$k"] = JSONArray().put(JSONArray(listOf(k * 100 + 1, 9000 + k, "movie", "Film $k")))
        cat.publishTo(net, gitlab)
        net.files["https://gitlab.com/ns/repo/-/archive/main/repo-main.tar.gz"] = cat.archive()

        val r = sync.refresh(cat.boot(listOf(gitlab)))
        assertTrue(r.updated)
        assertEquals(8, title(603)!!.sources.size + title(1399)!!.sources.size + title(27205)!!.sources.size + 3)
        assertTrue("every object came from the archive", net.objectRequests().isEmpty())
        assertNotNull(title(9003))
    }

    @Test
    fun linkJoinsUseTheirIndex() {
        cat.publishTo(net)
        sync.refresh(cat.boot())
        val conn = BundledSQLiteDriver().open(sync.dbFile.path)
        try {
            val plan = conn.prepare(
                "EXPLAIN QUERY PLAN SELECT 1 FROM titles t WHERE EXISTS (SELECT 1 FROM movie_links l WHERE l.title_id = t.id)",
            ).use { st -> buildList { while (st.step()) add(st.getText(3)) } }
            assertTrue(plan.toString(), plan.any { "SEARCH l" in it && "title_id=?" in it })
        } finally {
            conn.close()
        }
    }

    @Test
    fun hostileTableNamesAreRefused() {
        cat.schema.getJSONObject(0).put("name", "titles\"; DROP TABLE x; --")
        cat.publishTo(net)
        expect(NebulaError.CORRUPT) { sync.refresh(cat.boot()) }
    }
}
