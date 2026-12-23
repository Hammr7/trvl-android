package com.trvl.app.ui

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.trvl.app.data.Playback
import com.trvl.app.R
import com.trvl.app.catalog.BrowseFilter
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.SourcePicker
import com.trvl.app.catalog.TitleCard
import com.trvl.app.data.Library
import com.trvl.app.catalog.PlaybackPrefs
import com.trvl.app.data.movieKey
import com.trvl.app.player.PlayRequest
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The pool is the first [POOL_PAGES] pages of Popular, so a pick is something worth watching. */
private const val POOL_PAGES = 10
private const val POOL_PAGE = 60
private const val EPISODE_TRIES = 8

/** A random title of [type] from the pool; films this profile has watched are skipped (series carry no watched mark). */
private fun pick(repo: CatalogRepository, library: Library, type: MediaType): TitleCard? {
    val page = repo.browse(BrowseFilter(type), Random.nextInt(POOL_PAGES) * POOL_PAGE, POOL_PAGE)
        .ifEmpty { repo.browse(BrowseFilter(type), 0, POOL_PAGE) }
    val fresh = page.filter { type != MediaType.MOVIE || !library.isWatched(movieKey(it.tmdbId)) }
    return fresh.randomOrNull() ?: page.randomOrNull()
}

/** An unwatched episode of a random series, with its best file; null if nothing playable turned up. */
private fun pickEpisode(repo: CatalogRepository, library: Library, prefs: PlaybackPrefs): PlayRequest? {
    repeat(EPISODE_TRIES) {
        val card = pick(repo, library, MediaType.SERIES) ?: return null
        randomEpisodeOf(repo, library, prefs, card)?.let { return it }
    }
    return null
}

/**
 * A random episode of [card] (a series), unwatched ones first, with its best file; null if nothing playable turned up.
 * Specials (season 0) are left out when the series has regular seasons.
 */
fun randomEpisodeOf(repo: CatalogRepository, library: Library, prefs: PlaybackPrefs, card: TitleCard): PlayRequest? {
    val detail = repo.detail(card.titleId) ?: return null
    val seasons = detail.seasons.filter { it.number > 0 }.ifEmpty { detail.seasons }
    val watched = library.watchedEpisodes(card.tmdbId)
    repeat(EPISODE_TRIES) {
        val season = seasons.randomOrNull() ?: return null
        val episodes = repo.episodes(card.titleId, season.number)
        val e = (episodes.filter { (it.season to it.episode) !in watched }.ifEmpty { episodes }).randomOrNull() ?: return@repeat
        val best = SourcePicker.best(e.sources, prefs.copy(original = detail.originalLanguage), Playback.deviceCaps()) ?: return@repeat
        return PlayRequest(card, best.uri, e.season, e.episode, best.hdr, best.fps)
    }
    return null
}

/**
 * [randomEpisodeOf] ready to play, with the episode that follows it. [card] may come from the library, which keeps no
 * catalog row id (0): it is looked up again.
 */
fun randomPlayOf(repo: CatalogRepository, library: Library, prefs: PlaybackPrefs, card: TitleCard): Route.Play? {
    val listed = (if (card.titleId != 0L) card else repo.card(card.type, card.tmdbId)) ?: return null
    val req = randomEpisodeOf(repo, library, prefs, listed) ?: return null
    return Route.Play(req, next = nextEpisode(repo, req, prefs.copy(original = repo.originalLanguage(listed))))
}

/** Random: the first button opens a random title of either kind; below, a random film, or an episode that plays at once. */
@Composable
fun RandomScreen(repo: CatalogRepository, nav: Navigator) {
    val library = LocalLibrary.current
    val prefs = LocalPrefs.current.playback()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun run(block: () -> Route?) {
        if (busy) return
        busy = true; failed = false
        scope.launch {
            val route = withContext(Dispatchers.IO) { block() }
            busy = false
            if (route != null) nav.open(route) else failed = true
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(horizontal = if (isTv()) 0.dp else Tokens.s2).widthIn(max = Specs.Button.columnWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.s2), horizontalAlignment = Alignment.CenterHorizontally) {
            TvButton({ run { pick(repo, library, if (Random.nextBoolean()) MediaType.MOVIE else MediaType.SERIES)?.let { Route.Title(it) } } }, Modifier.fillMaxWidth()) {
                androidx.compose.material3.Icon(Icons.Rounded.Casino, null)
                Text(stringResource(R.string.random_any), Modifier.padding(start = Tokens.s1))
            }
            TvOutlinedButton({ run { pick(repo, library, MediaType.MOVIE)?.let { Route.Title(it) } } }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.random_movie)) }
            TvOutlinedButton({ run { pickEpisode(repo, library, prefs)?.let { Route.Play(it, next = nextEpisode(repo, it, prefs.copy(original = repo.originalLanguage(it.card)))) } } }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.random_episode)) }
            if (busy) CircularProgressIndicator(color = Tokens.accentFill)
            if (failed) Text(stringResource(R.string.random_none), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
}
