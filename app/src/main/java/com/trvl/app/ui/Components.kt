package com.trvl.app.ui

import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.size
import kotlin.math.roundToInt
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Row
import com.trvl.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.ui.layout.onSizeChanged
import coil3.request.crossfade

/**
 * Card focus for D-pad: white ring, slight zoom and mint glow, readable from
 * the sofa on any artwork. Touch just clicks.
 */
@Composable
fun Modifier.focusCard(onClick: () -> Unit, focusRequester: FocusRequester? = null, zoom: Boolean = true, onLongClick: (() -> Unit)? = null): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val scale = animateFloatAsState(if (focused && zoom) Tokens.FOCUS_SCALE else 1f, label = "focus")
    val shape = RoundedCornerShape(Tokens.radius)
    return this
        .let { if (focusRequester != null) it.focusRequester(focusRequester) else it }
        // In the draw phase: the zoom animates without recomposing the card.
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .then(if (focused) Modifier.shadow(16.dp, shape, ambientColor = Tokens.focusGlow, spotColor = Tokens.focusGlow) else Modifier)
        .clip(shape)
        .then(if (focused) Modifier.border(Tokens.focusRingWidth, Tokens.focusRing, shape) else Modifier)
        // Long press on touch, long OK on the remote.
        .combinedClickable(interactionSource = source, indication = null, onLongClick = onLongClick, onClick = onClick)
}

@Composable
/**
 * [progress] (0–1) draws a thin bar along the bottom of the artwork: how far in a started title is.
 * [rowZoom]: in a Home row the whole card, caption included, zooms by [Tokens.ROW_FOCUS_SCALE] from its
 * left edge (the row pins the focused card there), pushing the next cards aside.
 */
fun PosterCard(title: String, subtitle: String?, poster: String?, onClick: () -> Unit, modifier: Modifier = Modifier, focusRequester: FocusRequester? = null, onFocused: () -> Unit = {}, progress: Float? = null, progressLabel: String? = null, rowZoom: Boolean = false, caption: Boolean = true, onLongClick: (() -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    val scale = animateFloatAsState(if (rowZoom && focused) Tokens.ROW_FOCUS_SCALE else 1f, label = "rowZoom")
    val slot = remember { SlotBounds() }
    val rowActive = LocalRowActive.current
    Column(
        Modifier
            .onFocusChanged { focused = it.hasFocus; if (it.hasFocus) onFocused() }
            .then(
                // As tall as the zoomed card while its row has focus (LocalRowActive), so the title above
                // doesn't move between cards; inactive rows stay compact. As wide as it only while focused,
                // so the next cards move aside instead of being covered. The width changes once per focus
                // move (no relayout per animation frame); the zoom itself animates in the draw phase.
                // Scrolling targets the card's slot, not its zooming layer: the layer moves the card's bounds
                // while it animates, and the scroll followed them, bumping Home up and back on every move.
                if (rowZoom) Modifier.zIndex(if (focused) 1f else 0f).onSizeChanged { slot.size = it }.bringIntoViewResponder(slot).layout { measurable, constraints ->
                    val p = measurable.measure(constraints)
                    // Read here, in layout: a row gaining or losing focus re-lays its cards, never recomposes them.
                    val height = (p.height * if (rowActive.value) Tokens.ROW_FOCUS_SCALE else 1f).roundToInt()
                    layout(if (focused) (p.width * Tokens.ROW_FOCUS_SCALE).roundToInt() else p.width, height) {
                        p.placeWithLayer(0, (height - p.height) / 2) { scaleX = scale.value; scaleY = scale.value; transformOrigin = TransformOrigin(0f, 0.5f) }
                    }
                } else Modifier,
            )
            // Inside the zoom layout: an outer width (the row's card width) would clamp the wider size it
            // reports, so the next cards stayed put and the zoomed card covered them.
            .then(modifier),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .focusCard(onClick, focusRequester, zoom = !rowZoom, onLongClick = onLongClick),
        ) {
            // Placeholder until the poster has loaded, and for titles with none: a soft gradient with the
            // title, like a plain cover. Dropped once the poster shows: drawn under it, it doubled the GPU
            // work of every card on Home for pixels nobody sees.
            var loaded by remember(poster) { mutableStateOf(false) }
            if (!loaded) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Tokens.surfaceHigh, Tokens.surface)))) {
                Text(
                    title, Modifier.align(Alignment.Center).padding(Tokens.s1), textAlign = TextAlign.Center,
                    color = Tokens.textMuted, maxLines = 4, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                )
            }
            if (poster != null) {
                AsyncImage(
                    // Short fade instead of a hard pop-in (docs/ui.md).
                    model = androidx.compose.ui.platform.LocalContext.current.let { c -> remember(poster) { coil3.request.ImageRequest.Builder(c).data(poster).crossfade(true).build() } },
                    contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                    // Success comes as the fade starts: the poster fades in over the card background.
                    onSuccess = { loaded = true })
            }
            if (progressLabel != null) {
                // Where playback stopped, on the poster above the bar: the line under the card is too
                // narrow for "S14E590 · 04:29".
                Text(
                    progressLabel, style = MaterialTheme.typography.labelSmall, color = Tokens.textPrimary,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = if (progress != null) 17.dp else 10.dp)
                        .background(Tokens.scrim, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (progress != null) {
                // Inset from the poster's rounded corners, light track on a dark shadow so it reads on any artwork.
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Tokens.scrim))).padding(start = 8.dp, end = 8.dp, bottom = 6.dp, top = 14.dp)) {
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.35f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0.04f, 1f)).background(Tokens.accent))
                    }
                }
            }
        }
        // Each line has a fixed height: titles in other scripts (Japanese, emoji…) fall back to taller fonts,
        // and a row is as tall as its tallest built card, so scrolling one in would bump everything below.
        // [caption] off where the screen already shows the focused title's details (the TV browse grid).
        if (!caption) return@Column
        val density = androidx.compose.ui.platform.LocalDensity.current
        val titleStyle = MaterialTheme.typography.bodyMedium
        val subtitleStyle = MaterialTheme.typography.bodySmall
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = titleStyle,
            modifier = Modifier.padding(top = Tokens.s1).height(with(density) { titleStyle.lineHeight.toDp() }))
        // Always takes its line, even empty: a row is as tall as its tallest built card, so a card without a
        // year scrolling in or out would resize the row and bump everything below it.
        Text(subtitle ?: "", maxLines = 1, color = Tokens.textMuted, style = subtitleStyle,
            modifier = Modifier.height(with(density) { subtitleStyle.lineHeight.toDp() }))
    }
}

@Composable
fun LoadingView(message: String? = null) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = Tokens.accent)
        if (message != null) {
            Spacer(Modifier.height(Tokens.s2))
            Text(message, color = Tokens.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = Tokens.s4))
        }
    }
}

/** [onFiles]: a second button, to pick another file of the title. [autofocus] off inside a top-bar tab: grabbing focus there pulls it out of the bar as the user moves along it. */
@Composable
fun ErrorView(title: String, error: String, actionLabel: String = stringResource(R.string.retry), autofocus: Boolean = true, boxed: Boolean = false, onFiles: (() -> Unit)? = null, onRetry: (() -> Unit)?) {
    val retry = remember { FocusRequester() }
    val box = if (!boxed) Modifier else Modifier.widthIn(max = Tokens.titleColumnMaxWide)
        .background(Tokens.surface, RoundedCornerShape(Tokens.radius)).padding(Tokens.s3)
    Box(Modifier.fillMaxSize().padding(Tokens.s4), contentAlignment = Alignment.Center) {
        Column(box, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(Tokens.s1))
            Text(error, color = Tokens.textSecondary, textAlign = TextAlign.Center)
            if (onRetry != null) {
                Spacer(Modifier.height(Tokens.s3))
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) {
                    TvButton(onClick = onRetry, modifier = Modifier.focusRequester(retry)) { Text(actionLabel) }
                    if (onFiles != null) TvOutlinedButton(onClick = onFiles) { Text(stringResource(R.string.all_files)) }
                }
                if (autofocus) LaunchedEffect(Unit) { runCatching { retry.requestFocus() } }
            }
        }
    }
}

@Composable
fun EmptyView(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // Same side margin and centring as LoadingView/ErrorView, so a long message never runs to the screen edge.
        Text(message, color = Tokens.textMuted, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = Tokens.s4))
    }
}

/** "trvl", the simple wordmark. */
@Composable
fun Wordmark(modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleMedium) {
    Text(
        "trvl",
        modifier = modifier,
        maxLines = 1,
        softWrap = false,
        style = style.copy(color = Tokens.logo, fontWeight = FontWeight.Black, letterSpacing = androidx.compose.ui.unit.TextUnit(0.5f, androidx.compose.ui.unit.TextUnitType.Sp)),
    )
}

/** Section title, as on LG: large title, muted subtitle, optional action on the right. */
@Composable
fun SectionHeader(title: String, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(bottom = Tokens.s2), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            if (subtitle != null) Text(subtitle, color = Tokens.textSecondary, style = MaterialTheme.typography.bodyMedium)
        }
        trailing?.invoke()
    }
}

/**
 * Focus ring for controls (rail items, chips, buttons): the Material focus
 * tint is too faint from the sofa. No zoom, so layouts don't shift.
 */
@Composable
fun Modifier.focusRing(shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(50)): Modifier {
    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
    return onFocusChanged { focused = it.hasFocus }
        .then(if (focused) Modifier.border(Tokens.focusRingWidth, Tokens.focusRing, shape) else Modifier)
}

/**
 * The app's one choice chip (lists, seasons, marks, settings options). One state at a time, like the
 * top-bar tabs: focused = white with black text; selected = accent fill; otherwise an outline.
 * [overArt]: it sits on a backdrop, so its label gets [Tokens.textShadow] while the chip has no fill.
 */
@Composable
fun SelectChip(
    label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null, overArt: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(8.dp)
    val fg = when {
        focused -> Color.Black
        selected -> Color.White
        else -> Tokens.textSecondary
    }
    Row(
        modifier
            .height(32.dp)
            .background(if (focused) Tokens.focusRing else if (selected) Tokens.accent else Color.Transparent, shape)
            .then(if (!focused && !selected) Modifier.border(1.dp, Tokens.outline, shape) else Modifier)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = Tokens.s1 + Tokens.s1 / 2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.s1 / 2),
    ) {
        // Focus paints every chip the same: the tick is what still says it is on.
        if (selected) androidx.compose.material3.Icon(Icons.Rounded.Check, null, tint = fg, modifier = Modifier.size(18.dp))
        if (icon != null) androidx.compose.material3.Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
        Text(label, color = fg, style = MaterialTheme.typography.labelLarge.copy(shadow = Tokens.textShadow.takeIf { overArt && !focused && !selected }))
    }
}

/**
 * True while the last input was a key, false after a touch (Android's touch mode). In touch mode no button or card can
 * hold focus and every request for it fails, so what needs focus asks again once this turns true.
 */
@Composable
fun keyInput(): Boolean =
    androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Keyboard

/** Asks for focus once [ready] becomes true (content loaded), and again when keys take over from touch ([keyInput]). */
@Composable
fun FocusOnce(requester: FocusRequester, ready: Boolean) {
    val keys = keyInput()
    LaunchedEffect(ready, keys) { if (ready && keys) runCatching { requester.requestFocus() } }
}

/** Focusable focus target for a list row: button-like inversion is for buttons; rows use the card ring. */
@Composable
// Full-width rows don't zoom: they would overflow the screen edges.
fun Modifier.focusRow(onClick: () -> Unit, focusRequester: FocusRequester? = null): Modifier =
    focusCard(onClick, focusRequester, zoom = false).background(Tokens.surface).padding(Tokens.s2)


/** A release's languages, as a [Tag]: flag emoji, the app's own flags (ca, eu, gl), else the code. */
@Composable
fun LanguageTag(badges: List<LanguageBadge>) {
    Row(
        Modifier.background(Tokens.surfaceHigh, RoundedCornerShape(6.dp)).padding(horizontal = Tokens.s1, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(Tokens.s1 / 2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        badges.forEach { b ->
            val own = when (b.own) {
                "ca" -> com.trvl.app.R.drawable.flag_ca
                "eu" -> com.trvl.app.R.drawable.flag_eu
                "gl" -> com.trvl.app.R.drawable.flag_gl
                else -> null
            }
            when {
                own != null -> androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(own), b.code,
                    Modifier.height(with(androidx.compose.ui.platform.LocalDensity.current) { MaterialTheme.typography.labelMedium.fontSize.toDp() }),
                )
                b.emoji != null -> Text(b.emoji, style = MaterialTheme.typography.labelMedium)
                else -> Text(b.code, color = Tokens.textSecondary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Small rounded label: year, counts, latest episode. */
@Composable
fun Tag(text: String, color: androidx.compose.ui.graphics.Color = Tokens.surfaceHigh, textColor: androidx.compose.ui.graphics.Color = Tokens.textSecondary) {
    Text(
        text,
        color = textColor,
        style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false,
        modifier = Modifier.background(color, RoundedCornerShape(6.dp)).padding(horizontal = Tokens.s1, vertical = 2.dp),
    )
}

/**
 * Text field that opens the on-screen keyboard only when chosen. With a
 * D-pad, focus stops on the field without opening the keyboard; OK opens it.
 * Touch is unchanged: a tap focuses the field and opens the keyboard.
 */
@Composable
fun TextInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    /** Open the keyboard as soon as the field appears (Search), instead of waiting for OK. */
    autoOpen: Boolean = false,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    /** Each increase opens the keyboard on this field, wherever focus is (Search's top-bar button). */
    openRequests: Int = 0,
) {
    val dpad = keyInput()
    val field = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(openRequests) {
        if (!autoOpen && openRequests == 0) return@LaunchedEffect
        editing = true
        kotlinx.coroutines.android.awaitFrame() // canFocus follows editing on the next frame
        runCatching { field.requestFocus() }
        keyboard?.show()
    }
    Box(
        modifier
            .focusRing(RoundedCornerShape(Tokens.radius))
            .clickable(enabled = dpad && !editing, indication = null, interactionSource = null) {
                editing = true
                field.requestFocus()
            },
    ) {
        // Filled, no indicator line: the focus ring is the field's only border (an outlined field inside the
        // ring read as two boxes, with the label cutting into the inner one).
        androidx.compose.material3.TextField(
            value, onValueChange, label = { Text(label) }, singleLine = true,
            leadingIcon = leadingIcon?.let { { androidx.compose.material3.Icon(it, null, tint = Tokens.textSecondary) } },
            shape = RoundedCornerShape(Tokens.radius),
            colors = androidx.compose.material3.TextFieldDefaults.colors(
                focusedContainerColor = Tokens.surfaceHigh, unfocusedContainerColor = Tokens.surface,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                focusedLabelColor = Tokens.textSecondary, unfocusedLabelColor = Tokens.textSecondary,
                cursorColor = Tokens.accent2,
            ),
            keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, visualTransformation = visualTransformation,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(field)
                .focusProperties { canFocus = !dpad || editing }
                .onFocusChanged { if (!it.isFocused) editing = false }
                // A single-line field keeps Up/Down for its cursor, which left a remote stuck in it.
                .onPreviewKeyEvent { e ->
                    val direction = when (e.key) {
                        androidx.compose.ui.input.key.Key.DirectionDown -> androidx.compose.ui.focus.FocusDirection.Down
                        androidx.compose.ui.input.key.Key.DirectionUp -> androidx.compose.ui.focus.FocusDirection.Up
                        else -> null
                    }
                    if (!dpad || direction == null) false
                    else (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown).also { if (it) focusManager.moveFocus(direction) }
                },
        )
    }
}


/**
 * How list and grid items change when a refresh reorders, adds or removes them: they slide to their new
 * place and fade in or out, instead of jumping. Items need stable keys.
 */
fun androidx.compose.foundation.lazy.LazyItemScope.refreshMotion(): Modifier = Modifier.animateItem(
    // New items appear at once: a fade-in from 0 leaves rows blank while frames are slow (cold start).
    fadeInSpec = null,
    placementSpec = androidx.compose.animation.core.tween(Tokens.MOVE_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing),
    fadeOutSpec = androidx.compose.animation.core.tween(Tokens.FADE_MS),
)

fun androidx.compose.foundation.lazy.grid.LazyGridItemScope.refreshMotion(): Modifier = Modifier.animateItem(
    // New items appear at once: a fade-in from 0 leaves rows blank while frames are slow (cold start).
    fadeInSpec = null,
    placementSpec = androidx.compose.animation.core.tween(Tokens.MOVE_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing),
    fadeOutSpec = androidx.compose.animation.core.tween(Tokens.FADE_MS),
)

/**
 * App buttons: the chip focus style (docs/ui.md), white fill and black content when focused, instead of
 * Material's ring. [TvButton] is the filled (primary) one, [TvOutlinedButton] the secondary one, [TvTextButton] the tertiary one.
 */
/**
 * A bar that content scrolls under: the page colour, semi-translucent at the top edge and fading to clear at the bottom,
 * so posters pass beneath it gradually instead of being cut by a hard edge. Put it on the bar, make the bar overlay
 * the scrolling area, and give that area a top inset of the bar's own height (docs/ui.md, "Fade bars").
 */
fun Modifier.fadeBar(): Modifier = drawWithCache {
    // The fade has its own height, whatever the bar's: a tall bar (Search with its filters) stays solid behind all it holds.
    val solid = (1f - Tokens.fadeBarFade.toPx() / size.height).coerceAtLeast(0.55f)
    val brush = androidx.compose.ui.graphics.Brush.verticalGradient(
        0f to Tokens.background.copy(alpha = Tokens.FADE_BAR_ALPHA),
        solid to Tokens.background.copy(alpha = Tokens.FADE_BAR_ALPHA),
        solid + (1f - solid) * 0.55f to Tokens.background.copy(alpha = Tokens.FADE_BAR_ALPHA * 0.45f),
        1f to androidx.compose.ui.graphics.Color.Transparent,
    )
    onDrawBehind { drawRect(brush) }
}

/**
 * Scrolls to this when it appears (or [key] changes): what a tap opens or answers further down would go unnoticed. On
 * a phone, clear of the pill the page scrolls under. [below]: what follows it that should also show.
 */
@Composable
fun Modifier.showItself(key: Any? = Unit, below: androidx.compose.ui.unit.Dp = 0.dp): Modifier {
    val view = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val extra = with(androidx.compose.ui.platform.LocalDensity.current) { (below + if (isPhone()) Tokens.bottomBarHeight + Tokens.s4 + LocalNavInset.current else 0.dp).toPx() }
    LaunchedEffect(key) {
        androidx.compose.runtime.withFrameNanos { }
        view.bringIntoView(androidx.compose.ui.geometry.Rect(0f, 0f, size.width.toFloat(), size.height + extra))
    }
    return this.onSizeChanged { size = it }.bringIntoViewRequester(view)
}

/** [fadeBar] turned over, for a bar at the bottom edge. */
fun Modifier.fadeBarBottom(): Modifier = background(
    androidx.compose.ui.graphics.Brush.verticalGradient(
        0f to androidx.compose.ui.graphics.Color.Transparent,
        0.35f to Tokens.background.copy(alpha = Tokens.FADE_BAR_ALPHA * 0.85f),
        1f to Tokens.background.copy(alpha = Tokens.FADE_BAR_ALPHA),
    ),
)

@Composable
fun TvButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    androidx.compose.material3.Button(
        onClick, modifier, enabled,
        colors = if (focused) androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Tokens.focusRing, contentColor = Color.Black)
            else androidx.compose.material3.ButtonDefaults.buttonColors(),
        interactionSource = source, content = content,
    )
}

@Composable
fun TvOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    androidx.compose.material3.OutlinedButton(
        onClick, modifier, enabled,
        colors = if (focused) androidx.compose.material3.ButtonDefaults.outlinedButtonColors(containerColor = Tokens.focusRing, contentColor = Color.Black)
            else androidx.compose.material3.ButtonDefaults.outlinedButtonColors(),
        border = if (focused) null else androidx.compose.material3.ButtonDefaults.outlinedButtonBorder(enabled),
        interactionSource = source, content = content,
    )
}

/**
 * The tertiary one: bare text and icon until focused, then the same filled pill as the others.
 * [overArt]: it sits on a backdrop, so its bare text gets [Tokens.textShadow].
 */
@Composable
fun TvTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, overArt: Boolean = false, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    androidx.compose.material3.TextButton(
        onClick, modifier, enabled,
        colors = if (focused) androidx.compose.material3.ButtonDefaults.textButtonColors(containerColor = Tokens.focusRing, contentColor = Color.Black)
            else androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = Tokens.textPrimary),
        interactionSource = source,
    ) {
        androidx.compose.material3.ProvideTextStyle(androidx.compose.ui.text.TextStyle(shadow = Tokens.textShadow.takeIf { overArt && !focused })) { content() }
    }
}

/**
 * A shadow that follows the drawn shape of a transparent image, on every API level (blur needs 31): the content
 * itself, tinted dark, drawn a few times underneath. Put it last, after any padding.
 */
fun Modifier.logoShadow(): Modifier = drawWithCache {
    val paint = androidx.compose.ui.graphics.Paint().apply { colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Tokens.logoShadowColor) }
    val bounds = androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset.Zero, size)
    val step = Tokens.logoShadowStep.toPx()
    onDrawWithContent {
        for (i in Tokens.LOGO_SHADOW_COPIES downTo 1) translate(step * i, step * i) {
            drawContext.canvas.saveLayer(bounds, paint)
            this@onDrawWithContent.drawContent()
            drawContext.canvas.restore()
        }
        drawContent()
    }
}

/** Whether the Home row around a card has focus: only that row reserves room for the focus zoom. */
val LocalRowActive = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<Boolean>> { androidx.compose.runtime.mutableStateOf(true) }

/** Answers a child's bring-into-view request with this node's whole, unscaled bounds. */
private class SlotBounds : androidx.compose.foundation.relocation.BringIntoViewResponder {
    var size = androidx.compose.ui.unit.IntSize.Zero
    override fun calculateRectForParent(localRect: androidx.compose.ui.geometry.Rect) =
        androidx.compose.ui.geometry.Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
    override suspend fun bringChildIntoView(localRect: () -> androidx.compose.ui.geometry.Rect?) = Unit
}

/** A poster filling the screen behind the page: luminance only, in [Tokens.backdropTint], at [Tokens.BACKDROP_OPACITY]. */
@Composable
fun Backdrop(url: String?) {
    val mono = remember {
        val t = Tokens.backdropTint
        androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
            0.2126f * t.red, 0.7152f * t.red, 0.0722f * t.red, 0f, 0f,
            0.2126f * t.green, 0.7152f * t.green, 0.0722f * t.green, 0f, 0f,
            0.2126f * t.blue, 0.7152f * t.blue, 0.0722f * t.blue, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )))
    }
    androidx.compose.animation.Crossfade(url, androidx.compose.ui.Modifier.fillMaxSize(), androidx.compose.animation.core.tween(600), label = "backdrop") { u ->
        if (u != null) AsyncImage(u, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = Tokens.BACKDROP_OPACITY, colorFilter = mono)
    }
}

/** The one backdrop treatment (Home and title page): side scrim behind the text, bottom ramp into the background, never fully opaque. */
fun backdropSideBrush() = androidx.compose.ui.graphics.Brush.horizontalGradient(
    0f to Tokens.background.copy(alpha = 0.6f),
    0.45f to Tokens.background.copy(alpha = 0.3f),
    0.7f to androidx.compose.ui.graphics.Color.Transparent,
)

fun backdropBottomBrush() = androidx.compose.ui.graphics.Brush.verticalGradient(
    0.47f to androidx.compose.ui.graphics.Color.Transparent,
    0.65f to Tokens.background.copy(alpha = 0.25f),
    0.83f to Tokens.background.copy(alpha = 0.65f),
    1f to Tokens.background.copy(alpha = 0.88f),
)
