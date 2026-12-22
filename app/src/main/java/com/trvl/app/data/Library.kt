package com.trvl.app.data

import androidx.compose.runtime.mutableIntStateOf
import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.Quality
import com.trvl.app.catalog.TitleCard
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * What a resume point or watched mark belongs to, keyed by TMDB id (stable across syncs, unlike the catalog's
 * row ids). Same keys as Replayer: several files of the same episode share one.
 */
fun movieKey(tmdbId: Long) = "m:$tmdbId"
fun episodeKey(tmdbId: Long, season: Int, episode: Int) = "s:$tmdbId:$season:$episode"

/** Where playback stopped, in milliseconds. */
data class ResumePoint(val positionMs: Long, val durationMs: Long) {
    val fraction: Float? get() = if (durationMs > 0) positionMs.toFloat() / durationMs else null
}

/** What was playing: the title as its card showed it, and the file (`nebula://…`), so it can be replayed as is. */
data class Playing(val card: TitleCard, val uri: String, val season: Int? = null, val episode: Int? = null)

/** An unfinished film or episode. */
data class Watching(val key: String, val playing: Playing, val point: ResumePoint, val at: Instant)

/** A file's audio and subtitle choice: track ids, subtitle "off" for none; [subtitleDelayMs] > 0 shows them later. */
data class TrackPick(val audio: String?, val subtitle: String?, val subtitleDelayMs: Int = 0)

/** What makes a track the same one in another file, where its id differs. Label and language as the file gives them. */
data class TrackTraits(val language: String?, val label: String?, val forced: Boolean = false)

/** A series' last audio and subtitle choice, for the episodes without their own [TrackPick]. */
data class SeriesTracks(val audio: TrackTraits? = null, val subtitle: TrackTraits? = null, val subtitleOff: Boolean = false)

/**
 * The track of another episode that is the one [wanted]: same language and same forced state, the same label first,
 * else the first. A track without a language only matches by label. Null: nothing like it, keep the defaults.
 */
fun matchTrack(wanted: TrackTraits, tracks: List<TrackTraits>): Int? {
    val alike = tracks.indices.filter { tracks[it].language == wanted.language && tracks[it].forced == wanted.forced }
    return alike.firstOrNull { wanted.label != null && tracks[it].label == wanted.label }
        ?: alike.firstOrNull().takeIf { wanted.language != null }
}

/**
 * Resume points, watched marks, My List and track picks, on this device only. Adapted from Replayer's Library.
 * [persist] stores the JSON (SharedPreferences in the app, nothing in tests). Thread-safe; [revision] is
 * Compose state, so lists redraw on any change. Unreadable data just starts empty: it is convenience data.
 */
class Library(json: String?, private val persist: (String) -> Unit) {
    private val tracks = HashMap<String, Pair<TrackPick, Instant>>() // by file uri
    private val seriesTracks = HashMap<Long, Pair<SeriesTracks, Instant>>() // by TMDB id
    private val softwareAudio = HashMap<String, Pair<Boolean, Instant>>() // by [titleKey]
    private val resume = LinkedHashMap<String, Pair<ResumePoint, Instant>>()
    private val playing = HashMap<String, Playing>()
    private val watched = HashMap<String, Instant>()
    private val myList = HashMap<Pair<MediaType, Long>, Pair<TitleCard, Instant>>()
    val revision = mutableIntStateOf(0)

    init {
        runCatching { decode(JSONObject(json ?: "{}")) }
    }

    /** Called when playback starts, so a later resume point can be listed and replayed. */
    @Synchronized fun notePlaying(key: String, p: Playing) { playing[key] = p }

    /** Unfinished films and episodes, most recent first; one per title (a series shows its latest episode). */
    @Synchronized fun watching(): List<Watching> = resume.entries
        .mapNotNull { (k, v) -> playing[k]?.let { Watching(k, it, v.first, v.second) to v.second } }
        .sortedByDescending { it.second }.map { it.first }
        .distinctBy { it.playing.card.type to it.playing.card.tmdbId }

    /** Null for an "up next" entry (position 0): it starts from the beginning, no resume question. */
    @Synchronized fun resumePoint(key: String): ResumePoint? = resume[key]?.first?.takeIf { it.positionMs > 0 }
    @Synchronized fun isWatched(key: String) = key in watched

    /** Watched episodes of one series, for the season view. */
    @Synchronized fun watchedEpisodes(tmdbId: Long): Set<Pair<Int, Int>> = watched.keys
        .filter { it.startsWith("s:$tmdbId:") }
        .mapNotNull { k -> k.split(':').let { p -> p.getOrNull(2)?.toIntOrNull()?.let { s -> p.getOrNull(3)?.toIntOrNull()?.let { s to it } } } }
        .toSet()

    /** While playing and on leaving the player. Past [WATCHED_AT] it marks watched and forgets the resume point. */
    @Synchronized
    fun savePosition(key: String, positionMs: Long, durationMs: Long) {
        when {
            durationMs > 0 && positionMs >= durationMs * WATCHED_AT -> {
                resume.remove(key)
                watched[key] = Instant.now()
            }
            positionMs >= RESUME_FROM_MS -> {
                resume[key] = ResumePoint(positionMs, durationMs) to Instant.now()
                if (resume.size > MAX_RESUME_POINTS) resume.remove(resume.minBy { it.value.second }.key)
            }
            else -> return
        }
        save()
    }

    /**
     * After an episode is finished: [next] stays in Continue watching at its start, so the series does not drop out
     * of it until the next one has played for [RESUME_FROM_MS]. Never replaces a real resume point or a watched mark.
     */
    @Synchronized
    fun upNext(key: String, next: Playing) {
        if (key in resume || key in watched) return
        playing[key] = next
        resume[key] = ResumePoint(0, 0) to Instant.now()
        save()
    }

    /** Every episode of a series watched (and out of Continue watching), or none. [episodes]: (season, episode). */
    @Synchronized
    fun setSeriesWatched(tmdbId: Long, episodes: Collection<Pair<Int, Int>>, value: Boolean) {
        val prefix = "s:$tmdbId:"
        if (value) {
            val now = Instant.now()
            episodes.forEach { (s, e) -> watched[episodeKey(tmdbId, s, e)] = now }
            resume.keys.removeAll { it.startsWith(prefix) }
        } else watched.keys.removeAll { it.startsWith(prefix) }
        save()
    }

    /** True when every one of [episodes] is watched (and there is at least one). */
    @Synchronized
    fun isSeriesWatched(tmdbId: Long, episodes: Collection<Pair<Int, Int>>) =
        episodes.isNotEmpty() && episodes.all { (s, e) -> episodeKey(tmdbId, s, e) in watched }

    @Synchronized
    fun setWatched(key: String, value: Boolean) {
        if (value) {
            watched[key] = Instant.now()
            resume.remove(key)
        } else watched.remove(key)
        save()
    }

    /** Out of Continue watching without marking anything watched; a series forgets every episode's resume point. */
    @Synchronized
    fun removeFromWatching(card: TitleCard) {
        if (card.type == MediaType.MOVIE) resume.remove(movieKey(card.tmdbId))
        else resume.keys.removeAll { it.startsWith("s:${card.tmdbId}:") }
        save()
    }

    @Synchronized fun inMyList(type: MediaType, tmdbId: Long) = (type to tmdbId) in myList

    /** Newest first. */
    @Synchronized fun myList(): List<TitleCard> = myList.values.sortedByDescending { it.second }.map { it.first }

    @Synchronized
    fun setInMyList(card: TitleCard, value: Boolean) {
        val k = card.type to card.tmdbId
        if (value) myList[k] = card to Instant.now() else myList.remove(k)
        save()
    }

    @Synchronized fun tracksFor(uri: String): TrackPick? = tracks[uri]?.first

    /** Keeps what was picked; a null field keeps the saved one. */
    @Synchronized
    fun saveTracks(uri: String, audio: String? = null, subtitle: String? = null, subtitleDelayMs: Int? = null) {
        val old = tracks[uri]?.first
        tracks[uri] = TrackPick(audio ?: old?.audio, subtitle ?: old?.subtitle, subtitleDelayMs ?: old?.subtitleDelayMs ?: 0) to Instant.now()
        if (tracks.size > MAX_TRACK_PICKS) tracks.remove(tracks.minBy { it.value.second }.key)
        save()
    }

    @Synchronized fun seriesTracksFor(tmdbId: Long): SeriesTracks? = seriesTracks[tmdbId]?.first

    @Synchronized
    fun saveSeriesTracks(tmdbId: Long, change: (SeriesTracks) -> SeriesTracks) {
        seriesTracks[tmdbId] = change(seriesTracks[tmdbId]?.first ?: SeriesTracks()) to Instant.now()
        if (seriesTracks.size > MAX_TRACK_PICKS) seriesTracks.remove(seriesTracks.minBy { it.value.second }.key)
        save()
    }

    private fun titleKey(card: TitleCard) = "${card.type.name}:${card.tmdbId}"

    /** Whether this title's audio is decoded in the app, chosen in its player; null follows the setting. */
    @Synchronized fun softwareAudioFor(card: TitleCard): Boolean? = softwareAudio[titleKey(card)]?.first

    @Synchronized
    fun saveSoftwareAudio(card: TitleCard, value: Boolean?) {
        if (value == null) softwareAudio.remove(titleKey(card)) else softwareAudio[titleKey(card)] = value to Instant.now()
        if (softwareAudio.size > MAX_TRACK_PICKS) softwareAudio.remove(softwareAudio.minBy { it.value.second }.key)
        save()
    }

    @Synchronized
    fun encode(): String = JSONObject()
        .put("resume", JSONObject().apply {
            resume.forEach { (k, v) ->
                val o = JSONObject().put("position", v.first.positionMs).put("duration", v.first.durationMs).put("updated", v.second.toString())
                playing[k]?.let { p ->
                    o.put("card", cardToJson(p.card)).put("uri", p.uri)
                    p.season?.let { o.put("season", it) }
                    p.episode?.let { o.put("episode", it) }
                }
                put(k, o)
            }
        })
        .put("watched", JSONObject().apply { watched.forEach { (k, v) -> put(k, v.toString()) } })
        .put("tracks", JSONObject().apply {
            tracks.forEach { (k, v) ->
                put(k, JSONObject().apply {
                    v.first.audio?.let { put("audio", it) }
                    v.first.subtitle?.let { put("subtitle", it) }
                    if (v.first.subtitleDelayMs != 0) put("subtitleDelayMs", v.first.subtitleDelayMs)
                    put("updated", v.second.toString())
                })
            }
        })
        .put("seriesTracks", JSONObject().apply {
            seriesTracks.forEach { (k, v) ->
                put(k.toString(), JSONObject().apply {
                    v.first.audio?.let { put("audio", traitsToJson(it)) }
                    v.first.subtitle?.let { put("subtitle", traitsToJson(it)) }
                    if (v.first.subtitleOff) put("subtitleOff", true)
                    put("updated", v.second.toString())
                })
            }
        })
        .put("softwareAudio", JSONObject().apply {
            softwareAudio.forEach { (k, v) -> put(k, JSONObject().put("on", v.first).put("updated", v.second.toString())) }
        })
        .put("myList", JSONArray().apply {
            myList.values.forEach { (card, at) -> put(JSONObject().put("card", cardToJson(card)).put("added", at.toString())) }
        })
        .toString()

    private fun decode(o: JSONObject) {
        o.optJSONObject("resume")?.let { r ->
            for (k in r.keys()) {
                val v = r.optJSONObject(k) ?: continue
                val at = instant(v.optString("updated")) ?: continue
                resume[k] = ResumePoint(v.optLong("position"), v.optLong("duration")) to at
                val card = cardFromJson(v.optJSONObject("card")) ?: continue
                val uri = v.optString("uri").ifBlank { null } ?: continue
                playing[k] = Playing(card, uri, v.optInt("season", -1).takeIf { it >= 0 }, v.optInt("episode", -1).takeIf { it >= 0 })
            }
        }
        o.optJSONObject("tracks")?.let { t ->
            for (k in t.keys()) {
                val v = t.optJSONObject(k) ?: continue
                val at = instant(v.optString("updated")) ?: continue
                val audio = v.optString("audio").ifEmpty { null }
                val subtitle = v.optString("subtitle").ifEmpty { null }
                val delay = v.optInt("subtitleDelayMs", 0)
                if (audio != null || subtitle != null || delay != 0) tracks[k] = TrackPick(audio, subtitle, delay) to at
            }
        }
        o.optJSONObject("seriesTracks")?.let { t ->
            for (k in t.keys()) {
                val id = k.toLongOrNull() ?: continue
                val v = t.optJSONObject(k) ?: continue
                val at = instant(v.optString("updated")) ?: continue
                seriesTracks[id] = SeriesTracks(traitsFromJson(v.optJSONObject("audio")), traitsFromJson(v.optJSONObject("subtitle")), v.optBoolean("subtitleOff")) to at
            }
        }
        o.optJSONObject("softwareAudio")?.let { t ->
            for (k in t.keys()) {
                val v = t.optJSONObject(k) ?: continue
                softwareAudio[k] = v.optBoolean("on") to (instant(v.optString("updated")) ?: continue)
            }
        }
        o.optJSONObject("watched")?.let { w -> for (k in w.keys()) instant(w.optString(k))?.let { watched[k] = it } }
        o.optJSONArray("myList")?.let { f ->
            for (i in 0 until f.length()) {
                val e = f.optJSONObject(i) ?: continue
                val card = cardFromJson(e.optJSONObject("card")) ?: continue
                val at = instant(e.optString("added")) ?: continue
                myList[card.type to card.tmdbId] = card to at
            }
        }
    }

    private fun save() {
        persist(encode())
        revision.intValue++
    }

    companion object {
        /** Past this share of the runtime a title counts as watched (credits). */
        const val WATCHED_AT = 0.9

        /** Resume only past this point; earlier just starts over. */
        const val RESUME_FROM_MS = 30_000L
        const val MAX_RESUME_POINTS = 500
        const val MAX_TRACK_PICKS = 500

        private fun instant(s: String) = runCatching { Instant.parse(s) }.getOrNull()
    }
}

private fun traitsToJson(t: TrackTraits) = JSONObject().apply {
    t.language?.let { put("language", it) }
    t.label?.let { put("label", it) }
    if (t.forced) put("forced", true)
}

private fun traitsFromJson(o: JSONObject?): TrackTraits? =
    o?.let { TrackTraits(it.optString("language").ifEmpty { null }, it.optString("label").ifEmpty { null }, it.optBoolean("forced")) }

/**
 * The card as it was when saved, so My List and Continue watching show without the catalog. The catalog row id
 * is not kept (a sync can renumber it): screens look the title up again by type and TMDB id.
 */
private fun cardToJson(c: TitleCard) = JSONObject()
    .put("tmdbId", c.tmdbId).put("type", c.type.db).put("title", c.title)
    .put("year", c.year ?: JSONObject.NULL).put("poster", c.posterPath ?: JSONObject.NULL)
    .put("backdrop", c.backdropPath ?: JSONObject.NULL).put("rating", c.rating ?: JSONObject.NULL)
    .put("best", c.best.rank).put("hdr", c.hasHdr)

private fun cardFromJson(o: JSONObject?): TitleCard? {
    o ?: return null
    val id = o.optLong("tmdbId", -1).takeIf { it > 0 } ?: return null
    val title = o.optString("title").ifBlank { return null }
    val type = MediaType.entries.firstOrNull { it.db == o.optString("type") } ?: return null
    fun str(k: String) = if (o.isNull(k)) null else o.optString(k).ifBlank { null }
    return TitleCard(
        titleId = 0, tmdbId = id, type = type, title = title,
        year = if (o.isNull("year")) null else o.optInt("year"),
        posterPath = str("poster"), backdropPath = str("backdrop"),
        rating = if (o.isNull("rating")) null else o.optDouble("rating"),
        best = Quality.ofRank(o.optInt("best")), hasHdr = o.optBoolean("hdr"),
    )
}
