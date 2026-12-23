package com.trvl.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.trvl.app.R

/*
 * Level 1 of the design system (docs/ui.md): what a theme is, and the ones there are. ThemesTest holds every theme to the
 * readable minimum (WCAG AA) and to the rules written here.
 */

/** A theme's colours. */
@Immutable
class Palette(
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    /** Floating bars and panels: used translucent, over artwork. */
    val panel: Color,
    val outline: Color,
    /** Behind what is chosen and the main action, never text; and what is written on it. */
    val accentFill: Color,
    val onAccent: Color,
    /** The accent as text, or an icon, on any background of the theme. */
    val accentText: Color,
    /** Text; secondary and muted text are the same colour, fainter. */
    val text: Color,
    val danger: Color,
    /** The remote's focus: a ring around cards, the fill of buttons and chips; and what is written on that fill. Never mistaken for [accentFill]. */
    val focus: Color,
    val onFocus: Color,
    val success: Color = Color(0xFF7EE787),
)

/** A theme's corners, smallest first. [pill] is the shape of what does something, [s] of what is chosen: never the same. */
@Immutable
class Corners(val xs: Dp, val tag: Dp, val s: Dp, val m: Dp, val l: Dp, val xl: Dp, val pill: CornerBasedShape = RoundedCornerShape(50)) {
    val shapeXs = RoundedCornerShape(xs)
    val shapeTag = RoundedCornerShape(tag)
    val shapeS = RoundedCornerShape(s)
    val shapeM = RoundedCornerShape(m)
    val shapeL = RoundedCornerShape(l)
    val shapeXl = RoundedCornerShape(xl)
}

/** Where the tabs are on a wide screen. A phone keeps them at the bottom, where the thumb reaches. */
enum class MenuPlace { SIDE, TOP }

/** How a theme arranges the screens. */
@Immutable
class Arrangements(
    val menu: MenuPlace = MenuPlace.SIDE,
    /** The big title over Home's rows, with its artwork behind every tab (wide screens). */
    val featured: Boolean = true,
    /** The name and year under each poster. */
    val captions: Boolean = true,
    /** Posters against their usual size. */
    val posterScale: Float = 1f,
)

@Immutable
class AppTheme(
    /** Kept in the preferences: never changed once released. */
    val id: String,
    /** 0 for an imported theme, which has a [name] instead. */
    @param:StringRes val label: Int,
    val palette: Palette,
    val corners: Corners = SoftCorners,
    val font: FontFamily = FontFamily.Default,
    /** Dark text on a light background. Films are always watched in the dark: [film] is the palette while one plays. */
    val light: Boolean = false,
    val film: Palette? = null,
    /** The accent's glow at the top left of screens with no artwork (0: none). */
    val glow: Float = 0.10f,
    /** Multiplies the spacing scale: under 1 is compact, over 1 roomy. */
    val density: Float = 1f,
    /** A line around every card and row, not only the panels. */
    val outlined: Boolean = false,
    /** The focused card grows. */
    val zoom: Boolean = true,
    val layout: Arrangements = Arrangements(),
    /** An imported theme's own name (themes/ThemeStore.kt). */
    val name: String? = null,
) {
    val screenGlow = Brush.radialGradient(listOf(palette.accentFill.copy(alpha = glow), Color.Transparent), center = Offset(0f, 0f), radius = 1600f)

    /** The same theme for the player. */
    val overFilm: AppTheme by lazy { if (film == null) this else AppTheme(id, label, film, corners, font, false, null, glow, density, outlined, zoom, layout, name) }

    fun named(name: String) = AppTheme(id, label, palette, corners, font, light, film, glow, density, outlined, zoom, layout, name)
}

private val SoftCorners = Corners(xs = 4.dp, tag = 6.dp, s = 8.dp, m = 12.dp, l = 16.dp, xl = 28.dp)

private val GraphitePalette = Palette(
    background = Color(0xFF0B0C0E), surface = Color(0xFF17191C), surfaceHigh = Color(0xFF22252A), panel = Color(0xFF1A1C20), outline = Color(0xFF30343A),
    accentFill = Color(0xFF6D5DF6), onAccent = Color.White, accentText = Color(0xFFB8B0FA), text = Color.White, danger = Color(0xFFFF5C5C),
    focus = Color.White, onFocus = Color.Black,
)

/** The default: graphite with one solid violet. */
val Graphite = AppTheme("graphite", R.string.theme_graphite, GraphitePalette)

/** Every theme, in the order Settings shows them. */
val Themes = listOf(
    Graphite,
    // Pixels off on an OLED screen.
    AppTheme(
        "oled", R.string.theme_oled, glow = 0f,
        palette = Palette(
            background = Color.Black, surface = Color(0xFF0E0E11), surfaceHigh = Color(0xFF1B1C21), panel = Color(0xFF111215), outline = Color(0xFF2C2E34),
            accentFill = Color(0xFF6D5DF6), onAccent = Color.White, accentText = Color(0xFFB8B0FA), text = Color.White, danger = Color(0xFFFF5C5C),
            focus = Color.White, onFocus = Color.Black,
        ),
    ),
    AppTheme(
        "midnight", R.string.theme_midnight, glow = 0.16f,
        palette = Palette(
            background = Color(0xFF0A1020), surface = Color(0xFF131B30), surfaceHigh = Color(0xFF1D2843), panel = Color(0xFF162038), outline = Color(0xFF2E3B5B),
            accentFill = Color(0xFF2F6BEB), onAccent = Color.White, accentText = Color(0xFFA9C4FF), text = Color.White, danger = Color(0xFFFF6B6B),
            focus = Color.White, onFocus = Color(0xFF0A1020),
        ),
    ),
    AppTheme(
        "forest", R.string.theme_forest, glow = 0.16f,
        palette = Palette(
            background = Color(0xFF0A120E), surface = Color(0xFF13201A), surfaceHigh = Color(0xFF1D2F26), panel = Color(0xFF162519), outline = Color(0xFF2F473A),
            accentFill = Color(0xFF1B7F4B), onAccent = Color.White, accentText = Color(0xFF8FE0B4), text = Color.White, danger = Color(0xFFFF6B6B),
            focus = Color.White, onFocus = Color(0xFF0A120E),
        ),
    ),
    AppTheme(
        "amber", R.string.theme_amber, glow = 0.14f,
        palette = Palette(
            background = Color(0xFF120E08), surface = Color(0xFF1F1910), surfaceHigh = Color(0xFF2E2618), panel = Color(0xFF241D12), outline = Color(0xFF4A3D27),
            accentFill = Color(0xFFC97F12), onAccent = Color.Black, accentText = Color(0xFFFFD08A), text = Color(0xFFFFF8EC), danger = Color(0xFFFF6B6B),
            focus = Color(0xFFFFF8EC), onFocus = Color.Black,
        ),
    ),
    // A console: straight lines, one typewriter face, everything outlined and close together, nothing moves.
    AppTheme(
        "terminal", R.string.theme_terminal, glow = 0f, font = FontFamily.Monospace, density = 0.75f, outlined = true, zoom = false,
        corners = Corners(xs = 0.dp, tag = 0.dp, s = 0.dp, m = 0.dp, l = 0.dp, xl = 0.dp, pill = CutCornerShape(8.dp)),
        layout = Arrangements(menu = MenuPlace.TOP, featured = false),
        palette = Palette(
            background = Color.Black, surface = Color(0xFF060D08), surfaceHigh = Color(0xFF0D1C12), panel = Color(0xFF050A06), outline = Color(0xFF1F7A3D),
            accentFill = Color(0xFF14602F), onAccent = Color(0xFFE8FFE9), accentText = Color(0xFF4ADE80), text = Color(0xFFC8FACC), danger = Color(0xFFFF6B6B),
            focus = Color(0xFF4ADE80), onFocus = Color.Black,
        ),
    ),
    AppTheme(
        "light", R.string.theme_light, light = true, film = GraphitePalette, glow = 0.08f,
        palette = Palette(
            background = Color(0xFFF5F5F7), surface = Color.White, surfaceHigh = Color(0xFFE7E8EC), panel = Color.White, outline = Color(0xFFC3C6CE),
            accentFill = Color(0xFF6D5DF6), onAccent = Color.White, accentText = Color(0xFF4A38CC), text = Color(0xFF15171B), danger = Color(0xFFC4262E),
            focus = Color(0xFF15171B), onFocus = Color.White, success = Color(0xFF116329),
        ),
    ),
    // Round, roomy and without lines; posters speak for themselves.
    AppTheme(
        "bubble", R.string.theme_bubble, glow = 0.30f, density = 1.2f,
        corners = Corners(xs = 8.dp, tag = 8.dp, s = 10.dp, m = 24.dp, l = 32.dp, xl = 40.dp),
        layout = Arrangements(captions = false, posterScale = 1.15f),
        palette = Palette(
            background = Color(0xFF1B0F1E), surface = Color(0xFF2B1A30), surfaceHigh = Color(0xFF3D2644), panel = Color(0xFF33203A), outline = Color(0xFF4A2F52),
            accentFill = Color(0xFFC72C74), onAccent = Color.White, accentText = Color(0xFFFFA9D0), text = Color.White, danger = Color(0xFFFF7B7B),
            focus = Color.White, onFocus = Color(0xFF1B0F1E),
        ),
    ),
    // A cinema's front: black and gold, big posters, book lettering.
    AppTheme(
        "marquee", R.string.theme_marquee, glow = 0.12f, font = FontFamily.Serif,
        corners = Corners(xs = 2.dp, tag = 2.dp, s = 2.dp, m = 4.dp, l = 6.dp, xl = 8.dp),
        layout = Arrangements(menu = MenuPlace.TOP, captions = false, posterScale = 1.25f),
        palette = Palette(
            background = Color(0xFF050403), surface = Color(0xFF14110C), surfaceHigh = Color(0xFF241E15), panel = Color(0xFF17130D), outline = Color(0xFF4A3D27),
            accentFill = Color(0xFFA67C1A), onAccent = Color.Black, accentText = Color(0xFFF0D78A), text = Color(0xFFFFF9EA), danger = Color(0xFFFF6B6B),
            focus = Color(0xFFFFF9EA), onFocus = Color.Black,
        ),
    ),
)

/** The user's own, from files (themes/ThemeStore.kt). */
val importedThemes = mutableStateOf(emptyList<AppTheme>())

/** The theme called [id]; one that isn't there, or this version doesn't know, is the default. */
fun themeOf(id: String?): AppTheme = (Themes + importedThemes.value).firstOrNull { it.id == id } ?: Graphite

/** The user's ([com.trvl.app.data.UserPrefs.theme]). */
val chosenTheme = mutableStateOf(Graphite)

/** A film is on screen (App.kt): a light theme goes dark. */
val filmOnScreen = mutableStateOf(false)

/** The theme in use. Compose state read by every token, so changing it redraws what uses them, drawing code included. */
val appTheme = derivedStateOf { if (filmOnScreen.value) chosenTheme.value.overFilm else chosenTheme.value }
