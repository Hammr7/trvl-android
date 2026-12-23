package com.trvl.app.ui

import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Design tokens for trvl: Replayer's design system, rebranded. Graphite with one solid violet.
 * Rules: docs/ui.md.
 */
object Tokens {
    val background = Color(0xFF0B0C0E)
    val surface = Color(0xFF17191C)
    val surfaceHigh = Color(0xFF22252A)
    val outline = Color(0xFF30343A)
    /**
     * TV columns: one margin `railMarginTv` (s2) from the screen edge to the rail, from the rail to the content,
     * and from the content to the right edge. The rail column is just the margin plus the pill; no tint, no divider,
     * so what scrolls or sits behind it looks the same on both sides.
     */
    val railMarginTv get() = s3
    val railColumnTv get() = railMarginTv + 48.dp
    /** Where the content column starts: after the rail column and a margin, less the `s1` glow room the content adds itself. */
    val contentStartTv get() = railColumnTv + railMarginTv - s1
    /** Behind tabs with no backdrop: a faint violet glow from the top left, so the screen is never flat black. */
    val screenGlow = androidx.compose.ui.graphics.Brush.radialGradient(
        listOf(Color(0xFF6D5DF6).copy(alpha = 0.10f), Color.Transparent),
        center = androidx.compose.ui.geometry.Offset(0f, 0f), radius = 1600f,
    )

    /** Violet: selection and primary actions. White text on it is 4.62:1 (WCAG AA). */
    val accent = Color(0xFF6D5DF6)

    /** Lighter tint of the same violet: text on the dark background (headings, links, info). 9.9:1 on [background]. */
    val accent2 = Color(0xFFB8B0FA)

    /** Dark wash over artwork, behind thin overlays such as the progress bar on a poster. */
    val scrim = Color(0x99000000)

    /** Phone bottom bar (Material's is 80 dp). */
    val bottomBarHeight = 52.dp

    /** Pinned top bar (TV, wide screens): content scrolls under it. */
    val barBackground = Color(0x990B0C0E) // 60 %: Home's background shows through
    /** Every page's poster backdrop: monochrome in a light tone of [background]'s cool grey, barely there. Same as LG. */
    val backdropTint = Color(0xFFB9C0CC)
    const val BACKDROP_OPACITY = 0.015f
    /** TV interface scale: every dp and sp on TV is drawn this much smaller. Same as LG's Tv.scale. */
    const val TV_SCALE = 0.9f

    /** The wordmark: a simple solid mark in the accent's light tint (no gradient). */
    val logo = accent2

    val textPrimary = Color.White
    val textSecondary = Color(0xB3FFFFFF)
    val textMuted = Color(0x80FFFFFF)
    val danger = Color(0xFFFF5C5C)

    /** Risky settings (plain HTTP, no TLS), same as the LG app. */
    val warning = Color(0xFFFFC14D)

    val focusRing = Color.White
    val focusRingWidth = 3.dp
    /** Refresh motion (docs/ui.md): cards and rows slide to new places and fade in/out. */
    /** Focus must rest this long on a top-bar tab before it opens (OK opens it at once). */
    /** TV Home rows: how much of the card before the focused one shows at the left margin. */
    const val ROW_PEEK = 0.25f
    const val TAB_OPEN_DELAY_MS = 250L
    /** Rows of posters loaded below the visible ones in every grid, so scrolling meets them already decoded. */
    const val PREFETCH_ROWS = 2
    /** How long nothing may hold focus on a wide screen before it is parked on the rail. */
    const val FOCUS_RESCUE_MS = 500L
    /** Opacity at the top edge of a bar that content scrolls under; it fades to nothing at the bottom (`fadeBar`). */
    const val FADE_BAR_ALPHA = 0.85f
    /** The part at the bottom of a `fadeBar` where it fades. */
    val fadeBarFade get() = s4 + s1
    /** Cards per Home row loaded up front. */
    const val PREFETCH_HOME_CARDS = 12
    /** Width of the TV's files dialog: a file's line fits without the page behind disappearing. */
    const val FILES_DIALOG_SHARE = 0.9f
    /** A file being read: how long the band takes to cross its row, and how much of the row it covers. */
    const val READING_SWEEP_MS = 1_200
    const val READING_BAND_SHARE = 0.5f
    /** A file must hold focus this long before its link is resolved ahead of Play (Replayer's 1 s, shortened: the list is short). */
    /** Phone/tablet title page: the details (full synopsis) scroll past this share of the height, so the files keep the rest. */
    const val TITLE_HERO_MAX_SHARE = 0.6f
    const val PREFETCH_FOCUS_MS = 600L
    const val MOVE_MS = 350
    const val FADE_MS = 250
    const val FOCUS_SCALE = 1.06f

    /** Focused card in a Home row (TV): bigger, pinned at the row's left edge. */
    const val ROW_FOCUS_SCALE = 1.3f
    val focusGlow = Color(0x66FFFFFF)

    val s1 = 8.dp
    val s2 = 16.dp
    val s3 = 24.dp
    val s4 = 32.dp
    val radius = 12.dp

    /** TV overscan-safe margins (Android TV design guidance: 5 % of a 960×540 dp screen). */
    val overscanH = 48.dp
    val overscanV = 27.dp

    /** TV title page: poster width, above the title in the details column (LG: 280 px). */
    val titlePosterWidthTv = 156.dp

    /** TV title page: the fixed details column on the left. */
    val titleInfoWidthTv = 320.dp
    /** The title page's action buttons (Play, Files): one width, so they read as a list. */
    /** A file's line: the columns for its quality ("1080p") and its size ("124,3 GB"). */
    val fileQualityWidth = 56.dp
    val fileSizeWidth = 76.dp
    val fileStatusSize = 18.dp
    /** A file's row on a phone: its two lines and the 48 dp button, no more; the same once read, when the button goes. */
    val fileRowHeightPhone = 56.dp
    /** And its fill: the rail's, which lets a little of the artwork through. */
    val fileRowBackgroundPhone get() = railPillBackground
    val titleActionsWidthTv = 460.dp
    /** Tablet title page: widest the text column grows (a readable measure), poster at its right. */
    val titleColumnMaxWide = 640.dp

    /** TV grid: right margin and gap between posters. */
    val gridEdgeTv = 24.dp
    val gridGapTv = 12.dp

    /** Poster grid cell: 2:3 posters, as many columns as fit. TV: small enough for two full rows. */
    val posterMinWidth = 104.dp
    val posterMinWidthTv = 100.dp
    /** Movies/Series and "See all": smaller, nine to a row on a 960 dp TV, as LG. */
    val browseCellWidthTv = 88.dp

    /** Height of the list-chooser row above grids and of the top bar. */
    val toolbarHeight = 48.dp

    /** TV browse: fixed-height info panel for the focused title, so the grid never jumps. */
    val spotlightHeight = 100.dp

    /** TV Home background: the focused poster, blurred and dimmed so rows and text stay readable on it. */
    /** TV top bar: a floating pill of icons, translucent over Home's poster. */
    val pillBackground = Color(0x8C1A1C20)
    /** The TV rail's own pill: mostly opaque so the icons stay readable over whatever scrolls under the column. */
    val railPillBackground = Color(0xE01A1C20)
    /** Player info panel on a phone: the same mostly opaque fill, so text stays readable over a small, bright picture. */
    val infoPanelBackgroundPhone get() = railPillBackground
    val pillItem = 40.dp
    val pillIcon = 22.dp
    /** Touch screens: the Material 48 dp minimum target, a 24 dp icon. */
    val pillItemTouch = 48.dp
    val pillIconTouch = 24.dp
    /** The open tab's name under the pill hides after this long (the focused tab's stays). */
    const val TAB_LABEL_HIDE_MS = 5000L
    /** TV Home: the focused title's poster covers the screen; cropped to a 16:9 band in its upper part, where faces are. */
    val backdropPosterAlignment = androidx.compose.ui.BiasAlignment(0f, -0.4f)
    /** TV Home hero: the focused title above the rows, sized so one full row shows below it on a 540 dp TV. */
    val heroHeightTv = 222.dp
    /** TV Home hero title: 48 sp (displaySmall is 28) so it reads from the couch; two lines still fit [heroHeightTv] with the info line. */
    val heroTitleTv = 48.sp
    val heroTitleMinTv = 30.sp
    /** Title page: the clearlogo above the poster (never over its artwork), a fixed band so it doesn't crowd a short poster. */
    val titlePosterLogoHeight = 64.dp
    /** Shadows over artwork (docs/ui.md, Title page). Text drawn straight on a backdrop: a soft dark halo. */
    val textShadow = androidx.compose.ui.graphics.Shadow(Color.Black, blurRadius = 8f)
    /** A transparent logo ([logoShadow]): dark copies of its shape, each one step further down and right. */
    val logoShadowColor = Color.Black.copy(alpha = 0.3f)
    val logoShadowStep = 1.dp
    const val LOGO_SHADOW_COPIES = 3
    /** The title page's poster: its elevation over the backdrop. */
    val posterElevation = 16.dp
    /** Phone's title page: the text covers the whole backdrop, not its dark side as on wide screens, so all of it is dimmed. */
    const val TITLE_BACKDROP_DIM_PHONE = 0.5f
    /** Phone's title overview: this many lines until "More" opens the rest, so Play and the files stay near the top. */
    const val TITLE_OVERVIEW_LINES_PHONE = 3
    /** Player on a phone: the bottom controls (time, seek bar, buttons) an overlay such as the info panel keeps clear of. */
    val playerControlsClearPhone = 176.dp
    /** The same on its side, where they are one row. */
    val playerControlsClearSideways = 128.dp
    /** Player's side sheet on a phone: this much of the width, so the picture still shows beside it. */
    const val PLAYER_SHEET_SHARE_PHONE = 0.85f

    /** Extra room above the phone and TV info panel, so the title row stays readable. */
    val playerTitleClear = 24.dp
    const val backdropFadeMs = 500
}

@Composable
fun TrvlTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Tokens.accent,
            onPrimary = Color.White,
            secondary = Tokens.accent2,
            // Chips and nav indicators: selection uses the accent.
            secondaryContainer = Tokens.accent,
            onSecondaryContainer = Color.White,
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
