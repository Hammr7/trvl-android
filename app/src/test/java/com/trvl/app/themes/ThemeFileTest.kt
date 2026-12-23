package com.trvl.app.themes

import android.app.Application
import android.content.Context
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.test.core.app.ApplicationProvider
import com.trvl.app.data.UserPrefs
import com.trvl.app.themes.ThemeRefused.Fault
import com.trvl.app.ui.AppTheme
import com.trvl.app.ui.Graphite
import com.trvl.app.ui.Themes
import com.trvl.app.ui.chosenTheme
import com.trvl.app.ui.importedThemes
import com.trvl.app.ui.themeOf
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Files as in the Design Tokens Format Module 2025.10; `%` stands for `$`. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class ThemeFileTest {
    @get:Rule val tmp = TemporaryFolder()
    @After fun reset() { importedThemes.value = emptyList(); chosenTheme.value = Graphite }

    private fun read(json: String) = ThemeFile.read(json.replace('%', '$'), "imported").theme
    private fun fault(json: String) = try { read(json); null } catch (e: ThemeRefused) { e.fault }
    private fun color(value: String) = DesignTokens.color(JSONObject(value), "").toArgb().toUInt().toString(16)
    private fun flat(t: AppTheme): String = ThemeFile.write(t, "x")

    @Test fun `a theme comes back as it went`() = Themes.forEach { t ->
        val file = ThemeFile.write(t, "Uno")
        val back = ThemeFile.read(file, "imported")
        assertEquals("Uno", back.name)
        assertEquals(t.id, file, ThemeFile.write(back.theme, "Uno"))
        assertEquals(t.id, t.light, back.theme.light)
        assertEquals(t.id, t.corners.pill, back.theme.corners.pill)
        assertTrue(file.length < ThemeFile.MAX_CHARS)
    }

    /** What the standard asks of every token: a type of its own or its group's, and a value of that type. */
    @Test fun `what is written keeps to the standard`() {
        fun walk(o: JSONObject, path: String) {
            if (o.has("\$value")) {
                val v = o.get("\$value")
                when (o.getString("\$type")) {
                    "color" -> { v as JSONObject; assertEquals(path, 3, v.getJSONArray("components").length()); assertTrue(v.getString("hex").matches(Regex("#[0-9a-f]{6}"))) }
                    "dimension" -> assertEquals(path, "px", (v as JSONObject).getString("unit"))
                    "number" -> assertTrue(path, v is Number)
                    "fontFamily" -> assertTrue(path, v is String)
                    else -> error(path)
                }
            } else o.keys().forEach { if (!it.startsWith("$")) { assertFalse(it, it.any { c -> c in "{}." }); walk(o.getJSONObject(it), "$path.$it") } }
        }
        Themes.forEach { walk(JSONObject(ThemeFile.write(it, "x")), it.id) }
    }

    @Test fun `what is left out is the default's`() {
        val t = read("""{"scale": {"spacing": {"%type": "number", "%value": 0.8}}}""")
        assertEquals(0.8f, t.density)
        assertEquals(Graphite.palette.background, t.palette.background)
    }

    @Test fun `references, groups that extend others and inherited types are followed`() {
        val t = read("""{
          "base": {"%type": "color", "ink": {"%value": {"colorSpace": "srgb", "components": [0, 0, 0]}}, "deep": {"surface": {"%value": "{base.ink}"}, "panel": {"%value": "{base.ink}"}}},
          "color": {"%extends": "{base.deep}", "%type": "color", "background": {"%ref": "#/base/ink"}, "surface": {"%value": {"colorSpace": "srgb",
             "components": [{"%ref": "#/base/ink/%value/components/0"}, 0.0392, 0]}}},
          "gap": {"%root": {"%type": "dimension", "%value": {"value": 1.5, "unit": "rem"}}},
          "radius": {"large": {"%value": "{gap.%root}"}, "medium": {"%ref": "#/gap/%root/%value", "%type": "dimension"}}
        }""")
        assertEquals("ff000000", t.palette.background.toArgb().toUInt().toString(16))
        assertEquals("ff000a00", t.palette.surface.toArgb().toUInt().toString(16))
        assertEquals("ff000000", t.palette.panel.toArgb().toUInt().toString(16))
        assertEquals(24f, t.corners.l.value); assertEquals(24f, t.corners.m.value)
    }

    @Test fun `every colour space of the standard`() {
        // CSS Color 4's own equivalences, to the nearest of 255 steps.
        fun near(expected: String, value: String) {
            val (a, b) = listOf(expected, color(value)).map { s -> s.chunked(2).map { it.toInt(16) } }
            assertTrue("$value: $b", a.zip(b).all { (x, y) -> kotlin.math.abs(x - y) <= 1 })
        }
        near("ffff00ff", """{"colorSpace": "srgb", "components": [1, 0, 1]}""")
        near("ffbc0000", """{"colorSpace": "srgb-linear", "components": [0.5, 0, 0]}""")
        near("ffff00ff", """{"colorSpace": "hsl", "components": [300, 100, 50]}""")
        near("ff408040", """{"colorSpace": "hsl", "components": [120, 33.333, 37.647]}""")
        near("ffffffff", """{"colorSpace": "hsl", "components": ["none", 0, 100]}""")
        near("ff339933", """{"colorSpace": "hwb", "components": [120, 20, 40]}""")
        near("ff808080", """{"colorSpace": "hwb", "components": [0, 50.2, 49.8]}""")
        near("ffff0000", """{"colorSpace": "lab", "components": [54.29, 80.8, 69.89]}""")
        near("ffff0000", """{"colorSpace": "lch", "components": [54.29, 106.84, 40.86]}""")
        near("ffff0000", """{"colorSpace": "oklab", "components": [0.62796, 0.22486, 0.12585]}""")
        near("ffff0000", """{"colorSpace": "oklch", "components": [0.62796, 0.25768, 29.234]}""")
        near("ff00ff00", """{"colorSpace": "display-p3", "components": [0.45843, 0.98527, 0.29832]}""")
        near("ff00ff00", """{"colorSpace": "a98-rgb", "components": [0.56498, 1, 0.23443]}""")
        near("ff00ff00", """{"colorSpace": "prophoto-rgb", "components": [0.54025, 0.92759, 0.30457]}""")
        near("ff00ff00", """{"colorSpace": "rec2020", "components": [0.56751, 0.95927, 0.26882]}""")
        near("ff00ff00", """{"colorSpace": "xyz-d65", "components": [0.35758, 0.71517, 0.11919]}""")
        near("ff00ff00", """{"colorSpace": "xyz-d50", "components": [0.38515, 0.71688, 0.09708]}""")
    }

    @Test fun `fonts are taken in order, from those there are`() {
        fun font(v: String) = read("""{"font": {"family": {"%type": "fontFamily", "%value": $v}}}""").font
        assertEquals(FontFamily.Monospace, font("""["Fira Code", "monospace", "serif"]"""))
        assertEquals(FontFamily.Default, font(""""Comic Sans MS""""))
    }

    @Test fun `what is wrong is refused, and why`() {
        val spacing = """"scale": {"spacing": {"%type": "number", "%value": 1}}"""
        fun one(value: String, type: String = "color", name: String = "color\": {\"text") = """{"$name": {"%type": "$type", "%value": $value}}}"""
        assertNull(fault("{$spacing}"))
        for ((json, expected) in listOf(
            "" to Fault.NOT_JSON, "[]" to Fault.NOT_JSON, "{" to Fault.NOT_JSON, "[".repeat(40_000) to Fault.NOT_JSON, """{"a":""".repeat(5_000) to Fault.NOT_JSON,
            "x".repeat(ThemeFile.MAX_CHARS + 1) to Fault.TOO_BIG, "{}" to Fault.NOTHING_KNOWN,
            """{"brand": {"red": {"%type": "color", "%value": {"colorSpace": "srgb", "components": [1, 0, 0]}}}}""" to Fault.NOTHING_KNOWN,
            one("\"#ff0000\"") to Fault.INVALID, one("""{"colorSpace": "cmyk", "components": [0, 0, 0]}""") to Fault.INVALID,
            one("""{"colorSpace": "srgb", "components": [0, 2, 0]}""") to Fault.INVALID, one("""{"colorSpace": "hsl", "components": [360, 0, 0]}""") to Fault.INVALID,
            one("""{"colorSpace": "srgb", "components": [1, 1, 1], "hex": "#fff"}""") to Fault.INVALID,
            one("""{"colorSpace": "srgb", "components": [1, 1, 1], "alpha": 0.5}""") to Fault.RANGE,
            one("""{"value": 1, "unit": "px"}""", "dimension") to Fault.INVALID, // the wrong type for that name
            """{"color": {"text": {"%value": {"colorSpace": "srgb", "components": [1, 1, 1]}}}}""" to Fault.INVALID, // no type anywhere
            """{"radius": {"medium": {"%type": "dimension", "%value": {"value": 12, "unit": "em"}}}}""" to Fault.INVALID,
            """{"radius": {"medium": {"%type": "dimension", "%value": {"value": 500, "unit": "px"}}}}""" to Fault.RANGE,
            """{"scale": {"spacing": {"%type": "number", "%value": 9}}}""" to Fault.RANGE, """{"scale": {"spacing": {"%type": "number", "%value": "1"}}}""" to Fault.INVALID,
            """{$spacing, "layout": {"%extensions": {"com.trvl.app": {"menu": "left"}}}}""" to Fault.INVALID,
            """{$spacing, "a": {"%value": "{b}"}, "b": {"%value": "{c}"}, "c": {"%value": "{a}"}}""" to Fault.CIRCULAR,
            """{$spacing, "a": {"%value": "{gone}"}}""" to Fault.BAD_REFERENCE, """{$spacing, "a": {"%value": "{scale}"}}""" to Fault.BAD_REFERENCE,
            """{$spacing, "a": {"%value": {"%ref": "#/gone/%value"}}}""" to Fault.BAD_REFERENCE, """{$spacing, "a": {"%ref": "http://example.com/a"}}""" to Fault.BAD_REFERENCE,
            """{$spacing, "a": {"%extends": "{b}"}, "b": {"%extends": "{a}"}}""" to Fault.CIRCULAR,
            """{$spacing, "a": {"b": {"%extends": "{a}"}}}""" to Fault.CIRCULAR, """{$spacing, "a": {"%extends": "{gone}"}}""" to Fault.BAD_REFERENCE,
            """{$spacing, "a.b": {}}""" to Fault.INVALID, """{$spacing, "a": {"%value": 1, "%type": "number", "b": {}}}""" to Fault.INVALID,
            one("""{"colorSpace": "srgb", "components": [0.2, 0.2, 0.2]}""") to Fault.UNREADABLE,
            """{"radius": {"button": {"%type": "dimension", "%value": {"value": 8, "unit": "px"}}}}""" to Fault.SAME_SHAPE,
        )) assertEquals(json.take(120), expected, fault(json))
    }

    @Test(timeout = 10_000) fun `a file that asks for endless work is refused`() {
        // Each token holds the one before ten times over.
        val bomb = (1..30).joinToString(",", "{\"t0\": {\"%value\": [1]},", "}") { n -> "\"t$n\": {\"%value\": [${List(10) { "\"{t${n - 1}}\"" }.joinToString()}]}" }
        assertEquals(Fault.INVALID, fault(bomb))
        val groups = (1..25).joinToString(",", "{\"g0\": {\"x\": {\"%type\": \"number\", \"%value\": 1}},", "}") { n -> "\"g$n\": {\"%extends\": \"{g${n - 1}}\", \"a\": {\"%extends\": \"{g${n - 1}}\"}, \"b\": {\"%extends\": \"{g${n - 1}}\"}}" }
        fault(groups) // accepted or not, it ends
    }

    @Test fun `exporting an imported theme keeps what it said and completes it`() {
        val source = """{"%description": "Mine", "brand": {"%type": "color", "night": {"%value": {"colorSpace": "srgb", "components": [0, 0, 0]}}},
          "color": {"background": {"%value": "{brand.night}", "%extensions": {"org.example.tool": 42}}}, "layout": {"%extensions": {"com.trvl.app": {"menu": "top"}, "org.example.tool": {"a": 1}}}}""".replace('%', '$')
        val read = ThemeFile.read(source, "imported")
        val out = ThemeFile.write(read.theme, "Mine", source)
        val o = JSONObject(out)
        assertEquals("{brand.night}", o.getJSONObject("color").getJSONObject("background").getString("\$value"))
        assertEquals(42, o.getJSONObject("color").getJSONObject("background").getJSONObject("\$extensions").getInt("org.example.tool"))
        assertEquals(1, o.getJSONObject("layout").getJSONObject("\$extensions").getJSONObject("org.example.tool").getInt("a"))
        assertTrue(o.getJSONObject("color").has("on-focus") && o.has("radius") && o.has("scale"))
        assertEquals(flat(read.theme), flat(ThemeFile.read(out, "imported").theme))
    }

    @Test fun `the example in the documentation works, and every name is in it`() {
        val doc = File("../docs/themes.md").readText()
        val read = ThemeFile.read(doc.substringAfter("```json\n").substringBefore("```"), "imported")
        assertEquals("Red night", read.name)
        assertEquals(4f, read.theme.corners.m.value)
        fun names(o: JSONObject): List<String> = o.keys().asSequence().flatMap { k ->
            if (k == "\$extensions") o.getJSONObject(k).getJSONObject("com.trvl.app").keys().asSequence().toList()
            else if (k.startsWith("$")) emptyList() else o.getJSONObject(k).let { if (it.has("\$value")) listOf(k) else names(it) }
        }.toList()
        assertEquals(emptyList<String>(), names(JSONObject(ThemeFile.write(Graphite, "x"))).filter { "$it`" !in doc })
    }

    // ---- Kept on the device ----

    private fun store(): ThemeStore {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return ThemeStore(context, UserPrefs(context.getSharedPreferences("themes-test", Context.MODE_PRIVATE)), File(tmp.root, "themes"))
    }
    private fun <T> run(block: suspend () -> T): T = runBlocking {
        val job = async(kotlinx.coroutines.Dispatchers.IO) { block() }
        while (!job.isCompleted) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }
        job.await()
    }

    @Test fun `an imported theme is used, survives a restart, is replaced by its own name and removed`() {
        val store = store()
        val first = run { store.import(ThemeFile.write(themeOf("terminal"), "Mío")) }
        assertEquals(first.id, chosenTheme.value.id)
        importedThemes.value = emptyList(); store().load()
        assertEquals(listOf("Mío"), importedThemes.value.map { it.name })
        assertEquals(flat(themeOf("terminal")), flat(themeOf(first.id)))
        val second = run { store.import(ThemeFile.write(themeOf("bubble"), "mío")) }
        assertEquals(first.id, second.id); assertEquals(1, importedThemes.value.size)
        assertEquals("mio.tokens.json", store.fileName(second.id))
        run { store.remove(second.id) }
        assertEquals(Graphite, chosenTheme.value); assertTrue(File(tmp.root, "themes").list()!!.isEmpty())
    }

    @Test fun `trvl's own themes are never replaced, and a name is one clean line`() {
        val store = store()
        assertEquals("Terminal (2)", run { store.import(store.export("terminal")) }.name)
        assertEquals("a b", run { store.import(ThemeFile.write(Graphite, "a\n\u202Eb\u0000")) }.name)
        val unnamed = JSONObject(ThemeFile.write(Graphite, "x")).apply { remove("\$description") }.toString()
        assertEquals("noche", run { store.import(unnamed, "noche.tokens.json") }.name)
        for (e in Fault.entries) assertTrue(store.explain(ThemeRefused(e, "color.text", "x"), "es").isNotBlank())
    }
}
