package com.trvl.app.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.trvl.app.R
import com.trvl.app.catalog.BrowseFilter
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.Sort
import com.trvl.app.catalog.TitleCard
import com.trvl.app.catalog.TmdbImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A year filter: each of the last years on its own, then decades, then everything older (as trvl-movil). */
data class YearRange(val label: String, val min: Int?, val max: Int?)

fun yearRanges(allLabel: String, olderLabel: String): List<YearRange> {
    val now = java.time.Year.now().value
    return listOf(YearRange(allLabel, null, null)) +
        (now downTo 2020).map { YearRange("$it", it, it) } +
        listOf(2010, 2000, 1990, 1980).map { YearRange("$it–${it + 9}", it, it + 9) } +
        YearRange(olderLabel, null, 1979)
}

/**
 * Movies or Series: every playable title of [type] as a poster grid, filtered and sorted on the device (the whole
 * catalog is local; the slowest combination measured 58 ms on the Mac's copy of 30 000 titles).
 */
@Composable
fun BrowseScreen(repo: CatalogRepository, type: MediaType, nav: Navigator) {
    var sort by rememberSaveable(type) { mutableStateOf(Sort.POPULAR) }
    var genre by rememberSaveable(type) { mutableStateOf<String?>(null) }
    var yearIndex by rememberSaveable(type) { mutableStateOf(0) }
    var uhd by rememberSaveable(type) { mutableStateOf(false) }
    var hdr by rememberSaveable(type) { mutableStateOf(false) }
    // Movies only: the sagas (collections) instead of the single titles.
    var sagas by rememberSaveable(type) { mutableStateOf(false) }
    val years = yearRanges(stringResource(R.string.filter_all_years), stringResource(R.string.filter_older))
    val filter = BrowseFilter(type, genre = genre, minYear = years[yearIndex].min, maxYear = years[yearIndex].max, uhdOnly = uhd, hdrOnly = hdr, sort = sort)
    val pages = rememberPages(repo, filter)
    // After the first page: the catalog answers one query at a time, and the posters matter more than the menu.
    var genres by remember(type) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(repo, type, pages.items.isNotEmpty() || pages.done) {
        if (pages.items.isNotEmpty() || pages.done) genres = withContext(Dispatchers.IO) { runCatching { repo.genres(type) }.getOrDefault(emptyList()) }
    }
    val grid = remember(filter) { LazyGridState() }
    // Down from the toolbar goes to the poster focus last rested on (Compose's own search lands on the rail instead).
    val restore = key(sagas) { rememberFocusRestore() }

    Box(Modifier.fillMaxSize()) {
        // The grid fills the screen and scrolls under the toolbar, which fades over it.
        if (sagas && type == MediaType.MOVIE) CollectionsScreen(repo, nav, topInset = LocalStatusInset.current + Tokens.toolbarHeight, restore = restore)
        else TitleGrid(pages.items, pages.done, grid, nav, Modifier.fillMaxSize(), onNearEnd = pages::loadMore, restore = restore, topInset = LocalStatusInset.current + Tokens.toolbarHeight)
        LazyRow(
            Modifier.fillMaxWidth().fadeBar().padding(top = LocalStatusInset.current)
                .onPreviewKeyEvent { e ->
                    e.key == Key.DirectionDown && e.type == KeyEventType.KeyDown && (runCatching { restore.requester.requestFocus() }.getOrDefault(false) || runCatching { restore.entry.requestFocus() }.getOrDefault(false))
                }
                .height(Tokens.toolbarHeight + Tokens.s4).padding(start = (if (isTv()) Tokens.s1 else Tokens.s2) + LocalContentStart.current),
            horizontalArrangement = Arrangement.spacedBy(Tokens.s1), verticalAlignment = Alignment.CenterVertically,
            // The row sits in the solid part of the bar; the bottom s4 is left to the fade.
            contentPadding = PaddingValues(end = (if (isTv()) Tokens.s1 else Tokens.s2) + LocalContentEnd.current, bottom = Tokens.s4),
        ) {
            // The screen names itself here (the TV rail has no labels).
            item {
                Text(
                    stringResource(if (type == MediaType.MOVIE) R.string.nav_movies else R.string.nav_series),
                    style = androidx.compose.material3.MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = Tokens.s2),
                )
            }
            // The sagas are one list, without these.
            if (!sagas) {
                item {
                    FilterMenu(stringResource(sort.label), Sort.entries.map { it to stringResource(it.label) }, sort, sort != Sort.POPULAR) { sort = it }
                }
                item {
                    FilterMenu(genre ?: stringResource(R.string.filter_all_genres), listOf<Pair<String?, String>>(null to stringResource(R.string.filter_all_genres)) + genres.map { it to it }, genre, genre != null) { genre = it }
                }
                item {
                    FilterMenu(years[yearIndex].label, years.indices.map { it to years[it].label }, yearIndex, yearIndex != 0) { yearIndex = it }
                }
                item { SelectChip("4K", uhd, { uhd = !uhd }) }
                item { SelectChip("HDR", hdr, { hdr = !hdr }) }
            }
            if (type == MediaType.MOVIE) item(key = "sagas") { SelectChip(stringResource(R.string.nav_collections), sagas, { sagas = !sagas }) }
        }
    }
}

private val Sort.label get() = when (this) {
    Sort.POPULAR -> R.string.sort_popular
    Sort.RATING -> R.string.sort_rating
    Sort.NEWEST -> R.string.sort_newest
    Sort.RECENTLY_ADDED -> R.string.sort_recently_added
    Sort.TITLE -> R.string.sort_title
}

/** Pages of [filter] from the local catalog, [PAGE] at a time; starts over whenever the filter changes. */
private class Pages(private val repo: CatalogRepository, private val filter: BrowseFilter) {
    val items = mutableStateListOf<TitleCard>()
    var done by mutableStateOf(false)
    private var loading = false

    suspend fun loadMore() {
        if (loading || done) return
        loading = true
        val page = withContext(Dispatchers.IO) { repo.browse(filter, items.size, PAGE) }
        val known = items.mapTo(HashSet()) { it.type to it.titleId }
        items += page.filter { known.add(it.type to it.titleId) }
        done = page.size < PAGE
        loading = false
    }

    companion object { const val PAGE = 60 }
}

@Composable
private fun rememberPages(repo: CatalogRepository, filter: BrowseFilter): Pages {
    val pages = remember(repo, filter) { Pages(repo, filter) }
    LaunchedEffect(pages) { pages.loadMore() }
    return pages
}

/**
 * Tells posters apart in a grid; a repeated one closes the app. Both ids: a saved card (My List) has no row id,
 * and a catalog's card may have no TMDB id.
 */
internal fun gridKey(c: TitleCard) = "${c.type}:${c.tmdbId}:${c.titleId}"

/**
 * Titles as a poster grid (Movies, Series, Search, My List, a collection). [done]: nothing more to load; until then
 * [onNearEnd] is called as the last rows come into view. Focus starts on the first poster when [autofocus].
 */
@Composable
fun TitleGrid(
    items: List<TitleCard>, done: Boolean, grid: LazyGridState, nav: Navigator, modifier: Modifier = Modifier,
    autofocus: Boolean = false, empty: String = stringResource(R.string.nothing_here), onNearEnd: suspend () -> Unit = {},
    restore: FocusRestore = rememberFocusRestore(),
    /** Room at the top for a [fadeBar] overlaying the grid. */
    topInset: Dp = 0.dp,
) {
    val tv = isTv()
    val nearEnd by remember(grid) {
        derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 12 }
    }
    val firstVisible by remember(grid) { derivedStateOf { grid.firstVisibleItemIndex } }
    LaunchedEffect(nearEnd, items.size, done) { if (nearEnd && !done) onNearEnd() }
    PrefetchPosters(grid, items.map { TmdbImages.poster(it.posterPath) })
    when {
        items.isEmpty() && done -> Box(modifier) { EmptyView(empty) }
        items.isEmpty() -> Box(modifier) { LoadingView() }
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(if (tv) Tokens.browseCellWidthTv else Tokens.posterMinWidth),
            state = grid,
            // Room around the cells for the focus glow, the same on both sides (the screen's end margin does the rest).
            contentPadding = if (tv) PaddingValues(start = Tokens.s1 + LocalContentStart.current, top = Tokens.gridGapTv + topInset, end = Tokens.s1 + LocalContentEnd.current, bottom = Tokens.overscanV)
                else PaddingValues(start = Tokens.s2 + LocalContentStart.current, top = Tokens.s2 + topInset, end = Tokens.s2 + LocalContentEnd.current, bottom = Tokens.s2 + LocalBottomInset.current),
            horizontalArrangement = Arrangement.spacedBy(if (tv) Tokens.gridGapTv else Tokens.s2),
            verticalArrangement = Arrangement.spacedBy(Tokens.s2),
            modifier = modifier.fillMaxSize(),
        ) {
            itemsIndexed(items, key = { _, it -> gridKey(it) }) { i, card ->
                PosterCard(
                    card.title, card.year?.toString(), TmdbImages.poster(card.posterPath), onClick = { nav.open(Route.Title(card)) },
                    modifier = if (i == firstVisible) Modifier.focusRequester(restore.entry) else Modifier,
                    focusRequester = restore.requesterFor(i),
                    onFocused = { restore.focused(i); if (tv) HomeFocus.value = card },
                    onLongClick = { CardMenu.value = card },
                )
            }
            if (!done) item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().height(Tokens.toolbarHeight * 2), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Tokens.accent)
                }
            }
        }
    }
    if (autofocus) FocusOnce(restore.requester, items.isNotEmpty())
}

/** Loads the posters of the next [Tokens.PREFETCH_ROWS] rows below the visible ones (docs/ui.md, "Image prefetch"). */
@Composable
fun PrefetchPosters(grid: LazyGridState, urls: List<String?>) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val latest by androidx.compose.runtime.rememberUpdatedState(urls)
    LaunchedEffect(grid) {
        androidx.compose.runtime.snapshotFlow {
            val visible = grid.layoutInfo.visibleItemsInfo
            val columns = visible.count { it.offset.y == visible.firstOrNull()?.offset?.y }.coerceAtLeast(1)
            Triple(visible.lastOrNull()?.index ?: -1, columns, visible.firstOrNull()?.size)
        }.collect { (last, columns, cell) ->
            val loader = coil3.SingletonImageLoader.get(context)
            for (i in last + 1..last + Tokens.PREFETCH_ROWS * columns) {
                val url = latest.getOrNull(i) ?: continue
                // At the cell's size, as the cards ask for it, so they find it in the memory cache.
                loader.enqueue(coil3.request.ImageRequest.Builder(context).data(url).apply { cell?.let { size(it.width, it.width * 3 / 2) } }.build())
            }
        }
    }
}

/** A chip naming the current choice; it opens the choices. [active]: the choice isn't the default one. */
@Composable
fun <T> FilterMenu(label: String, options: List<Pair<T, String>>, selected: T, active: Boolean, chipModifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val chip = remember { FocusRequester() }
    // Back on the chip once the menu closes: otherwise focus is lost and the remote's next press goes nowhere.
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(open) { if (open) opened = true else if (opened) runCatching { chip.requestFocus() } }
    Box {
        SelectChip(label, active, { open = true }, chipModifier.focusRequester(chip))
        DropdownMenu(open, { open = false }, containerColor = Tokens.surface) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text, fontWeight = if (value == selected) FontWeight.Bold else null) },
                    onClick = { onSelect(value); open = false },
                    leadingIcon = { if (value == selected) Icon(Icons.Rounded.Check, null) else Box(Modifier.padding(Tokens.s1)) },
                )
            }
        }
    }
}


/**
 * The cell the remote last rested on takes focus back when a screen opened over this one is closed: the system drops
 * focus while the tabs are hidden and hands it out as they return, usually to another cell. Give each cell
 * [requesterFor] and report focus with [focused].
 */
class FocusRestore {
    val requester = FocusRequester()
    /** On the first visible cell: where Down from a toolbar lands when [requester]'s cell has scrolled out of the grid. */
    val entry = FocusRequester()
    var last by mutableStateOf(0)
    /** The index to return to while a restore is pending; stray focus the system hands out meanwhile is ignored. */
    var restoreTo by mutableStateOf(-1)

    fun requesterFor(i: Int): FocusRequester? = if (i == last) requester else null
    fun focused(i: Int) { if (restoreTo < 0) last = i }
}

@Composable
fun rememberFocusRestore(): FocusRestore {
    val restore = remember { FocusRestore() }
    val shown = LocalScreenShown.current
    LaunchedEffect(shown) {
        if (!shown) restore.restoreTo = restore.last
        else if (restore.restoreTo >= 0) {
            restore.last = restore.restoreTo
            // The system may hand out focus again after the first request: ask a few times.
            for (wait in longArrayOf(0, 120, 300)) {
                kotlinx.coroutines.delay(wait)
                androidx.compose.runtime.withFrameNanos { }
                runCatching { restore.requester.requestFocus() }
            }
            restore.restoreTo = -1
        }
    }
    return restore
}
