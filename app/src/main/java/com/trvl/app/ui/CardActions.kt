package com.trvl.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.trvl.app.R
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.TitleCard
import com.trvl.app.data.movieKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The title card whose long-press menu is open; [App] draws the menu once, over every screen. */
val CardMenu = mutableStateOf<TitleCard?>(null)

/** (season, episode) of every episode of [card] that has files: what marking a whole series covers. */
fun seriesEpisodes(repo: CatalogRepository, card: TitleCard): List<Pair<Int, Int>> {
    val titleId = card.titleId.takeIf { it > 0 } ?: repo.card(card.type, card.tmdbId)?.titleId ?: return emptyList()
    val seasons = repo.detail(titleId)?.seasons ?: return emptyList()
    return seasons.flatMap { s -> repo.episodes(titleId, s.number).map { it.season to it.episode } }
}

/** Whether [watched] (a series: every episode) is known yet (null while a series' episodes load), and how to flip it. */
class WatchedToggle(val watched: Boolean?, val toggle: (done: () -> Unit) -> Unit) {
    fun toggle() = toggle {}
}

/**
 * Watched state of a film or a whole series. Marking it watched also takes it out of Continue watching. A whole series is
 * asked about first: undoing it would not bring back which episodes were already watched.
 */
@Composable
fun rememberWatchedToggle(repo: CatalogRepository, card: TitleCard): WatchedToggle {
    val library = LocalLibrary.current
    @Suppress("UNUSED_VARIABLE") val rev = library.revision.intValue
    val movie = card.type == MediaType.MOVIE
    var episodes by remember(card.type, card.tmdbId) { mutableStateOf<List<Pair<Int, Int>>?>(null) }
    if (!movie) LaunchedEffect(card.type, card.tmdbId) { episodes = withContext(Dispatchers.IO) { seriesEpisodes(repo, card) } }
    val eps = episodes
    val watched = if (movie) library.isWatched(movieKey(card.tmdbId)) else eps?.let { library.isSeriesWatched(card.tmdbId, it) }
    var asking by remember(card.type, card.tmdbId) { mutableStateOf<(() -> Unit)?>(null) }
    asking?.let { done ->
        val yes = remember { FocusRequester() }
        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { yes.requestFocus() } }
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(R.string.mark_series_title, eps?.size ?: 0)) },
            text = { Text(card.title) },
            confirmButton = { TvButton({ asking = null; eps?.let { library.setSeriesWatched(card.tmdbId, it, true) }; done() }, Modifier.focusRequester(yes)) { Text(stringResource(R.string.mark_series_yes)) } },
            dismissButton = { TvOutlinedButton({ asking = null }) { Text(stringResource(R.string.cancel)) } },
            containerColor = Tokens.surface,
        )
    }
    return WatchedToggle(watched) { done ->
        when {
            watched == null -> Unit
            movie -> { library.setWatched(movieKey(card.tmdbId), !watched); done() }
            eps == null -> Unit
            !watched && eps.size > 1 -> asking = done
            else -> { library.setSeriesWatched(card.tmdbId, eps, !watched); done() }
        }
    }
}

/** Long press (touch) or long OK (remote) on a title card: mark watched or not, add to or remove from My List, play a random episode (series), out of Continue watching. */
@Composable
fun CardMenuDialog(repo: CatalogRepository, nav: Navigator) {
    val card = CardMenu.value ?: return
    val library = LocalLibrary.current
    @Suppress("UNUSED_VARIABLE") val rev = library.revision.intValue
    val w = rememberWatchedToggle(repo, card)
    val listed = library.inMyList(card.type, card.tmdbId)
    val watching = library.watching().any { it.playing.card.type == card.type && it.playing.card.tmdbId == card.tmdbId }
    val first = remember { FocusRequester() }
    LaunchedEffect(card, w.watched != null) { withFrameNanos { }; runCatching { first.requestFocus() } }
    val close = { CardMenu.value = null }
    val prefs = LocalPrefs.current.playback()
    // Closing the menu cancels a draw still running.
    val scope = rememberCoroutineScope()
    var drawing by remember(card) { mutableStateOf(false) }
    var nothing by remember(card) { mutableStateOf(false) }
    // The long OK that opened the menu is still held: its repeats and its release would press the first button.
    // OK is ignored until that key comes up.
    var armed by remember(card) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(card.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(
                // Scrolls: a phone on its side is lower than a series' four actions.
                Modifier.verticalScroll(rememberScrollState()).onPreviewKeyEvent { e ->
                    val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                    if (armed || !ok) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyUp) armed = true
                    true
                },
                verticalArrangement = Arrangement.spacedBy(Tokens.s1),
            ) {
                TvTextButton({ w.toggle(close) }, Modifier.fillMaxWidth().focusRequester(first), enabled = w.watched != null) {
                    Icon(if (w.watched == true) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, null, Modifier.padding(end = Tokens.s1))
                    Text(stringResource(if (w.watched == true) R.string.mark_unwatched else R.string.mark_watched))
                    Spacer(Modifier.weight(1f))
                }
                TvTextButton({ library.setInMyList(card, !listed); close() }, Modifier.fillMaxWidth()) {
                    Icon(if (listed) Icons.Rounded.Remove else Icons.Rounded.Add, null, Modifier.padding(end = Tokens.s1))
                    Text(stringResource(if (listed) R.string.remove_from_my_list else R.string.add_to_my_list))
                    Spacer(Modifier.weight(1f))
                }
                if (card.type == MediaType.SERIES) TvTextButton({
                    if (!drawing) {
                        drawing = true; nothing = false
                        scope.launch {
                            val play = withContext(Dispatchers.IO) { randomPlayOf(repo, library, prefs, card) }
                            drawing = false
                            if (play != null) { close(); nav.open(play) } else nothing = true
                        }
                    }
                }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Casino, null, Modifier.padding(end = Tokens.s1))
                    Text(stringResource(R.string.random_episode_here))
                    Spacer(Modifier.weight(1f))
                }
                if (watching) TvTextButton({ library.removeFromWatching(card); close() }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Close, null, Modifier.padding(end = Tokens.s1))
                    Text(stringResource(R.string.remove_from_watching))
                    Spacer(Modifier.weight(1f))
                }
                if (nothing) Text(stringResource(R.string.random_none))
            }
        },
        confirmButton = { TvTextButton(close) { Text(stringResource(R.string.cancel)) } },
        containerColor = Tokens.surface,
    )
}
