package com.trvl.app.player

import com.trvl.app.data.SubtitleStyle
import kotlin.math.roundToInt

/*
 * Pure mappings from trvl's settings and mpv's property values, kept apart from libmpv so they are unit-tested.
 * mpv sizes subtitles in "scaled pixels": the window is 720 of them tall whatever its real size.
 */

private const val MPV_SCALED_HEIGHT = 720f

/** Bottom margin of plain-text subtitles, as `SubtitleView.setBottomPaddingFraction` uses in the ExoPlayer path. */
const val SUBTITLE_BOTTOM_FRACTION = 0.08f
const val SUBTITLE_BOTTOM_FRACTION_CONTROLS = 0.3f

/** `#AARRGGBB`, the colour format mpv's options take. */
fun mpvColour(argb: Int): String = "#%08X".format(argb)

/**
 * The user's [SubtitleStyle] as mpv properties, so a subtitle looks the same on both engines. [controlsVisible]
 * raises plain-text subtitles above the controls, as the ExoPlayer path does.
 *
 * The rule (docs/ui.md, Player → Subtitle style): plain-text subtitles (SRT, WebVTT, text tracks without their own
 * styles) take every option; SSA/ASS keep the file's own fonts, colours, positions and effects, and only the size
 * applies to them (`sub-ass-override=scale` scales them by `sub-scale`). Bitmap subtitles (PGS, VobSub) are
 * pictures: only their position and size can change, and mpv leaves those to the file.
 */
fun mpvSubtitleProperties(style: SubtitleStyle, controlsVisible: Boolean, fontFamily: String, assFileStyle: Boolean = true): List<Pair<String, String>> {
    val bottom = if (controlsVisible) SUBTITLE_BOTTOM_FRACTION_CONTROLS else SUBTITLE_BOTTOM_FRACTION
    return listOf(
        // Same text height as ExoPlayer's SubtitleView at 100 % (a fraction of the picture height); the user's size is
        // sub-scale, which also scales SSA/ASS under sub-ass-override=scale.
        "sub-font-size" to (MPV_SCALED_HEIGHT * SubtitleStyle.DEFAULT_FRACTION).roundToInt().toString(),
        "sub-scale" to "%.2f".format(java.util.Locale.ROOT, style.size / 100f),
        "sub-font" to fontFamily,
        "sub-color" to mpvColour(style.textArgb),
        // A box behind each line, no outline or shadow: what CaptionStyleCompat(EDGE_TYPE_NONE, box colour) draws.
        "sub-border-style" to "background-box",
        "sub-back-color" to mpvColour(style.backgroundArgb),
        "sub-outline-size" to "0",
        "sub-shadow-offset" to "0",
        "sub-align-y" to "bottom",
        "sub-margin-y" to (MPV_SCALED_HEIGHT * bottom).roundToInt().toString(),
        // UserPrefs.assFileStyle, the same rule as on ExoPlayer: the file's styles (scaled), or the user's style forced.
        "sub-ass-override" to if (assFileStyle) "scale" else "force",
    )
}

/**
 * [VideoFit] as mpv properties (one mode list for both engines). mpv has no laid-out frame to scale, so Cinema is a
 * fixed zoom of the fitted picture: ×[MPV_CINEMA_SCALE] (2.39 / (16/9)), which on a 16:9 screen crops the bars of a
 * scope film baked into a 16:9 file and fills the screen with a real 2.39:1 file, exactly as ExoPlayer does there.
 * On wider phone screens it is close, not identical, to ExoPlayer's [videoScale].
 */
fun mpvFitProperties(fit: VideoFit): List<Pair<String, String>> = when (fit) {
    VideoFit.FIT -> listOf("keepaspect" to "yes", "panscan" to "0.0", "video-zoom" to "0")
    VideoFit.ZOOM -> listOf("keepaspect" to "yes", "panscan" to "1.0", "video-zoom" to "0")
    VideoFit.CINEMA -> listOf("keepaspect" to "yes", "panscan" to "0.0",
        "video-zoom" to "%.4f".format(java.util.Locale.ROOT, kotlin.math.log2(MPV_CINEMA_SCALE)))
    VideoFit.STRETCH -> listOf("keepaspect" to "no", "panscan" to "0.0", "video-zoom" to "0")
}

/** Cinema on mpv: a 2.39:1 film inside a 16:9 picture, enlarged to fill a 16:9 screen. */
const val MPV_CINEMA_SCALE = CINEMA_ASPECT / (16f / 9f)

/** mpv codec name → the Media3 mime type the controls and info panel already know. */
fun mpvCodecMime(type: String, codec: String?, profile: String? = null): String? = when (type) {
    "audio" -> when (codec) {
        "ac3" -> "audio/ac3"
        "eac3" -> "audio/eac3"
        "truehd", "mlp" -> "audio/true-hd"
        "dts" -> if (profile != null && profile.contains("HD")) "audio/vnd.dts.hd" else "audio/vnd.dts"
        "aac" -> "audio/mp4a-latm"
        "opus" -> "audio/opus"
        "flac" -> "audio/flac"
        "mp3" -> "audio/mpeg"
        "vorbis" -> "audio/vorbis"
        null -> null
        else -> "audio/x-$codec"
    }
    "video" -> when (codec) {
        "hevc" -> "video/hevc"
        "h264" -> "video/avc"
        "av1" -> "video/av01"
        "vp9" -> "video/x-vnd.on2.vp9"
        "mpeg2video" -> "video/mpeg2"
        null -> null
        else -> "video/x-$codec"
    }
    "sub" -> when (codec) {
        "subrip" -> "application/x-subrip"
        "ass", "ssa" -> "text/x-ssa"
        "webvtt" -> "text/vtt"
        "mov_text" -> "application/x-quicktime-tx3g"
        "hdmv_pgs_subtitle" -> "application/pgs"
        "dvd_subtitle" -> "application/vobsub"
        "dvb_subtitle" -> "application/dvbsubs"
        null -> null
        else -> "text/x-$codec"
    }
    else -> null
}

/**
 * The `audio-spdif` value: the codecs mpv sends out untouched (IEC 61937), only those the output takes directly.
 * [direct] answers per mpv codec name, from the hardware (AudioTrack.isDirectPlaybackSupported). Empty: decode all.
 */
fun mpvSpdif(direct: (String) -> Boolean): String =
    listOf("ac3", "eac3", "dts", "dts-hd", "truehd").filter(direct).joinToString(",")

/** One entry of mpv's `track-list`. [srcId]: the container's own id (MKV TrackNumber), as ExoPlayer's Format.id. */
data class MpvTrack(
    val id: Int,
    val type: String,
    val srcId: Int?,
    val lang: String?,
    val title: String?,
    val codec: String?,
    val profile: String?,
    val selected: Boolean,
    val forced: Boolean,
    val default: Boolean,
    val channels: Int?,
    val sampleRate: Int?,
    val width: Int?,
    val height: Int?,
    val fps: Double?,
)

/** mpv's error codes worth telling apart; mpv_error_string values. */
fun mpvErrorName(code: Int): String = when (code) {
    -13 -> "loading failed"
    -14 -> "audio output init failed"
    -15 -> "video output init failed"
    -16 -> "nothing to play"
    -17 -> "unrecognized file format"
    -18 -> "not supported"
    else -> "error $code"
}

/** Only http(s) reaches mpv: FFmpeg would otherwise open file://, pipes and other protocols. */
fun isPlayableUrl(url: String): Boolean = url.startsWith("https://") || url.startsWith("http://")
