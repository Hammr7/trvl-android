package com.trvl.app.ui

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.trvl.app.R
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.data.AppUpdates
import com.trvl.app.data.CatalogState
import com.trvl.app.data.CatalogStore
import com.trvl.app.data.Library
import com.trvl.app.data.Playback
import com.trvl.app.data.Secrets
import com.trvl.app.data.UserPrefs
import com.trvl.app.nebula.CatalogDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/**
 * Walks the real app over a small catalog, in every theme and on every kind of screen, and fails on what used to be found by
 * looking at screenshots: a text that is cut or split, and a remote whose focus is lost or out of sight. No device needed.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest(private val theme: String, private val device: String) {
    companion object {
        private const val D = "$"
        private val DEVICES = mapOf(
            "tv" to "w960dp-h540dp-land-television-xhdpi-notouch", "tablet" to "w1280dp-h800dp-land-xhdpi",
            "phone" to "w360dp-h640dp-port-xhdpi", "sideways" to "w640dp-h360dp-land-xhdpi",
        )

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun all() = (Themes.map { it.id } + EXTREMES.keys).flatMap { t -> DEVICES.keys.map { arrayOf<Any>(t, it) } }

        /** Imported themes as far as a file may go, either way. */
        private fun extreme(spacing: Double, poster: Double, corner: Int, button: Int, font: String, menu: String, on: Boolean) = """
            {"scale": {"${D}type": "number", "spacing": {"${D}value": $spacing}, "poster": {"${D}value": $poster}},
             "radius": {"${D}type": "dimension", ${listOf("extra-small", "tag", "small", "medium", "large", "extra-large").joinToString { "\"$it\": {\"${D}value\": {\"value\": $corner, \"unit\": \"px\"}}" }},
               "button": {"${D}value": {"value": $button, "unit": "px"}}},
             "font": {"family": {"${D}type": "fontFamily", "${D}value": "$font"}},
             "layout": {"${D}extensions": {"com.trvl.app": {"menu": "$menu", "featured": $on, "captions": $on, "outlined": $on, "zoom": $on}}}}"""
        private val EXTREMES = mapOf(
            "imported, smallest" to extreme(0.7, 0.8, 0, 12, "monospace", "top", false),
            "imported, largest" to extreme(1.3, 1.3, 48, 999, "serif", "side", true),
        )
    }

    private val tv = device == "tv"
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val faults = sortedSetOf<String>()
    private lateinit var activity: ActivityScenario<ComponentActivity>
    private lateinit var context: Context

    @After fun close() { if (::activity.isInitialized) activity.close(); scope.cancel() }

    @Test fun `nothing is cut and the remote always works`() {
        open()
        check("Home")
        if (tv) remote("Home", "DDRRULLLUUDR")
        for (tab in listOf(R.string.nav_movies, R.string.nav_series, R.string.nav_my_list)) {
            press(context.getString(tab))
            check(context.getString(tab))
        }
        for (page in listOf(R.string.catalog, R.string.content_providers, R.string.tmdb, R.string.interface_title, R.string.playback, R.string.subtitles, R.string.settings_about)) {
            val name = "Settings, " + context.getString(page)
            press(context.getString(R.string.nav_settings))
            press(context.getString(page))
            check(name)
            if (tv) remote(name, "DDRDLUUU")
            if (!tv && device != "tablet") press(context.getString(R.string.back))
        }
        for ((kind, tab) in listOf("a series" to R.string.nav_series, "a film" to R.string.nav_movies)) {
            press(context.getString(tab))
            val title = if (kind == "a series") "Padre de familia 2" else "Avatar 1"
            press(title)
            runCatching { rule.waitUntil(5_000) { nodes().any { n -> n.text().any { "120 min" in it } } } }.onFailure { faults += "$kind doesn't open" }
            check(kind)
            if (tv) {
                focus(kind, on = "Reproducir")
                remote(kind, "DDDRLUUU")
                val list = if (kind == "a series") context.getString(R.string.episodes) else context.getString(R.string.files_n, 1)
                press(list)
                check("the files of $kind")
                remote("the files of $kind", "DDUURL")
                key(KeyEvent.KEYCODE_BACK)
                focus("$kind, back from its files", on = list)
            }
            key(KeyEvent.KEYCODE_BACK)
            if (tv) focus("back from $kind", on = title)
        }
        assertEquals("$theme on $device", "", faults.joinToString("\n"))
    }

    private fun open() {
        RuntimeEnvironment.setQualifiers("es-rES-${DEVICES.getValue(device)}")
        InstrumentationRegistry.getInstrumentation().setInTouchMode(!tv)
        interfaceMode.value = if (tv) InterfaceMode.TV else InterfaceMode.TOUCH
        chosenTheme.value = EXTREMES[theme]?.let { com.trvl.app.themes.ThemeFile.read(it, "imported").theme.named("Tema") } ?: themeOf(theme)
        context = ApplicationProvider.getApplicationContext()
        fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        Playback.secrets = Secrets(prefs("secrets"))
        Playback.displays = context.getSystemService(android.hardware.display.DisplayManager::class.java)
        com.trvl.app.player.FileFactsStore.init(context)
        val user = UserPrefs(prefs("settings"))
        val catalog = CatalogStore(tmp.root, "test", scope).apply { state.value = CatalogState.Ready(checkNotNull(CatalogRepository.open(catalogFile()))) }
        val updates = AppUpdates(context, user, scope)
        val requested = mutableStateOf<com.trvl.app.work.TitleRef?>(null)
        activity = ActivityScenario.launch(ComponentActivity::class.java)
        activity.onActivity { a ->
            a.setContentView(androidx.compose.ui.platform.ComposeView(a).apply {
                setContent { TrvlTheme { App(Library(null) {}, user, catalog, updates, requested) } }
            })
        }
        rule.waitUntil(10_000) { nodes().any { it.text().any { t -> "Padre" in t } } }
    }

    private fun catalogFile() = File(tmp.root, "nebula.sqlite").also { file ->
        CatalogDb.open(file).use { db ->
            db.exec("CREATE TABLE rb_titles (id INTEGER PRIMARY KEY, media_type TEXT, tmdb_id TEXT, imdb_id TEXT, title TEXT, original_title TEXT, year INTEGER, release_date TEXT, category TEXT, genres TEXT, overview TEXT, poster TEXT, backdrop TEXT, rating REAL, popularity REAL, duration_sec INTEGER, collection TEXT, seasons TEXT, links INTEGER)")
            val link = "id INTEGER PRIMARY KEY, title_id INTEGER, tmdb_id TEXT, url TEXT, fragment TEXT, file_size INTEGER, filename TEXT, quality TEXT, raw_quality TEXT, hdr INTEGER, remux INTEGER, audio TEXT, info TEXT, mediainfo TEXT, previous_url TEXT, created_at TEXT"
            db.exec("CREATE TABLE rb_movie_links ($link)")
            db.exec("CREATE TABLE rb_episode_links ($link, season INTEGER, episode INTEGER)")
            val films = listOf("Avatar", "Teléfono rojo: ¿Volamos hacia Moscú?", "El señor de los anillos: La comunidad del anillo", "Whiplash")
            for (i in 1..24) {
                val series = i % 2 == 0
                val name = if (series) "Padre de familia $i" else "${films[i / 2 % films.size]} $i"
                db.exec("INSERT INTO rb_titles VALUES ($i, '${if (series) "series" else "movie"}', '${900 + i}', '', '$name', '$name', 2020, '2020-01-01', 'Película', 'Ciencia ficción, Animación, Documental', '${"Una descripción larga de lo que pasa. ".repeat(12)}', '', '', 8.2, ${200 - i}, 7200, '', '[]', 1)")
                val file = "'', 'nebula://$i', '', 74500000000, 'Fichero.$i.2160p.mkv', '4K', '2160p', 1, 1, 'spa, eng', 'TrueHD Atmos', '{}', '', '2026-12-01 10:00:00'"
                if (series) for (e in 1..3) db.exec("INSERT INTO rb_episode_links VALUES (${i * 10 + e}, $i, $file, 1, $e)")
                else db.exec("INSERT INTO rb_movie_links VALUES ($i, $i, $file)")
            }
            db.writeMeta(mapOf("titles_table" to "rb_titles", "movie_links_table" to "rb_movie_links", "episode_links_table" to "rb_episode_links"))
            db.rebuildSearch("rb_titles")
        }
    }

    /** Presses the remote's arrows, a letter each: Down, Up, Left, Right. */
    private fun remote(where: String, arrows: String) {
        focus(where)
        arrows.forEachIndexed { i, arrow -> press(where, arrows.take(i + 1), arrow) }
    }

    private fun press(where: String, arrows: String, arrow: Char) {
        val key = mapOf('D' to KeyEvent.KEYCODE_DPAD_DOWN, 'U' to KeyEvent.KEYCODE_DPAD_UP, 'L' to KeyEvent.KEYCODE_DPAD_LEFT, 'R' to KeyEvent.KEYCODE_DPAD_RIGHT).getValue(arrow)
        key(key)
        focus("$where, after $arrows")
    }

    /** To the window on top, as the device does: a dialog is one of its own. */
    private fun key(code: Int) {
        activity.onActivity { a ->
            val dialog = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) KeyEvent(action, code).let { dialog?.dispatchKeyEvent(it) ?: a.dispatchKeyEvent(it) }
        }
        rule.waitForIdle()
    }

    /** Something is focused and in sight in the window on top; [on]: what it has to be. */
    private fun focus(where: String, on: String? = null) {
        val focused = shown().last { it.first.isRoot }.first.under().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }
        val names = focused.flatMap { it.under() }.flatMap { it.text() + it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
        if (focused.isEmpty()) faults += "$where: focus is lost, with ${shown().last { it.first.isRoot }.first.under().flatMap { it.text() }.take(4)} on screen"
        else if (focused.any { it.boundsInRoot.isEmpty }) faults += "$where: focus is out of sight, on $names"
        else if (on != null && names.none { on in it }) faults += "$where: focus is on $names, not on $on"
    }

    /** What a person does: with the remote, focus it and press OK; with a finger, tap it. */
    private fun press(label: String) {
        val target: SemanticsMatcher = (hasText(label) or hasContentDescription(label)) and hasClickAction()
        val all = rule.onAllNodes(target)
        val nodes = all.fetchSemanticsNodes()
        if (nodes.isEmpty() || (tv && nodes[0].config.getOrNull(SemanticsActions.RequestFocus) == null)) { faults += "$label can't be reached"; return }
        if (tv) {
            // Twice: entering a group, such as the menu, lands on what is chosen in it first.
            repeat(2) { all[0].performSemanticsAction(SemanticsActions.RequestFocus); rule.waitForIdle() }
            focus("choosing $label", on = label)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
        } else all[0].performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    private fun check(where: String) {
        rule.waitForIdle()
        for ((node, scrolls) in shown()) {
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val layout = layouts.firstOrNull() ?: continue
            val text = layout.layoutInput.text.text
            if (text.isBlank() || node.boundsInRoot == Rect.Zero) continue
            // Ends in "…" on purpose: names and descriptions, never a label.
            // Measured here: the layout's own hasVisualOverflow is also true when a rounded pixel is missing.
            val last = layout.lineCount - 1
            val wide = (0..last).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) } > node.size.width + 1
            val cut = wide || layout.getLineBottom(last) > node.size.height + 1 || layout.multiParagraph.didExceedMaxLines
            if (cut && layout.layoutInput.overflow != TextOverflow.Ellipsis) faults += "$where: cut: $text"
            // Half outside its place, with no way to scroll to the rest.
            val seen = node.boundsInRoot
            if (!scrolls && !seen.isEmpty && (seen.height < node.size.height - 1 || seen.width < node.size.width - 1)) faults += "$where: half hidden: $text"
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line)
                if (end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()) faults += "$where: split: $text"
            }
        }
    }

    /** Every node, and whether something around it scrolls. */
    private fun shown(): List<Pair<SemanticsNode, Boolean>> {
        fun walk(n: SemanticsNode, inside: Boolean): List<Pair<SemanticsNode, Boolean>> {
            val scrolls = inside || SemanticsProperties.VerticalScrollAxisRange in n.config || SemanticsProperties.HorizontalScrollAxisRange in n.config
            return listOf(n to scrolls) + n.children.flatMap { walk(it, scrolls) }
        }
        return rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { walk(it, false) }
    }

    private fun nodes(): List<SemanticsNode> = shown().map { it.first }
    private fun SemanticsNode.under(): List<SemanticsNode> = listOf(this) + children.flatMap { it.under() }
    private fun SemanticsNode.text() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
}
