package com.trvl.app.catalog

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import com.trvl.app.nebula.CatalogDb
import com.trvl.app.nebula.NebulaError
import com.trvl.app.nebula.NebulaException
import org.json.JSONArray
import java.io.File

/** Home rows. */
enum class RowKind { POPULAR, TOP_RATED, NEW_RELEASES, RECENTLY_ADDED }

enum class Sort { POPULAR, RATING, NEWEST, RECENTLY_ADDED, TITLE }

data class SearchFilter(
    val genre: String? = null,
    val minYear: Int? = null,
    val maxYear: Int? = null,
    val uhdOnly: Boolean = false,
    val hdrOnly: Boolean = false,
)

data class BrowseFilter(
    val type: MediaType,
    val genre: String? = null,
    val category: String? = null,
    val minYear: Int? = null,
    val maxYear: Int? = null,
    val uhdOnly: Boolean = false,
    val hdrOnly: Boolean = false,
    val sort: Sort = Sort.POPULAR,
)

/**
 * Read side of the local Nebula catalog: everything the screens show. Only titles with at least one file are
 * ever listed. One read-only connection, so calls are serialised; [close] it and open a new one after a sync
 * swaps the file (the old connection keeps reading the previous catalog until then).
 */
class NebulaReader private constructor(private val conn: SQLiteConnection, tables: Map<String, String>) : AutoCloseable {
    private val t = CatalogDb.quote(tables.getValue("titles_table"))
    private val ml = CatalogDb.quote(tables.getValue("movie_links_table"))
    private val el = CatalogDb.quote(tables.getValue("episode_links_table"))
    private val hasSearchIndex = exists("SELECT 1 FROM sqlite_master WHERE name = '_nbx_titles_fts'")

    @Synchronized override fun close() { closed = true; conn.close() }

    /** True once [close] has run: a screen may still hold this repo (captured before [CatalogStore] swapped it for the fresh one after a sync); every read below answers [default] instead of crashing on the closed connection. */
    private var closed = false
    val isClosed: Boolean @Synchronized get() = closed

    private inline fun <T> guarded(default: T, body: () -> T): T {
        if (closed) return default
        return try {
            body()
        } catch (e: android.database.SQLException) {
            closed = true
            default
        }
    }

    private val playable = "(EXISTS (SELECT 1 FROM $ml WHERE title_id = t.id) OR EXISTS (SELECT 1 FROM $el WHERE title_id = t.id))"

    private val cardColumns = """
        t.id, t.tmdb_id, t.media_type, t.title, t.year, t.poster, t.backdrop, t.rating,
        CASE WHEN t.media_type = 'series'
            THEN (SELECT MAX(${Quality.rankSql("quality")}) FROM $el WHERE title_id = t.id)
            ELSE (SELECT MAX(${Quality.rankSql("quality")}) FROM $ml WHERE title_id = t.id) END,
        CASE WHEN t.media_type = 'series'
            THEN (SELECT MAX(hdr) FROM $el WHERE title_id = t.id)
            ELSE (SELECT MAX(hdr) FROM $ml WHERE title_id = t.id) END
    """.trimIndent()

    @Synchronized
    fun row(kind: RowKind, type: MediaType, limit: Int = 30): List<TitleCard> = guarded(emptyList()) {
        val links = if (type == MediaType.SERIES) el else ml
        val sql = when (kind) {
            RowKind.POPULAR -> "SELECT $cardColumns FROM $t t WHERE t.media_type = ? AND $playable ORDER BY t.popularity DESC LIMIT ?"
            // Rating alone would surface obscure titles with a handful of votes: rank within the most popular.
            RowKind.TOP_RATED -> "SELECT $cardColumns FROM $t t WHERE t.media_type = ? AND $playable AND t.id IN " +
                "(SELECT id FROM $t WHERE media_type = ?3 ORDER BY popularity DESC LIMIT $TOP_RATED_POOL) ORDER BY t.rating DESC LIMIT ?2"
            // A series counts when a season (not specials) aired in the last 12 months: new seasons of running shows too.
            RowKind.NEW_RELEASES -> if (type == MediaType.SERIES) "SELECT $cardColumns FROM $t t WHERE t.media_type = ? AND $playable " +
                "AND EXISTS (SELECT 1 FROM json_each(CASE WHEN json_valid(t.seasons) THEN t.seasons ELSE '[]' END) s " +
                "WHERE json_extract(s.value, '$.number') > 0 AND json_extract(s.value, '$.air_date') <= date('now') " +
                "AND json_extract(s.value, '$.air_date') >= date('now', '-12 months')) ORDER BY t.popularity DESC LIMIT ?"
            else "SELECT $cardColumns FROM $t t WHERE t.media_type = ? AND $playable " +
                "AND t.release_date <= date('now') AND t.release_date >= date('now', '-12 months') ORDER BY t.popularity DESC LIMIT ?"
            // From the newest links back (created_at index) rather than a MAX over every title: only titles with one
            // of the last $RECENT_LINKS links can show, which is plenty for one row.
            RowKind.RECENTLY_ADDED -> "SELECT $cardColumns FROM $t t JOIN (SELECT title_id, MAX(created_at) AS added FROM " +
                "(SELECT title_id, created_at FROM $links ORDER BY created_at DESC LIMIT $RECENT_LINKS) GROUP BY title_id) r " +
                "ON r.title_id = t.id WHERE t.media_type = ? ORDER BY r.added DESC, t.popularity DESC LIMIT ?"
        }
        return cards(sql) {
            bindText(1, type.db)
            bindLong(2, limit.toLong())
            if (kind == RowKind.TOP_RATED) bindText(3, type.db)
        }
    }

    /** Popular titles of one category ("Anime", "Dibujo", "Documental"…), any type. */
    @Synchronized
    fun category(category: String, limit: Int = 30): List<TitleCard> = guarded(emptyList()) {
        cards("SELECT $cardColumns FROM $t t WHERE t.category = ? AND $playable ORDER BY t.popularity DESC LIMIT ?") {
            bindText(1, category); bindLong(2, limit.toLong())
        }
    }

    @Synchronized
    fun browse(f: BrowseFilter, offset: Int, limit: Int): List<TitleCard> = guarded(emptyList()) {
        val links = if (f.type == MediaType.SERIES) el else ml
        val where = StringBuilder("t.media_type = ? AND $playable")
        val args = ArrayList<Any>().apply { add(f.type.db) }
        f.genre?.let { where.append(" AND (', ' || t.genres || ',') LIKE ? ESCAPE '\\'"); args += "%, ${likeEscape(it)},%" }
        f.category?.let { where.append(" AND t.category = ?"); args += it }
        f.minYear?.let { where.append(" AND t.year >= ?"); args += it.toLong() }
        f.maxYear?.let { where.append(" AND t.year BETWEEN 1 AND ?"); args += it.toLong() }
        if (f.uhdOnly) where.append(" AND EXISTS (SELECT 1 FROM $links WHERE title_id = t.id AND ${Quality.rankSql("quality")} = 4)")
        if (f.hdrOnly) where.append(" AND EXISTS (SELECT 1 FROM $links WHERE title_id = t.id AND hdr = 1)")
        val order = when (f.sort) {
            Sort.POPULAR -> "t.popularity DESC"
            Sort.RATING -> "t.rating DESC, t.popularity DESC"
            Sort.NEWEST -> "t.release_date DESC, t.popularity DESC"
            Sort.RECENTLY_ADDED -> "(SELECT MAX(created_at) FROM $links WHERE title_id = t.id) DESC, t.popularity DESC"
            Sort.TITLE -> "t.title COLLATE NOCASE ASC"
        }
        val sql = "SELECT $cardColumns FROM $t t WHERE $where ORDER BY $order LIMIT ? OFFSET ?"
        return cards(sql) {
            args.forEachIndexed { i, a -> if (a is Long) bindLong(i + 1, a) else bindText(i + 1, a as String) }
            bindLong(args.size + 1, limit.toLong())
            bindLong(args.size + 2, offset.toLong())
        }
    }

    /**
     * Genres in use by playable titles of [type], most common first ("Acción, Drama" is two genres). Grouped in SQL
     * (about 4 000 distinct lists instead of 30 000 rows: 3.5 s → well under 1 s on the Streamer) and kept for the
     * life of this catalog.
     */
    @Synchronized
    fun genres(type: MediaType): List<String> = guarded(emptyList()) {
        genreCache.getOrPut(type) {
            val counts = HashMap<String, Int>()
            conn.prepare("SELECT t.genres, COUNT(*) FROM $t t WHERE t.media_type = ? AND $playable GROUP BY t.genres").use { st ->
                st.bindText(1, type.db)
                while (st.step()) {
                    val n = st.getLong(1).toInt()
                    for (g in text(st, 0).split(',')) g.trim().takeIf { it.isNotEmpty() }?.let { counts.merge(it, n, Int::plus) }
                }
            }
            counts.entries.sortedByDescending { it.value }.map { it.key }
        }
    }
    private val genreCache = HashMap<MediaType, List<String>>()

    /** Genres in use across both movies and series, most common first (Search spans both). */
    @Synchronized
    fun allGenres(): List<String> = guarded(emptyList()) {
        val counts = HashMap<String, Int>()
        for (type in MediaType.entries) {
            conn.prepare("SELECT t.genres, COUNT(*) FROM $t t WHERE t.media_type = ? AND $playable GROUP BY t.genres").use { st ->
                st.bindText(1, type.db)
                while (st.step()) {
                    val n = st.getLong(1).toInt()
                    for (g in text(st, 0).split(',')) g.trim().takeIf { it.isNotEmpty() }?.let { counts.merge(it, n, Int::plus) }
                }
            }
        }
        counts.entries.sortedByDescending { it.value }.map { it.key }
    }

    /** Categories in use, most common first. */
    @Synchronized
    fun categories(): List<String> = guarded(emptyList()) {
        conn.prepare(
            "SELECT t.category, COUNT(*) FROM $t t WHERE t.category != '' AND $playable GROUP BY t.category ORDER BY 2 DESC",
        ).use { st -> buildList { while (st.step()) add(st.getText(0)) } }
    }

    /** Sagas with at least two playable titles, by their combined popularity. */
    @Synchronized
    fun collections(offset: Int, limit: Int): List<CollectionInfo> = guarded(emptyList()) {
        conn.prepare(
            "SELECT t.collection, COUNT(*), (SELECT poster FROM $t c WHERE c.collection = t.collection ORDER BY c.popularity DESC LIMIT 1) " +
                "FROM $t t WHERE t.collection != '' AND $playable GROUP BY t.collection HAVING COUNT(*) >= 2 " +
                "ORDER BY SUM(t.popularity) DESC LIMIT ? OFFSET ?",
        ).use { st ->
            st.bindLong(1, limit.toLong())
            st.bindLong(2, offset.toLong())
            buildList { while (st.step()) add(CollectionInfo(st.getText(0), st.getLong(1).toInt(), nullable(st, 2))) }
        }
    }

    /** One saga, in release order. */
    @Synchronized
    fun collection(name: String): List<TitleCard> = guarded(emptyList()) {
        cards("SELECT $cardColumns FROM $t t WHERE t.collection = ? AND $playable ORDER BY t.release_date ASC") { bindText(1, name) }
    }

    /**
     * Titles matching every word of [query] as a prefix, accents ignored ("accion" finds "Acción"), in the title
     * or the original title; most popular first. [filter]'s genre/year/quality narrow the results same as Browse;
     * its type/category/sort are ignored (search mixes movies and series, ranked by match relevance).
     */
    @Synchronized
    fun search(query: String, filter: SearchFilter = SearchFilter(), limit: Int = 40): List<TitleCard> = guarded(emptyList()) {
        val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.take(8)
        if (words.isEmpty()) return@guarded emptyList()
        val extra = StringBuilder()
        val args = ArrayList<Any>()
        filter.genre?.let { extra.append(" AND (', ' || t.genres || ',') LIKE ? ESCAPE '\\'"); args += "%, ${likeEscape(it)},%" }
        filter.minYear?.let { extra.append(" AND t.year >= ?"); args += it.toLong() }
        filter.maxYear?.let { extra.append(" AND t.year BETWEEN 1 AND ?"); args += it.toLong() }
        if (filter.uhdOnly) extra.append(" AND (${anyLinkExists("${Quality.rankSql("quality")} = 4")})")
        if (filter.hdrOnly) extra.append(" AND (${anyLinkExists("hdr = 1")})")
        if (!hasSearchIndex) {
            // Catalog synced before the index existed: a slower, accent-sensitive fallback.
            return@guarded cards("SELECT $cardColumns FROM $t t WHERE t.title LIKE ? ESCAPE '\\' AND $playable$extra ORDER BY t.popularity DESC LIMIT ?") {
                bindText(1, "%${likeEscape(query.trim())}%")
                args.forEachIndexed { i, a -> if (a is Long) bindLong(i + 2, a) else bindText(i + 2, a as String) }
                bindLong(args.size + 2, limit.toLong())
            }
        }
        val match = words.joinToString(" ") { "\"${it.replace("\"", "\"\"")}\"*" }
        cards(
            "SELECT $cardColumns FROM _nbx_titles_fts f JOIN $t t ON t.id = f.rowid " +
                "WHERE _nbx_titles_fts MATCH ? AND $playable$extra ORDER BY t.popularity DESC LIMIT ?",
        ) {
            bindText(1, match)
            args.forEachIndexed { i, a -> if (a is Long) bindLong(i + 2, a) else bindText(i + 2, a as String) }
            bindLong(args.size + 2, limit.toLong())
        }
    }

    /** An EXISTS, true if either a movie or an episode link of this title satisfies [cond] ("search spans both types"). */
    private fun anyLinkExists(cond: String) =
        "EXISTS (SELECT 1 FROM $ml WHERE title_id = t.id AND $cond) OR EXISTS (SELECT 1 FROM $el WHERE title_id = t.id AND $cond)"

    @Synchronized
    fun card(titleId: Long): TitleCard? = guarded(null) {
        cards("SELECT $cardColumns FROM $t t WHERE t.id = ?") { bindLong(1, titleId) }.firstOrNull()
    }

    /** The playable title a saved card (My List, Continue watching) points at, or null when it left the catalog. */
    @Synchronized
    fun card(type: MediaType, tmdbId: Long): TitleCard? = guarded(null) {
        // The + keeps SQLite off the popularity index: with it, a title that isn't here costs a read of the whole table.
        cards("SELECT $cardColumns FROM $t t WHERE t.media_type = ? AND t.tmdb_id = ? AND $playable ORDER BY +t.popularity DESC LIMIT 1") {
            bindText(1, type.db); bindText(2, tmdbId.toString())
        }.firstOrNull()
    }

    @Synchronized
    fun detail(titleId: Long): TitleDetail? = guarded(null) {
        val card = card(titleId) ?: return@guarded null
        conn.prepare(
            "SELECT original_title, overview, release_date, duration_sec, genres, category, collection, imdb_id, seasons FROM $t WHERE id = ?",
        ).use { st ->
            st.bindLong(1, titleId)
            if (!st.step()) return@guarded null
            TitleDetail(
                card = card,
                originalTitle = text(st, 0),
                overview = text(st, 1),
                releaseDate = nullable(st, 2),
                durationSec = nullable(st, 3)?.toIntOrNull()?.takeIf { it > 0 },
                genres = text(st, 4).split(',').map { it.trim() }.filter { it.isNotEmpty() },
                category = text(st, 5),
                collection = nullable(st, 6),
                imdbId = nullable(st, 7),
                seasons = if (card.type == MediaType.SERIES) seasons(titleId, text(st, 8)) else emptyList(),
            )
        }
    }

    private fun seasons(titleId: Long, json: String): List<SeasonInfo> {
        val withFiles = conn.prepare("SELECT season, COUNT(DISTINCT episode) FROM $el WHERE title_id = ? GROUP BY season ORDER BY season").use { st ->
            st.bindLong(1, titleId)
            buildMap { while (st.step()) put(st.getLong(0).toInt(), st.getLong(1).toInt()) }
        }
        val known = runCatching { JSONArray(json) }.getOrNull()?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.associateBy { it.optInt("number", -1) }
        }.orEmpty()
        return withFiles.map { (n, files) ->
            val o = known[n]
            SeasonInfo(
                number = n,
                name = o?.optString("name").orEmpty(),
                posterPath = o?.optString("poster")?.ifEmpty { null },
                episodeCount = maxOf(o?.optInt("episode_count") ?: 0, files),
                airDate = o?.optString("air_date")?.ifEmpty { null },
            )
        }
    }

    @Synchronized
    fun movieSources(titleId: Long): List<Source> = sources("SELECT $linkColumns FROM $ml WHERE title_id = ?", titleId)

    /** Episodes of one season that have files, in order, each with its files. */
    @Synchronized
    fun episodes(titleId: Long, season: Int): List<Episode> =
        sources("SELECT $linkColumns, season, episode FROM $el WHERE title_id = ? AND season = ? ORDER BY episode, id", titleId, season.toLong())
            .groupBy { it.episode ?: 0 }
            .map { (ep, files) -> Episode(season, ep, files) }

    private val linkColumns = "id, url, quality, hdr, remux, audio, info, mediainfo, file_size"

    private fun sources(sql: String, vararg args: Long): List<Source> = guarded(emptyList()) { conn.prepare(sql).use { st ->
        args.forEachIndexed { i, a -> st.bindLong(i + 1, a) }
        val episodes = st.getColumnCount() > 9
        buildList {
            while (st.step()) {
                val uri = text(st, 1)
                if (uri.isEmpty()) continue
                val info = text(st, 6)
                val probe = SourceInfo.probe(text(st, 7))
                add(
                    Source(
                        linkId = st.getLong(0),
                        uri = uri,
                        quality = Quality.of(text(st, 2)),
                        hdr = st.getLong(3) == 1L,
                        remux = st.getLong(4) == 1L,
                        languages = SourceInfo.languages(text(st, 5), text(st, 7)),
                        audioCodecs = SourceInfo.audioCodecs(info),
                        atmos = SourceInfo.hasAtmos(info),
                        sizeBytes = st.getLong(8),
                        channels = probe?.channels,
                        videoCodec = probe?.videoCodec,
                        fps = probe?.fps,
                        season = if (episodes) st.getLong(9).toInt() else null,
                        episode = if (episodes) st.getLong(10).toInt() else null,
                    ),
                )
            }
        }
    } }

    private fun cards(sql: String, bind: SQLiteStatement.() -> Unit): List<TitleCard> = conn.prepare(sql).use { st ->
        st.bind()
        buildList {
            while (st.step()) {
                add(
                    TitleCard(
                        titleId = st.getLong(0),
                        tmdbId = text(st, 1).toLongOrNull() ?: 0,
                        type = MediaType.of(text(st, 2)),
                        title = text(st, 3),
                        year = st.getLong(4).toInt().takeIf { it > 0 },
                        posterPath = nullable(st, 5),
                        backdropPath = nullable(st, 6),
                        rating = if (st.isNull(7)) null else st.getDouble(7).takeIf { it > 0 },
                        best = Quality.ofRank(if (st.isNull(8)) 0 else st.getLong(8).toInt()),
                        hasHdr = !st.isNull(9) && st.getLong(9) == 1L,
                    ),
                )
            }
        }
    }

    private fun exists(sql: String) = conn.prepare(sql).use { it.step() }

    companion object {
        /** "Top rated" ranks by rating among this many most popular titles of the type. */
        const val TOP_RATED_POOL = 1500
        const val RECENT_LINKS = 3000

        private val REQUIRED_TITLE_COLUMNS = setOf(
            "id", "media_type", "tmdb_id", "imdb_id", "title", "original_title", "year", "release_date", "category", "genres",
            "overview", "poster", "backdrop", "rating", "popularity", "duration_sec", "collection", "seasons",
        )
        private val REQUIRED_LINK_COLUMNS = setOf("id", "title_id", "url", "quality", "hdr", "remux", "audio", "info", "mediainfo", "file_size", "created_at")

        /** Null when there is no synced catalog yet. Throws (CORRUPT) when its format is not the one this app reads. */
        fun open(file: File): NebulaReader? {
            if (!file.isFile) return null
            val tables = CatalogDb.open(file).use { db ->
                val meta = db.readMeta()
                val names = listOf("titles_table", "movie_links_table", "episode_links_table").map { meta[it].orEmpty() }
                if (names.all { it.isNotEmpty() }) db.createBrowseIndexes(names[0], names[1], names[2])
                meta
            }
            if (tables["titles_table"].isNullOrEmpty()) return null
            val conn = BundledSQLiteDriver().open(file.path, SQLITE_OPEN_READONLY)
            try {
                fun columns(table: String) = conn.prepare("SELECT name FROM pragma_table_info(?)").use { st ->
                    st.bindText(1, table)
                    buildSet { while (st.step()) add(st.getText(0)) }
                }
                val missing = (REQUIRED_TITLE_COLUMNS - columns(tables.getValue("titles_table"))) +
                    (REQUIRED_LINK_COLUMNS - columns(tables.getValue("movie_links_table"))) +
                    (REQUIRED_LINK_COLUMNS + setOf("season", "episode") - columns(tables.getValue("episode_links_table")))
                if (missing.isNotEmpty()) throw NebulaException(NebulaError.CORRUPT, "catalog format not supported, missing: $missing")
                return NebulaReader(conn, tables)
            } catch (e: Throwable) {
                conn.close()
                throw e
            }
        }

        private fun text(st: SQLiteStatement, i: Int) = if (st.isNull(i)) "" else st.getText(i).trim()
        private fun nullable(st: SQLiteStatement, i: Int) = text(st, i).ifEmpty { null }
        private fun likeEscape(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    }
}
