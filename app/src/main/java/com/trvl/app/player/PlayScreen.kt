package com.trvl.app.player

import com.trvl.app.ui.TitleBackdrop
import com.trvl.app.data.LinkPrefetch
import com.trvl.app.usenet.ArticleMissing
import com.trvl.app.usenet.NzbFile
import com.trvl.app.usenet.PackedRelease
import com.trvl.app.usenet.UsenetMemoryLow
import com.trvl.app.usenet.UsenetStream
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.trvl.app.R
import com.trvl.app.catalog.TitleCard
import com.trvl.app.data.Playback
import com.trvl.app.data.Playing
import com.trvl.app.data.ResumePoint
import com.trvl.app.data.episodeKey
import com.trvl.app.data.movieKey
import com.trvl.app.nebula.ResolveError
import com.trvl.app.nebula.ResolveException
import com.trvl.app.nebula.ResolvedLink
import com.trvl.app.ui.ErrorView
import com.trvl.app.debrid.DebridException
import com.trvl.app.ui.LoadingView
import com.trvl.app.ui.LocalLibrary
import com.trvl.app.ui.Tokens
import com.trvl.app.ui.TvButton
import com.trvl.app.ui.TvOutlinedButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * What to play: a catalog file of [card] (an episode when [season] and [episode] are set). [hdr]: the catalog says
 * the file is HDR or Dolby Vision (not kept in Continue watching: MPV checks the stream). [fps]: the catalog's frame
 * rate, as unreliable and as absent there (see [ScreenRateGate]).
 */
data class PlayRequest(
    val card: TitleCard,
    val uri: String,
    val season: Int? = null,
    val episode: Int? = null,
    val hdr: Boolean = false,
    val fps: Double? = null,
    /** Plain video selected from the parsed NZB. [uri] remains the stable release identifier. */
    val nzbFile: NzbFile? = null,
) {
    val key: String get() = if (card.tmdbId == 0L || (season != null && episode == null)) uri else if (season != null && episode != null) episodeKey(card.tmdbId, season, episode) else movieKey(card.tmdbId)
    val title: String get() = if (season != null && episode != null) "%s · S%02dE%02d".format(card.title, season, episode) else card.title
}

/** Resolve the file, ask whether to resume, then play. [next]: the following episode, if any, for autoplay. */
@Composable
fun PlayScreen(req: PlayRequest, resumeDirectly: Boolean, next: PlayRequest?, displayRate: DisplayRate?, originalLanguage: String?, onDone: () -> Unit, onFiles: () -> Unit, onNext: (PlayRequest) -> Unit) {
    val library = LocalLibrary.current
    val resume = remember { library.resumePoint(req.key) }
    var startAt by remember { mutableStateOf(if (resume == null) 0L else if (resumeDirectly) resume.positionMs else null) }
    HideSystemBars()
    // The player gets the whole connection: no prefetch while it is open.
    DisposableEffect(Unit) { LinkPrefetch.paused = true; onDispose { LinkPrefetch.paused = false } }
    LaunchedEffect(Unit) { library.notePlaying(req.key, Playing(req.card, req.uri, req.season, req.episode)) }
    var link by remember { mutableStateOf<ResolvedLink?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val reborn = req.uri.startsWith("reborn:")
    var choices by remember { mutableStateOf(emptyList<com.trvl.app.usenet.NzbFile>()) }
    var selected by remember { mutableStateOf(req.nzbFile) }
    val waitingForResume = (reborn || selected != null) && startAt == null
    LaunchedEffect(attempt, waitingForResume, selected) {
        if (waitingForResume) return@LaunchedEffect
        error = null
        if (reborn && selected == null) {
            try {
                val options = runInterruptible(Dispatchers.IO) {
                    val api = Playback.secrets.reborn() ?: throw NzbUnavailable()
                    val videos = api.videos(context.cacheDir, req.uri.removePrefix("reborn:"))
                    com.trvl.app.reborn.matchingVideos(videos, req.season, req.episode)
                }
                if (options.isEmpty()) throw ArticleMissing()
                if (options.size == 1) selected = options.single() else choices = options
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e is PackedRelease || e is ArticleMissing || e is UsenetMemoryLow) e else NzbUnavailable()
            }
            return@LaunchedEffect
        }
        val file = selected
        if (file != null) {
            val stream = UsenetStream(file, Playback.secrets.usenetAccounts, com.trvl.app.usenet.usenetBudget(context), Playback.secrets.usenetLimit)
            try {
                runInterruptible(Dispatchers.IO) { stream.start() }
                link = ResolvedLink("usenet:video", file.filename, "Usenet", stream)
                kotlinx.coroutines.awaitCancellation()
            } catch (e: java.io.IOException) {
                error = e
            } finally {
                stream.close()
            }
            return@LaunchedEffect
        }
        try {
            link = withContext(Dispatchers.IO) { Playback.resolveCached(req.uri) }
        } catch (e: ResolveException) {
            error = e
        } catch (e: DebridException) {
            error = e
        }
    }
    val matchRate = com.trvl.app.ui.isTv() && com.trvl.app.ui.LocalPrefs.current.matchFrameRate
    // Also with the setting just turned off, when the previous episode left the screen changed.
    val matchSize = com.trvl.app.ui.isTv() && com.trvl.app.ui.LocalPrefs.current.matchResolution
    var screenReady by remember { mutableStateOf(displayRate == null || !(matchRate || matchSize || displayRate.changed)) }
    var startPaused by remember { mutableStateOf(false) }
    val l = link
    val e = error
    when {
        startAt == null -> Box(Modifier.fillMaxSize()) {
            TitleBackdrop(req.card)
            ResumeDialog(resume!!, onContinue = { startAt = resume.positionMs }, onRestart = { startAt = 0L }, onDismiss = onDone)
        }
        choices.isNotEmpty() -> androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().safeDrawingPadding()) {
            item { Text(stringResource(R.string.choose_video)) }
            items(choices.size) { i ->
                val option = choices[i]
                TvButton(onClick = { selected = option; choices = emptyList() }) { Text(option.filename) }
            }
        }
        (e as? ResolveException)?.error == ResolveError.NOT_CONFIGURED ->
            PlaybackError(req.card, stringResource(R.string.resolver_missing), stringResource(R.string.resolver_missing_detail), stringResource(R.string.all_files), onRetry = onFiles)
        (e as? DebridException)?.code == Playback.NO_DEBRID ->
            PlaybackError(req.card, stringResource(R.string.debrid_missing), stringResource(R.string.debrid_missing_detail), stringResource(R.string.all_files), onRetry = onFiles)
        e != null -> PlaybackError(req.card, stringResource(R.string.playback_failed), resolveErrorText(e), onFiles = onFiles) { attempt++ }
        l == null -> Box(Modifier.fillMaxSize()) { TitleBackdrop(req.card); Box(Modifier.safeDrawingPadding()) { LoadingView(stringResource(R.string.resolving)) } }
        !screenReady -> ScreenRateGate(req, l, displayRate!!, matchRate, matchSize) { paused -> startPaused = paused; screenReady = true }
        else -> Player(req, originalLanguage, l, startAt!!, startPaused, next, onDone, onFiles, onRestart = { at ->
            startAt = at; startPaused = false; link = null; attempt++
        }, onNext)
    }
}

/** Nothing of the system over the film on phones and tablets; a swipe from the edge brings its bars back for a moment. */
@Composable
private fun HideSystemBars() {
    if (com.trvl.app.ui.isTv()) return
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
}

/** The screen's rate for as long as the player is open, whatever plays in it; put back on leaving it or the app. */
@Composable
fun rememberDisplayRate(): DisplayRate? {
    val activity = LocalActivity.current ?: return null
    val rate = remember(activity) { DisplayRate(activity) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(rate, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) rate.suspend() else if (event == Lifecycle.Event.ON_START) rate.resume()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); rate.restore() }
    }
    return rate
}

/**
 * Before any engine exists: finds the video's rate and size and matches the screen to it, so neither picture nor audio (whose
 * HDMI output may vanish during the switch) starts until it settles. Pausing here (OK or a media key) or leaving the
 * app makes the video start paused; Back closes the player as always.
 */
@Composable
private fun ScreenRateGate(req: PlayRequest, link: ResolvedLink, rate: DisplayRate, matchRate: Boolean, matchSize: Boolean, onReady: (paused: Boolean) -> Unit) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var paused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // Started again on coming back to the app, so nothing opens in the background.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val known = standardFrameRate(req.fps)
            val needRate = matchRate && rate.switchable()
            val needSize = matchSize && rate.canShowFullHd()
            val probed = if (needSize || needRate && known == null) probeVideo(link, needRate && known == null, needSize) else null
            rate.match(if (needRate) known ?: probed?.fps else null, needSize && probed?.fullHd == true)
            onReady(paused)
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) paused = true }
        lifecycle.addObserver(observer)
        PlayerKeys.handler = { e ->
            val change: Boolean? = when (e.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PAUSE -> true
                KeyEvent.KEYCODE_MEDIA_PLAY -> false
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> !paused
                else -> null
            }
            if (change != null && e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) paused = change
            change != null
        }
        onDispose { PlayerKeys.handler = null; lifecycle.removeObserver(observer) }
    }
    Box(Modifier.fillMaxSize()) {
        TitleBackdrop(req.card)
        Box(Modifier.safeDrawingPadding()) { LoadingView(stringResource(if (paused) R.string.matching_screen_paused else R.string.matching_screen)) }
    }
}

/** An [ErrorView] over the title's artwork, like every other screen of the player without a picture. */
@Composable
private fun PlaybackError(card: TitleCard, title: String, error: String, actionLabel: String = stringResource(R.string.retry), onFiles: (() -> Unit)? = null, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        TitleBackdrop(card)
        ErrorView(title, error, actionLabel, boxed = true, onFiles = onFiles, onRetry = onRetry)
    }
}

@Composable
private fun resolveErrorText(e: Exception): String = when {
    e is NzbUnavailable -> stringResource(R.string.nzb_unavailable)
    e is UsenetMemoryLow -> stringResource(R.string.usenet_memory)
    e is ArticleMissing -> stringResource(R.string.usenet_missing)
    e is PackedRelease -> stringResource(R.string.usenet_packed)
    e is com.trvl.app.usenet.NoUsenetAccount -> stringResource(R.string.usenet_unconfigured)
    e is com.trvl.app.usenet.NntpException -> stringResource(R.string.usenet_failed)
    e is ResolveException && e.error == ResolveError.NOT_AVAILABLE -> stringResource(R.string.link_unavailable)
    e is ResolveException && e.error == ResolveError.REJECTED -> stringResource(R.string.resolver_refused)
    e is ResolveException && e.error == ResolveError.RATE_LIMITED -> stringResource(R.string.resolver_limit)
    e is ResolveException && e.error == ResolveError.NETWORK -> stringResource(R.string.resolver_offline)
    e is DebridException && e.code in setOf("LINK_DOWN", "LINK_OFFLINE") -> stringResource(R.string.link_unavailable)
    e is DebridException && e.badKey -> stringResource(R.string.debrid_bad_key)
    e is DebridException -> stringResource(R.string.debrid_failed, e.message ?: e.code)
    else -> e.message ?: stringResource(R.string.unknown_error)
}

/** Reborn did not deliver the release's NZB, or it can't be read. */
private class NzbUnavailable : java.io.IOException()

private const val DECODER_RETRY_DELAY_MS = 1_500L

private const val NEXT_LINK_AHEAD_MS = 120_000L

// MPV's video-params appear with the first decoded frame: checked for up to a minute (slow links, long seeks).
private const val HDR_CHECK_TRIES = 120
private const val HDR_CHECK_INTERVAL_MS = 500L

/**
 * What the viewer set during this playback, kept when another engine takes over. Tracks, subtitle delay and boost
 * need no place here: the new engine reads them back from the library and the preferences.
 */
private class ViewerState {
    var fit by mutableStateOf(VideoFit.FIT)
    var showInfo by mutableStateOf(false)
    var autoplayCancelled by mutableStateOf(false)
    var speed = 1f
    /** Paused, by the viewer or by leaving the app: an engine taking over must not start playing. */
    var paused = false
}

/**
 * The engine chosen in Settings, except HDR/Dolby Vision, which always plays on ExoPlayer (see [startEngine],
 * [hdrHandover]); falling back once to the other one if it can't start this file (see [fallbackEngine]).
 */
@Composable
private fun Player(req: PlayRequest, originalLanguage: String?, first: ResolvedLink, startAtMs: Long, startPaused: Boolean, next: PlayRequest?, onDone: () -> Unit, onFiles: () -> Unit, onRestart: (positionMs: Long) -> Unit, onNext: (PlayRequest) -> Unit) {
    val prefs = com.trvl.app.ui.LocalPrefs.current
    var choice by remember { mutableStateOf(startEngine(prefs.playerEngine, req.hdr)) }
    var fellBack by remember { mutableStateOf(false) }
    var resumeAt by remember { mutableLongStateOf(startAtMs) }
    var link by remember { mutableStateOf(first) }
    val viewer = remember { ViewerState().apply { paused = startPaused } }
    androidx.compose.runtime.key(choice) {
        EnginePlayer(req, originalLanguage, link, resumeAt, choice, viewer, next, onDone, onFiles, onRestart, onNext, onStartFailed = { at, current, linkFailure ->
            val other = if (!mpvAvailable) null else fallbackEngine(choice.kind, everReady = false, alreadyFellBack = fellBack, linkFailure = linkFailure)
            if (other != null) { fellBack = true; resumeAt = at; link = current; choice = EngineChoice(other, EngineReason.FALLBACK) }
            other != null
        }, onHdrStream = { at, current, paused -> viewer.paused = paused; resumeAt = at; link = current; choice = EngineChoice(EngineKind.EXO, EngineReason.HDR) })
    }
}

// Player.audioSessionId (the volume boost's effect target) is UnstableApi.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun EnginePlayer(
    req: PlayRequest, originalLanguage: String?, first: ResolvedLink, startAtMs: Long, choice: EngineChoice, viewer: ViewerState, next: PlayRequest?, onDone: () -> Unit, onFiles: () -> Unit,
    /** A broken Usenet download can't be prepared again: the whole playback starts over at that position. */
    onRestart: (positionMs: Long) -> Unit,
    onNext: (PlayRequest) -> Unit,
    /** Before the first READY: whether the caller switched engine (then this one is going away). */
    onStartFailed: (positionMs: Long, link: ResolvedLink, linkFailure: Boolean) -> Boolean,
    /** MPV found the stream is HDR (see [hdrHandover]): the caller moves it to ExoPlayer at that position. */
    onHdrStream: (positionMs: Long, link: ResolvedLink, paused: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val library = LocalLibrary.current
    val scope = rememberCoroutineScope()
    var failure by remember { mutableStateOf<PlaybackException?>(null) }
    val nextNow by rememberUpdatedState(next)
    var recoveries by remember { mutableIntStateOf(0) }
    var everReady by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf(first) }
    val savedTracks = remember { library.tracksFor(req.uri) }
    val series = req.season != null
    val seriesTracks = remember { if (series) library.seriesTracksFor(req.card.tmdbId) else null }
    var subtitleDelayMs by remember { mutableIntStateOf(savedTracks?.subtitleDelayMs ?: 0) }
    val assFileStyle = com.trvl.app.ui.LocalPrefs.current.assFileStyle
    val dvConvert = com.trvl.app.ui.LocalPrefs.current.dolbyVisionConvert
    val matchRate = com.trvl.app.ui.isTv() && com.trvl.app.ui.LocalPrefs.current.matchFrameRate
    val userPrefs = com.trvl.app.ui.LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val prefsRev = userPrefs.revision.intValue
    // The setting, unless this title says otherwise (its audio menu).
    var softwareHere by remember { mutableStateOf(library.softwareAudioFor(req.card)) }
    val softwareSetting = userPrefs.audioDecoding == AudioDecoding.SOFTWARE
    val decoding = when (softwareHere) {
        true -> AudioDecoding.SOFTWARE
        false -> if (softwareSetting) AudioDecoding.AUTO else userPrefs.audioDecoding
        null -> userPrefs.audioDecoding
    }
    // libmpv can fail to start (native library, GL): that counts as a start failure too.
    val created: Result<PlaybackEngine> = remember {
        runCatching {
            when (choice.kind) {
                EngineKind.EXO -> ExoEngine(context, req, assFileStyle, dvConvert, matchRate, first.usenet?.playerBytes ?: ReadAhead.of().playerBytes)
                EngineKind.MPV -> if (mpvAvailable) MpvEngine(context, req, assFileStyle, first.usenet?.playerBytes ?: ReadAhead.of().playerBytes) else error("MPV requires Android 8")
            }.apply {
                setAudioDecoding(decoding)
                load(first, startAtMs)
                if (viewer.speed != 1f) player.setPlaybackSpeed(viewer.speed)
                if (viewer.paused) player.pause()
            }
        }
    }
    val engine = created.getOrNull()
    if (engine == null) {
        var switching by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) { switching = onStartFailed(startAtMs, first, false) }
        if (!switching) PlaybackError(req.card, stringResource(R.string.playback_failed), created.exceptionOrNull()?.message ?: stringResource(R.string.unknown_error), stringResource(R.string.all_files), onRetry = onFiles)
        return
    }
    engine.subtitleDelayMs = subtitleDelayMs
    // The catalog doesn't always say (Continue watching, untagged files): MPV reports the transfer once it has decoded
    // video. Read from the stream, never guessed from an error.
    if (mpvAvailable && engine is MpvEngine) LaunchedEffect(engine) {
        repeat(HDR_CHECK_TRIES) {
            // mpv property reads can wait on its core: off the main thread.
            val gamma = withContext(Dispatchers.Default) { engine.player.property("video-params/gamma") }
            if (gamma != null) {
                if (hdrHandover(choice, gamma)) onHdrStream(engine.player.currentPosition.coerceAtLeast(startAtMs), current, !engine.player.playWhenReady)
                return@LaunchedEffect
            }
            delay(HDR_CHECK_INTERVAL_MS)
        }
    }
    val player = engine.player
    // Volume boost (decoded audio only, see VolumeBoost.kt): on ExoPlayer a LoudnessEnhancer on the player's audio
    // session, released with the player; on MPV its own volume (engine.setVolumeBoost), so no session to attach.
    val booster = remember { VolumeBooster() }
    DisposableEffect(player) {
        if (engine.kind != EngineKind.EXO) return@DisposableEffect onDispose {}
        booster.attach(player.audioSessionId)
        val listener = object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) { booster.attach(audioSessionId) }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    var savedAt by remember { mutableLongStateOf(-1L) }
    /** Only when it moved: a player left paused has not been watched any further, so its time stays too. */
    fun rememberPosition() {
        if (player.currentPosition == savedAt) return
        savedAt = player.currentPosition
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        if (player.currentPosition > 0) library.savePosition(req.key, player.currentPosition, duration)
        // Finished here (not just marked watched earlier): the next episode takes its place in Continue watching.
        val n = nextNow
        if (n != null && duration > 0 && player.currentPosition >= duration * com.trvl.app.data.Library.WATCHED_AT) {
            library.upNext(n.key, Playing(n.card, n.uri, n.season, n.episode))
        }
    }
    // Leaving the app (home, another app, screen off) pauses: nothing plays in the background. The position is
    // saved before the TV's home rows are published (MainActivity.onStop).
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) { player.pause(); rememberPosition() }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    /** Hands this file to the other engine; false when there is none left to try. */
    fun startFailed(linkFailure: Boolean) = onStartFailed(player.currentPosition.coerceAtLeast(startAtMs), current, linkFailure)
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (current.usenet?.failure != null) {
                    failure = error
                    return
                }
                val linkFailure = current.usenet == null && engine.isLinkFailure(error)
                // Links expire: ask for a fresh one and carry on from the same place, silently, at most twice.
                if (recoveries < MAX_RECOVERIES && linkFailure) {
                    recoveries++
                    val at = player.currentPosition
                    scope.launch {
                        Playback.forget(req.uri)
                        val fresh = runCatching { withContext(Dispatchers.IO) { Playback.resolveCached(req.uri) } }.getOrNull()
                        if (fresh == null) { failure = error; return@launch }
                        current = fresh
                        engine.load(fresh, at)
                    }
                } else if (recoveries < MAX_RECOVERIES && engine.isDecoderInitFailure(error)) {
                    recoveries++
                    val at = player.currentPosition
                    scope.launch {
                        delay(DECODER_RETRY_DELAY_MS)
                        engine.load(current, at)
                    }
                } else if (!everReady && startFailed(linkFailure)) {
                    Unit // The other engine takes over.
                } else failure = error
            }
            // A video format this device can't decode is no error to ExoPlayer: it would play the sound alone.
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                if (engine.kind == EngineKind.EXO && !everReady && tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)) {
                    val small = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                        .all { g -> (0 until g.length).all { softwareDecodable(g.getTrackFormat(it).width, g.getTrackFormat(it).height) } }
                    if (!small || !startFailed(linkFailure = false)) {
                        player.stop() // Or the sound would go on under the error.
                        failure = PlaybackException("Unsupported video format", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
                    }
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // MPV also stops on an error, which is not the viewer pausing.
                if (player.playerError == null) viewer.paused = !playWhenReady
            }
            override fun onPlaybackParametersChanged(p: androidx.media3.common.PlaybackParameters) { viewer.speed = p.speed }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { recoveries = 0; everReady = true }
                if (state != Player.STATE_ENDED) return
                val n = nextNow
                if (n != null && !viewer.autoplayCancelled) onNext(n) else onDone()
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    // Panel open or not, so its averages are ready when it opens.
    LaunchedEffect(engine, current) {
        while (true) {
            engine.traffic.sample(current.usenet)
            delay(1000)
        }
    }
    // Every 30 s, so a crash or a killed app loses little; and on leaving.
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            rememberPosition()
        }
    }
    // The screen stays on while the film plays, loading included. Paused, ended or failed it is let go, so the device's
    // own screen saver starts at its usual time and nothing stays fixed on the TV.
    var watching by remember(player) { mutableStateOf(player.playWhenReady) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) { watching = keepsScreenOn(p.playWhenReady, p.playbackState, p.playerError != null) }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    DisposableEffect(watching && failure == null) {
        if (watching && failure == null) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    DisposableEffect(Unit) {
        onDispose {
            rememberPosition()
            booster.release()
            engine.release()
        }
    }
    // The next episode's link, resolved in its last two minutes so autoplay starts without the wait.
    LaunchedEffect(player, next) {
        val n = next ?: return@LaunchedEffect
        if (n.nzbFile != null) return@LaunchedEffect
        while (true) {
            val left = player.duration - player.currentPosition
            if (player.duration > 0 && left < NEXT_LINK_AHEAD_MS) { LinkPrefetch.now(n.uri); break }
            delay(10_000)
        }
    }
    // Wraps whichever engine's Player is active; a fallback to the other engine recreates it with the new player.
    PlayerSession(player)
    val f = failure
    if (f != null) {
        val downloadError = current.usenet?.failure
        if (downloadError != null) {
            PlaybackError(req.card, stringResource(R.string.playback_stopped), resolveErrorText(downloadError), onFiles = onFiles) {
                onRestart(player.currentPosition.coerceAtLeast(0))
            }
            return
        }
        if (f.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) {
            PlaybackError(req.card, stringResource(R.string.playback_failed), stringResource(R.string.video_unsupported), stringResource(R.string.all_files), onRetry = onFiles)
            return
        }
        if (f.errorCode == PlaybackException.ERROR_CODE_TIMEOUT && engine.kind == EngineKind.MPV) {
            // This player is lost: Retry needs a new one.
            PlaybackError(req.card, stringResource(R.string.playback_stopped), stringResource(R.string.mpv_stuck), onFiles = onFiles) {
                onRestart(player.currentPosition.coerceAtLeast(0))
            }
            return
        }
        PlaybackError(req.card, stringResource(R.string.playback_stopped), stringResource(R.string.unknown_error), onFiles = onFiles) {
            failure = null; recoveries = 0; player.prepare(); player.play()
        }
        return
    }
    var buffering by remember { mutableStateOf(true) }
    // Until the first frame: the title's backdrop instead of black.
    var rendered by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { rendered = true }
            override fun onPlaybackStateChanged(state: Int) { buffering = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    var controlsVisible by remember { mutableStateOf(true) }
    val subtitleStyle = userPrefs.subtitleStyle
    val boost = userPrefs.volumeBoost
    booster.setLevel(boost)
    engine.setVolumeBoost(boost)
    engine.setAudioDecoding(decoding)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        engine.Video(viewer.fit, controlsVisible, subtitleStyle, Modifier.fillMaxSize())
        if (!rendered) TitleBackdrop(req.card)
        if (buffering) LoadingView()
        PlayerControls(
            player, req.title, viewer.showInfo,
            onToggleInfo = { viewer.showInfo = !viewer.showInfo },
            onVisibleChange = { controlsVisible = it },
            info = { if (viewer.showInfo) engine.Info(current, choice.reason, Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(if (com.trvl.app.ui.isPhoneSideways()) Tokens.s1 else Tokens.s4)) },
            onBack = onDone,
            fit = viewer.fit,
            onCycleResize = { viewer.fit = VideoFit.entries[(viewer.fit.ordinal + 1) % VideoFit.entries.size] },
            boosted = boost > 100,
            boostLabel = stringResource(R.string.volume_boost_short) + " " + when {
                !engine.boostable || !booster.working -> stringResource(R.string.volume_boost_unsupported)
                engine.outputBitstream == true -> stringResource(R.string.volume_boost_bitstream)
                else -> "$boost %"
            },
            boostAvailable = engine.boostable && boostAvailable(engine.outputBitstream, booster.working),
            onCycleBoost = { userPrefs.volumeBoost = nextBoost(boost) },
            softwareAudio = if (engine.choosesDecoder) decoding == AudioDecoding.SOFTWARE else null,
            onSoftwareAudio = { on ->
                softwareHere = on.takeIf { it != softwareSetting }
                library.saveSoftwareAudio(req.card, softwareHere)
            },
            savedTracks = savedTracks,
            seriesTracks = seriesTracks,
            defaults = TrackDefaults(userPrefs.trackCombos, userPrefs.forcedSubtitles, originalLanguage),
            subtitleDelayMs = subtitleDelayMs,
            onSubtitleDelay = { subtitleDelayMs = it; library.saveTracks(req.uri, subtitleDelayMs = it) },
            onTracksPicked = { a, s, traits ->
                library.saveTracks(req.uri, a, s)
                if (series) library.saveSeriesTracks(req.card.tmdbId) {
                    if (a != null) it.copy(audio = traits) else it.copy(subtitle = traits, subtitleOff = traits == null)
                }
            },
            bitstreams = engine::bitstreams,
            audioNote = { f, supported, selected -> engine.audioNote(context, f, supported, selected) },
        )
        if (next != null && !viewer.autoplayCancelled) NextEpisodeCard(player, next, controlsVisible, onPlay = { onNext(next) }, onCancel = { viewer.autoplayCancelled = true })
    }
}

private const val MAX_RECOVERIES = 2

/** Whether the viewer is watching, or waiting to: not paused, finished or stopped by an error. */
internal fun keepsScreenOn(playWhenReady: Boolean, state: Int, failed: Boolean) = playWhenReady && !failed && state != Player.STATE_ENDED

@Composable
private fun ResumeDialog(resume: ResumePoint, onContinue: () -> Unit, onRestart: () -> Unit, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.resume_title)) },
        text = {
            Text(
                if (resume.durationMs > 0) stringResource(R.string.resume_stopped_at_of, formatPosition(resume.positionMs), formatPosition(resume.durationMs))
                else stringResource(R.string.resume_stopped_at, formatPosition(resume.positionMs)),
            )
        },
        confirmButton = {
            TvButton(onClick = onContinue, modifier = Modifier.focusRequester(focus)) { Text(stringResource(R.string.continue_from, formatPosition(resume.positionMs))) }
        },
        dismissButton = { TvOutlinedButton(onClick = onRestart) { Text(stringResource(R.string.from_beginning)) } },
        containerColor = Tokens.surface,
    )
}

internal fun formatPosition(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

/** In the last [NEXT_CARD_MS] of an episode: what plays next and when, with Play now (focused) and Cancel. */
@Composable
private fun BoxScope.NextEpisodeCard(player: Player, next: PlayRequest, controlsVisible: Boolean, onPlay: () -> Unit, onCancel: () -> Unit) {
    var remainingMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(player) {
        while (true) {
            val duration = player.duration
            val settled = player.playbackState == Player.STATE_READY && duration != C.TIME_UNSET && duration > NEXT_CARD_MS * 2 && player.currentPosition > 0
            remainingMs = if (!settled) null else (duration - player.currentPosition).coerceAtLeast(0)
            delay(250)
        }
    }
    val left = remainingMs ?: return
    if (left > NEXT_CARD_MS) return
    val play = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { play.requestFocus() } }
    val episode = if (next.season != null && next.episode != null) "S%02dE%02d".format(next.season, next.episode) else next.title
    Column(
        Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(Tokens.s4)
            .padding(bottom = if (controlsVisible) 120.dp else 0.dp)
            .background(Color(0xE6000000), RoundedCornerShape(Tokens.radius)).padding(Tokens.s3),
    ) {
        Text(stringResource(R.string.next_episode), color = Color.White, style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.next_in, episode, ((left + 999) / 1000).toInt()), color = Tokens.textSecondary)
        Row(Modifier.padding(top = Tokens.s2), horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            TvButton(onClick = onPlay, modifier = Modifier.focusRequester(play)) { Text(stringResource(R.string.play_now)) }
            TvOutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}

private const val NEXT_CARD_MS = 15_000L
