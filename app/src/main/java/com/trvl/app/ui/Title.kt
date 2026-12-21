package com.trvl.app.ui

import androidx.compose.ui.focus.onFocusChanged
import com.trvl.app.data.LinkPrefetch
import com.trvl.app.data.Playback
import androidx.compose.foundation.background
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.ui.draw.shadow
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.trvl.app.catalog.TmdbImages
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.trvl.app.R
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.catalog.Episode
import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.PlaybackPrefs
import com.trvl.app.catalog.Quality
import com.trvl.app.catalog.Source
import com.trvl.app.catalog.SourcePicker
import com.trvl.app.catalog.TitleCard
import com.trvl.app.catalog.TitleDetail
import com.trvl.app.player.PlayRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A title: details and actions over its backdrop, the poster on the right (TV); its files on request (best for this device first); picking one plays it.
 */
@Composable
fun TitleScreen(repo: CatalogRepository, saved: TitleCard, nav: Navigator, files: Boolean = false) {
    var detail by remember { mutableStateOf<TitleDetail?>(null) }
    var missing by remember { mutableStateOf(false) }
    LaunchedEffect(repo, saved) {
        val d = withContext(Dispatchers.IO) {
            val id = saved.titleId.takeIf { it > 0 } ?: repo.card(saved.type, saved.tmdbId)?.titleId
            id?.let { repo.detail(it) }
        }
        detail = d
        missing = d == null
    }
    val d = detail
    when {
        missing -> EmptyView(stringResource(R.string.title_gone))
        d == null -> LoadingView()
        else -> TitleBody(repo, d, nav, files)
    }
}

@Composable
private fun TitleBody(repo: CatalogRepository, d: TitleDetail, nav: Navigator, files: Boolean) {
    val card = d.card
    LaunchedEffect(card.tmdbId) { withContext(Dispatchers.IO) { com.trvl.app.data.TmdbLogos.ensure(card.type, card.tmdbId) } }
    val logo = com.trvl.app.data.TmdbLogos.url(card.type, card.tmdbId)
    val prefsStore = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val prefsRev = prefsStore.revision.intValue
    val prefs = prefsStore.playback()
    // The episode Continue watching shows for this series: Play starts it, and the page opens on its season.
    val library = LocalLibrary.current
    val continueAt = remember(card.tmdbId) {
        library.watching().firstOrNull { it.playing.card.type == card.type && it.playing.card.tmdbId == card.tmdbId }?.playing
            ?.takeIf { p -> p.season != null && d.seasons.any { it.number == p.season } }
    }
    // Season 0 (specials) exists in some titles but should not be the default; prefer the first real season.
    var season by remember { mutableStateOf(continueAt?.season ?: (d.seasons.firstOrNull { it.number > 0 } ?: d.seasons.firstOrNull())?.number) }
    var movieFiles by remember { mutableStateOf<List<Source>>(emptyList()) }
    var names by remember(season) { mutableStateOf(emptyMap<Int, String>()) }
    var episodes by remember { mutableStateOf<List<Episode>>(emptyList()) }
    LaunchedEffect(card.titleId, season, prefs) {
        withContext(Dispatchers.IO) {
            if (card.type == MediaType.MOVIE) movieFiles = SourcePicker.rank(repo.movieSources(card.titleId), prefs, Playback.deviceCaps())
            else season?.let { episodes = repo.episodes(card.titleId, it); names = repo.episodeNames(card.titleId, it) }
        }
    }
    val scope = rememberCoroutineScope()
    // TV: the files (or episodes) in a dialog when asked for; phone and tablet: always listed below.
    val tv = isTv()
    var showList by remember { mutableStateOf(tv && files) }
    val pick: (Source) -> Unit = { s ->
        showList = false
        val req = PlayRequest(card, s.uri, s.season, s.episode, s.hdr, s.fps)
        scope.launch {
            val next = if (s.season != null) withContext(Dispatchers.IO) { nextEpisode(repo, req, prefs) } else null
            nav.open(Route.Play(req, next = next))
        }
    }
    val playFocus = remember { FocusRequester() }
    val listAction = remember { FocusRequester() }
    val listFirst = remember { FocusRequester() }
    val best = if (card.type == MediaType.MOVIE) movieFiles.firstOrNull()
        else episodes.firstOrNull { it.season == continueAt?.season && it.episode == continueAt.episode }?.let { SourcePicker.best(it.sources, prefs, Playback.deviceCaps()) }
            ?: episodes.firstNotNullOfOrNull { SourcePicker.best(it.sources, prefs, Playback.deviceCaps()) }
    // The file Play will start with is resolved as the page opens; any file you land on in the list, after a pause.
    LaunchedEffect(best?.uri) { best?.let { LinkPrefetch.request(it.uri) } }

    // Split so phone can fix the head and the actions in place and let only the description scroll in its
    // own bounded box (a long overview must not push the Play button and the episode list off screen).
    val phone = !isTv() && LocalConfiguration.current.screenWidthDp < 600
    var logoFailed by remember(logo) { mutableStateOf(false) }
    val heroHead: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            // Phone has no poster column, so the clearlogo takes the title's place here; the text is the fallback.
            if (phone && logo != null && !logoFailed) {
                AsyncImage(
                    logo, card.title, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                    onError = { logoFailed = true },
                    modifier = Modifier.fillMaxWidth().height(Tokens.titlePosterLogoHeight).logoShadow(),
                )
            } else {
                Text(card.title, style = MaterialTheme.typography.displaySmall.overArt(), fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) {
                Text(
                    listOfNotNull(card.year?.toString(), d.durationSec?.let { "${it / 60} min" }, card.rating?.let { "★ %.1f".format(it) }, d.genres.take(3).joinToString(", ").ifEmpty { null })
                        .joinToString(" · "),
                    color = Tokens.textSecondary, style = MaterialTheme.typography.titleSmall.overArt(),
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (card.best != Quality.UNKNOWN) Tag(qualityLabel(card.best))
                if (card.hasHdr) Tag("HDR")
                if (movieFiles.any { it.atmos }) Tag("Atmos")
            }
            if (d.originalTitle.isNotBlank() && d.originalTitle != card.title) Text(d.originalTitle, style = LocalTextStyle.current.overArt(), color = Tokens.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val heroDescription: @Composable (Modifier) -> Unit = { modifier ->
        // Tv and tablet have the room: let it run several lines instead of cutting it short with space to spare.
        Text(
            d.overview, color = Tokens.textPrimary, style = MaterialTheme.typography.bodyLarge.overArt(), maxLines = if (tv) 8 else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis, modifier = modifier,
        )
    }
    val heroActions: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.widthIn(max = Tokens.titleActionsWidthTv).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            if (best != null) TvButton({ pick(best) }, Modifier.fillMaxWidth().focusRequester(playFocus)) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.padding(end = Tokens.s1))
                Text(
                    if (best.season != null && best.episode != null) stringResource(R.string.play_episode, best.season, best.episode)
                    else if (best.quality == Quality.UNKNOWN) stringResource(R.string.play)
                    else stringResource(R.string.play_quality, qualityLabel(best.quality)),
                )
                Spacer(Modifier.weight(1f))
            }
            @Suppress("UNUSED_VARIABLE") val rev = library.revision.intValue
            val listed = library.inMyList(card.type, card.tmdbId)
            TvTextButton({ library.setInMyList(card, !listed) }, Modifier.fillMaxWidth(), overArt = true) {
                Icon(if (listed) Icons.Rounded.Check else Icons.Rounded.Add, null, Modifier.padding(end = Tokens.s1))
                Text(stringResource(if (listed) R.string.in_my_list else R.string.add_to_my_list))
                Spacer(Modifier.weight(1f))
            }
            val w = rememberWatchedToggle(repo, card)
            TvTextButton(w.toggle, Modifier.fillMaxWidth(), enabled = w.watched != null, overArt = true) {
                Icon(if (w.watched == true) Icons.Rounded.Check else Icons.Rounded.Visibility, null, Modifier.padding(end = Tokens.s1))
                Text(stringResource(if (w.watched == true) R.string.watched else R.string.mark_watched))
                Spacer(Modifier.weight(1f))
            }
            if (card.type == MediaType.SERIES) RandomEpisodeButton(repo, card, prefs, nav, scope)
            if (tv) TvTextButton({ showList = true }, Modifier.fillMaxWidth().focusRequester(listAction), overArt = true) {
                Icon(Icons.Rounded.VideoLibrary, null, Modifier.padding(end = Tokens.s1))
                Text(if (card.type == MediaType.MOVIE) stringResource(R.string.files_n, movieFiles.size) else stringResource(R.string.episodes))
                Spacer(Modifier.weight(1f))
            }
        }
    }
    // Tv and tablet: the three pieces stacked as one block (unchanged from before the split above).
    val hero: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            heroHead(Modifier)
            heroDescription(Modifier)
            heroActions(Modifier.padding(top = Tokens.s2))
        }
    }
    val list: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            if (card.type == MediaType.SERIES && d.seasons.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Tokens.s1), modifier = Modifier.padding(bottom = Tokens.s2)) {
                    items(d.seasons, key = { it.number }) { s ->
                        SelectChip(stringResource(R.string.season_n, s.number), s.number == season, { season = s.number }, overArt = !tv)
                    }
                }
            }
            LazyColumn(Modifier.weight(1f, fill = !tv), verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
                if (card.type == MediaType.MOVIE) {
                    items(movieFiles.size, key = { movieFiles[it].linkId }) { i ->
                        SourceRow(movieFiles[i], best = i == 0, focus = if (i == 0) listFirst else null, onFocused = { LinkPrefetch.request(movieFiles[i].uri, Tokens.PREFETCH_FOCUS_MS) }) { pick(movieFiles[i]) }
                    }
                } else {
                    val packs = repo.packs(card.titleId, season ?: -1)
                    items(packs.size) { i ->
                        SourceRow(packs[i], false, label = stringResource(R.string.season_n, season ?: 0),
                            focus = if (episodes.isEmpty() && i == 0) listFirst else null) { pick(packs[i]) }
                    }
                    episodes.forEachIndexed { index, episode ->
                        val ranked = SourcePicker.rank(episode.sources, prefs, Playback.deviceCaps())
                        item { Text("E%02d  %s".format(episode.episode, names[episode.episode].orEmpty())) }
                        items(ranked.size) { i ->
                            val source = ranked[i]
                            SourceRow(source, best = i == 0, focus = if (index == 0 && i == 0) listFirst else null,
                                onFocused = { LinkPrefetch.request(source.uri, Tokens.PREFETCH_FOCUS_MS) }) { pick(source) }
                        }
                    }
                }
            }
        }
    }
    val poster: @Composable (Modifier) -> Unit = { modifier ->
        // The clearlogo (title-logos.md), same as Home's hero, above the poster — never over its artwork.
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            if (logo != null) {
                AsyncImage(
                    logo, card.title, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().height(Tokens.titlePosterLogoHeight).padding(bottom = Tokens.s2).logoShadow(),
                )
            }
            Box(Modifier.weight(1f, fill = false).aspectRatio(2f / 3f).shadow(Tokens.posterElevation, RoundedCornerShape(Tokens.radius), clip = true).background(Tokens.surfaceHigh)) {
                AsyncImage(TmdbImages.posterLarge(card.posterPath), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
    }
    val tablet = !tv && LocalConfiguration.current.screenWidthDp >= 600
    if (tablet) {
        // Tablet: a text column with a readable measure (details, then the files below), the poster at the right as on TV.
        BoxWithConstraints(Modifier.fillMaxSize()) { val heroMax = maxHeight * Tokens.TITLE_HERO_MAX_SHARE; Row(Modifier.fillMaxSize().padding(horizontal = Tokens.s2), horizontalArrangement = Arrangement.spacedBy(Tokens.s4)) {
            Column(Modifier.weight(1f).widthIn(max = Tokens.titleColumnMaxWide).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Tokens.s3)) {
                hero(Modifier.fillMaxWidth().heightIn(max = heroMax).verticalScroll(rememberScrollState()))
                list(Modifier.weight(1f))
            }
            Box(Modifier.weight(0.6f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                poster(Modifier.fillMaxHeight(0.78f))
            }
        } }
    } else if (tv) {
        // Top-aligned: a short overview should leave the gap below it, not centered as blank space front and back.
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Tokens.s4)) {
            hero(Modifier.weight(1f).padding(top = Tokens.s4))
            Box(Modifier.weight(0.8f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
                poster(Modifier.fillMaxHeight(0.78f))
            }
        }
    } else {
        // Phone: head and actions fixed in place; only the (possibly long) description scrolls, in its own
        // capped box, so it can never push the Play button or the episode list off screen.
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Tokens.s2)) {
            heroHead(Modifier.fillMaxWidth())
            heroDescription(Modifier.fillMaxWidth().heightIn(max = Tokens.titleDescriptionMaxHeightPhone).verticalScroll(rememberScrollState()))
            heroActions(Modifier)
            list(Modifier.weight(1f))
        }
    }
    FocusOnce(playFocus, best != null)
    if (tv && showList) FilesDialog(
        card.title + " · " + if (card.type == MediaType.MOVIE) stringResource(R.string.files_n, movieFiles.size) else stringResource(R.string.episodes),
        onDismiss = { showList = false; runCatching { listAction.requestFocus() } },
    ) {
        list(Modifier)
        FocusOnce(listFirst, movieFiles.isNotEmpty() || episodes.isNotEmpty())
    }
}

/** TV: the files over the dimmed page, as tall as they need. Back closes it. */
@Composable
private fun FilesDialog(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        // A dialog is a window of its own and starts from the system's density, without the TV scale.
        CompositionLocalProvider(LocalDensity provides density) {
            Box(Modifier.fillMaxSize().tvOverscan(), contentAlignment = Alignment.Center) {
                Surface(Modifier.fillMaxWidth(Tokens.FILES_DIALOG_SHARE), RoundedCornerShape(Tokens.radius), Tokens.surface, Tokens.textPrimary) {
                    Column(Modifier.padding(Tokens.s3), verticalArrangement = Arrangement.spacedBy(Tokens.s2)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        content()
                    }
                }
            }
        }
    }
}

/** For text drawn straight on the backdrop; not for labels on a filled surface (Play, tags, file rows). */
private fun TextStyle.overArt() = copy(shadow = Tokens.textShadow)

@Composable
private fun SourceRow(s: Source, best: Boolean, label: String? = null, focus: FocusRequester?, onFocused: () -> Unit = {}, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) onFocused() }.focusRow(onClick, focus), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) {
        label?.let { Text(it, fontWeight = FontWeight.Bold) }
        // An unknown quality shows no tag rather than a bare "?".
        if (s.quality != Quality.UNKNOWN) Tag(qualityLabel(s.quality), if (best) Tokens.accent else Tokens.surfaceHigh, if (best) Tokens.textPrimary else Tokens.textSecondary)
        if (s.hdr) Tag("HDR")
        if (s.remux) Tag("REMUX")
        // The one part that may be cut short: the size at the end always stays whole.
        Text(
            s.audioCodecs.joinToString(", ") { it.replace(",", ", ") }, Modifier.weight(1f), Tokens.textSecondary,
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (s.languages.isNotEmpty()) LanguageTag(languageBadges(s.languages))
        Tag(if (s.uri.startsWith("reborn:")) "Reborn" else "Nebula")
        if (s.sizeBytes > 0) Text("%.1f GB".format(s.sizeBytes / 1e9), color = Tokens.textMuted, maxLines = 1, softWrap = false)
    }
}

private fun qualityLabel(q: Quality) = when (q) {
    Quality.UHD -> "4K"
    Quality.FHD -> "1080p"
    Quality.HD -> "720p"
    Quality.SD -> "SD"
    Quality.UNKNOWN -> "?"
}

/**
 * The title's backdrop, full screen and in colour, fading into the page on the left (under the text) and
 * at the bottom (under the files). Drawn outside the overscan padding so it reaches the edges.
 */
@Composable
fun TitleBackdrop(card: TitleCard) {
    val url = TmdbImages.backdrop(card.backdropPath) ?: return
    Box(Modifier.fillMaxSize()) {
        AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(backdropSideBrush()))
        Box(Modifier.fillMaxSize().background(backdropBottomBrush()))
    }
}

/** The episode after [req] that has files (this season, then the next), with its best file; null after the last. */
fun nextEpisode(repo: CatalogRepository, req: PlayRequest, prefs: PlaybackPrefs): PlayRequest? {
    val season = req.season ?: return null
    val episode = req.episode ?: return null
    val titleId = req.card.titleId.takeIf { it > 0 } ?: repo.card(req.card.type, req.card.tmdbId)?.titleId ?: return null
    val candidates = repo.episodes(titleId, season).filter { it.episode > episode } + repo.episodes(titleId, season + 1)
    val e = candidates.firstOrNull() ?: return null
    val best = SourcePicker.best(e.sources, prefs, Playback.deviceCaps()) ?: return null
    return PlayRequest(req.card, best.uri, e.season, e.episode, best.hdr, best.fps)
}


/**
 * "Random episode" of this series. The episode is decided, and its link resolved, as soon as the button gets focus
 * (on touch screens, as the page opens), so pressing it starts playback at once; each time it regains focus it draws again.
 */
@Composable
private fun RandomEpisodeButton(repo: CatalogRepository, card: TitleCard, prefs: PlaybackPrefs, nav: Navigator, pick: kotlinx.coroutines.CoroutineScope) {
    val library = LocalLibrary.current
    var drawn by remember(card.titleId) { mutableStateOf<PlayRequest?>(null) }
    suspend fun drawNow(): PlayRequest? {
        val req = withContext(Dispatchers.IO) { randomEpisodeOf(repo, library, prefs, card) }
        drawn = req
        req?.let { LinkPrefetch.now(it.uri) }
        return req
    }
    val tv = isTv()
    if (!tv) LaunchedEffect(card.titleId) { drawNow() }
    TvTextButton(
        {
            // Plays the drawn episode; if the draw is still running (or found nothing yet), draws first. Always starts playback.
            pick.launch {
                val req = drawn ?: drawNow() ?: return@launch
                val next = withContext(Dispatchers.IO) { nextEpisode(repo, req, prefs) }
                nav.open(Route.Play(req, next = next))
            }
        },
        Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused && tv) pick.launch { drawNow() } },
        overArt = true,
    ) {
        Icon(Icons.Rounded.Casino, null, Modifier.padding(end = Tokens.s1))
        // The drawn episode stays a surprise: it is decided and prefetched, never shown.
        Text(stringResource(R.string.random_episode_here))
        Spacer(Modifier.weight(1f))
    }
}
