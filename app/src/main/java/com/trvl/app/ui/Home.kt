package com.trvl.app.ui

import com.trvl.app.data.LinkPrefetch
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.trvl.app.R
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.RowKind
import com.trvl.app.catalog.TitleCard
import com.trvl.app.catalog.TmdbImages
import com.trvl.app.data.ResumePoint
import com.trvl.app.data.Watching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One Home row: its title and cards. */
private data class HomeRowData(val id: String, val title: String, val cards: List<TitleCard>)

/** Home's focused card, read only by the TV hero and backdrop, so a focus move doesn't recompose the rows. */
/** The title the TV remote last rested on in Home or a grid tab: its backdrop is the screen's background. */
val HomeFocus = mutableStateOf<TitleCard?>(null)

/**
 * Home: Continue watching, then rows from the local catalog. All rows are read at once (a local query each,
 * milliseconds), so nothing pages. On TV the focused title shows above the rows over its backdrop.
 */
@Composable
fun HomeScreen(repo: CatalogRepository, nav: Navigator, shown: Boolean, top: Dp, bottom: Dp, target: FocusRequester) {
    val library = LocalLibrary.current
    @Suppress("UNUSED_VARIABLE") val rev = library.revision.intValue
    val watching = library.watching()
    val labels = rowLabels()
    var rows by remember(repo) { mutableStateOf<List<HomeRowData>?>(null) }
    LaunchedEffect(repo, labels.text, shown) {
        if (!shown) return@LaunchedEffect
        // The first time each row shows as soon as it is read; later the old ones stay until all are.
        val first = rows == null
        rows = loadRows(repo, labels) { if (first) rows = it }
        if (com.trvl.app.data.Playback.secrets.rebornEnabled) {
            for (kind in listOf(RowKind.POPULAR, RowKind.NEW_RELEASES, RowKind.RECENTLY_ADDED)) {
                rows = withContext(Dispatchers.IO) {
                    for (type in MediaType.entries) repo.refreshRow(kind, type)
                    val fresh = titleRows(repo, labels, kind).associateBy { it.id }
                    val shownRows = rows.orEmpty()
                    // A row that was empty until now has a place of its own: only a full load knows it.
                    if (shownRows.map { it.id }.containsAll(fresh.keys)) shownRows.map { fresh[it.id] ?: it } else loadRows(repo, labels)
                }
            }
        }
    }
    // The first posters of every row are loaded at card size as soon as the rows are known, so scrolling meets them ready.
    val context = androidx.compose.ui.platform.LocalContext.current
    val cardPx = with(androidx.compose.ui.platform.LocalDensity.current) { homeCardWidth().roundToPx() }
    val prefetched = remember(cardPx) { HashSet<String>() }
    LaunchedEffect(rows) {
        val loader = coil3.SingletonImageLoader.get(context)
        rows?.forEach { row ->
            row.cards.take(Tokens.PREFETCH_HOME_CARDS).forEach { c ->
                TmdbImages.poster(c.posterPath)?.takeIf(prefetched::add)?.let { loader.enqueue(coil3.request.ImageRequest.Builder(context).data(it).size(cardPx, cardPx * 3 / 2).build()) }
            }
        }
    }
    val tv = isTv()
    val tabletHero = !tv && !isPhone()
    // Until a card has been focused the hero shows the first one (first Seguir viendo, else the first popular one):
    // on the tablet, which is touch and never focuses a card, and on TV while focus is still on the rail.
    LaunchedEffect(tv, tabletHero, watching, rows) {
        if ((tv || tabletHero) && HomeFocus.value == null) HomeFocus.value = watching.firstOrNull()?.playing?.card ?: rows?.firstOrNull()?.cards?.firstOrNull()
    }
    // Focus returns to the card that had it (coming back from a title), else the first card.
    val focusMemory = rememberSaveable { arrayOfNulls<String>(1) }
    val firstKey = watching.firstOrNull()?.let { "w:${it.key}" } ?: rows?.firstOrNull()?.let { "${it.id}:${it.cards.first().titleId}" }
    var targetKey by remember(shown, firstKey) { mutableStateOf(focusMemory[0] ?: firstKey) }
    val requester: (String) -> FocusRequester? = remember(targetKey) { { k -> if (k == targetKey) target else null } }
    // Only at launch: coming back to Home from another tab leaves focus on the rail (the user is still choosing);
    // Right then lands on the remembered card via [target].
    // A sync that changes the catalog replaces [repo], which reloads the rows and drops the focused card with them:
    // nothing would hold focus and the remote would do nothing. If focus was in the rows then, it goes back once
    // the new rows are in. Both cases retry for a few frames, as the card may not be laid out yet.
    var launched by rememberSaveable { mutableStateOf(false) }
    var rowsFocused by remember { mutableStateOf(false) }
    val refocusAfterReload = remember(repo) { rowsFocused }
    LaunchedEffect(rows, targetKey) {
        if (!shown || rows == null || targetKey == null || (launched && !refocusAfterReload)) return@LaunchedEffect
        for (wait in longArrayOf(0, 120, 300, 600)) {
            kotlinx.coroutines.delay(wait)
            withFrameNanos { }
            if (rowsFocused) break
            runCatching { target.requestFocus() }
        }
        launched = true
    }
    // Back from a screen opened over Home: the system drops focus while the tabs are hidden. If it was in the rows
    // when that happened, put it back on the card it was on (not when coming back from another tab: there the
    // user is still on the rail).
    val screenShown = LocalScreenShown.current
    var rowsHadFocus by remember { mutableStateOf(false) }
    var restoreFocus by remember { mutableStateOf(false) }
    LaunchedEffect(screenShown) {
        if (!screenShown) restoreFocus = rowsHadFocus
        else if (restoreFocus) {
            for (wait in longArrayOf(0, 120, 300)) {
                kotlinx.coroutines.delay(wait)
                withFrameNanos { }
                runCatching { target.requestFocus() }
            }
            restoreFocus = false
        }
    }
    // The remembered card left the rows (marked watched from its menu or the title page; Continue watching moved on
    // to the next episode): nothing would hold focus and the remote would do nothing. Focus goes to the first card.
    val liveKeys = remember(watching, rows) {
        buildSet { watching.forEach { add("w:${it.key}") }; rows?.forEach { r -> r.cards.forEach { add("${r.id}:${it.titleId}") } } }
    }
    val gone = rows != null && targetKey != null && targetKey !in liveKeys
    LaunchedEffect(gone, screenShown) {
        if (!gone || !shown || !screenShown) return@LaunchedEffect
        focusMemory[0] = null
        targetKey = firstKey
        if (tv || tabletHero) HomeFocus.value = watching.firstOrNull()?.playing?.card ?: rows?.firstOrNull()?.cards?.firstOrNull()
        // No early exit: the closing card menu hands focus back to the window a moment later, which can land it on
        // the rail after the card already had it.
        for (wait in longArrayOf(0, 120, 300, 600, 400)) {
            kotlinx.coroutines.delay(wait)
            withFrameNanos { }
            if (!rowsFocused) runCatching { target.requestFocus() }
        }
    }

    val density = LocalDensity.current
    val rowTitle = MaterialTheme.typography.titleLarge.lineHeight
    val pinRow = remember(density, rowTitle) { PinStart(with(density) { rowTitle.toPx() + Tokens.s1.toPx() }) }
    Column(Modifier.fillMaxSize()) {
        if ((tv || tabletHero) && Tokens.featured) HomeHero(top, repo)
        // The rows have the hero's place, but never the bar's.
        else if (tv || tabletHero) Spacer(Modifier.height(top))
        CompositionLocalProvider(LocalBringIntoViewSpec provides if (tv) pinRow else LocalBringIntoViewSpec.current) {
            // Lazy: only the rows on screen are composed. A plain scrolling Column built every row and poster
            // (about 170) in the first frame, which froze the Streamer for seconds.
            LazyColumn(
                (if (tv) Modifier.weight(1f).clipVertically() else Modifier.fillMaxSize())
                    .onFocusChanged { rowsFocused = it.hasFocus; if (screenShown && !restoreFocus) rowsHadFocus = it.hasFocus; if (!it.hasFocus && focusMemory[0] != null && focusMemory[0] != targetKey) targetKey = focusMemory[0] },
                state = rememberLazyListState(),
                contentPadding = PaddingValues(top = if (tv || tabletHero) 0.dp else top + Tokens.s2, bottom = if (tv) Tokens.overscanV else bottom + Tokens.s2),
                verticalArrangement = Arrangement.spacedBy(Specs.HomeRow.gap()),
            ) {
                if (watching.isNotEmpty()) {
                    item(key = "watching") {
                        HomeRow(stringResource(R.string.row_watching)) {
                            items(watching.size, key = { watching[it].key }) { i -> WatchingCard(watching[i], nav, requester, focusMemory) }
                        }
                    }
                }
                items(rows.orEmpty(), key = { it.id }) { row ->
                    HomeRow(row.title) {
                        items(row.cards.size, key = { row.cards[it].titleId }) { i ->
                            val card = row.cards[i]
                            val k = "${row.id}:${card.titleId}"
                            PosterCard(
                                card.title, card.year?.toString(), TmdbImages.poster(card.posterPath),
                                onClick = { nav.open(Route.Title(card)) },
                                modifier = Modifier.width(homeCardWidth()), focusRequester = requester(k),
                                onFocused = { focusMemory[0] = k; if (tv || tabletHero) HomeFocus.value = card }, rowZoom = tv,
                                onLongClick = { CardMenu.value = card },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchingCard(w: Watching, nav: Navigator, requester: (String) -> FocusRequester?, focusMemory: Array<String?>) {
    val p = w.playing
    val tv = isTv()
    val tabletHero = !tv && !isPhone()
    val k = "w:${w.key}"
    val episode = if (p.season != null && p.episode != null) "S%02dE%02d".format(p.season, p.episode) else null
    PosterCard(
        p.card.title, episode ?: p.card.year?.toString(), TmdbImages.poster(p.card.posterPath),
        onClick = { nav.open(Route.Title(p.card)) },
        modifier = Modifier.width(homeCardWidth()), focusRequester = requester(k),
        onFocused = { focusMemory[0] = k; if (tv || tabletHero) HomeFocus.value = p.card; LinkPrefetch.request(p.uri, Tokens.PREFETCH_FOCUS_MS) },
        progress = w.point.fraction, progressLabel = positionText(w.point).takeIf { w.point.positionMs > 0 }, rowZoom = tv,
        onLongClick = { CardMenu.value = p.card },
    )
}

/** Row titles, read in composition so the rows can be built off the main thread. */
private class RowLabels(val text: Map<String, String>)

@Composable
private fun rowLabels(): RowLabels {
    val movies = stringResource(R.string.nav_movies)
    val series = stringResource(R.string.nav_series)
    return RowLabels(
        buildMap {
            put("popular:movie", stringResource(R.string.row_popular, movies))
            put("popular:series", stringResource(R.string.row_popular, series))
            put("new:movie", stringResource(R.string.row_new_releases, movies))
            put("new:series", stringResource(R.string.row_new_releases, series))
            put("added:movie", stringResource(R.string.row_recently_added, movies))
            put("added:series", stringResource(R.string.row_recently_added, series))
            put("top:movie", stringResource(R.string.row_top_rated, movies))
            put("top:series", stringResource(R.string.row_top_rated, series))
        },
    )
}

/** Popular first, as it is what most people pick; then what's new, then the best rated; then the categories. */
private val ROW_KINDS = listOf(
    "popular" to RowKind.POPULAR, "new" to RowKind.NEW_RELEASES, "added" to RowKind.RECENTLY_ADDED, "top" to RowKind.TOP_RATED,
)

/** The rows of one [kind], films then series; an empty one is left out. */
private fun titleRows(repo: CatalogRepository, labels: RowLabels, kind: RowKind): List<HomeRowData> {
    val name = ROW_KINDS.first { it.second == kind }.first
    return listOf("movie" to MediaType.MOVIE, "series" to MediaType.SERIES).mapNotNull { (suffix, type) ->
        val id = "$name:$suffix"
        repo.row(kind, type).takeIf { it.isNotEmpty() }?.let { HomeRowData(id, labels.text.getValue(id), it) }
    }
}

/** [onProgress] gets the rows read so far, each time there are more. */
/** Reads off the main thread but reports on the caller's: rows that change while the list is being measured crash it. */
private suspend fun loadRows(repo: CatalogRepository, labels: RowLabels, onProgress: (List<HomeRowData>) -> Unit = {}): List<HomeRowData> {
    val out = ArrayList<HomeRowData>()
    for ((_, kind) in ROW_KINDS) {
        out += withContext(Dispatchers.IO) { titleRows(repo, labels, kind) }
        if (out.isNotEmpty()) onProgress(out.toList())
    }
    // Categories other than plain films: the catalog's own names (Anime, Documental, Dibujo…).
    out += withContext(Dispatchers.IO) {
        repo.categories().filter { it != "Película" && it != "General" }.map { HomeRowData("cat:$it", it, repo.category(it)) }.filter { it.cards.size >= 3 }
    }
    return out
}

/**
 * TV Home: the focused title above the rows, over its backdrop ([HomeBackdrop]): name, year · type, rating.
 */
@Composable
private fun HomeHero(top: Dp, repo: CatalogRepository) {
    val card = HomeFocus.value
    LaunchedEffect(card?.tmdbId) { card?.let { withContext(Dispatchers.IO) { com.trvl.app.data.TmdbLogos.ensure(it.type, it.tmdbId) } } }
    val order = LocalPrefs.current.let { p -> p.revision.intValue; p.logoOrder }
    val url = card?.let { com.trvl.app.data.TmdbLogos.url(it.type, it.tmdbId, order) }
    var failed by remember(url) { mutableStateOf(false) }
    val logo = url.takeUnless { failed || !Tokens.titleLogos }
    var overview by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(card?.titleId, card?.tmdbId) {
        overview = null
        card?.let {
            overview = withContext(Dispatchers.IO) {
                // A "Seguir viendo" card is rebuilt from persisted history with titleId=0 (only tmdbId is stable
                // across catalog syncs); resolve the current row by tmdbId first in that case.
                val titleId = it.titleId.takeIf { id -> id > 0 } ?: repo.card(it.type, it.tmdbId)?.titleId
                titleId?.let(repo::detail)?.overview?.takeIf { o -> o.isNotBlank() }
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(top + Specs.Hero.height).padding(top = top + Tokens.s2, start = Tokens.s1 + LocalHomeInset.current)) {
        if (card == null) return@Box
        Column(Modifier.fillMaxHeight().fillMaxWidth(Specs.Hero.WIDTH), verticalArrangement = Arrangement.Top) {
            // Prefer the TMDB clearlogo (title-logos.md); the text title is the fallback and the layout space while it loads.
            if (logo != null) {
                AsyncImage(
                    logo, card.title, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                    onError = { failed = true },
                    modifier = Modifier.fillMaxWidth().height(Specs.Hero.title.value.dp * Specs.Hero.LOGO_HEIGHT),
                )
            } else {
                // One line: long titles shrink down to heroTitleMinTv instead of wrapping.
                Text(card.title, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = Specs.Hero.titleMin, maxFontSize = Specs.Hero.title), style = MaterialTheme.typography.displaySmall.copy(fontSize = Specs.Hero.title, lineHeight = Specs.Hero.title * 1.1f, shadow = Tokens.textShadow), fontWeight = FontWeight.ExtraBold)
            }
            Text(
                listOfNotNull(
                    card.year?.toString(),
                    stringResource(if (card.type == MediaType.MOVIE) R.string.kind_movie else R.string.kind_series),
                    card.rating?.let { "★ %.1f".format(it) },
                    card.best.takeIf { it.rank >= 3 }?.let { if (it.rank == 4) "4K" else "1080p" },
                    if (card.hasHdr) "HDR" else null,
                ).joinToString(" · "),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Tokens.textSecondary,
                modifier = Modifier.padding(top = Tokens.s1),
            )
            if (overview != null) {
                Text(
                    overview!!, maxLines = Specs.Hero.OVERVIEW_LINES, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge.copy(shadow = Tokens.textShadow),
                    color = Tokens.textSecondary,
                    modifier = Modifier.padding(top = Tokens.s2).fillMaxWidth(Specs.Hero.OVERVIEW_WIDTH),
                )
            }
        }
    }
}

/**
 * TV Home's background: the focused title's backdrop over the top of the screen, fading into the background
 * on the left (the hero's text) and at the bottom (the rows). Crossfades by paint alpha (cheap on the Streamer).
 */
@Composable
fun HomeBackdrop(dim: Float = 0f) {
    val target = HomeFocus.value?.let { TmdbImages.backdrop(it.backdropPath) ?: TmdbImages.posterLarge(it.posterPath) }
    var shown by remember { mutableStateOf(target) }
    var leaving by remember { mutableStateOf<String?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target == shown) return@LaunchedEffect
        leaving = shown
        shown = target
        fade.snapTo(0f)
        fade.animateTo(1f, tween(Tokens.BACKDROP_FADE_MS))
        leaving = null
    }
    val p = fade.value
    Box(Modifier.fillMaxSize().background(Tokens.background))
    Box(Modifier.fillMaxSize()) {
        leaving?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Specs.Hero.posterCrop, alpha = 1 - p) }
        shown?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Specs.Hero.posterCrop, alpha = p) }
        Box(Modifier.fillMaxSize().background(backdropSideBrush()))
        if (dim > 0f) Box(Modifier.fillMaxSize().background(Tokens.background.copy(alpha = dim)))
        Box(Modifier.fillMaxSize().background(backdropBottomBrush()))
    }
}

/** Clips top and bottom only: rows still reach into the side margins (the peek of the card before the focused one). */
private fun Modifier.clipVertically(): Modifier = drawWithContent {
    clipRect(left = -size.width, top = 0f, right = size.width * 2, bottom = size.height) { this@drawWithContent.drawContent() }
}

@Composable
private fun homeCardWidth() = Specs.Poster.rowWidth()

/** TV: the focused card stays at the row's left edge (after [start]) and the row scrolls under it. */
@OptIn(ExperimentalFoundationApi::class)
private class PinStart(private val start: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - start

    @Suppress("DEPRECATION")
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> = tween(Tokens.ROW_SCROLL_MS, easing = FastOutSlowInEasing)
}

/** One horizontal row, from Replayer's: on TV a quarter of the card before the focused one peeks at the left. */
/** TV: how far Home's content starts from the left edge. Home spans the whole screen so its rows scroll under the rail column. */
val LocalHomeInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeRow(title: String, content: LazyListScope.() -> Unit) {
    val tv = isTv()
    val inset = LocalHomeInset.current
    val start = Specs.Poster.edge() + inset
    val gap = Specs.Poster.gap()
    val cardSpan = homeCardWidth() + gap
    val state = rememberLazyListState(cacheWindow = LazyLayoutCacheWindow(ahead = cardSpan * 3, behind = cardSpan))
    val peek = if (tv) gap + homeCardWidth() * Specs.HomeRow.PEEK else 0.dp
    val startPx = with(LocalDensity.current) { (start + peek).toPx() }
    val pin = remember(startPx) { PinStart(startPx) }
    val active = remember { mutableStateOf(false) }
    Column(Modifier.onFocusChanged { active.value = it.hasFocus }) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = start))
        CompositionLocalProvider(LocalBringIntoViewSpec provides if (tv) pin else LocalBringIntoViewSpec.current, LocalRowActive provides active) {
            LazyRow(
                state = state,
                contentPadding = if (tv) PaddingValues(start = start + peek, end = Tokens.overscanH * 2, top = Tokens.s1, bottom = Tokens.s1) else PaddingValues(horizontal = start, vertical = Tokens.s1),
                horizontalArrangement = Arrangement.spacedBy(gap),
                modifier = if (tv) Modifier.layout { measurable, constraints ->
                    val extra = peek.roundToPx()
                    val p = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
                    layout(p.width - extra, p.height) { p.place(-extra, 0) }
                } else Modifier,
                content = content,
            )
        }
    }
}

private fun positionText(p: ResumePoint): String {
    val s = p.positionMs / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}
