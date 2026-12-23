package com.trvl.app.themes

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.trvl.app.themes.ThemeRefused.Fault
import com.trvl.app.ui.AppTheme
import com.trvl.app.ui.Arrangements
import com.trvl.app.ui.Corners
import com.trvl.app.ui.Graphite
import com.trvl.app.ui.MenuPlace
import com.trvl.app.ui.Palette
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * A theme as a design token file, both ways (docs/themes.md lists the names). What the standard has a type for is a token;
 * the rest is trvl's own, in `layout`'s `$extensions`.
 */
object ThemeFile {
    /** Without its spaces. A whole theme is about 5 KB. */
    const val MAX_CHARS = 48 * 1024
    const val MIME = "application/design-tokens+json"
    const val EXTENSION = ".tokens.json"
    private const val VENDOR = "com.trvl.app"
    private const val MAX_NAME = 30
    /** From here on a button's ends are half circles whatever its size. */
    private const val ROUND = 100.0

    private class ColorName(val token: String, val of: (Palette) -> Color)
    private val COLORS = listOf(
        ColorName("background") { it.background }, ColorName("surface") { it.surface }, ColorName("surface-high") { it.surfaceHigh },
        ColorName("panel") { it.panel }, ColorName("outline") { it.outline }, ColorName("accent-fill") { it.accentFill },
        ColorName("on-accent") { it.onAccent }, ColorName("accent-text") { it.accentText }, ColorName("text") { it.text },
        ColorName("danger") { it.danger }, ColorName("focus") { it.focus }, ColorName("on-focus") { it.onFocus }, ColorName("success") { it.success },
    )
    private val FONTS = listOf("sans-serif" to FontFamily.Default, "serif" to FontFamily.Serif, "monospace" to FontFamily.Monospace)

    // ---- Writing ----

    /** The whole theme. [source] is the file it came from: what it says stays as written, other tools' data included, and only what it left out is added. */
    fun write(theme: AppTheme, name: String, source: String? = null): String {
        val own = whole(theme, name)
        if (source == null) return own.toString(2).replace("\\/", "/")
        val file = DesignTokens(source)
        fun fill(into: JSONObject, from: JSONObject, path: List<String>) {
            for (key in from.keys()) {
                val at = path + key
                when {
                    key == "\$extensions" -> {
                        val said = file.extension(VENDOR, *path.toTypedArray())
                        val all = from.getJSONObject(key).getJSONObject(VENDOR)
                        val missing = all.keys().asSequence().filter { said?.has(it) != true }.toList()
                        if (missing.isNotEmpty()) {
                            val ext = into.optJSONObject(key) ?: JSONObject().also { into.put(key, it) }
                            // What was inherited goes too: this object is read instead of the inherited one.
                            val mine = ext.optJSONObject(VENDOR) ?: JSONObject(said?.toString() ?: "{}").also { ext.put(VENDOR, it) }
                            missing.forEach { mine.put(it, all.get(it)) }
                        }
                    }
                    key.startsWith("$") -> if (path.isEmpty() && !into.has(key)) into.put(key, from.get(key))
                    from.optJSONObject(key)?.has("\$value") == true -> if (file.token(*at.toTypedArray()) == null) into.put(key, from.get(key))
                    // Only where something is missing: an empty group here would say nothing.
                    else -> (into.optJSONObject(key) ?: JSONObject()).let { fill(it, from.getJSONObject(key), at); if (it.length() > 0) into.put(key, it) }
                }
            }
        }
        // The name is the one it goes by here: another theme may have had the file's.
        return JSONObject(source).also { fill(it, own, emptyList()); it.put("\$description", name) }.toString(2).replace("\\/", "/")
    }

    private fun whole(t: AppTheme, name: String) = JSONObject().apply {
        fun token(type: String, value: Any) = JSONObject().put("\$type", type).put("\$value", value)
        fun px(v: Double) = token("dimension", JSONObject().put("value", tidy(v)).put("unit", "px"))
        fun colors(p: Palette) = JSONObject().apply { COLORS.forEach { put(it.token, token("color", colorValue(it.of(p)))) } }
        put("\$description", name)
        put("color", colors(t.palette))
        if (t.light) put("film", colors(t.overFilm.palette))
        put("radius", JSONObject().apply {
            RADII.forEach { (token, of) -> put(token, px(of(t.corners).value.toDouble())) }
            put("button", px(buttonCorner(t.corners).takeIf { it < ROUND } ?: 999.0))
        })
        put("font", JSONObject().put("family", token("fontFamily", FONTS.first { it.second == t.font }.first)))
        put("scale", JSONObject().put("spacing", token("number", tidy(t.density.toDouble()))).put("poster", token("number", tidy(t.layout.posterScale.toDouble()))))
        put("glow", JSONObject().put("opacity", token("number", tidy(t.glow.toDouble()))))
        put("layout", JSONObject().put("\$extensions", JSONObject().put(VENDOR, JSONObject()
            .put("menu", t.layout.menu.name.lowercase(Locale.ROOT)).put("featured", t.layout.featured).put("captions", t.layout.captions)
            .put("outlined", t.outlined).put("zoom", t.zoom).put("buttonCorner", if (t.corners.pill is CutCornerShape) "cut" else "round"))))
    }

    private val RADII = listOf<Pair<String, (Corners) -> androidx.compose.ui.unit.Dp>>(
        "extra-small" to { it.xs }, "tag" to { it.tag }, "small" to { it.s }, "medium" to { it.m }, "large" to { it.l }, "extra-large" to { it.xl },
    )
    /** In dp, measured on a button far bigger than any: half circles come out as [ROUND] or more. */
    private fun buttonCorner(c: Corners) = c.pill.topStart.toPx(Size(1000f, 1000f), Density(1f)).toDouble()

    private fun colorValue(c: Color): JSONObject {
        val argb = c.toArgb()
        val parts = listOf(16, 8, 0).map { tidy((argb shr it and 0xFF) / 255.0) }
        return JSONObject().put("colorSpace", "srgb").put("components", JSONArray(parts)).put("hex", String.format(Locale.ROOT, "#%06x", argb and 0xFFFFFF))
    }

    /** Four decimals, and 12 rather than 12.0. */
    private fun tidy(v: Double): Number = (Math.round(v * 10_000) / 10_000.0).let { if (it == Math.rint(it)) it.toInt() else it }

    // ---- Reading ----

    class Read(val name: String?, val theme: AppTheme)

    /** The theme in [text], what it leaves out taken from Graphite. Refused if anything in it is wrong or it can't be read on screen. */
    fun read(text: String, id: String): Read {
        if (text.length > MAX_CHARS) throw ThemeRefused(Fault.TOO_BIG)
        val file = DesignTokens(text)
        var known = 0
        fun value(type: String, group: String, name: String): Any? {
            val token = file.token(group, name) ?: return null
            if (token.type != type) throw ThemeRefused(Fault.INVALID, "$group.$name")
            known++
            return token.value
        }
        fun ranged(v: Double, min: Double, max: Double, where: String) =
            if (v in min..max) v else throw ThemeRefused(Fault.RANGE, where, "${tidy(min)}–${tidy(max)}")
        fun number(group: String, name: String, min: Double, max: Double, default: Float) =
            value("number", group, name)?.let { ranged(DesignTokens.number(it, "$group.$name"), min, max, "$group.$name").toFloat() } ?: default
        fun palette(group: String): Palette {
            val c = COLORS.associate { n ->
                n.token to (value("color", group, n.token)?.let { DesignTokens.color(it, "$group.${n.token}") } ?: n.of(Graphite.palette))
                    .also { if (it.alpha < 1f) throw ThemeRefused(Fault.RANGE, "$group.${n.token}", "alpha 1") }
            }
            return Palette(
                c.getValue("background"), c.getValue("surface"), c.getValue("surface-high"), c.getValue("panel"), c.getValue("outline"), c.getValue("accent-fill"),
                c.getValue("on-accent"), c.getValue("accent-text"), c.getValue("text"), c.getValue("danger"), c.getValue("focus"), c.getValue("on-focus"), c.getValue("success"),
            )
        }
        val palette = palette("color")
        val light = palette.background.luminance() > palette.text.luminance()
        val ext = file.extension(VENDOR, "layout")
        fun <T> own(name: String, default: T, read: (Any) -> T?): T {
            val v = ext?.opt(name) ?: return default
            known++
            return read(v) ?: throw ThemeRefused(Fault.INVALID, "layout.$name")
        }
        fun flag(name: String, default: Boolean) = own(name, default) { it as? Boolean }
        val radii = RADII.map { (n, of) -> value("dimension", "radius", n)?.let { ranged(DesignTokens.dimension(it, "radius.$n"), 0.0, 48.0, "radius.$n").toFloat().dp } ?: of(Graphite.corners) }
        val button = value("dimension", "radius", "button")?.let { ranged(DesignTokens.dimension(it, "radius.button"), 0.0, 9999.0, "radius.button") } ?: 999.0
        val cut = own("buttonCorner", false) { when (it) { "cut" -> true; "round" -> false; else -> null } }
        val corners = Corners(
            radii[0], radii[1], radii[2], radii[3], radii[4], radii[5],
            if (cut) CutCornerShape(ranged(button, 0.0, 48.0, "radius.button").toFloat().dp) else if (button >= ROUND) RoundedCornerShape(50) else RoundedCornerShape(button.toFloat().dp),
        )
        val family = value("fontFamily", "font", "family")?.let { DesignTokens.fonts(it, "font.family") }.orEmpty()
        val theme = AppTheme(
            id, 0, palette, corners, light = light, film = if (light) palette("film") else null,
            // The first this device has, as the standard orders them; a face trvl doesn't have is the plain one.
            font = family.firstNotNullOfOrNull { f -> FONTS.firstOrNull { it.first.equals(f, ignoreCase = true) }?.second } ?: FontFamily.Default,
            glow = number("glow", "opacity", 0.0, 0.5, Graphite.glow), density = number("scale", "spacing", 0.7, 1.3, Graphite.density),
            outlined = flag("outlined", Graphite.outlined), zoom = flag("zoom", Graphite.zoom),
            layout = Arrangements(
                own("menu", MenuPlace.SIDE) { v -> MenuPlace.entries.firstOrNull { it.name.lowercase(Locale.ROOT) == v } },
                flag("featured", true), flag("captions", true), number("scale", "poster", 0.8, 1.3, 1f),
            ),
        )
        if (known == 0) throw ThemeRefused(Fault.NOTHING_KNOWN)
        if (corners.pill == corners.shapeS || (button.toFloat() == radii[2].value && (!cut || button == 0.0))) throw ThemeRefused(Fault.SAME_SHAPE, "radius.button", "radius.small")
        unreadable(theme, "color").firstOrNull()?.let { throw it }
        if (light) {
            if (theme.overFilm.palette.background.luminance() >= DARK) throw ThemeRefused(Fault.NOT_DARK, "film.background")
            unreadable(theme.overFilm, "film").firstOrNull()?.let { throw it }
        }
        return Read(file.description()?.let(::cleanName), theme)
    }

    /** One short line, whatever the file says. */
    fun cleanName(s: String): String? =
        s.replace(Regex("\\s+"), " ").filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.trim().take(MAX_NAME).trim().ifEmpty { null }

    private const val DARK = 0.05f

    /** WCAG 2's contrast. */
    internal fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.compositeOver(b).luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    /** What can't be told apart from what is behind it: WCAG AA, and more for the main text. trvl's own themes pass it too (ThemesTest). */
    internal fun unreadable(t: AppTheme, group: String): List<ThemeRefused> {
        val p = t.palette
        class Pair(val front: String, val a: Color, val back: String, val b: Color, val min: Float)
        val pairs = listOf("background" to p.background, "surface" to p.surface, "surface-high" to p.surfaceHigh).flatMap { (name, back) ->
            listOf(
                Pair("text", p.text, name, back, 7f), Pair("text", p.text.copy(alpha = 0.7f), name, back, 4.5f),
                // Asides and disabled things, never needed to use the app: the minimum for large text.
                Pair("text", p.text.copy(alpha = if (t.light) 0.62f else 0.5f), name, back, 3f),
                Pair("accent-text", p.accentText, name, back, 4.5f), Pair("success", p.success, name, back, 4.5f),
                Pair("danger", p.danger, name, back, 4.5f), Pair("focus", p.focus, name, back, 3f),
            )
        } + listOf(
            Pair("on-accent", p.onAccent, "accent-fill", p.accentFill, 4.5f), Pair("on-focus", p.onFocus, "focus", p.focus, 7f),
            // Across a room, where focus is must not be taken for what is chosen.
            Pair("focus", p.focus, "accent-fill", p.accentFill, 3f), Pair("text", p.text, "panel", p.panel, 4.5f),
        )
        return pairs.mapNotNull { c ->
            contrast(c.a, c.b).takeIf { it < c.min }?.let { ThemeRefused(Fault.UNREADABLE, "$group.${c.front} / $group.${c.back}", String.format(Locale.ROOT, "%.1f < %s", it, tidy(c.min.toDouble()))) }
        }
    }
}
