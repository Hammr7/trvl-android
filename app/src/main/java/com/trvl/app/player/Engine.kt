package com.trvl.app.player

import android.content.Context
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.trvl.app.R
import com.trvl.app.data.SubtitleStyle
import com.trvl.app.nebula.ResolvedLink
import io.github.peerless2012.ass.media.widget.AssSubtitleView

/** Which library plays: ExoPlayer (Media3, the default) or MPV (libmpv). A setting; see docs/ui.md, Player. */
enum class EngineKind { EXO, MPV }

@get:androidx.annotation.ChecksSdkIntAtLeast(api = 26)
val mpvAvailable: Boolean get() = android.os.Build.VERSION.SDK_INT >= 26

/**
 * Startup failover: when [current] fails before ever getting ready, try the other engine once, at the same position.
 * Not for link failures (expired or dead links fail on either engine: those are re-resolved or shown), and not
 * after a fallback already happened or after playback had started.
 */
fun fallbackEngine(current: EngineKind, everReady: Boolean, alreadyFellBack: Boolean, linkFailure: Boolean): EngineKind? =
    if (everReady || alreadyFellBack || linkFailure) null else if (current == EngineKind.EXO) EngineKind.MPV else EngineKind.EXO

/** Whether MPV may try in software what the hardware can't decode. 4K is too much for the CPUs in these devices: it hangs. */
fun softwareDecodable(width: Int, height: Int): Boolean = maxOf(width, height) <= 1920

/**
 * What PlayScreen needs from an engine beyond Media3's [Player], which both expose (controls, next-episode card and a
 * future MediaSession only see [player]): loading a link, telling failures apart, the video view and the info panel.
 */
internal interface PlaybackEngine {
    val kind: EngineKind
    val player: Player
    /** What this playback downloads, for the info panel. */
    val traffic: Traffic
    /** Plays [link] from [positionMs], replacing what was playing. */
    fun load(link: ResolvedLink, positionMs: Long)
    /** Expired or broken link: worth asking the resolver for a fresh one. */
    fun isLinkFailure(e: PlaybackException): Boolean
    /** A hardware decoder held by another process: worth one retry. */
    fun isDecoderInitFailure(e: PlaybackException): Boolean
    var subtitleDelayMs: Int
    /** Whether the volume boost can act on this engine at all (it still can't on a bitstreamed track). */
    val boostable: Boolean
    /** Applies a [BOOST_LEVELS] level; ExoPlayer's boost is the LoudnessEnhancer on its audio session instead. */
    fun setVolumeBoost(percent: Int) {}
    /** Whether [setAudioDecoding] changes anything: mpv decodes everything itself. */
    val choosesDecoder: Boolean get() = false
    fun setAudioDecoding(mode: AudioDecoding) {}
    /** The audio output's configuration: true when bitstreaming, false for PCM, null before it is known. Compose state. */
    val outputBitstream: Boolean?
    /** Whether [f] would go out untouched (bitstream) on this device. */
    fun bitstreams(f: Format): Boolean
    /** A line under an audio track in the menu. */
    fun audioNote(ctx: Context, f: Format, supported: Boolean, selected: Boolean): String?
    @Composable fun Video(fit: VideoFit, controlsVisible: Boolean, style: SubtitleStyle, modifier: Modifier)
    /** The info panel; [reason] explains the Engine row. */
    @Composable fun Info(link: ResolvedLink, reason: EngineReason, modifier: Modifier)
    fun release()
}

/** The playing item: catalog key and session metadata (title, artwork; never the file URL, see PlayerSession.kt). */
internal fun mediaItem(link: ResolvedLink, req: PlayRequest): MediaItem =
    MediaItem.Builder().setUri(link.url).setMediaId(req.key).setMediaMetadata(sessionMetadata(sessionInfo(req))).build()

/** ExoPlayer with the parallel-range data source, trvl's renderers (audio route, DTS, subtitle delay) and PlayerView. */
@OptIn(UnstableApi::class)
internal class ExoEngine(
    context: Context, private val req: PlayRequest, assFileStyle: Boolean, dolbyVisionConvert: Boolean,
    /** [DisplayRate] sets the screen's rate, so Media3 must not ask for one of its own (Surface.setFrameRate). */
    screenRateMatched: Boolean,
    bufferBytes: Int?,
) : PlaybackEngine {
    override val kind = EngineKind.EXO
    // SSA/ASS keep the file's styling through libass unless the user asked for their own style (read once per player).
    private val styled = if (assFileStyle) StyledSubtitles.createOrNull() else null
    private val renderers = TrvlRenderersFactory(context, styled)
    private val facts = PlaybackFacts().apply { dolbyVision = DolbyVisionDevice.query(context) }
    override val traffic = Traffic()
    private val http = videoHttpFactory().setTransferListener(traffic)

    /**
     * MKV/MP4 extraction: libass's MKV support when styled ASS is on, wrapped by the Dolby Vision profile 7 → 8.1
     * conversion where the hardware needs it and the setting allows it (docs/dolby-vision.md). ExoPlayer only: MPV
     * demuxes with FFmpeg and gets neither.
     */
    private val extractors: androidx.media3.extractor.ExtractorsFactory = run {
        val base = styled?.extractors() ?: androidx.media3.extractor.DefaultExtractorsFactory()
        val converter = Dovi.converter.takeIf { dolbyVisionConvert }
        val device = facts.dolbyVision
        facts.convertDolbyVision = converter != null
        if (converter == null || device == null) base
        else DolbyVisionExtractorsFactory(base, converter) { codecs -> dolbyVisionDecision(codecs, device, true) }
    }

    /** Lets the decoder be chosen again while playing. */
    private class Selector(context: Context) : androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context) {
        fun chooseAgain() = invalidate(null)
    }
    // No tunneling (as Replayer: brief freezes on the Streamer). Never pick a track the device can't play (it
    // would stall): with none playable for a type, that type stays off.
    private val selector = Selector(context).apply {
        setParameters(buildUponParameters().setExceedRendererCapabilitiesIfNecessary(false))
    }

    override val player: ExoPlayer = run {
        // As any video app: take audio focus (pauses for a call, other media stops), and pause when headphones are
        // unplugged instead of carrying on through the speaker.
        val attributes = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        ExoPlayer.Builder(context, renderers).setTrackSelector(selector)
            .apply {
                if (bufferBytes != null) setLoadControl(
                    androidx.media3.exoplayer.DefaultLoadControl.Builder()
                        .setTargetBufferBytes(bufferBytes).build(),
                )
            }
            .setVideoChangeFrameRateStrategy(if (screenRateMatched) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .setAudioAttributes(attributes, true).setHandleAudioBecomingNoisy(true)
            // Session "skip back/forward" (Assistant, system controls) jumps as far as the on-screen buttons.
            .setSeekBackIncrementMs(SEEK_STEP_MS).setSeekForwardIncrementMs(SEEK_STEP_MS).build()
            .apply { styled?.bind(this); addAnalyticsListener(facts) }
    }

    private val main = android.os.Handler(player.applicationLooper)

    init {
        renderers.record.newPlayback()
        renderers.onSound = { heard, atUs -> main.post { onSound(heard, atUs) } }
    }

    /** Learns which device decoders work; one that has only ever given silence is dropped for FFmpeg ([DecoderRecord]). */
    private fun onSound(heard: Boolean, atUs: Long) {
        val name = facts.audio ?: return
        val mime = player.audioFormat?.sampleMimeType ?: return
        if (inAppDecoder(name)) { if (heard) renderers.record.heardInApp(mime, atUs); return }
        if (heard) { renderers.record.heard(name, mime); return }
        if (renderers.decoding != AudioDecoding.AUTO || !androidx.media3.decoder.ffmpeg.FfmpegLibrary.supportsFormat(mime)) return
        if (!renderers.record.silence(name, mime)) return
        android.util.Log.w("trvl.audio", "$name gives only silence for $mime: decoding in the app")
        selector.chooseAgain()
    }

    override val choosesDecoder = true
    override fun setAudioDecoding(mode: AudioDecoding) {
        if (renderers.decoding == mode) return
        renderers.decoding = mode
        selector.chooseAgain()
    }

    override fun load(link: ResolvedLink, positionMs: Long) {
        val source = link.usenet?.let { com.trvl.app.usenet.UsenetDataSource.Factory(it) } ?: ParallelHttpDataSource.Factory(http)
        player.setMediaSource(ProgressiveMediaSource.Factory(source, extractors).createMediaSource(mediaItem(link, req)))
        if (positionMs > 0) player.seekTo(positionMs)
        player.prepare()
        player.play()
    }

    override fun isLinkFailure(e: PlaybackException): Boolean {
        val code = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        return code in setOf(401, 403, 404, 410, 429, 500, 502, 503) ||
            e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
    }

    override fun isDecoderInitFailure(e: PlaybackException) = e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED

    override var subtitleDelayMs: Int
        get() = renderers.subtitleDelayMs
        set(v) { renderers.subtitleDelayMs = v }

    override val boostable = true
    override val outputBitstream: Boolean? get() = renderers.route.value?.bitstream

    override fun bitstreams(f: Format) = renderers.decoding != AudioDecoding.SOFTWARE && f.sampleMimeType in renderers.bitstreamMimes

    override fun audioNote(ctx: Context, f: Format, supported: Boolean, selected: Boolean): String? {
        val isDts = f.sampleMimeType?.startsWith("audio/vnd.dts") == true
        val route = if (selected) renderers.route.value else null
        return when {
            !supported -> ctx.getString(R.string.track_unsupported)
            isDts && renderers.dts == DtsOutput.DECODE -> ctx.getString(R.string.audio_dts_decoded)
            route != null && selected -> ctx.getString(if (route.bitstream) R.string.audio_out_bitstream else R.string.audio_out_pcm)
            else -> null
        }
    }

    @Composable
    override fun Video(fit: VideoFit, controlsVisible: Boolean, style: SubtitleStyle, modifier: Modifier) {
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    this.player = this@ExoEngine.player
                    useController = false
                    isFocusable = false
                    descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    keepScreenOn = true
                    subtitleView?.let { styled?.attach(it) }
                    // The scale depends on the laid-out sizes, which change with the video size and rotation.
                    findViewById<android.view.View>(androidx.media3.ui.R.id.exo_content_frame)
                        ?.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post { applyFit(this, currentFit) } }
                }
            },
            update = { view ->
                currentFit = fit
                applyFit(view, fit)
                view.subtitleView?.apply {
                    setBottomPaddingFraction(if (controlsVisible) SUBTITLE_BOTTOM_FRACTION_CONTROLS else SUBTITLE_BOTTOM_FRACTION)
                    setFractionalTextSize(style.fraction)
                    setStyle(style.toCaptionStyle())
                }
                styled?.setSizePercent(style.size)
            },
            modifier = modifier,
        )
    }

    /** The mode last applied, for re-applying it after a layout change. */
    private var currentFit = VideoFit.FIT

    @Composable
    override fun Info(link: ResolvedLink, reason: EngineReason, modifier: Modifier) = InfoPanel(player, renderers, facts, traffic, link, reason, modifier)

    override fun release() = player.release()
}

/** How many real pixels of the screen one of the app's covers, across: 2 on a 4K TV with a 1080p interface, 1 on phones. */
private fun screenPixelsPerPixel(view: android.view.View): Float {
    val display = view.display ?: return 1f
    val app = android.graphics.Point().also { @Suppress("DEPRECATION") display.getRealSize(it) }
    // The mode is in the panel's own orientation: long side against long side.
    val real = maxOf(display.mode.physicalWidth, display.mode.physicalHeight)
    return real.toFloat() / maxOf(app.x, app.y).coerceAtLeast(1)
}

/**
 * TVs lay the app out at 1080p on a 4K screen. MediaCodec draws at the video's size whatever the view's; mpv draws at the
 * surface's, so a 4K video lost its detail. A smaller one keeps the view's size: mpv enlarging it to 4K itself showed
 * 8 frames a second on the Streamer, and the screen's hardware does it for free.
 */
private fun sizeSurface(view: SurfaceView, video: MpvTrack?) {
    val scale = screenPixelsPerPixel(view)
    if (scale > 1f && view.width > 0 && ((video?.width ?: 0) > view.width || (video?.height ?: 0) > view.height)) {
        view.holder.setFixedSize((view.width * scale).toInt(), (view.height * scale).toInt())
    } else view.holder.setSizeFromLayout()
}

/** libmpv ([MpvPlayer]) on a SurfaceView. mpv reads through the same parallel-range data source ([MpvStream]). */
@OptIn(UnstableApi::class)
@androidx.annotation.RequiresApi(26)
internal class MpvEngine(context: Context, private val req: PlayRequest, private val assFileStyle: Boolean, bufferBytes: Int?) : PlaybackEngine {
    override val kind = EngineKind.MPV
    override val player = MpvPlayer(context, bufferBytes)
    override val traffic get() = player.traffic

    override fun load(link: ResolvedLink, positionMs: Long) = player.load(link.url, positionMs, mediaItem(link, req), link.usenet)

    // MpvPlayer reports every failure to open or read the stream as a network error, so a fresh link is resolved.
    override fun isLinkFailure(e: PlaybackException) = e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
    override fun isDecoderInitFailure(e: PlaybackException) = false

    override var subtitleDelayMs: Int
        get() = player.subtitleDelayMs
        set(v) { player.subtitleDelayMs = v }

    // mpv's own software volume: there is no Android audio session to put a LoudnessEnhancer on.
    override val boostable = true
    override val outputBitstream: Boolean? get() = player.outputBitstream
    override fun setVolumeBoost(percent: Int) = player.setVolumeBoost(percent)

    override fun bitstreams(f: Format) = false // mpv decodes everything

    override fun audioNote(ctx: Context, f: Format, supported: Boolean, selected: Boolean): String? = when {
        !selected -> null
        bitstreams(f) -> ctx.getString(R.string.audio_out_bitstream)
        else -> ctx.getString(R.string.audio_out_pcm)
    }

    @Composable
    override fun Video(fit: VideoFit, controlsVisible: Boolean, style: SubtitleStyle, modifier: Modifier) {
        AndroidView(
            factory = { SurfaceView(it).apply { holder.addCallback(player); keepScreenOn = true } },
            update = { view ->
                sizeSurface(view, player.video)
                player.setProperties(mpvFitProperties(fit) + mpvSubtitleProperties(style, controlsVisible, player.fontFamily(style.font), assFileStyle))
            },
            modifier = modifier,
        )
    }

    @Composable
    override fun Info(link: ResolvedLink, reason: EngineReason, modifier: Modifier) = MpvInfoPanel(player, link, reason, modifier)

    override fun release() = player.release()
}

/**
 * Media3's ZOOM resize mode makes its content frame larger than the screen, and the subtitles live inside that frame,
 * so they were cut off. The frame stays on FIT; the mode becomes a scale of the frame and the subtitles get the
 * inverse scale, which keeps them in the fitted box, on screen and undistorted.
 */
@OptIn(UnstableApi::class)
private fun applyFit(view: PlayerView, fit: VideoFit) {
    val frame = view.findViewById<androidx.media3.ui.AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame) ?: return
    frame.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
    val (sx, sy) = videoScale(fit, frame.width, frame.height, view.width, view.height)
    frame.scaleX = sx
    frame.scaleY = sy
    view.subtitleView?.apply {
        scaleX = 1f / sx
        scaleY = 1f / sy
        // libass's overlay draws in video coordinates (signs, positioned lines): it must scale with the picture, so
        // it cancels its parent's inverse scale. All of these share the same centre, so the pivots line up.
        for (i in 0 until childCount) getChildAt(i).takeIf { it is AssSubtitleView }?.apply { scaleX = sx; scaleY = sy }
    }
}
