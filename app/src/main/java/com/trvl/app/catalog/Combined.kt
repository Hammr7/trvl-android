package com.trvl.app.catalog

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.trvl.app.data.Playback
import com.trvl.app.data.TmdbLogos
import com.trvl.app.player.FileFactsStore
import com.trvl.app.reborn.*
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.util.Locale

internal fun mergeRanks(a: List<TitleCard>, b: List<TitleCard>): List<TitleCard> {
    val seen = HashSet<Pair<MediaType, Long>>()
    return buildList {
        for (i in 0 until maxOf(a.size, b.size)) {
            for (c in listOfNotNull(a.getOrNull(i), b.getOrNull(i)).sortedBy { it.tmdbId }) {
                if (c.tmdbId <= 0 || seen.add(c.type to c.tmdbId)) add(c)
            }
        }
    }
}

private fun JSONObject.text(k: String) = optString(k).takeUnless { it.isBlank() || it == "null" }
private fun JSONObject.poster() = text("poster")?.substringAfterLast('/')?.let { "/$it" }?.takeIf { TmdbImages.poster(it) != null }

class CatalogRepository private constructor(
    private val nebula: NebulaReader?, private val api: Reborn?, file: File?,
) : AutoCloseable {
    companion object {
        fun open(file: File) = NebulaReader.open(file)?.let { CatalogRepository(it, null, null) }

        internal fun combined(file: File): CatalogRepository? {
            val secrets = Playback.secrets
            val api = secrets.reborn()
            val n = if (secrets.nebulaEnabled) runCatching { NebulaReader.open(file) }.getOrElse {
                if (api == null) throw it else null
            } else null
            if (n == null && api == null) return null
            return CatalogRepository(n, api, File(file.parentFile, "catalog.sqlite"))
        }

        const val TOP_RATED_POOL = NebulaReader.TOP_RATED_POOL
        const val RECENT_LINKS = NebulaReader.RECENT_LINKS
    }

    val hasNebula get() = nebula != null

    private val db = file?.let { BundledSQLiteDriver().open(it.path) }
    private val origin = api?.base.orEmpty()
    @Volatile var isClosed = false
        private set

    init {
        execute("PRAGMA busy_timeout=5000")
        execute("CREATE TABLE IF NOT EXISTS titles(kind TEXT, tmdb INTEGER, origin TEXT, data TEXT, PRIMARY KEY(kind,tmdb,origin))")
        execute("CREATE TABLE IF NOT EXISTS pages(origin TEXT, list TEXT, kind TEXT, pos INTEGER, tmdb INTEGER, PRIMARY KEY(origin,list,kind,pos))")
        execute("CREATE TABLE IF NOT EXISTS metadata(kind TEXT, tmdb INTEGER, language TEXT, season INTEGER, data TEXT, PRIMARY KEY(kind,tmdb,language,season))")
    }

    @Synchronized private fun execute(sql: String, vararg args: Any): List<String> {
        if (isClosed || db == null) return emptyList()
        return db.prepare(sql).use { st ->
            args.forEachIndexed { i, v -> if (v is Number) st.bindLong(i+1, v.toLong()) else st.bindText(i+1, v.toString()) }
            buildList { while (st.step()) add(st.getText(0)) }
        }
    }

    @Synchronized override fun close() {
        if (isClosed) return
        isClosed = true
        db?.close()
        nebula?.close()
    }

    private fun saved(type: MediaType, id: Long) = if (api == null) null else
        execute("SELECT data FROM titles WHERE kind=? AND tmdb=? AND origin=?", type.db, id, origin).firstOrNull()?.let(::JSONObject)

    private fun remoteCard(type: MediaType, t: JSONObject): TitleCard {
        val id = t.getLong("tmdbid")
        val n = nebula?.card(type, id)
        val title = t.text("title")
        return n?.copy(posterPath = n.posterPath ?: t.poster(), title = listOfNotNull(n.title, title).maxBy { it.length })
            ?: TitleCard(-(id * 2 + type.ordinal), id, type, title.orEmpty(), t.optInt("year").takeIf { it > 0 },
                t.poster(), null, null, Quality.of(t.optString("quality")), t.optBoolean("hdr"))
    }

    private fun page(type: MediaType, list: String, offset: Int, limit: Int, refresh: Boolean): List<TitleCard> {
        if (api == null || isClosed) return emptyList()
        val fresh = if (refresh) runCatching { requireNotNull(api).page(list, type, offset, limit) }.getOrNull() else null
        if (fresh != null) synchronized(this) {
            execute("BEGIN IMMEDIATE")
            try {
                execute("DELETE FROM pages WHERE origin=? AND list=? AND kind=? AND pos>=? AND pos<?", origin, list, type.db, offset, offset+limit)
                fresh.forEachIndexed { i, t ->
                    val id = t.getLong("tmdbid")
                    execute("INSERT OR REPLACE INTO titles VALUES(?,?,?,?)", type.db, id, origin, t)
                    execute("INSERT OR REPLACE INTO pages VALUES(?,?,?,?,?)", origin, list, type.db, offset+i, id)
                }
                execute("COMMIT")
            } catch (e: Exception) { execute("ROLLBACK"); throw e }
        }
        val items = fresh ?: execute("SELECT data FROM pages JOIN titles USING(kind,tmdb,origin) WHERE origin=? AND list=? AND kind=? AND pos>=? AND pos<? ORDER BY pos",
            origin, list, type.db, offset, offset+limit).map(::JSONObject)
        return items.map { remoteCard(type, it) }
    }

    fun row(kind: RowKind, type: MediaType, limit: Int = 30): List<TitleCard> {
        val list = when(kind) { RowKind.NEW_RELEASES -> "new"; RowKind.RECENTLY_ADDED -> "recent"; else -> "popular" }
        val local = nebula?.row(kind, type, limit).orEmpty()
        val remote = page(type, list, 0, limit, false)
        return mergeRanks(local, if (kind == RowKind.TOP_RATED) remote.filter { it.rating != null }.sortedByDescending { it.rating } else remote).take(limit)
    }

    fun refreshRow(kind: RowKind, type: MediaType) {
        if (api == null || kind == RowKind.TOP_RATED) return
        page(type, when(kind) { RowKind.NEW_RELEASES -> "new"; RowKind.RECENTLY_ADDED -> "recent"; else -> "popular" }, 0, 30, true)
    }

    fun category(category: String, limit: Int = 30) = nebula?.category(category, limit).orEmpty()
    fun genres(type: MediaType) = nebula?.genres(type).orEmpty()
    fun categories() = nebula?.categories().orEmpty()
    fun allGenres() = nebula?.allGenres().orEmpty()
    fun collection(name: String) = nebula?.collection(name).orEmpty()
    fun collections(offset: Int, limit: Int) = nebula?.collections(offset, limit).orEmpty()

    fun browse(f: BrowseFilter, offset: Int, limit: Int): List<TitleCard> {
        if (api == null || f.category != null) return nebula?.browse(f, offset, limit).orEmpty()
        val list = when(f.sort) { Sort.NEWEST -> "new"; Sort.RECENTLY_ADDED -> "recent"; else -> "popular" }
        val local = nebula?.browse(f, 0, offset+limit).orEmpty()
        val next = page(f.type, list, offset, limit, true)
        val remote = (page(f.type, list, 0, offset, false)+next).filter {
            (f.minYear == null || (it.year ?: 0) >= f.minYear) && (f.maxYear == null || (it.year ?: Int.MAX_VALUE) <= f.maxYear) &&
                (!f.uhdOnly || it.best == Quality.UHD) && (!f.hdrOnly || it.hasHdr) &&
                (f.genre == null || it in local)
        }
        val merged = mergeRanks(local, when (f.sort) {
            Sort.TITLE -> remote.sortedBy { it.title }
            Sort.RATING -> remote.sortedByDescending { it.rating }
            else -> remote
        })
        return merged.drop(offset).take(limit)
    }

    @Volatile internal var unmatched: Pair<String, List<Release>> = "" to emptyList()
        private set

    fun search(query: String, filter: SearchFilter = SearchFilter(), limit: Int = 40): List<TitleCard> {
        val local = nebula?.search(query, filter, limit).orEmpty()
        if (api == null || query.isBlank()) return local
        val hits = runCatching { requireNotNull(api).search(query) }.getOrDefault(emptyList())
        unmatched = query to hits.filter { it.type == null || it.tmdb == null }
        val remote = hits.mapNotNull { r ->
            val type = r.type ?: return@mapNotNull null
            val id = r.tmdb ?: return@mapNotNull null
            val t = saved(type, id) ?: JSONObject().put("tmdbid", id).put("title", r.attrs["tvtitle"] ?: r.name)
                .put("year", r.attrs["year"]).put("quality", r.attrs["resolution"]).put("hdr", r.name.contains("hdr", true))
            execute("INSERT OR IGNORE INTO titles VALUES(?,?,?,?)", type.db, id, origin, t)
            remoteCard(type, t)
        }.filter { (filter.minYear == null || (it.year ?: 0) >= filter.minYear) &&
            (filter.maxYear == null || (it.year ?: Int.MAX_VALUE) <= filter.maxYear) &&
            (!filter.uhdOnly || it.best == Quality.UHD) && (!filter.hdrOnly || it.hasHdr) && (filter.genre == null || it in local) }
        return mergeRanks(local, remote).take(limit)
    }

    fun card(type: MediaType, tmdbId: Long): TitleCard? = nebula?.card(type, tmdbId) ?: saved(type, tmdbId)?.let { remoteCard(type, it) }
    fun card(titleId: Long): TitleCard? = if (titleId >= 0) nebula?.card(titleId)
        else card(MediaType.entries[(-titleId % 2).toInt()], -titleId / 2)

    private fun metadata(c: TitleCard, season: Int = -1): JSONObject? {
        if (db == null || c.tmdbId <= 0) return null
        val language = Locale.getDefault().toLanguageTag()
        val key = Playback.secrets.tmdbKey()
        val cached = execute("SELECT data FROM metadata WHERE kind=? AND tmdb=? AND language=? AND season=?", c.type.db, c.tmdbId, language, season)
            .firstOrNull()?.let(::JSONObject)
        if (key == null || (cached != null && System.currentTimeMillis()-cached.optLong("_at") < 86400000)) return cached
        val path = (if (season < 0) "" else "/season/$season") + "?language=$language"
        val data = TmdbLogos.request(c.type, c.tmdbId, key, path) ?: return cached
        data.put("_at", System.currentTimeMillis())
        execute("INSERT OR REPLACE INTO metadata VALUES(?,?,?,?,?)", c.type.db, c.tmdbId, language, season, data)
        return data
    }

    /** ISO 639-1, from TMDB: null without the user's key. Blocking. */
    fun originalLanguage(c: TitleCard): String? = metadata(c)?.text("original_language")

    private val opened = object : LinkedHashMap<Long, List<Source>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<Source>>?) = size > 4
    }
    fun detail(titleId: Long): TitleDetail? {
        val n = nebula?.detail(titleId)
        val c = n?.card ?: card(titleId) ?: return null
        val r = saved(c.type, c.tmdbId)
        val releases = runCatching { api?.files(c.type, c.tmdbId) }.getOrNull().orEmpty().mapIndexed { i, f -> f.source(i) }
        synchronized(opened) { opened[titleId] = releases }
        val meta = metadata(c)
        val seasons = n?.seasons.orEmpty().associateBy { it.number }.toMutableMap()
        releases.groupBy { it.season }.forEach { (s, files) ->
            if (s != null && s !in seasons) seasons[s] = SeasonInfo(s, "", null, files.mapNotNull { it.episode }.distinct().size, null)
        }
        val genres = meta?.optJSONArray("genres") ?: JSONArray()
        val title = meta?.text("title") ?: meta?.text("name") ?: c.title
        return TitleDetail(c.copy(title = title, posterPath = meta?.text("poster_path") ?: c.posterPath,
            backdropPath = meta?.text("backdrop_path") ?: c.backdropPath,
            rating = meta?.optDouble("vote_average")?.takeIf { it > 0 } ?: c.rating),
            meta?.text("original_title") ?: meta?.text("original_name") ?: n?.originalTitle.orEmpty(),
            meta?.text("overview") ?: listOfNotNull(n?.overview, r?.text("overview")).maxByOrNull { it.length }.orEmpty(),
            meta?.text("release_date") ?: meta?.text("first_air_date") ?: n?.releaseDate ?: r?.text("release_date"),
            meta?.optInt("runtime")?.takeIf { it > 0 }?.times(60) ?: n?.durationSec,
            (0 until genres.length()).mapNotNull { genres.optJSONObject(it)?.text("name") }.ifEmpty { n?.genres.orEmpty() },
            n?.category.orEmpty(), n?.collection, n?.imdbId, seasons.values.sortedBy { it.number }, meta?.text("original_language"))
    }

    private fun files(id: Long) = synchronized(opened) { opened[id].orEmpty() }
    fun packs(id: Long, season: Int) = files(id).filter { it.season == season && it.episode == null }
    fun movieSources(titleId: Long) = (nebula?.movieSources(titleId).orEmpty() + files(titleId)).map(FileFactsStore::apply)
    fun episodes(titleId: Long, season: Int): List<Episode> {
        val all = nebula?.episodes(titleId, season).orEmpty().flatMap { it.sources } + files(titleId).filter { it.season == season }
        return all.filter { it.episode != null }.groupBy { it.episode!! }.toSortedMap().map { (e, s) -> Episode(season, e, s.map(FileFactsStore::apply)) }
    }

    fun episodeNames(id: Long, season: Int): Map<Int, String> {
        val data = card(id)?.let { metadata(it, season) }?.optJSONArray("episodes") ?: return emptyMap()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it) }.associate { it.optInt("episode_number") to it.optString("name") }
    }
}
