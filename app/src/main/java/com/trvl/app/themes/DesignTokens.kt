package com.trvl.app.themes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Why a file can't be used. [where] is the token it is about; the rest is for the message ([ThemeStore.explain]). */
class ThemeRefused(val fault: Fault, val where: String = "", val detail: String = "") : Exception("$fault $where $detail") {
    enum class Fault { TOO_BIG, NOT_JSON, NOTHING_KNOWN, INVALID, BAD_REFERENCE, CIRCULAR, RANGE, UNREADABLE, NOT_DARK, SAME_SHAPE, TOO_MANY }
}

/**
 * Reads a design token file: Design Tokens Format Module 2025.10 and its Color Module (docs/themes.md). Groups, inherited types,
 * `$root`, `$extends`, both kinds of reference and every colour space. The file is untrusted: its depth is checked before
 * parsing and all the work it can ask for is counted.
 */
internal class DesignTokens(text: String) {
    private val root: JSONObject
    private var work = 0

    init {
        if (depth(text) > MAX_DEPTH) throw ThemeRefused(ThemeRefused.Fault.NOT_JSON)
        root = try { JSONObject(text) } catch (_: JSONException) { throw ThemeRefused(ThemeRefused.Fault.NOT_JSON) }
        checkGroup(root, emptyList())
        checkInheritance()
        // A broken reference is an error wherever it is, also in tokens trvl has no use for.
        tokens(root, emptyList()) { path, token -> value(token, path, emptySet()) }
    }

    val json get() = root

    /** A token: its type, and its value with every reference followed. */
    class Token(val type: String?, val value: Any)

    fun token(vararg path: String): Token? {
        val at = path.toList()
        val token = find(at) as? Found.Token ?: return null
        return Token(type(at, emptySet()), value(token.json, at, emptySet()))
    }

    fun description(): String? = root.opt("\$description") as? String

    /** What the group at [path] keeps for [vendor]. */
    fun extension(vendor: String, vararg path: String): JSONObject? =
        (find(path.toList()) as? Found.Group)?.layers?.firstNotNullOfOrNull { it.optJSONObject("\$extensions")?.optJSONObject(vendor) }

    // ---- The tree ----

    private sealed interface Found {
        class Token(val json: JSONObject) : Found
        /** The group itself, then what it inherits, nearest first. */
        class Group(val layers: List<JSONObject>) : Found
    }

    private fun count(where: String) { if (++work > MAX_WORK) throw ThemeRefused(ThemeRefused.Fault.INVALID, where) }

    private fun find(path: List<String>, trail: Set<String> = emptySet()): Found? {
        var at: Found = Found.Group(layers(root, emptyList(), trail))
        path.forEachIndexed { i, name ->
            val group = at as? Found.Group ?: return null
            val here = path.take(i + 1)
            val found = ArrayList<JSONObject>()
            for (layer in group.layers) {
                count(here.dotted())
                val child = layer.opt(name) as? JSONObject ?: continue
                if (isToken(child, here, trail)) { if (found.isEmpty()) return if (i == path.lastIndex) Found.Token(child) else null; break }
                found += layers(child, here, trail)
            }
            if (found.isEmpty()) return null
            at = Found.Group(found)
        }
        return at
    }

    /** A `$ref` with no `$value` is an alias of whatever it points to: a token, or a group it inherits from. */
    private fun isToken(o: JSONObject, path: List<String>, trail: Set<String>): Boolean =
        o.has("\$value") || (o.has("\$ref") && point(o.get("\$ref"), path, trail) !is Found.Group)

    private fun layers(group: JSONObject, path: List<String>, trail: Set<String>): List<JSONObject> {
        val parent = parent(group) ?: return listOf(group)
        val key = "group ${parent.dotted()}"
        if (key in trail) throw ThemeRefused(ThemeRefused.Fault.CIRCULAR, path.dotted())
        val target = find(parent, trail + key) as? Found.Group ?: throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE, path.dotted(), parent.dotted())
        return listOf(group) + target.layers
    }

    /** The path of the group this one extends (`$extends`, or `$ref`, which means the same on a group). */
    private fun parent(group: JSONObject): List<String>? {
        val said = group.opt("\$extends") ?: group.opt("\$ref") ?: return null
        val text = said as? String ?: throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE)
        return braces(text) ?: pointer(text)
    }

    private fun checkGroup(group: JSONObject, path: List<String>) {
        for (name in group.keys()) {
            val here = path + name
            if (name.startsWith("$") && name != "\$root") continue // properties, this version's or a later one's
            if (name.any { it in "{}." }) throw ThemeRefused(ThemeRefused.Fault.INVALID, here.dotted())
            val child = group.opt(name) as? JSONObject ?: throw ThemeRefused(ThemeRefused.Fault.INVALID, here.dotted())
            if (!child.has("\$value")) checkGroup(child, here)
            else if (child.keys().asSequence().any { !it.startsWith("$") || it == "\$root" }) throw ThemeRefused(ThemeRefused.Fault.INVALID, here.dotted())
        }
    }

    private fun tokens(group: JSONObject, path: List<String>, visit: (List<String>, JSONObject) -> Unit) {
        for (name in group.keys()) {
            if (name.startsWith("$") && name != "\$root") continue
            val child = group.getJSONObject(name)
            if (isToken(child, path + name, emptySet())) visit(path + name, child) else tokens(child, path + name, visit)
        }
    }

    /** Groups may not inherit in circles, nor from a group they are in. */
    private fun checkInheritance() {
        val parents = LinkedHashMap<List<String>, List<String>>()
        fun collect(group: JSONObject, path: List<String>) {
            if (!group.has("\$value") && (group.has("\$extends") || (group.has("\$ref") && !isToken(group, path, emptySet())))) parents[path] = parent(group)!!
            if (!group.has("\$value")) for (name in group.keys()) if (!name.startsWith("$")) collect(group.getJSONObject(name), path + name)
        }
        collect(root, emptyList())
        val done = HashSet<List<String>>()
        fun visit(at: List<String>, open: Set<List<String>>) {
            if (at in open) throw ThemeRefused(ThemeRefused.Fault.CIRCULAR, at.dotted())
            if (at in done) return
            val target = parents.getValue(at)
            if (find(target) !is Found.Group) throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE, at.dotted(), target.dotted())
            for (inside in parents.keys) {
                count(at.dotted())
                if (inside.size >= target.size && inside.subList(0, target.size) == target) visit(inside, open + setOf(at))
            }
            done += at
        }
        parents.keys.forEach { visit(it, emptySet()) }
    }

    // ---- References ----

    /** `{group.token}` as a path, or null when it isn't one. */
    private fun braces(text: String): List<String>? {
        if (!text.startsWith("{")) return null
        val inside = text.removeSurrounding("{", "}")
        if (inside.length != text.length - 2 || inside.isEmpty() || inside.any { it in "{}" }) throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE, "", text.take(60))
        return inside.split('.')
    }

    /** `#/group/token` (RFC 6901, as a URI fragment) as its steps. */
    private fun pointer(text: String): List<String> {
        if (!text.startsWith("#/")) throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE, "", text.take(60))
        val plain = try { java.net.URLDecoder.decode(text.drop(2).replace("+", "%2B"), "UTF-8") }
            catch (_: IllegalArgumentException) { throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE, "", text.take(60)) }
        return plain.split('/').map { it.replace("~1", "/").replace("~0", "~") }
    }

    /** What a pointer leads to: [Found] for a group or token, else the plain value. */
    private fun point(said: Any?, from: List<String>, trail: Set<String>): Any {
        val text = said as? String ?: throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE, from.dotted())
        val key = "at $text"
        if (key in trail) throw ThemeRefused(ThemeRefused.Fault.CIRCULAR, from.dotted())
        if (trail.size > MAX_DEPTH) throw ThemeRefused(ThemeRefused.Fault.INVALID, from.dotted())
        count(from.dotted())
        fun lost(): Nothing = throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE, from.dotted(), text.take(60))
        val steps = pointer(text)
        val names = steps.takeWhile { !it.startsWith("$") || it == "\$root" }
        val found = find(names, trail + key) ?: lost()
        if (names.size == steps.size) return found
        var at: Any = when (found) {
            is Found.Token -> if (steps[names.size] == "\$value") value(found.json, names, trail + key) else found.json.opt(steps[names.size]) ?: lost()
            is Found.Group -> found.layers.firstNotNullOfOrNull { it.opt(steps[names.size]) } ?: lost()
        }
        for (step in steps.drop(names.size + 1)) at = when (val o = at) {
            is JSONObject -> o.opt(step) ?: lost()
            is JSONArray -> step.takeIf { it.matches(INDEX) }?.toIntOrNull()?.let { o.opt(it) } ?: lost()
            else -> lost()
        }
        return at
    }

    private fun value(token: JSONObject, path: List<String>, trail: Set<String>): Any =
        if (token.has("\$value")) resolve(token.get("\$value"), path, trail) else follow(token.get("\$ref"), path, trail)

    private fun follow(ref: Any?, path: List<String>, trail: Set<String>): Any = when (val to = point(ref, path, trail)) {
        is Found.Token -> value(to.json, path, trail + "at $ref")
        is Found.Group -> throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE, path.dotted(), "$ref".take(60))
        else -> resolve(to, path, trail + "at $ref")
    }

    private fun resolve(v: Any, path: List<String>, trail: Set<String>): Any {
        count(path.dotted())
        return when (v) {
            is String -> {
                val to = try { braces(v) } catch (e: ThemeRefused) { throw ThemeRefused(e.fault, path.dotted(), e.detail) } ?: return v
                val key = "token ${to.dotted()}"
                if (key in trail || to == path) throw ThemeRefused(ThemeRefused.Fault.CIRCULAR, path.dotted())
                if (trail.size > MAX_DEPTH) throw ThemeRefused(ThemeRefused.Fault.INVALID, path.dotted())
                val token = find(to, trail) as? Found.Token ?: throw ThemeRefused(ThemeRefused.Fault.BAD_REFERENCE, path.dotted(), v.take(60))
                value(token.json, path, trail + key)
            }
            is JSONObject -> if (v.has("\$ref")) follow(v.get("\$ref"), path, trail)
                else JSONObject().apply { v.keys().forEach { put(it, resolve(v.get(it), path, trail)) } }
            is JSONArray -> JSONArray().apply { for (i in 0 until v.length()) put(resolve(v.get(i), path, trail)) }
            else -> v
        }
    }

    /** Its own `$type`, else the referenced token's, else the nearest group's. Never guessed from the value. */
    private fun type(path: List<String>, trail: Set<List<String>>): String? {
        if (path in trail) return null
        val token = (find(path) as? Found.Token)?.json ?: return null
        (token.opt("\$type") as? String)?.let { return it }
        val to = (token.opt("\$value") as? String)?.let(::braces)
            ?: (token.opt("\$ref") as? String)?.let { pointer(it).let { p -> if (p.lastOrNull() == "\$value") p.dropLast(1) else p } }?.takeIf { find(it) is Found.Token }
        if (to != null) return type(to, trail + setOf(path))
        for (n in path.size - 1 downTo 0) {
            (find(path.take(n)) as? Found.Group)?.layers?.firstNotNullOfOrNull { it.opt("\$type") as? String }?.let { return it }
        }
        return null
    }

    companion object {
        private const val MAX_DEPTH = 32
        private const val MAX_WORK = 200_000
        private val INDEX = Regex("0|[1-9][0-9]{0,5}")

        /** How deep the brackets go, outside strings: the parser calls itself for each. */
        private fun depth(text: String): Int {
            var depth = 0; var most = 0; var quoted = false; var i = 0
            while (i < text.length) {
                when (text[i]) {
                    '\\' -> if (quoted) i++
                    '"' -> quoted = !quoted
                    '{', '[' -> if (!quoted) most = maxOf(most, ++depth)
                    '}', ']' -> if (!quoted) depth--
                }
                i++
            }
            return most
        }

        private fun List<String>.dotted() = joinToString(".").take(80)

        // ---- Values ----

        fun number(v: Any?, where: String): Double =
            (v as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: throw ThemeRefused(ThemeRefused.Fault.INVALID, where)

        /** In dp: the standard's px is Android's dp, and a rem is 16 of them. */
        fun dimension(v: Any, where: String): Double {
            val o = v as? JSONObject ?: throw ThemeRefused(ThemeRefused.Fault.INVALID, where)
            return number(o.opt("value"), where) * when (o.optString("unit")) { "px" -> 1; "rem" -> 16; else -> throw ThemeRefused(ThemeRefused.Fault.INVALID, where) }
        }

        fun fonts(v: Any, where: String): List<String> = when (v) {
            is String -> listOf(v)
            is JSONArray -> List(v.length()) { v.opt(it) as? String ?: throw ThemeRefused(ThemeRefused.Fault.INVALID, where) }
            else -> throw ThemeRefused(ThemeRefused.Fault.INVALID, where)
        }

        /** In sRGB, cut to what it can show; with its alpha. */
        fun color(v: Any, where: String): Color {
            fun bad(): Nothing = throw ThemeRefused(ThemeRefused.Fault.INVALID, where)
            val o = v as? JSONObject ?: bad()
            val parts = o.optJSONArray("components")?.takeIf { it.length() == 3 } ?: bad()
            val c = List(3) { i -> if (parts.opt(i) == "none") 0.0 else number(parts.opt(i), where) }
            val alpha = if (o.has("alpha")) number(o.opt("alpha"), where).takeIf { it in 0.0..1.0 } ?: bad() else 1.0
            o.opt("hex")?.let { if ((it as? String)?.matches(HEX) != true) bad() }
            fun unit(i: Int) = c[i].takeIf { it in 0.0..1.0 } ?: bad()
            fun hundred(i: Int) = c[i].takeIf { it in 0.0..100.0 } ?: bad()
            fun hue(i: Int) = c[i].takeIf { it >= 0 && it < 360 } ?: bad()
            fun chroma(i: Int) = c[i].takeIf { it >= 0 } ?: bad()
            fun inSpace(space: ColorSpace, a: Double, b: Double, d: Double): Color {
                fun fit(x: Double, i: Int) = x.toFloat().coerceIn(space.getMinValue(i), space.getMaxValue(i))
                return Color(fit(a, 0), fit(b, 1), fit(d, 2), 1f, space).convert(ColorSpaces.Srgb)
            }
            fun polar(chroma: Double, hue: Double) = Math.toRadians(hue).let { chroma * cos(it) to chroma * sin(it) }
            val solid = when (o.optString("colorSpace")) {
                "srgb" -> inSpace(ColorSpaces.Srgb, unit(0), unit(1), unit(2))
                "srgb-linear" -> inSpace(ColorSpaces.LinearSrgb, unit(0), unit(1), unit(2))
                "display-p3" -> inSpace(ColorSpaces.DisplayP3, unit(0), unit(1), unit(2))
                "a98-rgb" -> inSpace(ColorSpaces.AdobeRgb, unit(0), unit(1), unit(2))
                "prophoto-rgb" -> inSpace(ColorSpaces.ProPhotoRgb, unit(0), unit(1), unit(2))
                "rec2020" -> inSpace(ColorSpaces.Bt2020, unit(0), unit(1), unit(2))
                // The same with a D50 white, adapted by Bradford's method.
                "xyz-d50" -> { val x = unit(0); val y = unit(1); val z = unit(2); inSpace(
                    ColorSpaces.LinearSrgb, 3.1338561 * x - 1.6168667 * y - 0.4906146 * z,
                    -0.9787684 * x + 1.9161415 * y + 0.0334540 * z, 0.0719453 * x - 0.2289914 * y + 1.4052427 * z,
                ) }
                // IEC 61966-2-1: XYZ to linear sRGB, both with a D65 white.
                "xyz-d65" -> { val x = unit(0); val y = unit(1); val z = unit(2); inSpace(
                    ColorSpaces.LinearSrgb, 3.2409699 * x - 1.5373832 * y - 0.4986108 * z,
                    -0.9692436 * x + 1.8759675 * y + 0.0415551 * z, 0.0556301 * x - 0.2039770 * y + 1.0569715 * z,
                ) }
                "lab" -> inSpace(ColorSpaces.CieLab, hundred(0), c[1], c[2])
                "lch" -> polar(chroma(1), hue(2)).let { (a, b) -> inSpace(ColorSpaces.CieLab, hundred(0), a, b) }
                "oklab" -> inSpace(ColorSpaces.Oklab, unit(0), c[1], c[2])
                "oklch" -> polar(chroma(1), hue(2)).let { (a, b) -> inSpace(ColorSpaces.Oklab, unit(0), a, b) }
                "hsl" -> hsl(hue(0), hundred(1) / 100, hundred(2) / 100).let { (r, g, b) -> inSpace(ColorSpaces.Srgb, r, g, b) }
                "hwb" -> {
                    val h = hue(0); val white = hundred(1) / 100; val black = hundred(2) / 100
                    if (white + black >= 1) (white / (white + black)).let { inSpace(ColorSpaces.Srgb, it, it, it) }
                    else hsl(h, 1.0, 0.5).map { it * (1 - white - black) + white }.let { (r, g, b) -> inSpace(ColorSpaces.Srgb, r, g, b) }
                }
                else -> bad()
            }
            return solid.copy(alpha = alpha.toFloat())
        }

        private val HEX = Regex("#[0-9a-fA-F]{6}")

        private fun hsl(h: Double, s: Double, l: Double): List<Double> {
            val c = (1 - abs(2 * l - 1)) * s
            val x = c * (1 - abs(h / 60 % 2 - 1))
            val (r, g, b) = when ((h / 60).toInt()) { 0 -> Triple(c, x, 0.0); 1 -> Triple(x, c, 0.0); 2 -> Triple(0.0, c, x); 3 -> Triple(0.0, x, c); 4 -> Triple(x, 0.0, c); else -> Triple(c, 0.0, x) }
            return listOf(r, g, b).map { it + l - c / 2 }
        }
    }
}
