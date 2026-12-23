package com.trvl.app.ui

import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.trvl.app.R
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.catalog.CollectionInfo
import com.trvl.app.catalog.MediaType
import com.trvl.app.catalog.TitleCard
import com.trvl.app.data.CatalogState
import com.trvl.app.data.CatalogStore
import com.trvl.app.data.Library
import com.trvl.app.nebula.NebulaError
import com.trvl.app.nebula.NebulaException
import com.trvl.app.nebula.SyncProgress
import com.trvl.app.work.TitleRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pushed screens, over the tabs. */
sealed interface Route {
    data object Home : Route
    data class Title(val card: TitleCard, val files: Boolean = false) : Route
    data class Collection(val name: String) : Route
    data class Play(val req: com.trvl.app.player.PlayRequest, val resume: Boolean = false, val next: com.trvl.app.player.PlayRequest? = null) : Route
}

/** Opens a pushed screen. */
fun interface Navigator {
    fun open(route: Route)
}

/** After this long idle, tabs not yet opened are composed one by one in the background. */
private const val PREWARM_DELAY_MS = 2500L

/** Tabs whose scrolling content runs under the status bar itself (the others are padded below it). */
/** Grid tabs: on wide screens they run to the top edge and their bars pad themselves by [LocalStatusInset]. */
private val gridTabs = setOf(Tab.MOVIES, Tab.SERIES, Tab.MY_LIST, Tab.SEARCH)
private val selfInset = setOf(Tab.SETTINGS, Tab.HOME, Tab.MOVIES, Tab.SERIES, Tab.MY_LIST, Tab.SEARCH)

/** Tabs that show the focused title's backdrop behind them on TV (grids dimmed, so the posters and chips stay readable). */
private val backdropTabs = setOf(Tab.HOME, Tab.MOVIES, Tab.SERIES, Tab.MY_LIST, Tab.SEARCH)

/** [iconOnly]: left off the phone's bottom pill (Home's header opens Search and Random). */
private enum class Tab(@androidx.annotation.StringRes val label: Int, val icon: ImageVector, val iconOnly: Boolean = false) {
    HOME(R.string.nav_home, Icons.Rounded.Home),
    MOVIES(R.string.nav_movies, Icons.Rounded.Movie),
    SERIES(R.string.nav_series, Icons.Rounded.Tv),
    MY_LIST(R.string.nav_my_list, Icons.Rounded.Bookmark),
    SEARCH(R.string.nav_search, Icons.Rounded.Search, true),
    RANDOM(R.string.nav_random, Icons.Rounded.Casino, true),
    SETTINGS(R.string.nav_settings, Icons.Rounded.Settings),
}

/** Resume points, watched marks, My List. */
val LocalLibrary = staticCompositionLocalOf<Library> { error("no library") }
/** False while a screen pushed above the tabs (title page, player…) covers them. */
val LocalScreenShown = staticCompositionLocalOf { true }
val LocalPrefs = staticCompositionLocalOf<com.trvl.app.data.UserPrefs> { error("no prefs") }

/**
 * The app shell, from Replayer's: tabs under a pinned top bar on TV and wide screens (a floating pill of icons on
 * TV), a bottom bar on phones; pushed screens over them on a stack. Rules: docs/ui.md.
 */
@Composable
fun App(library: Library, prefs: com.trvl.app.data.UserPrefs, catalog: CatalogStore, updates: com.trvl.app.data.AppUpdates, requested: MutableState<TitleRef?>) {
    val stack = remember { mutableStateListOf<Route>(Route.Home) }
    val nav = Navigator { stack += it }
    // Two presses can come before the screen is drawn again: Home always stays.
    val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    BackHandler(enabled = stack.size > 1) { back() }
    // A card pressed on the TV's home screen: its title page over Home, once the catalog is open. It takes the place
    // of whatever was on screen, a paused player included (that saves its position on closing).
    val asked = requested.value
    val repo = catalog.repo()
    LaunchedEffect(asked, repo) {
        if (asked == null || repo == null) return@LaunchedEffect
        val card = withContext(Dispatchers.IO) { repo.card(asked.type, asked.tmdbId) }
        if (card == null && repo.isClosed) return@LaunchedEffect // a sync swapped it: asked again with the new one
        requested.value = null
        if (card == null) return@LaunchedEffect // gone from the catalog: the app just opens
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        stack += Route.Title(card)
    }
    // Touch screens make room for the keyboard themselves (imePadding). A TV's floats over the page, which Android moves so
    // that the field stays in sight.
    val tvKeyboard = isTv()
    androidx.activity.compose.LocalActivity.current?.window?.let { w ->
        LaunchedEffect(w, tvKeyboard) {
            w.setSoftInputMode(if (tvKeyboard) android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN else android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }
    CompositionLocalProvider(LocalLibrary provides library, LocalPrefs provides prefs) {
        Surface(Modifier.fillMaxSize(), color = Tokens.background, contentColor = Tokens.textPrimary) {
            val route = stack.last()
            // The tabs stay composed under pushed screens, hidden and unfocusable, so coming back keeps every
            // scroll position (Replayer measured this as the cheapest way back on the Streamer).
            val onHome = route == Route.Home
            androidx.compose.runtime.SideEffect { filmOnScreen.value = route is Route.Play }
            // Search stays composed under what it opens, and so would its keyboard, over the new screen.
            val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
            LaunchedEffect(onHome) { if (!onHome) keyboard?.hide() }
            Box(if (onHome) Modifier else Modifier.hidden()) { Tabs(nav, catalog, shown = onHome) }
            when (route) {
                Route.Home -> Unit
                is Route.Title -> Box(Modifier.fillMaxSize()) {
                    // Another title asked for from the TV's home screen starts afresh, not on this one's season.
                    androidx.compose.runtime.key(route.card.type, route.card.tmdbId) {
                    TitleBackdrop(route.card)
                    // Tablet has no overscan to push it down like TV does, so give it a similar top margin here.
                    val tablet = !isTv() && !isPhone()
                    // A phone's page scrolls under the system bars and keeps clear of them itself.
                    Box(if (isPhone()) Modifier else Modifier.safeDrawingPadding().tvOverscan().padding(top = if (tablet) Tokens.overscanV else 0.dp).padding(horizontal = if (isTv()) 0.dp else Tokens.s2)) { when (val c = catalog.state.value) {
                        is CatalogState.Ready -> TitleScreen(c.repo, route.card, nav, route.files)
                        is CatalogState.Failed -> c.repo?.let { TitleScreen(it, route.card, nav, route.files) } ?: Pending(route.card.title)
                        else -> Pending(route.card.title)
                    } }
                    }
                }
                is Route.Collection -> Box(if (isPhone()) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)) else Modifier.safeDrawingPadding().tvOverscan()) { catalog.repo()?.let { CollectionScreen(it, route.name, nav) } ?: NoCatalogYet() }
                is Route.Play -> {
                    // Outside the key: the screen's rate outlives an episode, and goes back when the player closes.
                    val displayRate = com.trvl.app.player.rememberDisplayRate()
                    androidx.compose.runtime.key(route.req) {
                        val original by androidx.compose.runtime.produceState<String?>(null, catalog.repo()) {
                            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching { catalog.repo()?.originalLanguage(route.req.card) }.getOrNull()
                            }
                        }
                        com.trvl.app.player.PlayScreen(route.req, route.resume, route.next, displayRate, original, onDone = back, onFiles = {
                            stack.removeAt(stack.lastIndex)
                            if (route.req.card.tmdbId == 0L) return@PlayScreen
                            if (stack.last() is Route.Title) stack.removeAt(stack.lastIndex)
                            stack += Route.Title(route.req.card, files = true)
                        }) { n ->
                            // Autoplay replaces this episode, so Back still returns to the title page.
                            val repo = (catalog.state.value as? CatalogState.Ready)?.repo
                            stack[stack.lastIndex] = Route.Play(n, next = repo?.let { nextEpisode(it, n, prefs.playback(original)) })
                        }
                    }
                }
            }
            catalog.repo()?.let { CardMenuDialog(it, nav) }
            // Never over a video: it waits for the player to close.
            val context = androidx.compose.ui.platform.LocalContext.current
            var closing by remember { mutableStateOf<com.trvl.app.data.Closing?>(null) }
            LaunchedEffect(Unit) { closing = withContext(Dispatchers.IO) { com.trvl.app.data.CrashLog.news(context) } }
            val closed = closing
            if (route !is Route.Play) {
                if (closed != null) ClosingDialog(closed) { com.trvl.app.data.CrashLog.seen(context, closed); closing = null }
                else updates.offered.value?.let { UpdateDialog(updates, it) }
            }
        }
    }
}

/** Transparent (its layers are skipped), unfocusable and silent, but still composed and laid out. */
private fun Modifier.hidden(): Modifier = graphicsLayer { alpha = 0f }
    .focusProperties { onEnter = { cancelFocusChange() } }
    .focusGroup()
    .clearAndSetSemantics { }

/** Stand-in for a screen not built yet. */
/** No catalog to show: still downloading one, or no provider on (nothing is built in), which says where to add it. */
@Composable
private fun NoCatalogYet(loading: String? = null, onAdd: (() -> Unit)? = null, phone: PhoneConfig? = null) {
    val prefs = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    if (onAdd != null && prefs.catalogBoot == null && com.trvl.app.data.Playback.secrets.rebornUrl.isEmpty()) FirstCatalog(onAdd, phone)
    else if (prefs.catalogBoot == null || !com.trvl.app.data.Playback.secrets.nebulaEnabled) EmptyView(stringResource(if (isTv()) R.string.catalog_not_configured_tv else R.string.catalog_not_configured))
    else if (loading != null) LoadingView(loading) else LoadingView()
}

/** A fresh install: straight to the form that adds a catalog or, on TV, to the phone's keyboard. */
@Composable
private fun FirstCatalog(onAdd: () -> Unit, phone: PhoneConfig?) {
    val first = remember { FocusRequester() }
    Column(
        // The rail is centred, so its Right would land on whichever button is level with it.
        Modifier.fillMaxSize().padding(horizontal = Tokens.s4).focusProperties { onEnter = { first.requestFocus() } }.focusGroup(),
        verticalArrangement = Arrangement.spacedBy(Tokens.s2, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.catalog_none), color = Tokens.textMuted, textAlign = TextAlign.Center)
        TvButton(onAdd, Modifier.focusRequester(first)) { Text(stringResource(R.string.catalog_add)) }
        if (phone != null) TvOutlinedButton(phone.open) { Text(stringResource(R.string.remote_configure)) }
        if (phone?.denied == true) Text(stringResource(R.string.remote_permission), color = Tokens.danger, textAlign = TextAlign.Center)
    }
}

/** The catalog to read, once there is one (also while a later sync runs or after one failed). */
private fun CatalogStore.repo(): CatalogRepository? = current

@Composable
private fun Pending(name: String) = EmptyView(stringResource(R.string.coming_soon, name))

@Composable
private fun Tabs(nav: Navigator, catalog: CatalogStore, shown: Boolean) {
    val prefs = LocalPrefs.current
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    val tv = isTv()
    // Opened tabs stay composed; the others are hidden below the shown one.
    val opened = remember { mutableStateListOf(Tab.HOME) }
    if (tab !in opened) opened += tab
    // Once Home is up and the user is idle, build the other tabs one by one so a first visit is only a switch:
    // composing a poster grid takes over a second on the Streamer and froze the click. Only while the app is shown.
    val ready = catalog.state.value is CatalogState.Ready
    LaunchedEffect(shown, ready) {
        if (!shown || !ready) return@LaunchedEffect
        for (t in Tab.entries) {
            if (t.iconOnly || t in opened) continue
            delay(PREWARM_DELAY_MS)
            if (t !in opened) opened += t
        }
    }
    // Asked from a screen without a catalog, answered by Settings: opens its form to add one.
    val addCatalog = remember { mutableStateOf(false) }
    val onAdd = { addCatalog.value = true; tab = Tab.SETTINGS }
    // Up here, not in the empty screen: that goes away as soon as the phone adds a catalog, and the phone isn't done yet.
    val phoneConfig = if (tv) rememberPhoneConfig() else null
    val homeFocus = remember { FocusRequester() }
    // Back never leaves the app from inside it: from the content it goes up to the bar's current tab, from
    // another tab back to Home; only from Home's bar does it close the app, as Android TV apps do.
    val currentTab = remember { FocusRequester() }
    // Where Right from the rail goes in the open tab: the rail is centred, so a short screen (My List with a few posters
    // at the top) has nothing in the directional beam.
    val tabEntry = remember { FocusRequester() }
    val settingsTabs = remember { FocusRequester() }
    var barFocused by remember { mutableStateOf(false) }
    // Phones draw under the system bars (the bars fade over the content); wide screens keep the safe area.
    val phone = isPhone()
    val wide = !phone
    // The rail (floating pill) is the navigation wherever the screen is wide, also on a phone on its side.
    val sideways = isPhoneSideways()
    val rail = wide || sideways
    // Some themes lay it along the top instead (wide screens only).
    val onTop = wide && Tokens.menuOnTop
    val contentStart = if (!rail) 0.dp else if (onTop) Specs.NavBar.contentStartUnder else Specs.NavBar.contentStart
    val wideTop = Tokens.overscanV + if (onTop) Specs.NavBar.rowHeight() else 0.dp
    val density = androidx.compose.ui.platform.LocalDensity.current
    val statusTop = if (phone) with(density) { WindowInsets.statusBars.getTop(density).toDp() } else 0.dp
    val navBottom = if (phone) with(density) { WindowInsets.navigationBars.getBottom(density).toDp() } else 0.dp
    val scope = rememberCoroutineScope()
    BackHandler(enabled = shown && (tab != Tab.HOME || (wide && !barFocused))) {
        if (wide && !barFocused) runCatching { currentTab.requestFocus() }
        else {
            tab = Tab.HOME
            if (wide) scope.launch { withFrameNanos { }; runCatching { currentTab.requestFocus() } }
        }
    }
    val tabScreen: @Composable (Tab, Dp, Dp) -> Unit = { t, top, bottom ->
        val bleed = rail && t in gridTabs
        Box(
            if (t == Tab.HOME || bleed) Modifier
            else Modifier.padding(start = contentStart, top = if (wide) (if (t in gridTabs) 0.dp else top) else top + (if (t in selfInset) 0.dp else LocalStatusInset.current), bottom = if (phone && (t in gridTabs || t == Tab.SETTINGS)) 0.dp else bottom).tvEndMargins(),
        ) {
          CompositionLocalProvider(
            LocalContentStart provides (if (bleed) contentStart else 0.dp),
            LocalContentEnd provides (if (bleed && isTv()) Specs.NavBar.margin - Tokens.s1 else 0.dp),
            LocalBottomInset provides (if (phone && t in gridTabs) bottom else 0.dp),
          ) {
            when (t) {
                Tab.HOME -> {
                    val inset = contentStart
                    // Home spans the screen so rows scroll under the rail column; its own messages stay in the content column.
                    CompositionLocalProvider(LocalHomeInset provides inset) {
                        when (val c = catalog.state.value) {
                            is CatalogState.Ready -> HomeScreen(c.repo, nav, shown && tab == Tab.HOME, top, bottom, homeFocus)
                            is CatalogState.Failed -> if (c.repo != null) HomeScreen(c.repo, nav, shown && tab == Tab.HOME, top, bottom, homeFocus)
                                else Box(Modifier.padding(start = inset)) {
                                    ErrorView(stringResource(R.string.sync_failed), syncErrorText(c.error)) {
                                        prefs.catalogBoot?.let { catalog.refresh(it) }
                                    }
                                }
                            is CatalogState.Syncing -> Box(Modifier.padding(start = inset)) { LoadingView(syncText(c.progress)) }
                            CatalogState.Empty -> Box(Modifier.padding(start = inset)) { NoCatalogYet(stringResource(R.string.sync_first), onAdd, phoneConfig) }
                        }
                    }
                }
                Tab.SETTINGS -> SettingsScreen(nav, catalog, addCatalog, settingsTabs)
                Tab.MOVIES -> catalog.repo()?.let { BrowseScreen(it, MediaType.MOVIE, nav) } ?: NoCatalogYet(null, onAdd, phoneConfig)
                Tab.SERIES -> catalog.repo()?.let { BrowseScreen(it, MediaType.SERIES, nav) } ?: NoCatalogYet(null, onAdd, phoneConfig)
                Tab.MY_LIST -> MyListScreen(nav)
                Tab.RANDOM -> catalog.repo()?.let { RandomScreen(it, nav) } ?: NoCatalogYet(null, onAdd, phoneConfig)
                Tab.SEARCH -> catalog.repo()?.let { SearchScreen(it, nav, opened = tab == Tab.SEARCH) } ?: NoCatalogYet(null, onAdd, phoneConfig)
                else -> Pending(stringResource(t.label))
            }
          }
        }
    }
    val screen: @Composable (Dp, Dp) -> Unit = { top, bottom ->
        opened.forEach { t ->
            androidx.compose.runtime.key(t) {
                Box(if (t == tab) Modifier.zIndex(1f).focusRequester(tabEntry).focusGroup() else Modifier.hidden()) { tabScreen(t, top, bottom) }
            }
        }
    }
    // Safety net for the D-pad: with nothing focused (right after launch, or when the focused item left the screen)
    // Compose's own search can land on a hidden tab, which refuses, and every key then does nothing. Park focus on the rail.
    // Not after a touch, when nothing can take focus: then as soon as a key is pressed.
    val keys = keyInput()
    var anyFocus by remember { mutableStateOf(true) }
    LaunchedEffect(anyFocus, shown, wide, keys) {
        if (keys && wide && shown && !anyFocus) {
            kotlinx.coroutines.delay(Tokens.FOCUS_RESCUE_MS)
            runCatching { currentTab.requestFocus() }
        }
    }
    CompositionLocalProvider(LocalScreenShown provides shown, LocalStatusInset provides (if (phone) statusTop else if (rail) wideTop else 0.dp), LocalNavInset provides navBottom) {
    Box(
        Modifier.fillMaxSize().onFocusChanged { anyFocus = it.hasFocus }.then(
            // The glow reaches the screen's edges, also beside a camera cutout or the navigation bar.
            if (phone) Modifier.background(Tokens.screenGlow).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            // Not for a TV's keyboard: Android already moves the page for it, and shrinking it too hid the field.
            else if (tv) Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
            else Modifier.safeDrawingPadding(),
        ),
    ) {
        if (wide) {
            // Two columns: the rail column, a hairline, then the content (docs/ui.md). The content runs on under the
            // rail column, whose translucent tint lets scrolled-away posters show through; behind everything, Home's
            // backdrop or a faint glow, so no screen is flat black.
            if (Tokens.featured && tab in backdropTabs && (if (tab == Tab.HOME) wide else tv) && catalog.state.value.let { it is CatalogState.Ready || (it is CatalogState.Failed && it.repo != null) } && shown) HomeBackdrop(dim = if (tab == Tab.HOME) 0f else Specs.Hero.DIM_OTHER_TABS)
            else Box(Modifier.fillMaxSize().background(Tokens.screenGlow))
            Box(Modifier.fillMaxSize()) { screen(wideTop, 0.dp) }
            Box(if (onTop) Modifier.fillMaxWidth() else Modifier.fillMaxHeight()) {
                NavRail(
                    tab, onSelect = { tab = it },
                    // Home without a catalog has buttons, not the cards homeFocus remembers.
                    right = if (tab == Tab.HOME && catalog.repo() != null) homeFocus else if (tab == Tab.SETTINGS) settingsTabs else tabEntry, current = currentTab, onFocused = { barFocused = it },
                    modifier = if (onTop) Modifier else Modifier.padding(start = Specs.NavBar.margin).width(Specs.NavBar.column - Specs.NavBar.margin), onTop = onTop,
                )
            }
            catalog.syncing.value?.let { p ->
                Box(Modifier.align(Alignment.TopEnd).padding(top = Tokens.overscanV, end = Tokens.overscanH)) { SyncBadge(p) }
            }
        } else {
            // Content fills the screen; the header, the status bar and the pill fade over it. The same faint
            // glow as tablet/TV behind it (above), so the phone isn't flat black either.
            Box(Modifier.fillMaxSize()) { screen(if (tab == Tab.HOME) statusTop + Specs.Toolbar.height else 0.dp, (if (sideways) 0.dp else Specs.NavBar.bottomHeight + Tokens.s1) + navBottom) }
            if (tab == Tab.HOME) PhoneHeader(catalog.syncing.value, statusTop, if (sideways) Specs.NavBar.contentStart else 0.dp, onRandom = { tab = Tab.RANDOM }) { tab = Tab.SEARCH }
            else Box(Modifier.fillMaxWidth().height(statusTop + Tokens.s2).fadeBar())
            // The same five tabs either way: all seven don't fit in a phone's height.
            if (sideways) NavRail(
                tab, onSelect = { tab = it }, right = tabEntry, current = currentTab, onFocused = { barFocused = it }, tabs = Tab.entries.filter { !it.iconOnly },
                modifier = Modifier.padding(start = Specs.NavBar.margin, top = statusTop, bottom = navBottom).width(Specs.NavBar.column - Specs.NavBar.margin),
            )
            else BottomBar(tab, navBottom, Modifier.align(Alignment.BottomCenter)) { tab = it }
        }
    }
    }
}

/**
 * TV: a pill of icons down the left edge or, [onTop], along the top; no labels (the screen names itself). Left (up) from the
 * content lands on the open tab; right (down) from the bar goes to Home's remembered card ([right]) or the content's nearest item.
 */
@Composable
private fun NavRail(
    selected: Tab, onSelect: (Tab) -> Unit,
    right: FocusRequester?, current: FocusRequester, onFocused: (Boolean) -> Unit, modifier: Modifier = Modifier, tabs: List<Tab> = Tab.entries, onTop: Boolean = false,
) {
    val items: @Composable () -> Unit = {
        tabs.forEach { t ->
            // Tabs open as focus rests on them (no OK), search included.
            RailItem(
                stringResource(t.label), t.icon, t == selected,
                if (t == selected) Modifier.focusRequester(current) else Modifier,
                onRest = { onSelect(t) }, onClick = { onSelect(t) },
            )
        }
    }
    Box(
        if (onTop) modifier.fillMaxWidth().padding(top = Tokens.overscanV) else modifier.fillMaxHeight().padding(vertical = if (isPhone()) 0.dp else Tokens.overscanV),
        contentAlignment = Alignment.Center,
    ) {
        val bar = Modifier
                .onFocusChanged { onFocused(it.hasFocus) }
                .focusProperties { onEnter = { current.requestFocus() } }
                .onPreviewKeyEvent { e ->
                    if (right != null && e.key == (if (onTop) Key.DirectionDown else Key.DirectionRight) && e.type == KeyEventType.KeyDown) runCatching { right.requestFocus() }.isSuccess
                    else false
                }
                .focusGroup()
                .background(Tokens.panel, Tokens.shapePill)
                .border(Tokens.hairline, Tokens.outline, Tokens.shapePill)
                .padding(Tokens.sHalf)
        if (onTop) Row(bar, horizontalArrangement = Arrangement.spacedBy(Tokens.sHalf)) { items() }
        else Column(bar, verticalArrangement = Arrangement.spacedBy(Tokens.sHalf)) { items() }
    }
}

@Composable
private fun RailItem(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onRest: () -> Unit, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    // Opens when focus rests on it, not as it passes by.
    LaunchedEffect(focused) {
        if (focused && !selected) { kotlinx.coroutines.delay(Tokens.TAB_OPEN_DELAY_MS); onRest() }
    }
    val tint = when {
        focused -> Tokens.onFocus
        selected -> Tokens.textPrimary
        else -> Tokens.textSecondary
    }
    Box(
        modifier
            .size(Specs.NavBar.item())
            .background(when { focused -> Tokens.focus; selected -> Tokens.surfaceHigh; else -> Color.Transparent }, Tokens.shapePill)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = tint, modifier = Modifier.size(Specs.NavBar.icon())) }
}

/** Phones, Home only: wordmark on the left, search on the right. */
@Composable
private fun PhoneHeader(syncing: SyncProgress?, statusTop: Dp, start: Dp, onRandom: () -> Unit, onSearch: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().fadeBar().padding(top = statusTop).height(Specs.Toolbar.height + Tokens.s4)
            // In the solid part of the bar; the bottom s4 is left to the fade, as in the other bars.
            .padding(start = start + Tokens.s2, end = Tokens.s1, bottom = Tokens.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Wordmark(style = MaterialTheme.typography.titleLarge)
        if (syncing != null) Box(Modifier.padding(start = Tokens.s2)) { SyncBadge(syncing) }
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(Specs.Toolbar.height).focusCard(onRandom, zoom = false), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Casino, stringResource(R.string.nav_random))
        }
        Box(Modifier.size(Specs.Toolbar.height).focusCard(onSearch, zoom = false), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Search, stringResource(R.string.nav_search))
        }
    }
}

/** Phones: the rail's pill laid flat, floating over the content at the bottom (same icons, same states). */
@Composable
private fun BottomBar(selected: Tab, navBottom: Dp, modifier: Modifier, onSelect: (Tab) -> Unit) {
    Box(modifier.fillMaxWidth().fadeBarBottom().padding(top = Tokens.s3, bottom = Tokens.s1 + navBottom), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .background(Tokens.panel, Tokens.shapePill)
                .border(Tokens.hairline, Tokens.outline, Tokens.shapePill)
                .padding(Tokens.sHalf),
            horizontalArrangement = Arrangement.spacedBy(Tokens.s1),
        ) {
            Tab.entries.filter { !it.iconOnly }.forEach { t ->
                RailItem(stringResource(t.label), t.icon, t == selected, Modifier, onRest = { onSelect(t) }, onClick = { onSelect(t) })
            }
        }
    }
}

@Composable
private fun syncText(p: SyncProgress?): String = when (p) {
    null -> stringResource(R.string.sync_first)
    SyncProgress.Checking -> stringResource(R.string.sync_checking)
    SyncProgress.FetchingCode -> stringResource(R.string.sync_code)
    SyncProgress.DownloadingPack -> stringResource(R.string.sync_pack)
    is SyncProgress.Downloading -> stringResource(R.string.sync_downloading, p.percent)
    is SyncProgress.ApplyingChanges -> stringResource(R.string.sync_applying, p.percent)
    SyncProgress.Saving -> stringResource(R.string.sync_saving)
}

/** The network case gets a plain sentence; anything else shows the error itself (it says what to report). */
@Composable
private fun syncErrorText(e: NebulaException): String =
    if (e.error == NebulaError.NETWORK) stringResource(R.string.sync_network) else "${e.error}: ${e.message.orEmpty()}"

/** While the catalog syncs: a small spinner and what it's doing, top-left (on phones next to the wordmark). */
@Composable
private fun SyncBadge(p: SyncProgress) {
    Row(
        Modifier.background(Tokens.panelLight, Tokens.shapePill).border(Tokens.hairline, Tokens.outline, Tokens.shapePill)
            .padding(horizontal = Tokens.s2, vertical = Tokens.s1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.CircularProgressIndicator(Modifier.size(Tokens.s2), color = Tokens.accent2, strokeWidth = Specs.Progress.stroke)
        Spacer(Modifier.width(Tokens.s1))
        Text(syncBadgeText(p), style = MaterialTheme.typography.labelLarge, color = Tokens.textSecondary, maxLines = 1)
    }
}

@Composable
private fun syncBadgeText(p: SyncProgress): String = when (p) {
    is SyncProgress.Downloading -> stringResource(R.string.sync_badge_percent, p.percent)
    is SyncProgress.ApplyingChanges -> stringResource(R.string.sync_badge_percent, p.percent)
    else -> stringResource(R.string.sync_badge)
}
