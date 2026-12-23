package com.trvl.app.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import com.trvl.app.R
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.catalog.CollectionInfo
import com.trvl.app.catalog.SearchFilter
import com.trvl.app.catalog.TitleCard
import com.trvl.app.catalog.TmdbImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Search as you type: the catalog's own prefix match (accents ignored), most popular first. */
@Composable
fun SearchScreen(repo: CatalogRepository, nav: Navigator, opened: Boolean = false) {
    // Kept in memory, not saved: the tab stays composed.
    var field0 by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue()) }
    val query = field0.text
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val results = rememberFocusRestore()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // The first result, not whichever cell the focus search lands on.
    val toResults = { keyboard?.hide(); scope.launch { results.last = 0; androidx.compose.runtime.withFrameNanos { }; runCatching { results.requester.requestFocus() }; Unit }; Unit }
    val firstFilter = remember { FocusRequester() }
    // Same filters as Movies/Series (genre, year, 4K, HDR): shown once there's something to filter.
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    var yearIndex by rememberSaveable { mutableStateOf(0) }
    var uhd by rememberSaveable { mutableStateOf(false) }
    var hdrOnly by rememberSaveable { mutableStateOf(false) }
    val years = yearRanges(stringResource(R.string.filter_all_years), stringResource(R.string.filter_older))
    val filter = SearchFilter(genre = genre, minYear = years[yearIndex].min, maxYear = years[yearIndex].max, uhdOnly = uhd, hdrOnly = hdrOnly)
    var genres by remember { mutableStateOf<List<String>>(emptyList()) }
    // The results and the query+filter they answer: "no results" only shows once that search has finished.
    var answer by remember { mutableStateOf(Triple("", SearchFilter(), emptyList<TitleCard>())) }
    val field = remember { FocusRequester() }
    // On a phone the tab is opened from a magnifier, to type: on TV and tablets it also opens in passing, along the rail.
    val phone = isPhone()
    LaunchedEffect(opened) {
        if (!opened || !phone || field0.text.isNotEmpty()) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        runCatching { field.requestFocus() }
        keyboard?.show()
    }
    LaunchedEffect(repo, query, filter) {
        delay(SEARCH_DEBOUNCE_MS)
        answer = Triple(query, filter, if (query.isBlank()) emptyList() else withContext(Dispatchers.IO) { repo.search(query, filter) })
    }
    LaunchedEffect(repo, answer.third.isNotEmpty()) {
        if (answer.third.isNotEmpty() && genres.isEmpty()) genres = withContext(Dispatchers.IO) { runCatching { repo.allGenres() }.getOrDefault(emptyList()) }
    }
    val separate = repo.unmatched.takeIf { it.first == query && answer.first == query }?.second.orEmpty()
    // On its side a phone's keyboard leaves room for the box and little else: the filters wait until it closes.
    val typing = isPhoneSideways() && WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    val hasFilters = query.isNotBlank() && !typing
    // Results fill the screen and scroll under the box, which fades over them (docs/ui.md, "Fade bars").
    val fieldInset = LocalStatusInset.current + SEARCH_FIELD_HEIGHT + (if (hasFilters) SEARCH_FILTERS_HEIGHT + Tokens.s1 else 0.dp) + Tokens.s2
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
        if (query.isBlank()) Box(Modifier.fillMaxSize()) { EmptyView(stringResource(R.string.search_prompt)) }
        else if (answer.first == query && answer.second == filter) TitleGrid(answer.third, done = true, grid = rememberLazyGridState(), nav = nav, restore = results, topInset = fieldInset, empty = stringResource(R.string.search_none, query.trim()))
        else if (answer.third.isNotEmpty()) TitleGrid(answer.third, done = true, grid = rememberLazyGridState(), nav = nav, topInset = fieldInset)
        }
        Column(Modifier.fillMaxWidth().fadeBar().padding(start = LocalContentStart.current, end = LocalContentEnd.current, top = LocalStatusInset.current, bottom = Tokens.s4)) {
        OutlinedTextField(
            field0, { field0 = it },
            Modifier.fillMaxWidth().padding(horizontal = if (isTv()) Tokens.s1 else Tokens.s2).focusRequester(field).onPreviewKeyEvent { e ->
                // Down leaves the box for the filters (if shown) or the results, even while the keyboard is up.
                if (e.type != KeyEventType.KeyDown) false
                else if (e.key == Key.DirectionDown) { if (hasFilters) runCatching { firstFilter.requestFocus() } else toResults(); true }
                // Left goes back to the rail, as from the other tabs' grids; the cursor moves with the keyboard's own keys.
                else if (e.key == Key.DirectionLeft) {
                    keyboard?.hide(); focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Left); true
                } else false
            },
            placeholder = { Text(stringResource(R.string.search_hint)) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = if (query.isEmpty() || isTv()) null else ({
                androidx.compose.material3.IconButton({ field0 = androidx.compose.ui.text.input.TextFieldValue() }) { Icon(Icons.Rounded.Close, stringResource(R.string.search_clear)) }
            }),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { toResults() }),
        )
        if (hasFilters) {
            androidx.compose.foundation.lazy.LazyRow(
                Modifier.fillMaxWidth().height(SEARCH_FILTERS_HEIGHT).padding(top = Tokens.s1)
                    .padding(horizontal = if (isTv()) Tokens.s1 else Tokens.s2)
                    .onPreviewKeyEvent { e ->
                        e.key == Key.DirectionDown && e.type == KeyEventType.KeyDown && toResults().let { true }
                    },
                horizontalArrangement = Arrangement.spacedBy(Tokens.s1),
            ) {
                item { FilterMenu(genre ?: stringResource(R.string.filter_all_genres), listOf<Pair<String?, String>>(null to stringResource(R.string.filter_all_genres)) + genres.map { it to it }, genre, genre != null, Modifier.focusRequester(firstFilter)) { genre = it } }
                item { FilterMenu(years[yearIndex].label, years.indices.map { it to years[it].label }, yearIndex, yearIndex != 0) { yearIndex = it } }
                item { SelectChip("4K", uhd, { uhd = !uhd }) }
                item { SelectChip("HDR", hdrOnly, { hdrOnly = !hdrOnly }) }
                items(separate.size) { i ->
                    val release = separate[i]
                    SelectChip("Reborn · " + release.name, false, {
                        val card = TitleCard(0, 0, release.type ?: com.trvl.app.catalog.MediaType.MOVIE,
                            release.name, null, null, null, null, com.trvl.app.catalog.Quality.UNKNOWN, false)
                        nav.open(Route.Play(com.trvl.app.player.PlayRequest(card, "reborn:" + release.id)))
                    })
                }
            }
        }
        }
    }
}

private val SEARCH_FIELD_HEIGHT = 56.dp
private val SEARCH_FILTERS_HEIGHT = 48.dp

/** My List, newest first. Titles are added from their page. */
@Composable
fun MyListScreen(nav: Navigator) {
    val library = LocalLibrary.current
    @Suppress("UNUSED_VARIABLE") val rev = library.revision.intValue
    TitleGrid(library.myList(), done = true, grid = rememberLazyGridState(), nav = nav, topInset = LocalStatusInset.current, empty = stringResource(R.string.my_list_empty))
}

/** The sagas with at least two titles, as a poster grid; one opens its own list. */
@Composable
fun CollectionsScreen(repo: CatalogRepository, nav: Navigator, topInset: Dp = 0.dp, restore: FocusRestore = rememberFocusRestore()) {
    var items by remember(repo) { mutableStateOf<List<CollectionInfo>?>(null) }
    LaunchedEffect(repo) { items = withContext(Dispatchers.IO) { repo.collections(0, COLLECTIONS_MAX) } }
    val list = items
    when {
        list == null -> LoadingView()
        list.isEmpty() -> EmptyView(stringResource(R.string.nothing_here))
        else -> {
        val collectionsGrid = rememberLazyGridState()
        PrefetchPosters(collectionsGrid, list.map { TmdbImages.poster(it.posterPath) })
        val firstVisible by remember(collectionsGrid) { derivedStateOf { collectionsGrid.firstVisibleItemIndex } }
        LazyVerticalGrid(
            state = collectionsGrid,
            columns = GridCells.Adaptive(if (isTv()) Tokens.browseCellWidthTv else Tokens.posterMinWidth),
            contentPadding = if (isTv()) PaddingValues(start = Tokens.s1 + LocalContentStart.current, top = Tokens.gridGapTv + topInset, end = Tokens.s1 + LocalContentEnd.current, bottom = Tokens.overscanV) else PaddingValues(start = Tokens.s2 + LocalContentStart.current, top = Tokens.s2 + topInset, end = Tokens.s2 + LocalContentEnd.current, bottom = Tokens.s2 + LocalBottomInset.current),
            horizontalArrangement = Arrangement.spacedBy(if (isTv()) Tokens.gridGapTv else Tokens.s2),
            verticalArrangement = Arrangement.spacedBy(Tokens.s2),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(list, key = { _, it -> it.name }) { i, c ->
                PosterCard(
                    c.displayName, stringResource(R.string.collection_titles, c.count), TmdbImages.poster(c.posterPath),
                    modifier = if (i == firstVisible) Modifier.focusRequester(restore.entry) else Modifier,
                    onClick = { nav.open(Route.Collection(c.name)) }, focusRequester = restore.requesterFor(i), onFocused = { restore.focused(i) },
                )
            }
        }
        }
    }
}

/** One saga in release order. */
@Composable
fun CollectionScreen(repo: CatalogRepository, name: String, nav: Navigator) {
    var items by remember(name) { mutableStateOf<List<TitleCard>?>(null) }
    LaunchedEffect(name) { items = withContext(Dispatchers.IO) { repo.collection(name) } }
    val title: @Composable (Modifier) -> Unit = { m ->
        Text(CollectionInfo.displayName(name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = m)
    }
    if (isTv()) Column(Modifier.fillMaxSize()) {
        title(Modifier.padding(horizontal = Tokens.s1))
        items?.let { TitleGrid(it, done = true, grid = rememberLazyGridState(), nav = nav, autofocus = true) } ?: LoadingView()
    } else {
        // As the other grids: under a bar that fades and, on a phone, under the system's own bars.
        val bars = if (isPhone()) WindowInsets.systemBars.asPaddingValues() else androidx.compose.foundation.layout.PaddingValues()
        CompositionLocalProvider(LocalBottomInset provides bars.calculateBottomPadding()) {
            Box(Modifier.fillMaxSize()) {
                items?.let { TitleGrid(it, done = true, grid = rememberLazyGridState(), nav = nav, topInset = bars.calculateTopPadding() + Tokens.toolbarHeight) } ?: LoadingView()
                Box(Modifier.fillMaxWidth().fadeBar().padding(top = bars.calculateTopPadding()).height(Tokens.toolbarHeight + Tokens.s4).padding(start = Tokens.s2, end = Tokens.s2, bottom = Tokens.s4), contentAlignment = Alignment.CenterStart) { title(Modifier) }
            }
        }
    }
}

private const val SEARCH_DEBOUNCE_MS = 200L
private const val COLLECTIONS_MAX = 200
