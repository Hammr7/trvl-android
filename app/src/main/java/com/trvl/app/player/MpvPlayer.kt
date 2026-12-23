package com.trvl.app.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.SurfaceHolder
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.trvl.app.BuildConfig
import dev.jdtech.mpv.MPVLib
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * libmpv behind Media3's [Player] interface, so the controls, the next-episode card and (later) a MediaSession drive
 * it exactly as they drive ExoPlayer. mpv reads the video through the app's own data source ([MpvStream], `trvl://`:
 * parallel ranges, the same HTTP rules as ExoPlayer), demuxes with FFmpeg into its RAM cache, renders subtitles with
 * libass, and outputs audio through AudioTrack.
 *
 * Threading: Media3 calls arrive on the main looper and reach mpv through [MpvCore]'s thread, because every mpv call
 * waits for mpv's core; mpv's events arrive on its own thread and are posted back.
 */
@OptIn(UnstableApi::class)
@androidx.annotation.RequiresApi(26)
class MpvPlayer(private val context: Context, bufferBytes: Int? = null) : SimpleBasePlayer(Looper.getMainLooper()), MPVLib.EventObserver, SurfaceHolder.Callback {
    private val main = Handler(Looper.getMainLooper())
    private val mpv = MPVLib.create(context.applicationContext) ?: throw IllegalStateException("libmpv failed to start")

    private val core = MpvCore()

    // Audio focus and unplugged headphones: what ExoPlayer does with setAudioAttributes(…, true) and
    // setHandleAudioBecomingNoisy(true).
    private val audio = context.getSystemService(AudioManager::class.java)
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setOnAudioFocusChangeListener({ change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause()
        }, main)
        .build()

    private fun requestFocus() { audio.requestAudioFocus(focusRequest) }
    private fun abandonFocus() { audio.abandonAudioFocusRequest(focusRequest) }

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) { if (!released) pause() }
    }



    /** The system font files linked for libass (see [prepareFonts]). */
    private val fontFiles: List<String>

    /** The family name mpv knows trvl's subtitle font [id] by. */
    fun fontFamily(id: String): String = MpvFonts.family(id, fontFiles)

    // Written from mpv's thread, read from the main one.
    @Volatile private var positionMs = 0L
    @Volatile private var cacheMs = 0L

    private var mediaItem: MediaItem? = null
    private var usenet: com.trvl.app.usenet.UsenetStream? = null
    private var pendingUrl: String? = null
    /** The `trvl://` URI mpv is playing (see [MpvStream]); never the real URL. */
    private var streamUri: String? = null
    private var startMs = 0L
    private var surfaceReady = false
    private var loaded = false
    private var durationMs = C.TIME_UNSET
    private var playWhenReady = false
    private var buffering = true
    private var seeking = false
    private var ended = false
    @Volatile private var released = false
    /** Held by property reads, so [handleRelease] never frees mpv's core under one. */
    private val coreLock = Any()
    private var firstFrame = false
    private var tracks = emptyList<MpvTrack>()
    private var trackParams = TrackSelectionParameters.DEFAULT
    private var speed = 1f
    val traffic = Traffic()
    private var error: PlaybackException? = null

    init {
        fun opt(name: String, value: String) { mpv.setOptionString(name, value) }
        // Nothing from outside the app: no config files, scripts, youtube-dl hook or default key bindings.
        opt("config", "no"); opt("load-scripts", "no"); opt("ytdl", "no"); opt("input-default-bindings", "no")
        opt("idle", "yes"); opt("keep-open", "yes")
        opt("vo", "gpu"); opt("gpu-context", "android"); opt("opengl-es", "yes"); opt("force-window", "no")
        opt("hwdec", "mediacodec,mediacodec-copy"); opt("hwdec-codecs", "all")
        // audio-spdif stays off: with it this libmpv shows one frame and waits for audio that never comes (docs/ui.md).
        opt("ao", "audiotrack,opensles")
        // Room for the volume boost (mpvBoostVolume); mpv's default max is 130.
        opt("volume-max", "$MPV_VOLUME_MAX")
        // Network: TLS verified against Android's system CAs; trvl's own User-Agent; a RAM cache, nothing on disk.
        opt("tls-verify", "yes"); opt("tls-ca-file", writeSystemCas(context).path)
        opt("user-agent", "trvl-android/${BuildConfig.VERSION_NAME}")
        opt("network-timeout", "30"); opt("cache", "yes"); opt("cache-on-disk", "no")
        val backBytes = bufferBytes?.div(3) ?: (32 * 1024 * 1024)
        opt("demuxer-max-bytes", (bufferBytes?.minus(backBytes) ?: (64 * 1024 * 1024)).toString())
        opt("demuxer-max-back-bytes", backBytes.toString())
        // Subtitles: libass with the fonts in the file (MKV attachments) and a few system ones (no fontconfig scan).
        val fonts = prepareFonts(context)
        fontFiles = fonts.list()?.toList().orEmpty()
        opt("sub-font-provider", "none"); opt("sub-fonts-dir", fonts.path); opt("embeddedfonts", "yes")
        opt("sub-codepage", "auto")
        mpv.init()
        // Fail closed: without the protocol mpv would have to open the URL itself, outside the app's HTTP rules.
        if (!MpvStream.register(mpv)) {
            mpv.destroy()
            throw IllegalStateException("trvl:// stream protocol unavailable")
        }
        mpv.addObserver(this)
        for ((name, format) in OBSERVED) mpv.observeProperty(name, format)
        main.postDelayed(::checkCore, CORE_CHECK_MS)
        ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** A core that stopped answering is an error of its own: the other engine takes over, or the viewer is told. */
    private fun checkCore() {
        if (released) return
        if (core.check { mpv.getPropertyBoolean("pause") }) {
            fail(PlaybackException("mpv: not responding", null, PlaybackException.ERROR_CODE_TIMEOUT))
        } else main.postDelayed(::checkCore, CORE_CHECK_MS)
    }

    /** Plays [url] from [positionMs]; replaces whatever was playing. Waits for the surface if it isn't there yet. */
    fun load(url: String, positionMs: Long, item: MediaItem, stream: com.trvl.app.usenet.UsenetStream? = null) {
        require(if (stream == null) isPlayableUrl(url) else url == "usenet:video")
        usenet = stream
        mediaItem = item; startMs = positionMs; this.positionMs = positionMs
        loaded = false; ended = false; error = null; buffering = true; firstFrame = false; tracks = emptyList(); durationMs = C.TIME_UNSET
        pendingUrl = url
        playWhenReady = true
        requestFocus()
        if (surfaceReady) startPending()
        invalidateState()
    }

    private fun startPending() {
        val url = pendingUrl ?: return
        pendingUrl = null
        MpvStream.forget(streamUri)
        val uri = MpvStream.uriFor(url, usenet, traffic).also { streamUri = it }
        val paused = !playWhenReady
        val start = "start=%.3f".format(java.util.Locale.ROOT, startMs / 1000.0)
        core.send { mpv.setPropertyBoolean("pause", paused); mpv.command(arrayOf("loadfile", uri, "replace", "-1", start)) }
    }

    /** Applies mpv properties (subtitle style, fit); bad values are mpv's to refuse, so failures are ignored. */
    fun setProperties(props: List<Pair<String, String>>) {
        core.send { for ((k, v) in props) runCatching { mpv.setPropertyString(k, v) } }
    }

    var subtitleDelayMs: Int = 0
        set(v) { field = v; core.send { mpv.setPropertyDouble("sub-delay", v / 1000.0) } }

    /** For the info panel: a property as mpv formats it, or null. */
    fun property(name: String): String? = synchronized(coreLock) {
        if (released) null else runCatching { mpv.getPropertyString(name) }.getOrNull()
    }

    // Surface (SurfaceView in [MpvVideo]).
    override fun surfaceCreated(holder: SurfaceHolder) {
        if (released) return
        val surface = holder.surface
        core.send { mpv.attachSurface(surface); mpv.setOptionString("force-window", "yes") }
        surfaceReady = true
        if (pendingUrl != null) startPending() else core.send { mpv.setPropertyString("vo", "gpu") }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        core.send { mpv.setPropertyString("android-surface-size", "${width}x$height") }
        // Paused, mpv draws nothing new, and the last frame stayed cut or stretched on a turned screen. A picture setting
        // moved by nothing makes it draw again, once the surface has really changed.
        main.removeCallbacks(redraw)
        main.postDelayed(redraw, REDRAW_MS)
    }

    private val redraw = Runnable {
        if (!released && !playWhenReady) core.send {
            mpv.setPropertyDouble("video-pan-x", 0.0001)
            mpv.setPropertyDouble("video-pan-x", 0.0)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        // Android takes the surface back when this returns.
        core.sendAndWait {
            mpv.setPropertyString("vo", "null")
            mpv.setOptionString("force-window", "no")
            mpv.detachSurface()
        }
    }

    // mpv → state (mpv's thread).
    override fun eventProperty(property: String, value: Double) {
        when (property) {
            "time-pos" -> { positionMs = (value * 1000).toLong(); return }
            "demuxer-cache-duration" -> { cacheMs = (value * 1000).toLong(); return }
        }
        main.post {
            when (property) {
                "duration" -> durationMs = (value * 1000).toLong()
                "speed" -> speed = value.toFloat()
            }
            invalidateIfAlive()
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        main.post {
            when (property) {
                "paused-for-cache" -> buffering = value
                "seeking" -> seeking = value
                "eof-reached" -> if (value) onEof()
            }
            invalidateIfAlive()
        }
    }

    override fun eventProperty(property: String) {
        // A string property with no value (audio not started, or stopped) arrives here.
        if (property == AUDIO_OUT_FORMAT) { main.post { outputBitstream = null }; return }
        if (property != "track-list") return
        val list = readTracks()
        main.post { tracks = list; video = list.firstOrNull { it.type == "video" && it.selected }; logTracks(list); invalidateIfAlive() }
    }

    override fun eventProperty(property: String, value: Long) {}
    override fun eventProperty(property: String, value: String) {
        if (property == AUDIO_OUT_FORMAT) main.post { outputBitstream = mpvOutputBitstream(value) }
    }

    /**
     * Whether mpv's audio output is passthrough (`spdif-*`) rather than PCM, from mpv's own `audio-out-params`;
     * null before audio starts. Compose state.
     */
    var outputBitstream by mutableStateOf<Boolean?>(null)
        private set

    /** The video track playing, for the size of its surface. Compose state. */
    var video by mutableStateOf<MpvTrack?>(null)
        private set

    /** Volume boost as mpv's software volume ([mpvBoostVolume]); it can't act on a passthrough track. */
    fun setVolumeBoost(percent: Int) {
        core.send { mpv.setPropertyInt("volume", mpvBoostVolume(percent)) }
    }

    override fun event(eventId: Int) {
        main.post {
            when (eventId) {
                MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> { loaded = true; ended = false }
                MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> { buffering = false; if (loaded && !firstFrame) { firstFrame = true; newFrame = true } }
            }
            invalidateIfAlive()
        }
    }

    override fun eventEndFile(reason: Int, error: Int) {
        if (reason != MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR) return
        main.post {
            // Opening the stream failed (expired link, HTTP error, unreachable): a network error, so PlayScreen re-resolves.
            val code = if (error == MPVLib.MpvError.MPV_ERROR_LOADING_FAILED) PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                else PlaybackException.ERROR_CODE_DECODING_FAILED
            fail(PlaybackException("mpv: ${mpvErrorName(error)}", null, code))
        }
    }

    /**
     * With keep-open, mpv stops on the last frame. A read that failed (expired link, server error), or an end far from
     * the duration, means the stream broke: a network error, so PlayScreen re-resolves; otherwise it is the end.
     */
    private fun onEof() {
        val d = durationMs
        if (MpvStream.entry(streamUri)?.failed == true || (d > 0 && positionMs < d - EARLY_EOF_MS)) {
            fail(PlaybackException("mpv: stream ended early", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        } else ended = true
    }

    private fun fail(e: PlaybackException) {
        error = e; playWhenReady = false
        invalidateIfAlive()
    }

    private var newFrame = false

    private fun invalidateIfAlive() { if (!released) invalidateState() }

    override fun getState(): State {
        val item = mediaItem
        val builder = State.Builder()
            .setAvailableCommands(COMMANDS)
            // As far as the on-screen buttons jump, as on ExoPlayer.
            .setSeekBackIncrementMs(SEEK_STEP_MS).setSeekForwardIncrementMs(SEEK_STEP_MS)
            .setPlayWhenReady(playWhenReady, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setTrackSelectionParameters(trackParams)
            .setPlayerError(error)
            .setNewlyRenderedFirstFrame(newFrame.also { newFrame = false })
        if (item == null) return builder.setPlaybackState(STATE_IDLE).build()
        val state = when {
            error != null || released -> STATE_IDLE
            ended -> STATE_ENDED
            !loaded || buffering || seeking -> STATE_BUFFERING
            else -> STATE_READY
        }
        return builder
            .setPlaylist(listOf(
                MediaItemData.Builder("mpv").setMediaItem(item).setTracks(mediaTracks(tracks))
                    .setDurationUs(if (durationMs > 0) durationMs * 1000 else C.TIME_UNSET).setIsSeekable(true).build(),
            ))
            .setPlaybackState(state)
            .setIsLoading(state == STATE_BUFFERING)
            .setContentPositionMs { positionMs }
            .setContentBufferedPositionMs { positionMs + cacheMs }
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        this.playWhenReady = playWhenReady
        if (playWhenReady) requestFocus()
        core.send { mpv.setPropertyBoolean("pause", !playWhenReady) }
        return Futures.immediateVoidFuture()
    }

    /** Retry after an error (the error screen's Retry): load the same URL again where it stopped. */
    override fun handlePrepare(): ListenableFuture<*> {
        if (error != null && lastUrl != null) { val item = mediaItem!!; load(lastUrl!!, positionMs, item, usenet) }
        return Futures.immediateVoidFuture()
    }

    private val lastUrl: String? get() = runCatching { mediaItem?.localConfiguration?.uri?.toString() }.getOrNull()

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (positionMs == C.TIME_UNSET) return Futures.immediateVoidFuture()
        this.positionMs = positionMs
        ended = false
        if (loaded) core.send { mpv.command(arrayOf("seek", "%.3f".format(java.util.Locale.ROOT, positionMs / 1000.0), "absolute")) }
        else startMs = positionMs
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        speed = playbackParameters.speed
        val value = speed.toDouble()
        core.send { mpv.setPropertyDouble("speed", value) }
        return Futures.immediateVoidFuture()
    }

    /** The controls pick a track with an override on its group (id "mpv:<type>:<id>"), or turn subtitles off. */
    override fun handleSetTrackSelectionParameters(trackSelectionParameters: TrackSelectionParameters): ListenableFuture<*> {
        trackParams = trackSelectionParameters
        fun pick(type: Int, prop: String, prefix: String) {
            if (trackSelectionParameters.disabledTrackTypes.contains(type)) { core.send { mpv.setPropertyString(prop, "no") }; return }
            val id = trackSelectionParameters.overrides.values.firstOrNull { it.mediaTrackGroup.id.startsWith(prefix) }
                ?.mediaTrackGroup?.id?.removePrefix(prefix)?.toIntOrNull() ?: return
            core.send { mpv.setPropertyInt(prop, id) }
        }
        pick(C.TRACK_TYPE_AUDIO, "aid", "mpv:audio:")
        pick(C.TRACK_TYPE_TEXT, "sid", "mpv:sub:")
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        core.send { mpv.command(arrayOf("stop")) }
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        if (!released) {
            released = true
            runCatching { context.unregisterReceiver(noisy) }
            abandonFocus()
            main.removeCallbacksAndMessages(null)
            // First, so a connection still being opened can't hold up destroy, which waits for mpv's threads.
            MpvStream.release(streamUri)
            // A stuck core is never freed: its thread keeps it, and the decoder it waits for, until the app closes.
            core.close {
                mpv.removeObserver(this)
                synchronized(coreLock) { mpv.destroy() }
            }
        }
        return Futures.immediateVoidFuture()
    }

    private fun readTracks(): List<MpvTrack> {
        val n = mpv.getPropertyInt("track-list/count") ?: return emptyList()
        return (0 until n).mapNotNull { i ->
            fun s(k: String) = mpv.getPropertyString("track-list/$i/$k")
            fun int(k: String) = mpv.getPropertyInt("track-list/$i/$k")
            fun flag(k: String) = mpv.getPropertyBoolean("track-list/$i/$k") == true
            MpvTrack(
                id = int("id") ?: return@mapNotNull null, type = s("type") ?: return@mapNotNull null, srcId = int("src-id"),
                lang = s("lang"), title = s("title"), codec = s("codec"), profile = s("codec-profile"),
                selected = flag("selected"), forced = flag("forced"), default = flag("default"),
                channels = int("demux-channel-count"), sampleRate = int("demux-samplerate"),
                width = int("demux-w"), height = int("demux-h"), fps = mpv.getPropertyDouble("track-list/$i/demux-fps"),
            )
        }
    }

    private fun logTracks(list: List<MpvTrack>) = list.forEach {
        Log.i("trvl.tracks", "mpv ${if (it.selected) "*" else " "} ${it.type} ${it.codec} ${it.profile ?: ""} " +
            "${it.width ?: 0}x${it.height ?: 0} ${it.channels ?: 0}ch ${it.sampleRate ?: 0}Hz lang=${it.lang} title=${it.title}")
    }

    companion object {
        private const val EARLY_EOF_MS = 30_000L
        private const val CORE_CHECK_MS = 4_000L
        private const val REDRAW_MS = 300L

        private const val AUDIO_OUT_FORMAT = "audio-out-params/format"
        private val OBSERVED = listOf(
            "time-pos" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "duration" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "demuxer-cache-duration" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "speed" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "paused-for-cache" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "seeking" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "eof-reached" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "track-list" to MPVLib.MpvFormat.MPV_FORMAT_NONE,
            AUDIO_OUT_FORMAT to MPVLib.MpvFormat.MPV_FORMAT_STRING,
        )

        private val COMMANDS = Player.Commands.Builder().addAll(
            COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP, COMMAND_RELEASE, COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            COMMAND_SET_SPEED_AND_PITCH, COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE, COMMAND_GET_TRACKS,
            COMMAND_SET_TRACK_SELECTION_PARAMETERS, COMMAND_GET_METADATA,
            // MediaSession "skip back/forward" (Assistant, system controls); SimpleBasePlayer turns them into handleSeek.
            COMMAND_SEEK_BACK, COMMAND_SEEK_FORWARD,
        ).build()

        /** mpv's tracks as Media3 [Tracks]: one group per track, every one playable (mpv decodes them all). */
        fun mediaTracks(list: List<MpvTrack>): Tracks = Tracks(list.mapNotNull { t ->
            val type = when (t.type) { "video" -> C.TRACK_TYPE_VIDEO; "audio" -> C.TRACK_TYPE_AUDIO; "sub" -> C.TRACK_TYPE_TEXT; else -> return@mapNotNull null }
            val format = Format.Builder()
                // The container's id (MKV TrackNumber), as ExoPlayer's: a pick saved on one engine is found on the other.
                .setId(t.srcId?.toString() ?: "mpv${t.id}")
                .setSampleMimeType(mpvCodecMime(t.type, t.codec, t.profile))
                .setLanguage(t.lang).setLabel(t.title)
                .setChannelCount(t.channels ?: Format.NO_VALUE).setSampleRate(t.sampleRate ?: Format.NO_VALUE)
                .setWidth(t.width ?: Format.NO_VALUE).setHeight(t.height ?: Format.NO_VALUE)
                .setFrameRate(t.fps?.toFloat() ?: Format.NO_VALUE.toFloat())
                .setSelectionFlags((if (t.forced) C.SELECTION_FLAG_FORCED else 0) or (if (t.default) C.SELECTION_FLAG_DEFAULT else 0))
                .build()
            Tracks.Group(TrackGroup("mpv:${t.type}:${t.id}", format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(t.selected))
        })

        /** Android's system CAs as one PEM file, for mpv's TLS (mbedTLS can't read Android's store). User CAs are left out. */
        private fun writeSystemCas(context: Context): File {
            val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            val pem = StringBuilder()
            val encoder = Base64.getMimeEncoder(64, "\n".toByteArray())
            for (alias in store.aliases()) {
                if (!alias.startsWith("system:")) continue
                val cert = store.getCertificate(alias) as? X509Certificate ?: continue
                pem.append("-----BEGIN CERTIFICATE-----\n").append(encoder.encodeToString(cert.encoded)).append("\n-----END CERTIFICATE-----\n")
            }
            return File(context.noBackupFilesDir, "mpv-cacert.pem").apply { writeText(pem.toString()) }
        }

        /**
         * A folder of links to a few system fonts, given to libass: loading /system/fonts whole would read hundreds of
         * MB. Returns the folder; [MpvFonts] picks the files and names their families.
         */
        private fun prepareFonts(context: Context): File {
            val dir = File(context.noBackupFilesDir, "mpv-fonts")
            dir.deleteRecursively(); dir.mkdirs()
            val available = if (android.os.Build.VERSION.SDK_INT >= 29) {
                runCatching { android.graphics.fonts.SystemFonts.getAvailableFonts().mapNotNull { it.file } }.getOrDefault(emptyList())
            } else File("/system/fonts").listFiles().orEmpty().toList()
            for (file in MpvFonts.pick(available.map { it.name }).mapNotNull { n -> available.firstOrNull { it.name == n } }) {
                runCatching { android.system.Os.symlink(file.path, File(dir, file.name).path) }
            }
            return dir
        }
    }
}
