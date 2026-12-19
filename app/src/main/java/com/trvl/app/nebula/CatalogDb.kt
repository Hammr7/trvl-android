package com.trvl.app.nebula

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One catalog table as the index describes it. Row ids are partitioned into segments of [seg] ids. */
class Table(val name: String, val cols: List<String>, val seg: Long)

data class CatalogCounts(val movies: Long, val series: Long, val links: Long)

/**
 * The local catalog database. Its tables and columns come from the (signed) index, so every identifier goes
 * through [quote], which only accepts `[A-Za-z0-9_]`; every value is a bound parameter.
 */
class CatalogDb private constructor(private val conn: SQLiteConnection) : AutoCloseable {

    override fun close() = conn.close()

    fun exec(sql: String) {
        conn.prepare(sql).use { st -> while (st.step()) Unit }
    }

    fun <T> transaction(block: () -> T): T {
        exec("BEGIN")
        try {
            val result = block()
            exec("COMMIT")
            return result
        } catch (e: Throwable) {
            runCatching { exec("ROLLBACK") }
            throw e
        }
    }

    /** No journal and no fsync: only for the scratch copy the sync builds, which is thrown away if anything fails. */
    fun scratchMode() {
        exec("PRAGMA journal_mode=OFF")
        exec("PRAGMA synchronous=OFF")
        exec("PRAGMA cache_size=-32768") // 32 MiB while building: index and FTS builds sort in memory
        exec("PRAGMA temp_store=MEMORY")
    }

    fun createTables(schema: List<Table>) {
        for (t in schema) {
            // Join keys get INTEGER affinity: on an untyped column SQLite can't use the index to compare it with
            // an INTEGER id, and every title-to-links join became a full scan (12 s for one count on a Mac).
            val cols = t.cols.joinToString(", ") { c ->
                when (c) {
                    "id" -> "${quote(c)} INTEGER PRIMARY KEY"
                    "title_id" -> "${quote(c)} INTEGER"
                    else -> quote(c)
                }
            }
            exec("CREATE TABLE IF NOT EXISTS ${quote(t.name)} ($cols)")
        }
        exec("CREATE TABLE IF NOT EXISTS _nebula_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
    }

    /**
     * The read indexes, created after the rows are loaded (cheaper than keeping them up to date row by row; on
     * the Streamer's debug build it saved about 1 s of 17). An incremental sync's copy already has them.
     */
    fun createIndexes(schema: List<Table>) {
        if (schema.size >= 3) {
            val a = quote(schema[0].name)
            val b = quote(schema[1].name)
            val c = quote(schema[2].name)
            exec("CREATE INDEX IF NOT EXISTS _nebula_titles_mt_title ON $a (media_type, title COLLATE NOCASE)")
            exec("CREATE INDEX IF NOT EXISTS _nbx_titles_tmdb ON $a (media_type, tmdb_id)")
            exec("CREATE INDEX IF NOT EXISTS _nbx_movie_title ON $b (title_id)")
            exec("CREATE INDEX IF NOT EXISTS _nbx_ep_title ON $c (title_id, season, episode)")
            createBrowseIndexes(schema[0].name, schema[1].name, schema[2].name)
        }
    }

    /**
     * Indexes for the Home rows and Browse: without them each row sorts the whole titles table, which takes seconds
     * on a TV. Idempotent, so catalogs synced before they existed get them on open. Skips columns a catalog lacks.
     */
    fun createBrowseIndexes(titles: String, movieLinks: String, episodeLinks: String) {
        val tc = columns(titles)
        if ("popularity" in tc) {
            if ("media_type" in tc) exec("CREATE INDEX IF NOT EXISTS _nbx_titles_pop ON ${quote(titles)} (media_type, popularity)")
            if ("category" in tc) exec("CREATE INDEX IF NOT EXISTS _nbx_titles_cat ON ${quote(titles)} (category, popularity)")
            if ("collection" in tc) exec("CREATE INDEX IF NOT EXISTS _nbx_titles_coll ON ${quote(titles)} (collection, popularity)")
        }
        if ("created_at" in columns(movieLinks)) exec("CREATE INDEX IF NOT EXISTS _nbx_movie_added ON ${quote(movieLinks)} (created_at)")
        if ("created_at" in columns(episodeLinks)) exec("CREATE INDEX IF NOT EXISTS _nbx_ep_added ON ${quote(episodeLinks)} (created_at)")
    }

    /** Removes segment [k] of [t]: ids in `[k*seg, (k+1)*seg)`. */
    fun deleteSegment(t: Table, k: Long) {
        conn.prepare("DELETE FROM ${quote(t.name)} WHERE id >= ? AND id < ?").use { st ->
            st.bindLong(1, k * t.seg)
            st.bindLong(2, (k + 1) * t.seg)
            st.step()
        }
    }

    /** A segment object `{"t": table index, "k": segment index, "r": rows}` replaces that id range. */
    fun applySegment(schema: List<Table>, seg: Segment) {
        val t = schema.getOrNull(seg.table) ?: throw NebulaException(NebulaError.CORRUPT, "segment for an unknown table")
        deleteSegment(t, seg.k)
        insertRows(t, seg.rows)
    }

    /**
     * A delta `{"u": [[table, rows]...], "d": [[table, ids]...]}`. Every segment it touches is marked dirty
     * ("t:k"), so a later compaction re-downloads it instead of trusting the patched copy.
     */
    fun applyDelta(schema: List<Table>, delta: JSONObject, dirty: MutableSet<String>) {
        delta.optJSONArray("u")?.let { updates ->
            for (i in 0 until updates.length()) {
                val pair = updates.optJSONArray(i) ?: throw NebulaException(NebulaError.CORRUPT, "malformed delta")
                val ti = jsonLong(pair.opt(0)).toInt()
                val t = schema.getOrNull(ti) ?: throw NebulaException(NebulaError.CORRUPT, "delta for an unknown table")
                val rows = pair.optJSONArray(1)
                insertRows(t, rows)
                if (rows != null) for (r in 0 until rows.length()) {
                    val id = jsonLong(rows.optJSONArray(r)?.opt(0))
                    dirty += "$ti:${id / t.seg}"
                }
            }
        }
        delta.optJSONArray("d")?.let { deletes ->
            for (i in 0 until deletes.length()) {
                val pair = deletes.optJSONArray(i) ?: throw NebulaException(NebulaError.CORRUPT, "malformed delta")
                val ti = jsonLong(pair.opt(0)).toInt()
                val t = schema.getOrNull(ti) ?: throw NebulaException(NebulaError.CORRUPT, "delta for an unknown table")
                val ids = pair.optJSONArray(1) ?: JSONArray()
                conn.prepare("DELETE FROM ${quote(t.name)} WHERE id = ?").use { st ->
                    for (j in 0 until ids.length()) {
                        val id = jsonLong(ids.opt(j))
                        st.bindLong(1, id)
                        st.step()
                        st.reset()
                        dirty += "$ti:${id / t.seg}"
                    }
                }
            }
        }
    }

    private fun insertRows(t: Table, rows: JSONArray?) {
        if (rows == null || rows.length() == 0) return
        insertRows(t, (0 until rows.length()).map { i ->
            val row = rows.optJSONArray(i) ?: throw NebulaException(NebulaError.CORRUPT, "malformed catalog row")
            Array(row.length()) { c -> row.opt(c) }
        })
    }

    private fun insertRows(t: Table, rows: List<Array<Any?>>) {
        if (rows.isEmpty()) return
        val marks = List(t.cols.size) { "?" }.joinToString(", ")
        conn.prepare("INSERT OR REPLACE INTO ${quote(t.name)} VALUES ($marks)").use { st ->
            for (row in rows) {
                if (row.size != t.cols.size) throw NebulaException(NebulaError.CORRUPT, "row does not match the columns of ${t.name}")
                for (c in row.indices) bind(st, c + 1, row[c])
                st.step()
                st.reset()
                st.clearBindings()
            }
        }
    }

    fun readMeta(): Map<String, String> {
        if (!hasTable("_nebula_meta")) return emptyMap()
        val out = HashMap<String, String>()
        conn.prepare("SELECT key, value FROM _nebula_meta").use { st ->
            while (st.step()) out[st.getText(0)] = st.getText(1)
        }
        return out
    }

    fun writeMeta(meta: Map<String, String>) = transaction {
        exec("CREATE TABLE IF NOT EXISTS _nebula_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        exec("DELETE FROM _nebula_meta")
        conn.prepare("INSERT INTO _nebula_meta (key, value) VALUES (?, ?)").use { st ->
            for ((k, v) in meta) {
                st.bindText(1, k)
                st.bindText(2, v)
                st.step()
                st.reset()
            }
        }
    }

    /** Titles that have at least one link, and the number of links. */
    fun counts(): CatalogCounts {
        val meta = readMeta()
        val titles = meta["titles_table"].orEmpty()
        if (titles.isEmpty()) return CatalogCounts(0, 0, 0)
        val movieT = meta["movie_links_table"].orEmpty()
        val episodeT = meta["episode_links_table"].orEmpty()
        val tq = quote(titles)
        fun count(sql: String) = conn.prepare(sql).use { st -> if (st.step()) st.getLong(0) else 0L }
        val movies = if (movieT.isEmpty()) 0 else count(
            "SELECT COUNT(*) FROM $tq t WHERE t.media_type = 'movie' AND EXISTS (SELECT 1 FROM ${quote(movieT)} l WHERE l.title_id = t.id)",
        )
        val series = if (episodeT.isEmpty()) 0 else count(
            "SELECT COUNT(*) FROM $tq t WHERE t.media_type = 'series' AND EXISTS (SELECT 1 FROM ${quote(episodeT)} l WHERE l.title_id = t.id)",
        )
        var links = 0L
        if (movieT.isNotEmpty()) links += count("SELECT COUNT(*) FROM ${quote(movieT)}")
        if (episodeT.isNotEmpty()) links += count("SELECT COUNT(*) FROM ${quote(episodeT)}")
        return CatalogCounts(movies, series, links)
    }

    /**
     * (Re)builds the accent-insensitive title search index. Skipped when the titles table lacks the columns it
     * indexes; the reader then falls back to a plain LIKE.
     */
    fun rebuildSearch(titlesTable: String) {
        exec("DROP TABLE IF EXISTS _nbx_titles_fts")
        if (!columns(titlesTable).containsAll(listOf("id", "title", "original_title"))) return
        exec(
            "CREATE VIRTUAL TABLE _nbx_titles_fts USING fts5(title, original_title, content=${quote(titlesTable)}, " +
                "content_rowid='id', tokenize='unicode61 remove_diacritics 2')",
        )
        exec("INSERT INTO _nbx_titles_fts(_nbx_titles_fts) VALUES ('rebuild')")
    }

    private fun columns(table: String): Set<String> =
        conn.prepare("SELECT name FROM pragma_table_info(?)").use { st ->
            st.bindText(1, table)
            buildSet { while (st.step()) add(st.getText(0)) }
        }

    private fun hasTable(name: String): Boolean =
        conn.prepare("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?").use { st ->
            st.bindText(1, name)
            st.step()
        }

    companion object {
        private val IDENT = Regex("[A-Za-z0-9_]+")

        fun open(file: File): CatalogDb = try {
            CatalogDb(BundledSQLiteDriver().open(file.path))
        } catch (e: Exception) {
            throw NebulaException(NebulaError.STORAGE, "cannot open ${file.name}: ${e.message}", e)
        }

        /** Quotes a table or column name from the catalog; anything but `[A-Za-z0-9_]` is refused. */
        fun quote(name: String): String {
            if (!IDENT.matches(name)) throw NebulaException(NebulaError.CORRUPT, "invalid table or column name")
            return "\"$name\""
        }

        private fun bind(st: SQLiteStatement, index: Int, v: Any?) {
            when (v) {
                null, JSONObject.NULL -> st.bindNull(index)
                is Boolean -> st.bindLong(index, if (v) 1 else 0)
                is Int, is Long, is Short, is Byte -> st.bindLong(index, (v as Number).toLong())
                is Number -> {
                    val d = v.toDouble()
                    if (d % 1.0 == 0.0 && d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble()) st.bindLong(index, d.toLong())
                    else st.bindDouble(index, d)
                }
                is String -> st.bindText(index, v)
                else -> st.bindText(index, v.toString())
            }
        }
    }
}

/** A JSON number or numeric string as Long, else 0 (the original's `json_i64`). */
internal fun jsonLong(v: Any?): Long = when (v) {
    is Number -> v.toLong()
    is String -> v.trim().toLongOrNull() ?: 0
    else -> 0
}

/** A JSON value as the text the sync stores in its metadata (the original's `json_string`). */
internal fun jsonString(v: Any?): String = when (v) {
    null -> ""
    is String -> v
    else -> v.toString()
}
