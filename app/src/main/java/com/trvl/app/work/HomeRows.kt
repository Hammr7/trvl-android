package com.trvl.app.work

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.tv.TvContract
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import com.trvl.app.MainActivity
import com.trvl.app.R
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.RowKind
import com.trvl.app.catalog.TitleCard
import com.trvl.app.catalog.TmdbImages
import com.trvl.app.data.Library
import com.trvl.app.data.Watching
import com.trvl.app.data.movieKey
import org.json.JSONObject

/** A title to open in the app, from a card on the TV's home screen. */
data class TitleRef(val type: MediaType, val tmdbId: Long)

/** One card on the home screen. Only strings and numbers, so its hash is the same in every process. */
data class HomeProgram(
    val key: String, val movie: Boolean, val tmdbId: Long, val title: String, val art: String?, val wideArt: Boolean,
    val season: Int? = null, val episode: Int? = null, val positionMs: Long = 0, val durationMs: Long = 0,
    /** Watch Next: when it was last watched. The app's own row: its place, higher first. */
    val order: Long = 0,
)

/**
 * A card the app put on the home screen. The user removed it there if it is not [browsable], or if it is gone (no
 * [id]): the documentation says launchers hide it, but Android TV's own deletes it.
 */
data class PublishedProgram(val id: Long?, val key: String?, val signature: Int, val browsable: Boolean)

/** The cards in the provider, plus those [remembered] (key to signature) from the last update that are gone from it. */
fun withRemoved(present: List<PublishedProgram>, remembered: Map<String, Int>): List<PublishedProgram> {
    val keys = present.mapNotNull { it.key }.toSet()
    return present + remembered.filterKeys { it !in keys }.map { (key, signature) -> PublishedProgram(null, key, signature, false) }
}

/** What to change so the published cards become the wanted ones. */
data class HomeChanges(val delete: List<Long> = emptyList(), val update: List<Pair<Long, HomeProgram>> = emptyList(), val insert: List<HomeProgram> = emptyList())

/**
 * Touches only the cards that changed. A card the user removed from the home screen stays away until it changes: in
 * Watch Next, until the title is played again. A recommendation ([sticky]) stays away as long as it is recommended.
 */
fun homeChanges(published: List<PublishedProgram>, wanted: List<HomeProgram>, sticky: Boolean = false): HomeChanges {
    val byKey = wanted.associateBy { it.key }
    val kept = HashSet<String>()
    val delete = ArrayList<Long>()
    val update = ArrayList<Pair<Long, HomeProgram>>()
    for (p in published) {
        val w = p.key?.let(byKey::get)
        val same = w != null && p.signature == w.hashCode()
        // Only the system can make a removed card visible again, so one that is due back is a new card.
        if (w == null || (!same && !p.browsable && !sticky) || !kept.add(w.key)) p.id?.let(delete::add)
        else if (!same && p.browsable && p.id != null) update += p.id to w
    }
    return HomeChanges(delete, update, wanted.filter { it.key !in kept })
}

fun watchNextPrograms(items: List<Watching>): List<HomeProgram> = items.take(HomeRows.MAX).map { w ->
    program(w.key, w.playing.card).copy(
        season = w.playing.season, episode = w.playing.episode,
        positionMs = w.point.positionMs, durationMs = w.point.durationMs, order = w.at.toEpochMilli(),
    )
}

/** Films and series by turns, without what [skip] already covers. */
fun recommendedPrograms(movies: List<TitleCard>, series: List<TitleCard>, skip: (TitleCard) -> Boolean): List<HomeProgram> {
    val m = movies.filterNot(skip)
    val s = series.filterNot(skip)
    val mixed = (0 until maxOf(m.size, s.size)).flatMap { listOfNotNull(m.getOrNull(it), s.getOrNull(it)) }.take(HomeRows.MAX)
    return mixed.mapIndexed { i, c -> program("${c.type}:${c.tmdbId}", c).copy(order = (mixed.size - i).toLong()) }
}

private fun program(key: String, c: TitleCard): HomeProgram {
    val wide = TmdbImages.backdrop(c.backdropPath)
    return HomeProgram(key, c.type == MediaType.MOVIE, c.tmdbId, c.title, wide ?: TmdbImages.posterLarge(c.posterPath), wide != null)
}

/**
 * trvl on the TV's home screen (Android 8+), through the system's TV provider: Continue watching goes to the system's
 * own row (Watch Next, "Play Next") and recommendations to a row of trvl's. Google TV's home hides both from apps
 * Google hasn't approved, and nothing tells the app so: it publishes anyway, for the launchers that do show them.
 * Rules and limits: docs/ui.md (TV home screen).
 */
object HomeRows {
    const val MAX = 20
    private const val TAG = "trvl.home"
    private const val ACTION_OPEN = "com.trvl.app.OPEN_TITLE"
    private const val EXTRA_TYPE = "type"
    private const val EXTRA_TMDB = "tmdb"

    /** Blocking. A device without the provider, or one that refuses, just has no rows. */
    @Synchronized
    fun update(context: Context, repo: CatalogRepository?, open: () -> Library) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !context.packageManager.hasSystemFeature("android.software.leanback")) return
        val library = open() // inside the lock, so an older copy never overwrites a newer one
        val watching = library.watching()
        attempt { watchNext(context, watchNextPrograms(watching)) }
        // No catalog open: the recommendations already there stay.
        if (repo != null) attempt {
            val busy = watching.map { it.playing.card.type to it.playing.card.tmdbId }.toSet()
            val movies = repo.row(RowKind.POPULAR, MediaType.MOVIE)
            val series = repo.row(RowKind.POPULAR, MediaType.SERIES)
            // A sync closed this catalog meanwhile, and its rows read empty: what is published stays.
            if (repo.isClosed) return@attempt
            val cards = recommendedPrograms(movies, series) { c ->
                (c.type to c.tmdbId) in busy ||
                    if (c.type == MediaType.MOVIE) library.isWatched(movieKey(c.tmdbId)) else library.watchedEpisodes(c.tmdbId).isNotEmpty()
            }
            recommendations(context, cards)
        }
    }

    /** The title a home screen card asks for. Any app can send this intent, so only the two known values are read. */
    fun requested(intent: Intent?): TitleRef? {
        if (intent?.action != ACTION_OPEN) return null
        return try {
            val type = MediaType.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_TYPE) }
            val tmdbId = intent.getLongExtra(EXTRA_TMDB, 0)
            if (type != null && tmdbId > 0) TitleRef(type, tmdbId) else null
        } catch (_: RuntimeException) { // extras that can't be unpacked
            null
        }
    }

    private fun attempt(body: () -> Unit) {
        try {
            body()
        } catch (e: RuntimeException) { // what the provider throws depends on the maker (Fire OS refuses some calls)
            Log.w(TAG, "home rows: ${e.javaClass.simpleName}")
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun watchNext(context: Context, wanted: List<HomeProgram>) {
        apply(context, WatchNextPrograms.CONTENT_URI, wanted, sticky = false) { p ->
            values(context, p).apply {
                put(
                    WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
                    if (p.positionMs > 0) WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE else WatchNextPrograms.WATCH_NEXT_TYPE_NEXT,
                )
                put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, p.order)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun recommendations(context: Context, wanted: List<HomeProgram>) {
        val channel = channel(context) ?: return
        apply(context, PreviewPrograms.CONTENT_URI, wanted, sticky = true) { p ->
            values(context, p).apply {
                put(PreviewPrograms.COLUMN_CHANNEL_ID, channel)
                put(PreviewPrograms.COLUMN_WEIGHT, p.order.toInt())
            }
        }
    }

    /** trvl's one row. The system shows an app's first row by itself; if the user then hides it, it stays hidden. */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun channel(context: Context): Long? {
        val cr = context.contentResolver
        val values = ContentValues().apply {
            put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
            put(TvContract.Channels.COLUMN_DISPLAY_NAME, context.getString(R.string.home_recommended))
            put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, Intent(context, MainActivity::class.java).toUri(Intent.URI_INTENT_SCHEME))
        }
        val columns = arrayOf(TvContract.Channels._ID, TvContract.Channels.COLUMN_DISPLAY_NAME)
        val old = cr.query(TvContract.Channels.CONTENT_URI, columns, null, null, null)
            ?.use { if (it.moveToFirst()) it.getLong(0) to it.getString(1) else null }
        if (old != null) {
            // The app's language changed.
            if (old.second != values.getAsString(TvContract.Channels.COLUMN_DISPLAY_NAME)) cr.update(TvContract.buildChannelUri(old.first), values, null, null)
            return old.first
        }
        val id = ContentUris.parseId(cr.insert(TvContract.Channels.CONTENT_URI, values) ?: return null)
        // A new row starts afresh: its cards went with the old one, the user didn't remove them.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { remove(PreviewPrograms.CONTENT_URI.lastPathSegment) }
        val icon = ContextCompat.getDrawable(context, R.mipmap.ic_launcher)
        if (icon != null) {
            val bitmap = createBitmap(LOGO_PX, LOGO_PX)
            icon.setBounds(0, 0, LOGO_PX, LOGO_PX)
            icon.draw(Canvas(bitmap))
            runCatching { cr.openOutputStream(TvContract.buildChannelLogoUri(id))?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        TvContract.requestChannelBrowsable(context, id)
        return id
    }

    /** The provider only shows and changes the calling app's own cards. */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun apply(context: Context, table: Uri, wanted: List<HomeProgram>, sticky: Boolean, values: (HomeProgram) -> ContentValues) {
        val cr = context.contentResolver
        // The two tables share these columns.
        val columns = arrayOf(
            PreviewPrograms._ID, PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID,
            PreviewPrograms.COLUMN_INTERNAL_PROVIDER_FLAG1, PreviewPrograms.COLUMN_BROWSABLE,
        )
        val present = cr.query(table, columns, null, null, null)?.use { c ->
            buildList<PublishedProgram> { while (c.moveToNext()) add(PublishedProgram(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3) != 0)) }
        } ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val memory = table.lastPathSegment
        val remembered = JSONObject(prefs.getString(memory, null) ?: "{}").let { o -> o.keys().asSequence().associateWith(o::getInt) }
        val published = withRemoved(present, remembered)
        val changes = homeChanges(published, wanted, sticky)
        changes.delete.forEach { cr.delete(ContentUris.withAppendedId(table, it), null, null) }
        changes.update.forEach { (id, p) -> cr.update(ContentUris.withAppendedId(table, id), values(p), null, null) }
        changes.insert.forEach { cr.insert(table, values(it)) }
        // A removed card keeps the signature it was removed with, so it stays away until that changes.
        val removed = published.filter { !it.browsable && it.key != null }.associate { it.key to it.signature }
        val fresh = changes.insert.map { it.key }.toSet()
        val now = wanted.associate { it.key to (removed[it.key].takeIf { _ -> it.key !in fresh } ?: it.hashCode()) }
        if (now != remembered) prefs.edit { putString(memory, JSONObject(now).toString()) }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun values(context: Context, p: HomeProgram) = ContentValues().apply {
        val open = Intent(context, MainActivity::class.java).setAction(ACTION_OPEN)
            .putExtra(EXTRA_TYPE, (if (p.movie) MediaType.MOVIE else MediaType.SERIES).name).putExtra(EXTRA_TMDB, p.tmdbId)
        put(
            PreviewPrograms.COLUMN_TYPE,
            if (p.movie) PreviewPrograms.TYPE_MOVIE else if (p.episode != null) PreviewPrograms.TYPE_TV_EPISODE else PreviewPrograms.TYPE_TV_SERIES,
        )
        put(PreviewPrograms.COLUMN_TITLE, p.title)
        put(PreviewPrograms.COLUMN_INTENT_URI, open.toUri(Intent.URI_INTENT_SCHEME))
        put(PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, p.key)
        put(PreviewPrograms.COLUMN_INTERNAL_PROVIDER_FLAG1, p.hashCode())
        put(PreviewPrograms.COLUMN_CONTENT_ID, p.key)
        if (p.art != null) {
            put(PreviewPrograms.COLUMN_POSTER_ART_URI, p.art)
            put(PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, if (p.wideArt) PreviewPrograms.ASPECT_RATIO_16_9 else PreviewPrograms.ASPECT_RATIO_2_3)
        }
        p.season?.let { put(PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER, it.toString()) }
        p.episode?.let { put(PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, it.toString()) }
        if (p.durationMs > 0) {
            put(PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, p.positionMs)
            put(PreviewPrograms.COLUMN_DURATION_MILLIS, p.durationMs)
        }
    }

    private const val LOGO_PX = 160
    private const val PREFS = "home"
}
