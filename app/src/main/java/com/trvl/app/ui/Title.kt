package com.trvl.app.ui

import com.trvl.app.catalog.byLanguage
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.focus.onFocusChanged
import com.trvl.app.data.LinkPrefetch
import com.trvl.app.data.Playback
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.background
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.automirrored.rounded.ManageSearch
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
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
import com.trvl.app.catalog.SourceInfo
import com.trvl.app.catalog.SourceFilter
import com.trvl.app.catalog.SourcePicker
import com.trvl.app.catalog.filteredBy
import com.trvl.app.catalog.TitleCard
import com.trvl.app.catalog.TitleDetail
import com.trvl.app.player.FileFactsStore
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
    val prefsStore = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val prefsRev = prefsStore.revision.intValue
    val logo = com.trvl.app.data.TmdbLogos.url(card.type, card.tmdbId, prefsStore.logoOrder)
    val prefs = prefsStore.playback(d.originalLanguage)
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
        // Read off the main thread, shown from it: a list that changes while it is being measured crashes.
        if (card.type == MediaType.MOVIE) movieFiles = withContext(Dispatchers.IO) { SourcePicker.rank(repo.movieSources(card.titleId), prefs, Playback.deviceCaps()) }
        else season?.let { s ->
            val (read, titles) = withContext(Dispatchers.IO) { repo.episodes(card.titleId, s) to repo.episodeNames(card.titleId, s) }
            episodes = read; names = titles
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
    var filters by remember { mutableStateOf(emptySet<SourceFilter>()) }
    val caps = remember { Playback.deviceCaps() }
    // With what each file's header says, also when it was read just now: one that turns out not to play here is no longer
    // the best. The list keeps its order until the page opens again, so nothing moves under the finger.
    fun bestOf(sources: List<Source>) = SourcePicker.best(sources.map(FileFactsStore::apply), prefs, caps)
    val best = if (card.type == MediaType.MOVIE) bestOf(movieFiles)
        else episodes.firstOrNull { it.season == continueAt?.season && it.episode == continueAt.episode }?.let { bestOf(it.sources) }
            ?: episodes.firstNotNullOfOrNull { bestOf(it.sources) }
    // The file Play will start with is resolved as the page opens; any file you land on in the list, after a pause.
    LaunchedEffect(best?.uri) { best?.let { LinkPrefetch.request(it.uri) } }

    val phone = isPhone()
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
            val tags: @Composable () -> Unit = {
                if (card.best != Quality.UNKNOWN) Tag(qualityLabel(card.best))
                if (card.hasHdr) Tag("HDR")
                if (movieFiles.any { it.atmos }) Tag("Atmos")
            }
            val info: @Composable (Modifier) -> Unit = { m ->
                Text(
                    listOfNotNull(card.year?.toString(), d.durationSec?.let { "${it / 60} min" }, card.rating?.let { "★ %.1f".format(it) }, d.genres.take(3).joinToString(", ").ifEmpty { null })
                        .joinToString(" · "),
                    color = Tokens.textSecondary, style = MaterialTheme.typography.titleSmall.overArt(),
                    modifier = m,
                )
            }
            // On a phone the tags go to a line of their own when they don't fit after the text, instead of squeezing it.
            if (phone) FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.s1), verticalArrangement = Arrangement.spacedBy(Tokens.s1 / 2), itemVerticalAlignment = Alignment.CenterVertically) {
                info(Modifier)
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) { tags() }
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) {
                info(Modifier.weight(1f, fill = false)); tags()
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
    val playButton: @Composable () -> Unit = {
        if (best != null) TvButton({ pick(best) }, Modifier.fillMaxWidth().focusRequester(playFocus)) {
            Icon(Icons.Rounded.PlayArrow, null, Modifier.padding(end = Tokens.s1))
            Text(
                if (best.season != null && best.episode != null) stringResource(R.string.play_episode, best.season, best.episode)
                else if (best.quality == Quality.UNKNOWN) stringResource(R.string.play)
                else stringResource(R.string.play_quality, qualityLabel(best.quality)),
            )
            Spacer(Modifier.weight(1f))
        }
    }
    val heroActions: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.widthIn(max = Tokens.titleActionsWidthTv).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            playButton()
            @Suppress("UNUSED_VARIABLE") val rev = library.revision.intValue
            val listed = library.inMyList(card.type, card.tmdbId)
            TvTextButton({ library.setInMyList(card, !listed) }, Modifier.fillMaxWidth(), overArt = true) {
                Icon(if (listed) Icons.Rounded.Check else Icons.Rounded.Add, null, Modifier.padding(end = Tokens.s1))
                Text(stringResource(if (listed) R.string.in_my_list else R.string.add_to_my_list))
                Spacer(Modifier.weight(1f))
            }
            val w = rememberWatchedToggle(repo, card)
            TvTextButton({ w.toggle() }, Modifier.fillMaxWidth(), enabled = w.watched != null, overArt = true) {
                Icon(if (w.watched == true) Icons.Rounded.Check else Icons.Rounded.Visibility, null, Modifier.padding(end = Tokens.s1))
                Text(stringResource(if (w.watched == true) R.string.watched else R.string.mark_watched))
                Spacer(Modifier.weight(1f))
            }
            if (card.type == MediaType.SERIES) {
                val random = rememberRandomEpisode(repo, card, prefs, nav, scope)
                TvTextButton(random.play, Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused && tv) random.draw() }, overArt = true) {
                    Icon(Icons.Rounded.Casino, null, Modifier.padding(end = Tokens.s1))
                    // The drawn episode stays a surprise: it is decided and prefetched, never shown.
                    Text(stringResource(R.string.random_episode_here))
                    Spacer(Modifier.weight(1f))
                }
            }
            if (tv) TvTextButton({ showList = true }, Modifier.fillMaxWidth().focusRequester(listAction), overArt = true) {
                Icon(Icons.Rounded.VideoLibrary, null, Modifier.padding(end = Tokens.s1))
                Text(if (card.type == MediaType.MOVIE) stringResource(R.string.files_n, movieFiles.size) else stringResource(R.string.episodes))
                Spacer(Modifier.weight(1f))
            }
        }
    }
    // Tv and tablet: the three pieces stacked as one block.
    val hero: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            heroHead(Modifier)
            heroDescription(Modifier)
            heroActions(Modifier.padding(top = Tokens.s2))
        }
    }
    // The chosen season is always in sight: a long series can open on its 19th.
    val seasonsAt = rememberLazyListState()
    val seasons: @Composable (PaddingValues) -> Unit = { edges ->
        if (card.type == MediaType.SERIES && d.seasons.isNotEmpty()) {
            LazyRow(state = seasonsAt, contentPadding = edges, horizontalArrangement = Arrangement.spacedBy(Tokens.s1), modifier = Modifier.padding(bottom = if (phone) 0.dp else Tokens.s2)) {
                items(d.seasons, key = { it.number }) { s ->
                    SelectChip(stringResource(R.string.season_n, s.number), s.number == season, { season = s.number }, overArt = !tv)
                }
            }
            val config = LocalConfiguration.current
            LaunchedEffect(season, config.orientation) {
                val at = d.seasons.indexOfFirst { it.number == season }
                if (at < 0) return@LaunchedEffect
                withFrameNanos { }
                val view = seasonsAt.layoutInfo
                val chip = view.visibleItemsInfo.firstOrNull { it.index == at }
                if (chip == null || chip.offset < 0 || chip.offset + chip.size > view.viewportEndOffset - view.afterContentPadding) seasonsAt.scrollToItem(at)
            }
        }
    }
    val phoneRows: @Composable () -> (LazyListScope.() -> Unit) = {
        val packs = if (card.type == MediaType.SERIES) repo.packs(card.titleId, season ?: -1) else emptyList()
        val rows: LazyListScope.() -> Unit = { fileRows(card.type, movieFiles, packs, episodes, names, season, emptySet(), best, prefs, caps, null, pick) }
        rows
    }
    val list: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            seasons(PaddingValues())
            val packs = if (card.type == MediaType.SERIES) repo.packs(card.titleId, season ?: -1) else emptyList()
            val all = if (card.type == MediaType.MOVIE) movieFiles else packs + episodes.flatMap { it.sources }
            val listed = all.map(FileFactsStore::apply) // Read again here: one may have been read since the page opened.
            val useful = remember(listed) { SourceFilter.useful(listed) }
            // Those chosen for another season may not exist in this one.
            val chosen = filters.intersect(useful.toSet())
            if (tv && useful.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Tokens.s1), modifier = Modifier.padding(bottom = Tokens.s2)) {
                    items(useful, key = { it.name }) { f -> SelectChip(filterLabel(f), f in chosen, { filters = SourceFilter.toggle(chosen, f) }) }
                }
            }
            if (chosen.isNotEmpty() && listed.filteredBy(chosen).isEmpty()) {
                Text(stringResource(R.string.no_files_match), color = Tokens.textMuted, modifier = Modifier.padding(vertical = Tokens.s3))
            }
            val position = rememberLazyListState()
            // Rows have keys, so without this the list would stay at the row it had on top.
            LaunchedEffect(chosen) { position.scrollToItem(0) }
            LazyColumn(Modifier.weight(1f, fill = !tv).fillMaxWidth(), position, verticalArrangement = Arrangement.spacedBy(if (tv) 0.dp else Tokens.s1)) {
                fileRows(card.type, movieFiles, packs, episodes, names, season, chosen, best, prefs, caps, listFirst, pick)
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
    val tablet = !tv && !phone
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
        PhoneTitle(
            overview = d.overview,
            head = { heroHead(Modifier.fillMaxWidth()) },
            actions = {
                playButton()
                PhoneActions(repo, card, prefs, nav, scope)
            },
            seasons = seasons, rows = phoneRows(),
        )
    }
    FocusOnce(playFocus, best != null)
    if (tv && showList) FilesDialog(
        card.title + " · " + if (card.type == MediaType.MOVIE) stringResource(R.string.files_n, movieFiles.size) else stringResource(R.string.episodes),
        onDismiss = { showList = false; filters = emptySet(); runCatching { listAction.requestFocus() } },
    ) {
        list(Modifier)
        FocusOnce(listFirst, movieFiles.isNotEmpty() || episodes.isNotEmpty() || (season != null && repo.packs(card.titleId, season ?: -1).isNotEmpty()))
    }
}

/** The files of a film, or a season's packs and episodes with theirs: only those that pass [chosen]. */
private fun LazyListScope.fileRows(
    type: MediaType, movieFiles: List<Source>, packs: List<Source>, episodes: List<Episode>, names: Map<Int, String>, season: Int?,
    chosen: Set<SourceFilter>, best: Source?, prefs: PlaybackPrefs, caps: com.trvl.app.catalog.DeviceCaps, first: FocusRequester?, pick: (Source) -> Unit,
) {
    if (type == MediaType.MOVIE) {
        val shown = movieFiles.map(FileFactsStore::apply).filteredBy(chosen)
        items(shown.size, key = { shown[it].linkId }) { i ->
            SourceRow(shown[i], best = shown[i].uri == best?.uri, focus = if (i == 0) first else null, onFocused = { LinkPrefetch.request(shown[i].uri, Tokens.PREFETCH_FOCUS_MS) }) { pick(shown[i]) }
        }
        return
    }
    val shownPacks = packs.map(FileFactsStore::apply).filteredBy(chosen)
    val shownEpisodes = episodes.map { it to it.sources.map(FileFactsStore::apply).filteredBy(chosen) }.filter { it.second.isNotEmpty() }
    items(shownPacks.size) { i ->
        SourceRow(shownPacks[i], false, label = stringResource(R.string.season_n, season ?: 0), focus = if (i == 0) first else null) { pick(shownPacks[i]) }
    }
    shownEpisodes.forEachIndexed { index, (episode, sources) ->
        val ranked = SourcePicker.rank(sources, prefs, caps)
        item {
            Text(
                "E%02d  %s".format(episode.episode, names[episode.episode].orEmpty()), Modifier.padding(top = if (isPhone()) Tokens.s1 else Tokens.s2, bottom = if (isPhone()) Tokens.s1 / 2 else Tokens.s1),
                fontWeight = FontWeight.Bold,
            )
        }
        items(ranked.size) { i ->
            val source = ranked[i]
            SourceRow(source, best = i == 0, focus = if (shownPacks.isEmpty() && index == 0 && i == 0) first else null,
                onFocused = { LinkPrefetch.request(source.uri, Tokens.PREFETCH_FOCUS_MS) }) { pick(source) }
        }
    }
}

/** What stands above the files in a phone held upright: head, actions, overview and seasons, one item each. */
private const val PHONE_ITEMS_ABOVE = 4

/**
 * A phone's title page: upright, one list from the title to the last file, so nothing is squeezed by what stands above it.
 * On its side, two of them: the title and its actions at the left, the files at the right. Turning it keeps the place.
 */
@Composable
private fun PhoneTitle(overview: String, head: @Composable () -> Unit, actions: @Composable () -> Unit, seasons: @Composable (PaddingValues) -> Unit, rows: LazyListScope.() -> Unit) {
    val sideways = isPhoneSideways()
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val dir = LocalLayoutDirection.current
    val left = safe.calculateLeftPadding(dir) + Tokens.s2
    val right = safe.calculateRightPadding(dir) + Tokens.s2
    val top = safe.calculateTopPadding() + Tokens.s1
    val bottom = safe.calculateBottomPadding() + Tokens.s2
    val page = rememberLazyListState()
    val files = rememberLazyListState()
    val details = rememberScrollState()
    var open by remember { mutableStateOf(false) }
    var was by remember { mutableStateOf(sideways) }
    if (was != sideways) SideEffect {
        was = sideways
        // The seasons are the first item at the side and the last one above the files upright.
        if (sideways) files.requestScrollToItem((page.firstVisibleItemIndex - PHONE_ITEMS_ABOVE + 1).coerceAtLeast(0))
        else if (files.canScrollBackward) page.requestScrollToItem(files.firstVisibleItemIndex + PHONE_ITEMS_ABOVE - 1)
    }
    val more: @Composable () -> Unit = { Overview(overview, open) { open = !open } }
    if (sideways) Row(Modifier.fillMaxSize().padding(start = left, end = right), horizontalArrangement = Arrangement.spacedBy(Tokens.s3)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(details).padding(top = top, bottom = bottom), verticalArrangement = Arrangement.spacedBy(Tokens.s2)) {
            head(); actions(); more()
        }
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), files, PaddingValues(top = top + Tokens.s1, bottom = bottom), verticalArrangement = Arrangement.spacedBy(Tokens.s1 / 2)) {
            item { Box(Modifier.pastMargins(0.dp, Tokens.s2)) { seasons(PaddingValues(end = Tokens.s2)) } }
            rows()
        }
    } else LazyColumn(Modifier.fillMaxSize(), page, PaddingValues(start = left, end = right, top = top, bottom = bottom), verticalArrangement = Arrangement.spacedBy(Tokens.s1 / 2)) {
        item { head() }
        item { Column(Modifier.padding(top = Tokens.s1), verticalArrangement = Arrangement.spacedBy(Tokens.s1)) { more() } }
        item { Column(Modifier.padding(vertical = Tokens.s1), verticalArrangement = Arrangement.spacedBy(Tokens.s1)) { actions() } }
        item { Box(Modifier.pastMargins(left, right)) { seasons(PaddingValues(start = left, end = right)) } }
        rows()
    }
    // Scrolled under the system's buttons and the clock, not mixed up with them.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxWidth().height(safe.calculateBottomPadding() + Tokens.s1).fadeBarBottom())
    }
    if ((if (sideways) files else page).canScrollBackward || sideways && details.canScrollBackward) {
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(safe.calculateTopPadding()).background(Tokens.background.copy(alpha = Tokens.FADE_BAR_ALPHA)))
            Box(Modifier.padding(top = safe.calculateTopPadding()).fillMaxWidth().height(Tokens.s2).fadeBar())
        }
    }
}

/** A row that scrolls sideways runs to the edges of the screen, past the page's own margins. */
private fun Modifier.pastMargins(left: Dp, right: Dp) = layout { m, c ->
    val width = c.maxWidth + (left + right).roundToPx()
    val p = m.measure(c.copy(minWidth = width, maxWidth = width))
    layout(c.maxWidth, p.height) { p.place(-left.roundToPx(), 0) }
}

/** A few lines of the overview and, if there are more, a button that opens the rest. */
@Composable
private fun Overview(text: String, open: Boolean, onToggle: () -> Unit) {
    if (text.isBlank()) return
    var longer by remember(text) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().then(if (longer) Modifier.clickable(interactionSource = null, indication = null, onClick = onToggle) else Modifier)) {
        Text(
            text, color = Tokens.textPrimary, style = MaterialTheme.typography.bodyLarge.overArt(),
            maxLines = if (open) Int.MAX_VALUE else Tokens.TITLE_OVERVIEW_LINES_PHONE, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!open) longer = it.hasVisualOverflow },
        )
        if (longer) Text(
            stringResource(if (open) R.string.overview_less else R.string.overview_more), Modifier.padding(vertical = Tokens.s1),
            color = Tokens.accent2, style = MaterialTheme.typography.labelLarge.overArt(),
        )
    }
}

/** The secondary actions in one row on a phone: an icon over a short name each; the whole name is for screen readers. */
@Composable
private fun PhoneActions(repo: CatalogRepository, card: TitleCard, prefs: PlaybackPrefs, nav: Navigator, scope: kotlinx.coroutines.CoroutineScope) {
    val library = LocalLibrary.current
    @Suppress("UNUSED_VARIABLE") val rev = library.revision.intValue
    val listed = library.inMyList(card.type, card.tmdbId)
    val w = rememberWatchedToggle(repo, card)
    Row(Modifier.fillMaxWidth()) {
        PhoneAction(if (listed) Icons.Rounded.Check else Icons.Rounded.Add, R.string.nav_my_list, if (listed) R.string.in_my_list else R.string.add_to_my_list, listed) { library.setInMyList(card, !listed) }
        PhoneAction(if (w.watched == true) Icons.Rounded.Check else Icons.Rounded.Visibility, R.string.watched, if (w.watched == true) R.string.watched else R.string.mark_watched, w.watched == true) { w.toggle() }
        if (card.type == MediaType.SERIES) {
            PhoneAction(Icons.Rounded.Casino, R.string.nav_random, R.string.random_episode_here, false, rememberRandomEpisode(repo, card, prefs, nav, scope).play)
        }
    }
}

@Composable
private fun RowScope.PhoneAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, spoken: Int, on: Boolean, onClick: () -> Unit) {
    val name = stringResource(spoken)
    val color = if (on) Tokens.accent2 else Tokens.textPrimary
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(Tokens.radius)).clickable(onClickLabel = name, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = name; role = Role.Button; onClick(name) { onClick(); true } }.padding(vertical = Tokens.s1),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.s1 / 2),
    ) {
        Icon(icon, null, Modifier.size(Tokens.pillIconTouch), color)
        Text(stringResource(label), color = color, style = MaterialTheme.typography.labelMedium.overArt(), maxLines = 1, overflow = TextOverflow.Ellipsis)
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

/**
 * One file. Its header is read once ever ([FileFactsStore]) for what the catalog doesn't say, which also leaves its
 * link or NZB ready for Play: on the TV by resting on it, on touch screens, where nothing has focus, with a button.
 */
@Composable
private fun SourceRow(s: Source, best: Boolean, label: String? = null, focus: FocusRequester?, onFocused: () -> Unit = {}, onClick: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val done = FileFactsStore.has(s)
    var reading by remember(s.uri) { mutableStateOf(false) }
    var failed by remember(s.uri) { mutableStateOf(false) }
    suspend fun read() {
        reading = true
        failed = false
        try {
            FileFactsStore.read(context, s)
        } catch (e: TimeoutCancellationException) {
            failed = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        } finally {
            reading = false
        }
    }
    if (!isTv()) {
        val row = if (isPhone()) Modifier.focusCard(onClick, focus, zoom = false).background(Tokens.fileRowBackgroundPhone).heightIn(min = Tokens.fileRowHeightPhone)
            .padding(start = Tokens.s2, end = if (done) Tokens.s2 else Tokens.s1 / 2, top = Tokens.s1 / 2, bottom = Tokens.s1 / 2) else Modifier.focusRow(onClick, focus)
        Row(Modifier.fillMaxWidth().then(row), verticalAlignment = Alignment.CenterVertically) {
            SourceLine(s, best, label, scrolling = true, Modifier.weight(1f))
            if (!done) IconButton({ scope.launch { read() } }, enabled = !reading) {
                when {
                    reading -> CircularProgressIndicator(Modifier.size(Tokens.fileStatusSize), strokeWidth = 2.dp)
                    failed -> Icon(Icons.Rounded.ErrorOutline, stringResource(R.string.file_unreadable), tint = Tokens.danger)
                    else -> Icon(Icons.AutoMirrored.Rounded.ManageSearch, stringResource(R.string.file_read_action), tint = Tokens.textSecondary)
                }
            }
        }
        return
    }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(s.uri, focused) {
        // Leaving the row stops it; coming back to one that failed tries again.
        if (!focused) return@LaunchedEffect
        if (done) return@LaunchedEffect onFocused()
        delay(Tokens.PREFETCH_FOCUS_MS)
        read()
    }
    Column {
        Row(
            Modifier.onFocusChanged { focused = it.isFocused }.focusCard(onClick, focus, zoom = false)
                .then(if (reading) Modifier.readingSweep() else Modifier).padding(horizontal = Tokens.s2, vertical = Tokens.s1),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.s1),
        ) {
            SourceLine(s, best, label, scrolling = focused, Modifier.weight(1f))
            if (failed) Icon(Icons.Rounded.ErrorOutline, stringResource(R.string.file_unreadable), Modifier.size(Tokens.fileStatusSize), Tokens.danger)
        }
        HorizontalDivider(color = Tokens.outline)
    }
}

/** The row itself as a progress bar without a known end: a band of the accent crossing it. */
@Composable
private fun Modifier.readingSweep(): Modifier {
    val at = rememberInfiniteTransition(label = "reading").animateFloat(
        0f, 1f, infiniteRepeatable(tween(Tokens.READING_SWEEP_MS, easing = LinearEasing)), label = "reading",
    )
    return drawBehind {
        val band = size.width * Tokens.READING_BAND_SHARE
        val x = at.value * (size.width + band) - band
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Tokens.accent.copy(alpha = 0.6f), Color.Transparent), startX = x, endX = x + band))
    }
}

/**
 * What is known of a file: one line, or two on a phone, where one would leave no room for the audio. [scrolling]: audio
 * and subtitles that don't fit move along to show the rest (on the TV, only on the file with the focus).
 */
@Composable
private fun SourceLine(s: Source, best: Boolean, label: String?, scrolling: Boolean, modifier: Modifier) {
    val gap = Arrangement.spacedBy(Tokens.s1)
    val picture: @Composable () -> Unit = {
        label?.let { Text(it, fontWeight = FontWeight.Bold) }
        // On wide screens the quality has a column of its own, so every line starts alike; empty when unknown, never a bare
        // "?". On a phone each file is a card of its own: the tags follow the quality.
        val phone = isPhone()
        if (!phone || s.quality != Quality.UNKNOWN) Text(
            if (s.quality == Quality.UNKNOWN) "" else qualityLabel(s.quality), if (phone) Modifier else Modifier.widthIn(min = Tokens.fileQualityWidth),
            if (best) Tokens.accent2 else Tokens.textPrimary, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
        )
        if (!s.playable) Tag(stringResource(R.string.file_unplayable), textColor = Tokens.danger)
        if (s.hdr) Tag(s.hdrFormat ?: "HDR", textColor = Tokens.textPrimary)
        if (s.atmos) Tag("Atmos", textColor = Tokens.textPrimary)
        if (s.remux && s.playable) Tag("Remux", textColor = Tokens.textPrimary)
    }
    // The one part that may be cut short: the size always stays whole.
    val audio: @Composable (Modifier) -> Unit = { m ->
        val cut = if (scrolling) Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            else Modifier.clipToBounds().wrapContentWidth(Alignment.Start, unbounded = true)
        val text: @Composable (String) -> Unit = {
            Text(it, color = Tokens.textSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false)
        }
        Box(m) {
            Row(cut, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) {
                // Where they stay once the file is read, when each language gets its own audio beside it.
                if (s.audioTracks.isEmpty() && s.languages.isNotEmpty()) LanguageTag(languageBadges(s.languages))
                if (s.audioTracks.isEmpty()) text(s.audioCodecs.map { it.removeSuffix("Atmos").trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" · "))
                s.audioTracks.byLanguage().forEach { (language, names) ->
                    if (language != null) LanguageTag(languageBadges(listOf(language)))
                    text(names.joinToString(" · "))
                }
                if (s.subtitles.isNotEmpty()) text("CC " + s.subtitles.joinToString(" ") { if (it == SourceInfo.LATIN_AMERICAN) "LAT" else it.uppercase() })
            }
        }
    }
    val origin: @Composable () -> Unit = {
        Text(if (s.uri.startsWith("reborn:")) "Reborn" else "Nebula", color = Tokens.textMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false)
    }
    val size: @Composable () -> Unit = {
        Text(
            if (s.sizeBytes > 0) "%.1f GB".format(s.sizeBytes / 1e9) else "", Modifier.widthIn(min = Tokens.fileSizeWidth),
            Tokens.textPrimary, textAlign = TextAlign.End, maxLines = 1, softWrap = false,
        )
    }
    if (isPhone()) {
        Column(modifier) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) { picture() }
                size()
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) {
                audio(Modifier.weight(1f))
                origin()
            }
        }
    } else {
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) {
            picture()
            audio(Modifier.weight(1f))
            origin()
            size()
        }
    }
}

@Composable
private fun filterLabel(f: SourceFilter) = when (f) {
    SourceFilter.UHD -> "4K"
    SourceFilter.FHD -> "1080p"
    SourceFilter.HD -> "720p"
    SourceFilter.HDR -> "HDR"
    SourceFilter.TRUEHD -> "TrueHD"
    SourceFilter.DTS -> "DTS"
    SourceFilter.DDP -> "DD+"
    SourceFilter.DD -> "DD"
    SourceFilter.ATMOS -> "Atmos"
    SourceFilter.REMUX -> "Remux"
    SourceFilter.SPANISH -> stringResource(R.string.filter_spanish)
    SourceFilter.ENGLISH -> stringResource(R.string.filter_english)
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
        if (isPhone()) Box(Modifier.fillMaxSize().background(Tokens.background.copy(alpha = Tokens.TITLE_BACKDROP_DIM_PHONE)))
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


/** [draw] decides an episode and resolves its link ahead; [play] starts it, drawing first if needed. */
private class RandomEpisode(val draw: () -> Unit, val play: () -> Unit)

/**
 * "Random episode" of this series. The episode is decided, and its link resolved, as soon as the button gets focus
 * (on touch screens, as the page opens), so pressing it starts playback at once; each time it regains focus it draws again.
 */
@Composable
private fun rememberRandomEpisode(repo: CatalogRepository, card: TitleCard, prefs: PlaybackPrefs, nav: Navigator, scope: kotlinx.coroutines.CoroutineScope): RandomEpisode {
    val library = LocalLibrary.current
    var drawn by remember(card.titleId) { mutableStateOf<PlayRequest?>(null) }
    suspend fun drawNow(): PlayRequest? {
        val req = withContext(Dispatchers.IO) { randomEpisodeOf(repo, library, prefs, card) }
        drawn = req
        req?.let { LinkPrefetch.now(it.uri) }
        return req
    }
    if (!isTv()) LaunchedEffect(card.titleId) { drawNow() }
    return RandomEpisode(
        draw = { scope.launch { drawNow() } },
        play = {
            scope.launch {
                val req = drawn ?: drawNow() ?: return@launch
                val next = withContext(Dispatchers.IO) { nextEpisode(repo, req, prefs) }
                nav.open(Route.Play(req, next = next))
            }
        },
    )
}
