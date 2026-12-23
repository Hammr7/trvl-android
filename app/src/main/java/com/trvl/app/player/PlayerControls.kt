package com.trvl.app.player

import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.ClosedCaptionOff
import androidx.compose.material.icons.rounded.Expand
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.trvl.app.R
import com.trvl.app.catalog.SourceInfo
import com.trvl.app.ui.Specs
import com.trvl.app.ui.Tokens
import kotlinx.coroutines.delay
import java.util.Locale

internal const val SEEK_STEP_MS = 10_000L
private const val SCRUB_HELD_MS = 30_000L
private const val HIDE_AFTER_MS = 5_000L
private const val LABEL_AFTER_TAP_MS = 2_000L
private val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.5f, 0.75f)

/** One entry of the audio or subtitle menu; a null group means "Off". */
private class TrackChoice(val label: String, val group: Tracks.Group?, val index: Int, val selected: Boolean, val supported: Boolean = true, val note: String? = null) {
    /** The id saved per release: for MKV the file's TrackNumber, as the LG app reads it. */
    fun trackId(): String? = group?.getTrackFormat(index)?.id

    /** What the next episodes are matched by. Files often say "forced" only in the track's name. */
    fun traits(): com.trvl.app.data.TrackTraits? = group?.getTrackFormat(index)?.let { f ->
        val label = f.label?.takeIf { it.isNotBlank() }
        val forced = f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || label?.contains(FORCED_LABEL) == true
        com.trvl.app.data.TrackTraits(f.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }, label, forced)
    }
}

/** Same language (Spain's and Latin American Spanish are two), and a commentary only stands for a commentary. */
private fun TrackChoice.sameSpeech(o: TrackChoice): Boolean {
    val (a, b) = traits()!! to o.traits()!!
    return SourceInfo.trackLanguage(a.language, a.label) == SourceInfo.trackLanguage(b.language, b.label) && a.commentary() == b.commentary()
}

private val FORCED_LABEL = Regex("forced|forzad", RegexOption.IGNORE_CASE)

private enum class Menu { AUDIO, SUBTITLES, STYLE }

/** Where Back goes from here: the style is opened from the subtitles. */
private val Menu.up get() = if (this == Menu.STYLE) Menu.SUBTITLES else null

/**
 * Player controls, the same layout and remote behaviour as the LG app's: title on a top scrim; seek
 * bar and one button row on a bottom scrim. Hidden: OK plays/pauses, Left/Right open the bar (no jump), any
 * other D-pad key shows the bar. Shown: Up goes to the seek bar, where Left/Right scrub (10 s a press,
 * 30 s held) and OK or a pause seeks. Back closes a menu, then hides the bar, then leaves.
 * Touch: tap shows or hides; the bar is dragged or tapped to seek; the back gesture closes an open menu.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerControls(
    player: Player,
    title: String,
    showInfo: Boolean,
    onToggleInfo: () -> Unit,
    onVisibleChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    /** Fit / zoom / cinema / stretch: the button cycles them. */
    fit: VideoFit,
    onCycleResize: () -> Unit,
    /** Volume boost: on above 100 %, labelled with its level or why it can't act (passthrough audio); the button cycles the levels. */
    boosted: Boolean = false,
    boostLabel: String = "",
    boostAvailable: Boolean = false,
    onCycleBoost: () -> Unit = {},
    /** Whether audio is decoded in the app whatever the device offers, switched from the audio menu; null hides it. */
    softwareAudio: Boolean? = null,
    onSoftwareAudio: (Boolean) -> Unit = {},
    /** The audio and subtitles last picked for this release, restored once tracks are known. */
    savedTracks: com.trvl.app.data.TrackPick? = null,
    /** The series' last choice, for what [savedTracks] doesn't say. */
    seriesTracks: com.trvl.app.data.SeriesTracks? = null,
    /** What plays where neither of those says. */
    defaults: TrackDefaults = TrackDefaults(),
    /** Exactly one id per call ("off" for no subtitles); traits are null for "off". */
    onTracksPicked: (audio: String?, subtitle: String?, traits: com.trvl.app.data.TrackTraits?) -> Unit = { _, _, _ -> },
    /** The info panel, drawn over the controls and under the side sheets. */
    info: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {},
    /** Subtitle delay in ms (> 0 shows them later), set from the subtitles menu. */
    subtitleDelayMs: Int = 0,
    onSubtitleDelay: (Int) -> Unit = {},
    /** A line under an audio track: how this device outputs it, or why it can't. */
    audioNote: (format: androidx.media3.common.Format, supported: Boolean, selected: Boolean) -> String? = { _, _, _ -> null },
    /** Whether a track would go out untouched (bitstream) rather than be decoded on this device. */
    bitstreams: (androidx.media3.common.Format) -> Boolean = { false },
) {
    var visible by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) } // bumped on each key: restarts the hide timer
    var playing by remember { mutableStateOf(player.isPlaying) }
    var tracks by remember { mutableStateOf(player.currentTracks) }
    var speed by remember { mutableStateOf(player.playbackParameters.speed) }
    var position by remember { mutableLongStateOf(player.currentPosition) }
    var buffered by remember { mutableLongStateOf(player.bufferedPosition) }
    var duration by remember { mutableLongStateOf(0L) }
    var scrubTo by remember { mutableStateOf<Long?>(null) }
    var menu by remember { mutableStateOf<Menu?>(null) }
    // A phone held upright has no room for every button in one row.
    val upright = !com.trvl.app.ui.isTv() && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
    val playFocus = remember { FocusRequester() }
    val barFocus = remember { FocusRequester() }
    var barFocused by remember { mutableStateOf(false) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onTracksChanged(t: Tracks) { tracks = t }
            override fun onPlaybackParametersChanged(p: androidx.media3.common.PlaybackParameters) { speed = p.speed }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    var restored by remember { mutableStateOf(false) }
    // Until subtitles are picked by hand, they follow the audio.
    var subtitlesPicked by remember { mutableStateOf(savedTracks?.subtitle != null || seriesTracks?.subtitleOff == true) }
    fun followAudio(audio: TrackChoice?) {
        val audios = audioChoices(tracks)
        val language = audios.indexOfFirst { it.trackId() == audio?.trackId() }.takeIf { it >= 0 }?.let { spoken(audios.map { a -> a.traits()!! })[it] }
        val subs = subtitleChoices(tracks, offLabel = "", forced = "")
        val real = subs.filter { it.group != null }
        val pick = defaultSubtitle(language, real.map { it.traits()!! }, defaults)?.let { real[it] } ?: subs.firstOrNull { it.group == null }
        pick?.let { select(player, C.TRACK_TYPE_TEXT, it) }
    }
    LaunchedEffect(tracks) {
        if (restored || tracks.groups.isEmpty()) return@LaunchedEffect
        restored = true
        val audios = audioChoices(tracks)
        val subs = subtitleChoices(tracks, offLabel = "", forced = "")
        val savedAudio = savedTracks?.audio?.let { id -> audios.firstOrNull { it.trackId() == id } }
        val audio = if (savedAudio != null) savedAudio
        else {
            val playable = audios.filter { c -> c.supported }
            val series = seriesTracks?.audio?.let { alike(it, playable) }
            val start = series ?: defaultAudio(playable.map { it.traits()!! }, subs.mapNotNull { it.traits() }, defaults)?.let { playable[it] } ?: audios.firstOrNull { it.selected }
            // The very track picked before stays as picked; another in its language may still give way to a bitstream.
            val exact = series != null && series.traits()?.label == seriesTracks.audio.label
            if (exact) series else start?.let { preferBitstream(audios, it, bitstreams) ?: it }
        }
        audio?.let { select(player, C.TRACK_TYPE_AUDIO, it) }
        val off = savedTracks?.subtitle == "off" || (savedTracks?.subtitle == null && seriesTracks?.subtitleOff == true)
        val sub = when {
            off -> subs.firstOrNull { it.group == null }
            savedTracks?.subtitle != null -> subs.firstOrNull { it.trackId() == savedTracks.subtitle }
            else -> seriesTracks?.subtitle?.let { alike(it, subs) }
        }
        if (sub != null) {
            subtitlesPicked = true
            select(player, C.TRACK_TYPE_TEXT, sub)
        } else followAudio(audio)
    }
    // Only while shown: hidden, the time and bar would recompose four times a second for nothing.
    LaunchedEffect(player, visible) {
        while (true) {
            if (!visible) { duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L; delay(250); continue }
            position = player.currentPosition
            buffered = player.bufferedPosition
            duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            delay(250)
        }
    }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(visible) {
        onVisibleChange(visible)
        // Hidden buttons stay composed: drop focus so the next key starts again from Play.
        if (!visible) focusManager.clearFocus()
    }
    // Hide after a while without keys, unless paused or a menu is open.
    LaunchedEffect(visible, touched, playing, menu) {
        if (visible && playing && menu == null) {
            delay(HIDE_AFTER_MS)
            visible = false
        }
    }
    // Scrubbing seeks once the presses stop.
    LaunchedEffect(scrubTo) {
        val target = scrubTo ?: return@LaunchedEffect
        delay(700)
        player.seekTo(target)
        scrubTo = null
    }
    // After a frame, so the shown buttons are attached before they take focus.
    LaunchedEffect(visible) {
        androidx.compose.runtime.withFrameNanos { }
        if (visible) runCatching { playFocus.requestFocus() }
    }
    val subtitlesFocus = remember { FocusRequester() }
    val audioFocus = remember { FocusRequester() }
    // A closed menu hands focus back to the button that opened it.
    var lastMenu by remember { mutableStateOf<Menu?>(null) }
    LaunchedEffect(menu) {
        if (menu != null) { lastMenu = menu; return@LaunchedEffect }
        val opener = lastMenu ?: return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        runCatching { (if (opener == Menu.AUDIO) audioFocus else subtitlesFocus).requestFocus() }
    }

    fun show() { visible = true; touched++ }
    fun togglePlay() { if (player.isPlaying) player.pause() else player.play() }
    fun seekBy(ms: Long) {
        val end = duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.seekTo((player.currentPosition + ms).coerceIn(0, end))
    }
    fun scrub(ms: Long) {
        if (duration <= 0) return
        scrubTo = ((scrubTo ?: position) + ms).coerceIn(0, duration)
    }

    val audio = audioChoices(tracks, audioNote)
    val forced = stringResource(R.string.forced)
    val subtitles = remember(tracks, forced) { subtitleChoices(tracks, offLabel = null, forced = forced) }
    val subtitlesOn = subtitles.any { it.selected }

    var anyFocused by remember { mutableStateOf(false) }

    // Keys come from the activity before the focus system sees them (PlayerKeys), so the remote
    // works even when focus is lost, e.g. right after the resume dialog closes. Only keys meant
    // for the focused button (Left/Right between buttons, OK) are left to Compose.
    fun onKey(e: android.view.KeyEvent): Boolean {
        // Only the keys the player acts on: volume, mute and the rest go on to the system.
        if (e.keyCode !in PLAYER_KEYS) return false
        // A media key's release is taken too: left unhandled, the window would pass it on to the MediaSession.
        if (e.action != android.view.KeyEvent.ACTION_DOWN) return e.keyCode in MEDIA_KEYS
        val repeat = e.repeatCount > 0
        touched++
        when (e.keyCode) {
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePlay(); show(); return true }
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); show(); return true }
            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.pause(); show(); return true }
            android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(SEEK_STEP_MS); show(); return true }
            android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-SEEK_STEP_MS); show(); return true }
            android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent.KEYCODE_ESCAPE -> {
                when {
                    menu != null -> menu = menu?.up
                    visible -> visible = false
                    else -> onBack()
                }
                return true
            }
        }
        val ok = e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
            e.keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
        if (menu != null) return false
        if (!visible) {
            if (ok) togglePlay()
            show()
            // Left/Right only open the bar, without jumping: a jump freezes the picture while it decodes
            // (~350 ms on the Streamer).
            return true
        }
        if (!anyFocused) {
            runCatching { playFocus.requestFocus() }
            return true
        }
        if (barFocused) {
            when {
                e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT -> scrub(-(if (repeat) SCRUB_HELD_MS else SEEK_STEP_MS))
                e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> scrub(if (repeat) SCRUB_HELD_MS else SEEK_STEP_MS)
                ok -> scrubTo?.let { player.seekTo(it); scrubTo = null }
                e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> runCatching { playFocus.requestFocus() }
            }
            return e.keyCode != android.view.KeyEvent.KEYCODE_UNKNOWN
        }
        return when (e.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_UP -> { if (duration > 0) runCatching { barFocus.requestFocus() }; true }
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> true
            else -> false
        }
    }
    DisposableEffect(Unit) {
        PlayerKeys.handler = ::onKey
        onDispose { PlayerKeys.handler = null }
    }
    // The back gesture (predictive back, Android 16+) never reaches onKey as a key: an open menu closes first.
    androidx.activity.compose.BackHandler(enabled = menu != null) { menu = menu?.up }

    Box(
        Modifier
            .fillMaxSize()
            // Touch: tap to show or hide. Not a focus target, so the remote never lands here.
            .focusProperties { canFocus = false }
            .clickable(remember { MutableInteractionSource() }, indication = null) { if (visible) visible = false else show() },
    ) {
        // Built once and faded, never removed: composing the whole bar on every show cost the first frames
        // 20-33 ms on the Streamer, a visible hitch over the moving picture.
        val side = playerSideInset()
        val transport: @Composable () -> Unit = {
            ControlButton(Icons.Rounded.Replay10, stringResource(R.string.back_10)) { seekBy(-SEEK_STEP_MS); touched++ }
            Spacer(Modifier.width(Tokens.s2))
            ControlButton(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                stringResource(if (playing) R.string.pause else R.string.play),
                large = true, modifier = Modifier.focusRequester(playFocus),
            ) { togglePlay(); touched++ }
            Spacer(Modifier.width(Tokens.s2))
            ControlButton(Icons.Rounded.Forward10, stringResource(R.string.forward_10)) { seekBy(SEEK_STEP_MS); touched++ }
        }
        val options: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { gap ->
            ControlButton(
                if (subtitlesOn) Icons.Rounded.ClosedCaption else Icons.Rounded.ClosedCaptionOff,
                stringResource(if (subtitles.isEmpty()) R.string.no_subtitles else R.string.subtitles),
                enabled = subtitles.isNotEmpty(),
                modifier = Modifier.focusRequester(subtitlesFocus),
            ) { menu = Menu.SUBTITLES }
            if (gap > 0.dp) Spacer(Modifier.width(gap))
            ControlButton(
                Icons.Rounded.Audiotrack,
                stringResource(if (audio.size > 1) R.string.audio_track else R.string.single_audio),
                enabled = audio.isNotEmpty(),
                modifier = Modifier.focusRequester(audioFocus),
            ) { menu = Menu.AUDIO }
            if (gap > 0.dp) Spacer(Modifier.width(gap))
            ControlButton(null, null, text = "%.2f".format(speed).trimEnd('0').trimEnd('.', ',') + "×") {
                player.setPlaybackSpeed(SPEEDS[(SPEEDS.indexOf(speed).coerceAtLeast(0) + 1) % SPEEDS.size]); touched++
            }
            if (gap > 0.dp) Spacer(Modifier.width(gap))
            ControlButton(fit.icon, stringResource(fit.label), showLabel = true) { onCycleResize(); touched++ }
            if (gap > 0.dp) Spacer(Modifier.width(gap))
            ControlButton(
                Icons.AutoMirrored.Rounded.VolumeUp, boostLabel,
                enabled = boostAvailable, active = boosted, showLabel = true,
            ) { onCycleBoost(); touched++ }
            if (gap > 0.dp) Spacer(Modifier.width(gap))
            ControlButton(Icons.Rounded.Info, stringResource(R.string.info_panel), active = showInfo, onClick = onToggleInfo)
        }
        val shownAlpha by androidx.compose.animation.core.animateFloatAsState(if (visible) 1f else 0f, label = "controls")
        Column(Modifier.fillMaxSize().graphicsLayer { alpha = shownAlpha }.onFocusChanged { anyFocused = it.hasFocus }) {
            Scrim(top = true) {
                val name: @Composable () -> Unit = {
                    Text(
                        // Two lines upright: the episode comes after the series' name.
                        title, maxLines = if (upright) 2 else 1, overflow = TextOverflow.Ellipsis, color = Tokens.onVideo,
                        style = if (upright) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                    )
                }
                Row(Modifier.padding(start = if (upright) Tokens.s1 else side, end = side, top = playerTopInset(), bottom = Tokens.s4), verticalAlignment = Alignment.CenterVertically) {
                    if (upright) ControlButton(Icons.Rounded.ArrowBack, stringResource(R.string.back), onClick = onBack)
                    // The panel takes its place on a phone's side, and would let it show through.
                    if (!(showInfo && com.trvl.app.ui.isPhoneSideways())) name()
                }
            }
            Spacer(Modifier.weight(1f))
            Scrim(top = false) {
                Column(Modifier.padding(start = side, end = side, top = Tokens.s4 * 2, bottom = playerBottomInset())) {
                    val shown = scrubTo ?: position
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            formatPosition(shown), style = MaterialTheme.typography.titleLarge,
                            color = if (scrubTo != null) Tokens.accent2 else Tokens.onVideo,
                        )
                        SeekBar(
                            progress = if (duration > 0) shown.toFloat() / duration else 0f,
                            buffered = if (duration > 0) buffered.toFloat() / duration else 0f,
                            focused = barFocused,
                            onSeek = if (duration > 0) { fraction, done ->
                                touched++
                                val to = (fraction * duration).toLong().coerceIn(0, duration)
                                if (done) { player.seekTo(to); scrubTo = null } else scrubTo = to
                            } else null,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = Tokens.s2)
                                .focusRequester(barFocus)
                                .onFocusChanged { barFocused = it.isFocused }
                                .focusable(enabled = duration > 0),
                        )
                        Text(
                            if (duration > 0) "-" + formatPosition(duration - shown) else "",
                            style = MaterialTheme.typography.titleLarge, color = Tokens.onVideo,
                        )
                    }
                    if (upright) {
                        // Two rows: a phone's width doesn't hold them all, and upright there is height to spare.
                        Row(Modifier.fillMaxWidth().padding(top = Tokens.s1), Arrangement.Center, Alignment.CenterVertically) { transport() }
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { options(0.dp) }
                    } else Row(Modifier.padding(top = Tokens.s2), verticalAlignment = Alignment.CenterVertically) {
                        // Touch only: a TV remote has its own Back key.
                        if (!com.trvl.app.ui.isTv()) ControlButton(Icons.Rounded.ArrowBack, stringResource(R.string.back), onClick = onBack)
                        Spacer(Modifier.weight(1f))
                        transport()
                        Spacer(Modifier.weight(1f))
                        options(Tokens.s1)
                    }
                }
            }
        }
        // Hidden controls still sit there at alpha 0: a tap must show them, not press what is under it.
        if (!visible) Box(
            Modifier.fillMaxSize().focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, indication = null) { show() },
        )
        info()
        val current = menu
        // Touch: beside the sheet is the way out of it, as Back is.
        if (current != null && !com.trvl.app.ui.isTv()) Box(
            Modifier.fillMaxSize().focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, indication = null) { menu = null },
        )
        AnimatedVisibility(
            current != null, enter = slideInHorizontally { it } + fadeIn(), exit = slideOutHorizontally { it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val m = current ?: Menu.AUDIO
            if (m == Menu.STYLE) StyleSheet() else run {
                val choices = if (m == Menu.AUDIO) audio else subtitleChoices(tracks, offLabel = stringResource(R.string.subtitles_off), forced = forced)
                TrackMenu(
                    stringResource(if (m == Menu.AUDIO) R.string.audio_track else R.string.subtitles), choices,
                    extra = if (m == Menu.SUBTITLES) stringResource(R.string.subtitle_style) to { menu = Menu.STYLE } else null,
                    delay = if (m == Menu.SUBTITLES && choices.any { it.group != null }) subtitleDelayMs else null, onDelay = onSubtitleDelay,
                    software = softwareAudio.takeIf { m == Menu.AUDIO }, onSoftware = onSoftwareAudio,
                ) { c ->
                    select(player, if (m == Menu.AUDIO) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT, c)
                    val id = if (c.group == null) "off" else c.trackId()
                    if (m == Menu.AUDIO) onTracksPicked(id, null, c.traits()) else onTracksPicked(null, id, c.traits())
                    if (m == Menu.SUBTITLES) subtitlesPicked = true else if (!subtitlesPicked) followAudio(c)
                    menu = null
                }
            }
        }
    }
}

/** Gradient behind the title or the controls, as on LG. */
@Composable
private fun Scrim(top: Boolean, content: @Composable () -> Unit) {
    val colors = listOf(Tokens.videoScrim, Color.Transparent)
    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(if (top) colors else colors.reversed()))) { content() }
}

@Composable
private fun SeekBar(
    progress: Float, buffered: Float, focused: Boolean, modifier: Modifier,
    /** Touch: drag or tap to a point (0–1); [done] on release, when the player seeks. */
    onSeek: ((fraction: Float, done: Boolean) -> Unit)? = null,
) {
    val p = progress.coerceIn(0f, 1f)
    val knob = if (focused) Specs.Player.knobFocused else Specs.Player.knob
    val touch = onSeek != null && !com.trvl.app.ui.isTv()
    val seek by androidx.compose.runtime.rememberUpdatedState(onSeek)
    BoxWithConstraints(
        modifier
            .height(if (touch) Specs.Player.seekHeightTouch else Specs.Player.seekHeight)
            .then(
                if (!touch) Modifier else Modifier
                    .pointerInput(Unit) {
                        detectTapGestures { o -> seek?.invoke(o.x / size.width, true) }
                    }
                    .pointerInput(Unit) {
                        var last = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { o -> last = o.x / size.width; seek?.invoke(last, false) },
                            onDragEnd = { seek?.invoke(last, true) },
                            onDragCancel = { seek?.invoke(last, true) },
                        ) { change, _ -> last = (change.position.x / size.width).coerceIn(0f, 1f); seek?.invoke(last, false) }
                    },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        val track = Modifier.height(Specs.Player.seekTrack).clip(Tokens.shapePill)
        Box(track.fillMaxWidth().background(Tokens.trackOnVideo))
        Box(track.width(maxWidth * buffered.coerceIn(0f, 1f)).background(Tokens.trackLoaded))
        Box(track.width(maxWidth * p).background(Tokens.accent))
        Box(
            Modifier
                .offset(x = (maxWidth * p - knob / 2).coerceIn(0.dp, maxWidth - knob))
                .size(knob)
                .background(if (focused) Tokens.accent2 else Tokens.onVideo, CircleShape)
                .then(if (focused) Modifier.border(Specs.Player.knobRing, Tokens.focus, CircleShape) else Modifier),
        )
    }
}

private val VideoFit.icon: ImageVector
    get() = when (this) {
        VideoFit.FIT -> Icons.Rounded.FitScreen
        VideoFit.ZOOM -> Icons.Rounded.ZoomOutMap
        VideoFit.CINEMA -> Icons.Rounded.Theaters
        VideoFit.STRETCH -> Icons.Rounded.Expand
    }

/**
 * Round icon (or short text) button: white fill and dark icon while focused, as on LG. [showLabel], for an icon that
 * stands for a value: [description] is drawn above the button while it is focused and for a moment after a tap (touch
 * gives no focus), and a disabled button still takes focus so the remote can read why.
 */
@Composable
private fun ControlButton(
    icon: ImageVector?,
    description: String?,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    enabled: Boolean = true,
    active: Boolean = false,
    text: String? = null,
    showLabel: Boolean = false,
    onClick: () -> Unit,
) {
    var taps by remember { mutableIntStateOf(0) }
    LaunchedEffect(taps) {
        if (taps > 0) { delay(LABEL_AFTER_TAP_MS); taps = 0 }
    }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val fg = when {
        focused -> if (enabled) Tokens.onFocus else Tokens.onFocus.copy(alpha = Tokens.DISABLED)
        !enabled -> Tokens.onVideo.copy(alpha = Tokens.DISABLED)
        active -> Tokens.accent2
        else -> Tokens.onVideo
    }
    Box {
        Box(
            modifier
                .then(if (text == null) Modifier.size(if (large) Specs.Player.bigButton else Specs.Player.button) else Modifier.height(Specs.Player.button))
                .clip(Tokens.shapePill)
                .background(if (focused) Tokens.focus else Color.Transparent)
                .clickable(interactionSource = source, indication = null, enabled = enabled || showLabel) {
                    if (showLabel) taps++
                    if (enabled) onClick()
                }
                .then(if (enabled) Modifier else Modifier.semantics { disabled() })
                .then(if (text != null) Modifier.padding(horizontal = Tokens.s2) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) Icon(icon, description, tint = fg, modifier = Modifier.size(if (large) Specs.Player.bigIcon else Specs.Player.icon))
            if (text != null) Text(text, color = fg, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        }
        if (showLabel && description != null && (focused || taps > 0)) Text(
            description, color = Tokens.onVideo, style = MaterialTheme.typography.labelLarge, maxLines = 1,
            // Takes no room in the row, so the other buttons stay put; the icon already carries the description.
            modifier = Modifier.align(Alignment.TopCenter).clearAndSetSemantics { }.layout { measurable, _ ->
                val label = measurable.measure(Constraints())
                layout(0, 0) { label.place(-label.width / 2, -label.height) }
            },
        )
    }
}

/**
 * Top margin of the title row and side sheets: overscan on TV; elsewhere also clear of the status bar (clock, icons),
 * which the player draws under as every phone screen does.
 */
@Composable
private fun playerTopInset(): androidx.compose.ui.unit.Dp {
    if (com.trvl.app.ui.isTv()) return Tokens.overscanV
    val density = androidx.compose.ui.platform.LocalDensity.current
    val statusBar = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
    return maxOf(Tokens.overscanV, statusBar + Tokens.s1)
}

@Composable
private fun playerBottomInset(): androidx.compose.ui.unit.Dp {
    if (!com.trvl.app.ui.isPhone()) return Tokens.overscanV
    return WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + Tokens.s2
}

/** The controls' side margin: overscan, or on a phone the page's own, clear of a camera cutout. */
@Composable
private fun playerSideInset(): androidx.compose.ui.unit.Dp {
    if (!com.trvl.app.ui.isPhone()) return Tokens.overscanH
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
    return maxOf(safe.calculateLeftPadding(dir), safe.calculateRightPadding(dir)) + Tokens.s2
}

/** The panel at the right for tracks and subtitle style. On a phone it leaves some of the picture in sight. */
@Composable
private fun Modifier.playerSheet(): Modifier {
    val phone = com.trvl.app.ui.isPhone()
    return fillMaxHeight().widthIn(max = Specs.Player.sheetWidth).then(if (phone) Modifier.fillMaxWidth(Specs.Player.SHEET_SHARE_PHONE) else Modifier.fillMaxWidth()).background(Tokens.surface)
        .padding(start = Tokens.s3, end = if (phone) maxOf(playerSideInset(), Tokens.s3) else Tokens.overscanH, top = playerTopInset(), bottom = playerBottomInset())
}

/** Side sheet with the subtitle style; changes show on the video behind it as they are made. */
@Composable
private fun StyleSheet() {
    val prefs = com.trvl.app.ui.LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    Column(
        Modifier.playerSheet()
            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
    ) {
        Text(stringResource(R.string.subtitle_style), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Tokens.textPrimary, modifier = Modifier.padding(bottom = Tokens.s2))
        com.trvl.app.ui.SubtitleStyleEditor(prefs.subtitleStyle, { prefs.subtitleStyle = it }, firstFocus = first, compact = true)
    }
}

/** Side sheet of tracks, like LG's: the current one checked and focused. */
@Composable
private fun TrackMenu(
    title: String, choices: List<TrackChoice>, extra: Pair<String, () -> Unit>? = null,
    /** Subtitle delay row under the tracks (null: none). */
    delay: Int? = null, onDelay: (Int) -> Unit = {},
    /** "Decode in software" under the audio tracks (null: not offered). */
    software: Boolean? = null, onSoftware: (Boolean) -> Unit = {},
    onPick: (TrackChoice) -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    val focusIndex = choices.indexOfFirst { it.selected }.coerceAtLeast(0)
    Column(
        Modifier.playerSheet(),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Tokens.textPrimary, modifier = Modifier.padding(bottom = Tokens.s2))
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            choices.forEachIndexed { i, c ->
                CheckRow(
                    c.label, c.note ?: if (!c.supported) stringResource(R.string.track_unsupported) else null, c.selected, c.supported,
                    if (i == focusIndex) Modifier.focusRequester(first) else Modifier,
                ) { onPick(c) }
            }
            if (software != null) CheckRow(
                stringResource(R.string.audio_software), stringResource(R.string.audio_software_note), software, true, Modifier.padding(top = Tokens.s1),
            ) { onSoftware(!software) }
            if (delay != null) DelayRow(delay, onDelay)
            if (extra != null) {
                val source = remember { MutableInteractionSource() }
                val focused by source.collectIsFocusedAsState()
                Row(
                    Modifier
                        .padding(top = Tokens.s1)
                        .fillMaxWidth()
                        .clip(Tokens.shapePanel)
                        .background(if (focused) Tokens.focus else Color.Transparent)
                        .border(Tokens.hairline, if (focused) Color.Transparent else Tokens.outline, Tokens.shapePanel)
                        .clickable(interactionSource = source, indication = null, onClick = extra.second)
                        .padding(horizontal = Tokens.s2, vertical = Tokens.sMid),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(extra.first, color = if (focused) Tokens.onFocus else Tokens.textPrimary, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = if (focused) Tokens.onFocus else Tokens.textSecondary, modifier = Modifier.size(Specs.Player.sheetIcon))
                }
            }
        }
    }
}

/** One row of a side sheet: on or off, with a line under its name. */
@Composable
private fun CheckRow(label: String, note: String?, checked: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .clip(Tokens.shapePanel)
            .background(if (focused) Tokens.focus else Tokens.surfaceHigh)
            .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = Tokens.s2, vertical = Tokens.sMid),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (focused) Tokens.onFocus else if (enabled) Tokens.textPrimary else Tokens.textSecondary, style = MaterialTheme.typography.titleSmall)
            note?.let { Text(it, color = if (focused) Tokens.onFocus else Tokens.textSecondary, style = MaterialTheme.typography.bodySmall) }
        }
        if (checked) Icon(Icons.Rounded.Check, null, tint = if (focused) Tokens.onFocus else Tokens.accent2, modifier = Modifier.size(Specs.Player.sheetIcon))
    }
}

/** Subtitle delay: label and value, then earlier / later / reset buttons (Left/Right moves between them). */
@Composable
private fun DelayRow(delayMs: Int, onChange: (Int) -> Unit) {
    Column(Modifier.padding(top = Tokens.s1).fillMaxWidth().clip(Tokens.shapePanel).background(Tokens.surfaceHigh).padding(Tokens.s2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.subtitle_delay), color = Tokens.textPrimary, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(formatSubtitleDelay(delayMs), color = if (delayMs == 0) Tokens.textSecondary else Tokens.accent2, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        // Reset goes under them where a theme leaves no room for it, instead of breaking its word.
        androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = Tokens.s1), horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            ControlButton(null, null, text = "−") { onChange(stepSubtitleDelay(delayMs, -1)) }
            ControlButton(null, null, text = "+") { onChange(stepSubtitleDelay(delayMs, 1)) }
            ControlButton(null, null, text = stringResource(R.string.subtitle_delay_reset), enabled = delayMs != 0) { onChange(0) }
        }
    }
}

/** The track of this file that matches a series' choice ([com.trvl.app.data.matchTrack]). */
private fun alike(wanted: com.trvl.app.data.TrackTraits, choices: List<TrackChoice>): TrackChoice? {
    val real = choices.filter { it.group != null }
    return com.trvl.app.data.matchTrack(wanted, real.map { it.traits()!! })?.let { real[it] }
}

/**
 * Decided: when the picked track would be decoded on this device (TrueHD, DTS on the Streamer), prefer one in the
 * same language that goes out untouched, Atmos (E-AC-3 JOC) first, so the receiver gets Atmos. Null: keep the pick.
 */
private fun preferBitstream(choices: List<TrackChoice>, picked: TrackChoice, bitstreams: (androidx.media3.common.Format) -> Boolean): TrackChoice? {
    val pf = picked.group!!.getTrackFormat(picked.index)
    if (bitstreams(pf)) return null
    return choices
        .filter { it.supported && it.group != null }
        .map { it to it.group!!.getTrackFormat(it.index) }
        .filter { (c, f) -> c.sameSpeech(picked) && bitstreams(f) }
        .maxByOrNull { (_, f) -> (if (f.sampleMimeType == androidx.media3.common.MimeTypes.AUDIO_E_AC3_JOC) 100 else 0) + f.channelCount }
        ?.first
}

private fun audioChoices(tracks: Tracks, note: (androidx.media3.common.Format, Boolean, Boolean) -> String? = { _, _, _ -> null }): List<TrackChoice> = tracks.groups
    .filter { it.type == C.TRACK_TYPE_AUDIO }
    // Unplayable ones too, greyed out, so it's clear the file has them.
    .flatMap { g ->
        (0 until g.length).map { i ->
            val f = g.getTrackFormat(i)
            TrackChoice(audioLabel(f), g, i, g.isTrackSelected(i), g.isTrackSupported(i), note(f, g.isTrackSupported(i), g.isTrackSelected(i)))
        }
    }
    .sortedBy { !it.supported }

/** Subtitle tracks; with [offLabel], an "Off" entry first (selected when none is). */
private fun subtitleChoices(tracks: Tracks, offLabel: String?, forced: String): List<TrackChoice> {
    val list = tracks.groups
        .filter { it.type == C.TRACK_TYPE_TEXT }
        .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> TrackChoice(subtitleLabel(g.getTrackFormat(i), forced), g, i, g.isTrackSelected(i)) } }
    if (offLabel == null || list.isEmpty()) return list
    return listOf(TrackChoice(offLabel, null, 0, list.none { it.selected })) + list
}

private fun select(player: Player, type: Int, choice: TrackChoice) {
    val params = player.trackSelectionParameters.buildUpon()
    val group = choice.group
    player.trackSelectionParameters = if (group == null) {
        params.setTrackTypeDisabled(type, true).build()
    } else {
        params.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, choice.index)).build()
    }
}

private fun languageName(code: String?): String? {
    if (code.isNullOrBlank() || code == C.LANGUAGE_UNDETERMINED) return null
    val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
    return name.takeIf { it.isNotBlank() && it != code }?.replaceFirstChar { it.titlecase(Locale.getDefault()) } ?: code
}

/** "Español · 7.1 · E-AC-3 · Director's commentary". */
private fun audioLabel(f: Format): String = listOfNotNull(
    languageName(f.language),
    when (f.channelCount) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; Format.NO_VALUE -> null; else -> "${f.channelCount} ch" },
    codecName(f.sampleMimeType),
    f.label?.takeIf { it.isNotBlank() },
).ifEmpty { listOf("#${f.id}") }.joinToString(" · ")

private fun subtitleLabel(f: Format, forced: String): String = listOfNotNull(
    languageName(f.language),
    f.label?.takeIf { it.isNotBlank() },
    forced.takeIf { f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 },
).ifEmpty { listOf("#${f.id}") }.joinToString(" · ")

private fun codecName(mime: String?): String? = when (mime) {
    "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
    "audio/ac3" -> "AC-3"
    "audio/true-hd" -> "TrueHD"
    "audio/vnd.dts", "audio/vnd.dts.hd" -> "DTS"
    "audio/mp4a-latm" -> "AAC"
    "audio/opus" -> "Opus"
    "audio/flac" -> "FLAC"
    null -> null
    else -> mime.substringAfter('/')
}

/**
 * Media keys the app handles itself while the player is in front. Taken here, they never reach the MediaSession
 * (`PlayerSession.kt`), so one press acts once; other media keys (headset hook, Bluetooth while the app is in
 * the background) go to the session.
 */
private val MEDIA_KEYS = setOf(
    android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE,
    android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, android.view.KeyEvent.KEYCODE_MEDIA_REWIND,
)

/** Keys [PlayerControls] handles; any other (volume, mute…) is left to the system. */
private val PLAYER_KEYS = setOf(
    android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT,
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent.KEYCODE_ESCAPE,
) + MEDIA_KEYS

/** The current player's key handler; MainActivity offers it every key first. */
object PlayerKeys {
    var handler: ((android.view.KeyEvent) -> Boolean)? = null
}
