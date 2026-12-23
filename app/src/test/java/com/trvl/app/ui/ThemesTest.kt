package com.trvl.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.trvl.app.remote.RemotePage
import com.trvl.app.remote.pageTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ThemesTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.compositeOver(b).luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun palettes() = Themes.flatMap { t -> listOf(t.id to t, "${t.id} (film)" to t.overFilm) }

    @Test fun `every theme is readable`() {
        val faults = palettes().flatMap { (name, t) ->
            val p = t.palette
            val checks = listOf(p.background, p.surface, p.surfaceHigh).flatMapIndexed { i, back ->
                listOf(
                    Triple("text on $i", contrast(p.text, back), 7f), Triple("secondary text on $i", contrast(p.text.copy(alpha = 0.7f), back), 4.5f),
                    // Asides and disabled things, never needed to use the app: the minimum for large text.
                    Triple("muted text on $i", contrast(p.text.copy(alpha = if (t.light) 0.62f else 0.5f), back), 3f),
                    Triple("accent2 on $i", contrast(p.accent2, back), 4.5f), Triple("danger on $i", contrast(p.danger, back), 4.5f),
                    Triple("focus on $i", contrast(p.focus, back), 3f),
                )
            } + listOf(
                Triple("on accent", contrast(p.onAccent, p.accent), 4.5f), Triple("on focus", contrast(p.onFocus, p.focus), 7f),
                // Across a room, where focus is must not be taken for what is chosen.
                Triple("focus against accent", contrast(p.focus, p.accent), 3f),
            )
            checks.filter { it.second < it.third }.map { "$name: ${it.first} ${"%.2f".format(it.second)} < ${it.third}" } }
        assertEquals(emptyList<String>(), faults)
    }

    @Test fun `what does something never has the shape of what is chosen`() = Themes.forEach { assertNotEquals(it.id, it.corners.pill, it.corners.shapeS) }

    @Test fun `a film is always watched in the dark`() = palettes().filter { "film" in it.first }.forEach { (n, t) -> assertTrue(n, !t.light && t.palette.background.luminance() < 0.05f) }

    @Test fun `ids are unique, and an unknown one is the default`() {
        assertEquals(Themes.size, Themes.map { it.id }.toSet().size)
        assertEquals(Graphite, themeOf(null))
        assertEquals(Graphite, themeOf("from a later version"))
    }

    @Test fun `the phone page knows every theme and every value of it`() = Themes.forEach { t ->
        assertTrue(t.id, "${t.id}: '" in RemotePage.html)
        pageTheme(t).keys.forEach { assertTrue(it, "var($it)" in RemotePage.html) }
    }

    /** Colours, corners and sizes live in Theme.kt, Themes.kt and ComponentSpecs.kt; anywhere else a theme can't reach them.
     *  The subtitle colours are the viewer's own, not a theme's. */
    @Test fun `no screen writes a value of its own`() {
        val own = Regex("""Color\(0x|Color\.(White|Black|Red|Gray|Yellow|Green|Blue)\b|\b[1-9][0-9.]*\.(dp|sp)\b|(Rounded|Cut)CornerShape\(""")
        val dir = File("src/main/java/com/trvl/app")
        val files = File(dir, "ui").listFiles().orEmpty().filter { it.name !in setOf("Theme.kt", "Themes.kt", "ComponentSpecs.kt") } +
            listOf("PlayerControls", "PlayScreen", "InfoPanel", "MpvInfoPanel").map { File(dir, "player/$it.kt") }.filter { it.exists() }
        assertFalse(files.isEmpty())
        val found = files.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l -> "${f.name}:${i + 1}: ${l.trim().take(120)}".takeIf { "SubtitleStyle.COLOURS" !in l && own.containsMatchIn(l.substringBefore("//")) && !l.trim().startsWith("*") && !l.trim().startsWith("import") } }
        }
        assertEquals(emptyList<String>(), found)
    }
}
