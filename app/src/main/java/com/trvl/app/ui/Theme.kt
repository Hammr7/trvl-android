package com.trvl.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * trvl's design system, in three levels (docs/ui.md):
 *   1. AppTheme: the raw values a theme may change (colours, corners, glow, density).
 *   2. Tokens: what each value is for, read from the theme in use. Screens and components use these names.
 *   3. Specs (ComponentSpecs.kt): every component's sizes, for each kind of device, made of the above.
 */

/** A theme's colours. White on [accent] and [accent2] on [background] must stay readable (WCAG AA, 4.5:1). */
@Immutable
class Palette(
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    /** Floating bars and panels: used translucent, over artwork. */
    val panel: Color,
    val outline: Color,
    /** Selection and primary actions, and what is written on it. */
    val accent: Color,
    val onAccent: Color,
    /** A tint of the accent light enough to be text on the background. */
    val accent2: Color,
    /** Text; secondary and muted text are the same colour, fainter. */
    val text: Color,
    val danger: Color,
    /** The remote's focus: a ring around cards, the fill of buttons and chips; and what is written on that fill. */
    val focus: Color,
    val onFocus: Color,
)

/** A theme's corners, smallest first. */
@Immutable
class Corners(val xs: Dp, val tag: Dp, val s: Dp, val m: Dp, val l: Dp, val xl: Dp, pillPercent: Int) {
    val shapeXs = RoundedCornerShape(xs)
    val shapeTag = RoundedCornerShape(tag)
    val shapeS = RoundedCornerShape(s)
    val shapeM = RoundedCornerShape(m)
    val shapeL = RoundedCornerShape(l)
    val shapeXl = RoundedCornerShape(xl)
    val pill = RoundedCornerShape(pillPercent)
}

@Immutable
class AppTheme(
    val id: String,
    val palette: Palette,
    val corners: Corners,
    /** The accent's glow at the top left of screens with no artwork (0: none). */
    glow: Float,
    /** Multiplies the spacing scale: under 1 is compact, over 1 roomy. */
    val density: Float = 1f,
) {
    val screenGlow = Brush.radialGradient(listOf(palette.accent.copy(alpha = glow), Color.Transparent), center = Offset(0f, 0f), radius = 1600f)
}

/** Graphite with one solid violet. White on the accent is 4.62:1; accent2 on the background, 9.9:1. */
val Graphite = AppTheme(
    id = "graphite",
    palette = Palette(
        background = Color(0xFF0B0C0E), surface = Color(0xFF17191C), surfaceHigh = Color(0xFF22252A), panel = Color(0xFF1A1C20), outline = Color(0xFF30343A),
        accent = Color(0xFF6D5DF6), onAccent = Color.White, accent2 = Color(0xFFB8B0FA), text = Color.White, danger = Color(0xFFFF5C5C),
        focus = Color.White, onFocus = Color.Black,
    ),
    corners = Corners(xs = 4.dp, tag = 6.dp, s = 8.dp, m = 12.dp, l = 16.dp, xl = 28.dp, pillPercent = 50),
    glow = 0.10f,
)

/** The theme in use. Compose state read by every token, so changing it redraws what uses them, drawing code included. */
val appTheme = mutableStateOf(Graphite)

/** What each value is for. A colour, size or duration in a screen comes from here or from [Specs], never written in place. */
object Tokens {
    private val theme get() = appTheme.value
    private val palette get() = theme.palette

    // ---- Colour ----
    val background get() = palette.background
    val surface get() = palette.surface
    val surfaceHigh get() = palette.surfaceHigh
    val outline get() = palette.outline
    /** Bars and panels floating over content, mostly opaque so what they hold stays readable. */
    val panel get() = palette.panel.copy(alpha = 0.88f)
    /** A small floating badge, lighter than [panel]. */
    val panelLight get() = palette.panel.copy(alpha = 0.55f)
    val accent get() = palette.accent
    val onAccent get() = palette.onAccent
    val accent2 get() = palette.accent2
    /** The wordmark: a simple solid mark in the accent's light tint (no gradient). */
    val logo get() = accent2
    val textPrimary get() = palette.text
    val textSecondary get() = palette.text.copy(alpha = 0.7f)
    val textMuted get() = palette.text.copy(alpha = 0.5f)
    /** Errors and risky settings only. */
    val danger get() = palette.danger
    val focus get() = palette.focus
    val onFocus get() = palette.onFocus
    val focusGlow get() = palette.focus.copy(alpha = 0.4f)
    /** Behind tabs with no backdrop, so the screen is never flat black. */
    val screenGlow get() = theme.screenGlow
    /** Content of a disabled control. */
    const val DISABLED = 0.38f

    // ---- Over a picture: the same in every theme, because it must read on any film or poster ----
    val videoBlack = Color.Black
    val onVideo = Color.White
    val onVideoSoft = Color.White.copy(alpha = 0.7f)
    /** Behind the player's title, controls and next-episode card. */
    val videoScrim = Color(0xE6000000)
    /** Behind the info panel where there is room to let the film show through. */
    val videoPanel = Color(0xB8101114)
    /** Dark wash over artwork, behind thin overlays such as the progress bar on a poster. */
    val scrim = Color(0x99000000)
    /** Stands for a film behind the subtitle sample. */
    val sampleArt = Color(0xFF3A3F46)
    /** What of a bar is still to come. */
    val trackOnArt = Color.White.copy(alpha = 0.35f)
    val trackOnVideo = Color.White.copy(alpha = 0.24f)
    val trackLoaded = Color.White.copy(alpha = 0.38f)
    /** Text drawn straight on a backdrop: a soft dark halo. */
    val textShadow = Shadow(Color.Black, blurRadius = 8f)
    /** A transparent logo ([logoShadow]): dark copies of its shape, each one step further down and right. */
    val logoShadowColor = Color.Black.copy(alpha = 0.3f)

    // ---- Space ----
    val sHalf get() = 4.dp * theme.density
    val s1 get() = 8.dp * theme.density
    /** Between [s1] and [s2]: the inside of controls. */
    val sMid get() = 12.dp * theme.density
    val s2 get() = 16.dp * theme.density
    val s3 get() = 24.dp * theme.density
    val s4 get() = 32.dp * theme.density
    /** TV overscan-safe margins (Android TV design guidance: 5 % of a 960x540 dp screen). A limit of the device: no theme changes it. */
    val overscanH = 48.dp
    val overscanV = 27.dp
    /** Outline of cards, chips and bars. */
    val hairline = 1.dp
    val focusRingWidth = 3.dp

    // ---- Shape ----
    val shapeLabel get() = theme.corners.shapeXs
    val shapeTag get() = theme.corners.shapeTag
    val shapeChip get() = theme.corners.shapeS
    /** Cards, panels, rows, fields. */
    val shapePanel get() = theme.corners.shapeM
    val shapeDialog get() = theme.corners.shapeL
    /** Buttons, bars, badges. */
    val shapePill get() = theme.corners.pill

    // ---- Motion ----
    /** Focus must rest this long on a tab before it opens (OK opens it at once). */
    const val TAB_OPEN_DELAY_MS = 250L
    /** How long nothing may hold focus on a wide screen before it is parked on the rail. */
    const val FOCUS_RESCUE_MS = 500L
    /** A file must hold focus this long before its link is resolved ahead of Play. */
    const val PREFETCH_FOCUS_MS = 600L
    /** Refresh motion: cards and rows slide to new places and fade out. */
    const val MOVE_MS = 350
    const val FADE_MS = 250
    const val ROW_SCROLL_MS = 160
    const val BACKDROP_FADE_MS = 500
    /** A file being read: how long the band takes to cross its row. */
    const val READING_SWEEP_MS = 1_200

    // ---- Fades ----
    /** Opacity at the edge of a bar that content scrolls under; it fades to nothing towards the content (`fadeBar`). */
    const val FADE_BAR_ALPHA = 0.85f
    /** The part of a `fadeBar` where it fades. */
    val fadeBarFade get() = s4 + s1

    /** TV interface scale: every dp and sp on TV is drawn this much smaller. */
    const val TV_SCALE = 0.9f

    // ---- Loading ahead ----
    /** Rows of posters loaded below the visible ones in every grid, so scrolling meets them already decoded. */
    const val PREFETCH_ROWS = 2
    /** Cards per Home row loaded up front. */
    const val PREFETCH_HOME_CARDS = 12
}

/** The one treatment of artwork behind a page: a wash behind the text at the left, a ramp into the background at the bottom. */
fun backdropSideBrush() = Brush.horizontalGradient(
    0f to Tokens.background.copy(alpha = 0.6f),
    0.45f to Tokens.background.copy(alpha = 0.3f),
    0.7f to Color.Transparent,
)

fun backdropBottomBrush() = Brush.verticalGradient(
    0.47f to Color.Transparent,
    0.65f to Tokens.background.copy(alpha = 0.25f),
    0.83f to Tokens.background.copy(alpha = 0.65f),
    1f to Tokens.background.copy(alpha = 0.88f),
)

@Composable
fun TrvlTheme(content: @Composable () -> Unit) {
    val corners = appTheme.value.corners
    MaterialTheme(
        // Material's own components (text fields, dialogs, menus) take the theme from here.
        colorScheme = darkColorScheme(
            primary = Tokens.accent,
            onPrimary = Tokens.onAccent,
            secondary = Tokens.accent2,
            secondaryContainer = Tokens.accent,
            onSecondaryContainer = Tokens.onAccent,
            background = Tokens.background,
            surface = Tokens.surface,
            surfaceContainer = Tokens.surface,
            surfaceContainerHigh = Tokens.surfaceHigh,
            surfaceContainerHighest = Tokens.surfaceHigh,
            onSurface = Tokens.textPrimary,
            onSurfaceVariant = Tokens.textSecondary,
            outline = Tokens.outline,
            error = Tokens.danger,
        ),
        shapes = Shapes(corners.shapeXs, corners.shapeS, corners.shapeM, corners.shapeL, corners.shapeXl),
        typography = if (isTv()) TvTypography else androidx.compose.material3.Typography(),
    ) {
        if (!isTv()) return@MaterialTheme content()
        // TV: the whole interface at TV_SCALE (text, bars, cards, spacing alike). LG applies the same factor.
        val d = androidx.compose.ui.platform.LocalDensity.current
        // TVs are 960 dp wide; boxes with a tablet's Android have other densities, where everything came out too small or too big.
        val fit = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / 960f
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density * Tokens.TV_SCALE * fit, d.fontScale),
            content = content,
        )
    }
}

/** TV type scale = the LG app's (replayer-webos ui/theme.dart, as Replayer) at 2 px per sp; Material's defaults are sized for phones. */
private val TvTypography = androidx.compose.material3.Typography().let { t ->
    fun androidx.compose.ui.text.TextStyle.at(size: Float, weight: Int? = null) = copy(
        fontSize = size.sp, lineHeight = (size * 1.3f).sp,
        fontWeight = weight?.let { androidx.compose.ui.text.font.FontWeight(it) } ?: fontWeight,
    )
    t.copy(
        displaySmall = t.displaySmall.at(28f, 800),
        headlineLarge = t.headlineLarge.at(22f, 800),
        headlineMedium = t.headlineMedium.at(18f, 700),
        headlineSmall = t.headlineSmall.at(15f, 700),
        titleLarge = t.titleLarge.at(14f, 600),
        titleMedium = t.titleMedium.at(12f, 600),
        titleSmall = t.titleSmall.at(12f, 600),
        bodyLarge = t.bodyLarge.at(12f),
        bodyMedium = t.bodyMedium.at(10.5f),
        bodySmall = t.bodySmall.at(10f),
        labelLarge = t.labelLarge.at(11f, 600),
        labelMedium = t.labelMedium.at(9f, 600),
        labelSmall = t.labelSmall.at(9f, 600),
    )
}
