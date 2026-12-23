package com.trvl.app.player

import android.content.Context
import androidx.annotation.OptIn
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.util.Log
import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.trvl.app.R
import com.trvl.app.nebula.ResolvedLink
import com.trvl.app.ui.Tokens
import kotlinx.coroutines.delay
import java.net.URI

/**
 * What the player found and picked, kept from the start so the panel can show it later. Also logs every track's
 * Format, and which are selected, whenever either changes ("trvl.tracks"): diagnose formats from this, never from an error message.
 */
@UnstableApi
class PlaybackFacts : AnalyticsListener {
    var video by mutableStateOf<String?>(null)
    var audio by mutableStateOf<String?>(null)

    /** Times the output ran out of sound data. */
    var audioDropouts by mutableStateOf(0)
    override fun onAudioUnderrun(e: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) { audioDropouts++ }
    override fun onVideoDecoderInitialized(e: AnalyticsListener.EventTime, name: String, initializedTimestampMs: Long, initializationDurationMs: Long) { video = name }
    override fun onAudioDecoderInitialized(e: AnalyticsListener.EventTime, name: String, initializedTimestampMs: Long, initializationDurationMs: Long) { audio = name }

    private var logged: List<Pair<Format, Boolean>> = emptyList()

    /** The file's Dolby Vision profile 7 track, if it has one; set from the loading thread. */
    @Volatile internal var dolbyVision: DvTrack? = null

    override fun onTracksChanged(e: AnalyticsListener.EventTime, tracks: androidx.media3.common.Tracks) {
        val formats = tracks.groups.flatMap { g -> (0 until g.length).map { g.getTrackFormat(it) to g.isTrackSelected(it) } }
        if (formats.isEmpty() || formats == logged) return
        logged = formats
        tracks.groups.forEach { g ->
            (0 until g.length).forEach { i ->
                val f = g.getTrackFormat(i)
                Log.i("trvl.tracks", "${if (g.isTrackSelected(i)) "*" else " "} ${f.sampleMimeType} codecs=${f.codecs} " +
                    "${f.width}x${f.height} ${f.channelCount}ch ${f.sampleRate}Hz ${f.averageBitrate}bps lang=${f.language} " +
                    "label=${f.label} supported=${g.isTrackSupported(i)}")
            }
        }
    }
}

internal data class InfoSection(val title: String, val rows: List<Pair<String, String>>)

/**
 * Everything about what is playing and how, in the app's language: a label/value table in four sections, refreshed
 * every second. Values come from the stream and the hardware as they are now, never from the catalog.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun InfoPanel(player: ExoPlayer, renderers: TrvlRenderersFactory, decoders: PlaybackFacts, traffic: Traffic, link: ResolvedLink, reason: EngineReason, modifier: Modifier) {
    val ctx = LocalContext.current
    var sections by remember { mutableStateOf<List<InfoSection>>(emptyList()) }
    LaunchedEffect(player) {
        while (true) {
            sections = listOf(videoSection(ctx, player, decoders, reason), audioSection(ctx, player, renderers, decoders), fileSection(ctx, player, link, traffic), deviceSection(ctx))
            delay(1000)
        }
    }
    InfoFrame(sections, modifier)
}

/** The Engine row: the engine and, when it isn't simply the chosen one, why. */
internal fun engineLabel(ctx: Context, engine: String, reason: EngineReason): String = when (reason) {
    EngineReason.CHOSEN -> engine
    EngineReason.HDR -> ctx.getString(R.string.info_engine_why, engine, ctx.getString(R.string.info_engine_hdr))
    EngineReason.FALLBACK -> ctx.getString(R.string.info_engine_why, engine, ctx.getString(R.string.info_engine_fallback))
}

/** The panel itself, for either engine: two columns of [Section]s, or one column on a narrow phone (docs/ui.md, Player). */
@Composable
internal fun InfoFrame(sections: List<InfoSection>, modifier: Modifier) {
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    // A phone, either way up: its panel sits over a small, often bright picture and shares the screen with the controls.
    val tv = com.trvl.app.ui.isTv()
    val phone = com.trvl.app.ui.isPhone()
    // On its side it takes the title's place too: there is little height as it is.
    val sideways = com.trvl.app.ui.isPhoneSideways()
    val panel = modifier
        .padding(
            top = when {
                sideways -> 0.dp
                phone -> Tokens.playerTitleClear * 2 // The title has two lines there.
                tv -> Tokens.playerTitleClear
                else -> 0.dp
            },
            bottom = if (sideways) Tokens.playerControlsClearSideways else if (phone) Tokens.playerControlsClearPhone else 0.dp,
        )
        .widthIn(max = 1100.dp)
        .background(if (phone) Tokens.infoPanelBackgroundPhone else Color(0xB8101114), RoundedCornerShape(Tokens.radius))
        .then(if (phone) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier)
        .padding(Tokens.s3)
    // A phone held upright has no room for two columns: one column.
    if (config.screenWidthDp < 600) {
        Column(panel, verticalArrangement = Arrangement.spacedBy(Tokens.s2)) { sections.forEach { Section(it, labelWidth = 100.dp) } }
        return
    }
    Row(panel, horizontalArrangement = Arrangement.spacedBy(Tokens.s4)) {
        listOf(sections.take(2), sections.drop(2)).forEach { column ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.s2)) { column.forEach { Section(it) } }
        }
    }
}

@Composable
private fun Section(s: InfoSection, labelWidth: androidx.compose.ui.unit.Dp = 130.dp) {
    // Wider with a bigger system font, or the longest labels break.
    val labels = labelWidth * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(s.title.uppercase(), color = Tokens.accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        s.rows.forEach { (label, value) ->
            // The label column is fixed, so a long value wraps inside its own column, never under the label.
            Row {
                Text(label, color = Tokens.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(labels))
                Text(value, color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            }
        }
    }
}

@OptIn(UnstableApi::class)
private fun videoSection(ctx: Context, player: ExoPlayer, decoders: PlaybackFacts, reason: EngineReason): InfoSection {
    val f = player.videoFormat
    val rows = mutableListOf(ctx.getString(R.string.info_engine) to engineLabel(ctx, "ExoPlayer ${androidx.media3.common.MediaLibraryInfo.VERSION}", reason))
    if (f != null) {
        // What the file is; what trvl made of it for this device goes in a row of its own.
        val dv = decoders.dolbyVision
        rows += ctx.getString(R.string.info_codec) to if (dv != null) dvFileLabel(dv) else listOfNotNull(videoCodec(f), f.codecs).joinToString(" · ")
        dv?.let { dvChange(ctx, it) }?.let { rows += ctx.getString(R.string.info_dv_change) to it }
        rows += ctx.getString(R.string.info_resolution) to "${f.width} × ${f.height}"
        if (f.frameRate > 0) rows += ctx.getString(R.string.info_frame_rate) to "%.3f fps".format(f.frameRate).trimEnd('0').trimEnd('.', ',')
        rows += "HDR" to hdr(ctx, f)
        kbps(f)?.let { rows += ctx.getString(R.string.info_bitrate) to it }
    }
    decoders.video?.let { rows += ctx.getString(R.string.info_decoder) to it }
    player.videoDecoderCounters?.let { rows += ctx.getString(R.string.info_frames) to ctx.getString(R.string.info_frames_value, it.renderedOutputBufferCount, it.droppedBufferCount) }
    if (rows.isEmpty()) rows += ctx.getString(R.string.info_codec) to "—"
    return InfoSection(ctx.getString(R.string.info_video), rows)
}

@OptIn(UnstableApi::class)
private fun audioSection(ctx: Context, player: ExoPlayer, renderers: TrvlRenderersFactory, decoders: PlaybackFacts): InfoSection {
    val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val selected = groups.indexOfFirst { it.isSelected }
    val f = player.audioFormat
    val route = renderers.route.value
    val rows = mutableListOf<Pair<String, String>>()
    if (selected >= 0) {
        val g = groups[selected].getTrackFormat(0)
        rows += ctx.getString(R.string.info_track) to listOfNotNull(
            ctx.getString(R.string.info_n_of, selected + 1, groups.size), languageName(g.language), g.label,
        ).joinToString(" · ")
    }
    if (f != null) rows += ctx.getString(R.string.info_format) to audioLine(f)
    if (route != null) {
        val isDts = f?.sampleMimeType?.startsWith("audio/vnd.dts") == true
        val inApp = decoders.audio?.let(::inAppDecoder) == true
        rows += ctx.getString(R.string.info_decoded) to when {
            route.bitstream -> ctx.getString(R.string.info_out_bitstream)
            inApp -> ctx.getString(R.string.info_out_app, route.input.channelCount)
            else -> ctx.getString(R.string.info_out_android, route.input.channelCount)
        }
        if (!route.bitstream && f != null && isSurroundCodec(f.sampleMimeType)) {
            rows += ctx.getString(R.string.info_why) to
                if (renderers.decoding == AudioDecoding.SOFTWARE) ctx.getString(R.string.info_why_software)
                else if (inApp && f.sampleMimeType?.let(renderers.record::anySilent) == true) ctx.getString(R.string.info_why_silent)
                else if (isDts && renderers.dts == DtsOutput.DECODE) ctx.getString(R.string.info_why_dts)
                else ctx.getString(R.string.info_why_no_bitstream, codecLongName(f.sampleMimeType))
        }
        // Measured on the samples themselves: the only row that says whether there is any sound.
        val peak = renderers.meter.peak
        val silentS = renderers.meter.silentUs / 1_000_000
        rows += ctx.getString(R.string.info_level) to when {
            route.bitstream -> ctx.getString(R.string.info_level_unknown)
            peak == null -> "—"
            silentS >= 2 -> ctx.getString(R.string.info_level_silence, silentS)
            else -> ctx.getString(R.string.info_level_value, decibels(peak))
        }
        rows += ctx.getString(R.string.info_sent) to (if (route.bitstream) codecLongName(route.input.sampleMimeType) else "PCM") + " · " + ctx.getString(R.string.info_channels, route.input.channelCount) + stereoNote(ctx, route.input.channelCount) +
            " · " + ctx.getString(R.string.info_dropouts, decoders.audioDropouts)
        rows += ctx.getString(R.string.info_volume) to deviceVolume(ctx)
    }
    decoders.audio?.takeIf { route?.bitstream != true }?.let { rows += ctx.getString(R.string.info_decoder) to it }
    groups.flatMap { g -> (0 until g.length).filter { !g.isTrackSupported(it) }.map { g.getTrackFormat(it) } }.forEach {
        rows += ctx.getString(R.string.info_unplayable) to listOfNotNull(audioLine(it), languageName(it.language)).joinToString(" · ")
    }
    if (rows.isEmpty()) rows += ctx.getString(R.string.info_format) to "—"
    return InfoSection(ctx.getString(R.string.info_audio), rows)
}

/** By name: `ffmpeg…` is ours, whatever else is the device's. */
internal fun inAppDecoder(name: String) = name.contains("ffmpeg", ignoreCase = true)

private fun deviceVolume(ctx: Context): String {
    val audio = ctx.getSystemService(AudioManager::class.java)
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    return if (audio.isStreamMute(AudioManager.STREAM_MUSIC)) ctx.getString(R.string.info_muted)
    else "${audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max.coerceAtLeast(1)} %"
}

@OptIn(UnstableApi::class)
private fun fileSection(ctx: Context, player: ExoPlayer, link: ResolvedLink, traffic: Traffic): InfoSection {
    val name = link.filename ?: runCatching { URI(link.url).path.substringAfterLast('/') }.getOrNull()
    val host = runCatching { URI(link.url).host }.getOrNull()
    val groups = player.currentTracks.groups
    val rows = mutableListOf<Pair<String, String>>()
    name?.takeIf { it.isNotBlank() }?.let { rows += ctx.getString(R.string.info_file_name) to it }
    name?.substringAfterLast('.', "")?.takeIf { it.length in 2..4 }?.let { rows += ctx.getString(R.string.info_container) to it.uppercase() }
    rows += ctx.getString(R.string.info_tracks) to ctx.getString(
        R.string.info_tracks_value,
        groups.filter { it.type == C.TRACK_TYPE_VIDEO }.sumOf { it.length },
        groups.filter { it.type == C.TRACK_TYPE_AUDIO }.sumOf { it.length },
        groups.filter { it.type == C.TRACK_TYPE_TEXT }.sumOf { it.length },
    )
    // The host only: the full URL may carry a token.
    rows += ctx.getString(R.string.info_source) to listOfNotNull(link.via, host).joinToString(" · ").ifEmpty { "—" }
    rows += trafficRows(ctx, traffic, player.duration)
    rows += ctx.getString(R.string.info_buffer) to ctx.getString(R.string.info_buffer_value, ((player.bufferedPosition - player.currentPosition) / 1000).coerceAtLeast(0))
    return InfoSection(ctx.getString(R.string.info_file), rows)
}

private fun hdmiOutputs(ctx: Context): List<AudioDeviceInfo> = ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    .filter { it.type in setOf(AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC) }

/** The most channels the HDMI side says it takes; null when it doesn't say. */
private fun hdmiMaxChannels(hdmi: List<AudioDeviceInfo>): Int? = hdmi.flatMap { it.channelCounts.toList() }.maxOrNull()

/** " → stereo (…)" when surround goes out but HDMI only takes stereo: Android mixes it down after the player. */
internal fun stereoNote(ctx: Context, channels: Int): String =
    if (reducedToStereo(channels, hdmiMaxChannels(hdmiOutputs(ctx)))) " " + ctx.getString(R.string.info_hdmi_stereo) else ""

internal fun reducedToStereo(channels: Int, hdmiMax: Int?) = channels > 2 && hdmiMax != null && hdmiMax <= 2

internal fun deviceSection(ctx: Context): InfoSection {
    val rows = mutableListOf<Pair<String, String>>()
    val model = if (Build.MODEL.startsWith(Build.MANUFACTURER, ignoreCase = true)) Build.MODEL else "${Build.MANUFACTURER} ${Build.MODEL}"
    rows += ctx.getString(R.string.info_model) to "$model · Android ${Build.VERSION.RELEASE}"
    val display = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    display?.mode?.let { rows += ctx.getString(R.string.info_display) to "${it.physicalWidth} × ${it.physicalHeight} · %.3f Hz".format(it.refreshRate).replace(Regex("[.,]?0+ Hz$"), " Hz") }
    @Suppress("DEPRECATION")
    val hdrTypes = display?.hdrCapabilities?.supportedHdrTypes?.map {
        when (it) {
            Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
            Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
            Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
            Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
            else -> "#$it"
        }
    }.orEmpty()
    rows += ctx.getString(R.string.info_display_hdr) to hdrTypes.joinToString(" · ").ifEmpty { ctx.getString(R.string.info_none) }
    val hdmi = hdmiOutputs(ctx)
    val encodings = hdmi.flatMap { d -> d.encodings.toList() }.distinct().mapNotNull { encodingName(it) }.distinct()
    val channels = hdmiMaxChannels(hdmi)
    rows += ctx.getString(R.string.info_hdmi_audio) to
        (encodings.joinToString(" · ").ifEmpty { ctx.getString(R.string.info_none) } + (channels?.let { " · " + ctx.getString(R.string.info_channels_max, it) } ?: ""))
    return InfoSection(ctx.getString(R.string.info_device), rows)
}

/** "Dolby Vision 7.6 (FEL) · dvhe.07.06". */
internal fun dvFileLabel(dv: DvTrack): String =
    "Dolby Vision ${dolbyVisionProfile(dv.codecs)}" + dv.layer?.let { " ($it)" }.orEmpty() + " · ${dv.codecs}"

/** What was changed in a profile 7 file and why; null when it plays as it is. */
private fun dvChange(ctx: Context, dv: DvTrack): String? {
    val why = ctx.getString(when (dv.decision) {
        DvDecision.NOT_NEEDED -> return null
        DvDecision.CONVERT -> R.string.info_dv_why_profile7
        DvDecision.BASE_NO_DISPLAY -> R.string.info_dv_why_display
        DvDecision.BASE_NO_DECODER -> R.string.info_dv_why_decoder
        DvDecision.BASE_SWITCHED_OFF -> R.string.info_dv_why_off
        DvDecision.BASE_NO_CONVERTER -> R.string.info_dv_why_library
    })
    val what = when {
        dv.decision.base -> ctx.getString(R.string.info_dv_base)
        dv.layer != null -> ctx.getString(R.string.info_dv_converted_layer, dv.layer.name)
        else -> ctx.getString(R.string.info_dv_converted)
    }
    val failed = if (dv.failedFrames > 0) " · " + ctx.getString(R.string.info_dv_failed, dv.failedFrames) else ""
    return ctx.getString(R.string.info_engine_why, what, why) + failed
}

/** "HEVC Main 10", "Dolby Vision 8.6" … from the mime and the RFC 6381 codecs string. */
@OptIn(UnstableApi::class)
private fun videoCodec(f: Format): String {
    val codecs = f.codecs.orEmpty()
    dolbyVisionProfile(codecs)?.let { return "Dolby Vision $it" }
    if (f.sampleMimeType == MimeTypes.VIDEO_H265) {
        val profile = codecs.split('.').getOrNull(1)?.trimStart('A', 'B', 'C')
        return when (profile) { "1" -> "HEVC Main"; "2" -> "HEVC Main 10"; else -> "HEVC" }
    }
    return codecLongName(f.sampleMimeType)
}

/** `dvhe.08.06` → "8.6". */
private fun dolbyVisionProfile(codecs: String): String? {
    val parts = codecs.split('.')
    if (parts.size < 3 || parts[0] !in setOf("dvhe", "dvh1", "dvav", "dva1", "dav1")) return null
    return "${parts[1].toIntOrNull() ?: return null}.${parts[2].toIntOrNull() ?: return null}"
}

@OptIn(UnstableApi::class)
private fun hdr(ctx: Context, f: Format): String {
    val transfer = when (f.colorInfo?.colorTransfer) {
        C.COLOR_TRANSFER_ST2084 -> "HDR10 (PQ)"
        C.COLOR_TRANSFER_HLG -> "HLG"
        else -> "SDR"
    }
    val depth = f.colorInfo?.lumaBitdepth?.takeIf { it > 0 }?.let { " · $it bit" }.orEmpty()
    val dv = dolbyVisionProfile(f.codecs.orEmpty())
    return if (dv != null) ctx.getString(R.string.info_dv_with_base, dv, transfer) + depth else transfer + depth
}

private fun isSurroundCodec(mime: String?) = mime != null && (mime.startsWith("audio/vnd.dts") || mime in setOf(
    MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_TRUEHD, MimeTypes.AUDIO_AC4,
))

private fun languageName(code: String?): String? =
    code?.takeIf { it.isNotBlank() && it != "und" }?.let { java.util.Locale.forLanguageTag(it).displayLanguage.replaceFirstChar { c -> c.titlecase() }.ifBlank { it } }

private fun encodingName(e: Int): String? = when (e) {
    AudioFormat.ENCODING_AC3 -> "AC-3"
    AudioFormat.ENCODING_E_AC3 -> "E-AC-3"
    AudioFormat.ENCODING_E_AC3_JOC -> "E-AC-3 JOC"
    AudioFormat.ENCODING_DOLBY_TRUEHD -> "TrueHD"
    AudioFormat.ENCODING_DOLBY_MAT -> "Dolby MAT"
    AudioFormat.ENCODING_DTS -> "DTS"
    AudioFormat.ENCODING_DTS_HD -> "DTS-HD"
    AudioFormat.ENCODING_AC4 -> "AC-4"
    AudioFormat.ENCODING_IEC61937 -> "IEC 61937"
    AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.ENCODING_PCM_32BIT -> "PCM"
    else -> null
}

@OptIn(UnstableApi::class)
internal fun audioLine(f: Format) = listOfNotNull(
    codecLongName(f.sampleMimeType),
    if (f.channelCount > 0) "${f.channelCount} ch" else null,
    if (f.sampleRate > 0) "%.1f kHz".format(f.sampleRate / 1000.0) else null,
    kbps(f),
).joinToString(" · ")

@OptIn(UnstableApi::class)
private fun kbps(f: Format) =
    (if (f.averageBitrate > 0) f.averageBitrate else f.bitrate).takeIf { it > 0 }?.let { "${it / 1000} kbps" }

internal fun codecLongName(mime: String?) = when (mime) {
    "video/hevc" -> "HEVC"
    "video/avc" -> "H.264"
    "video/av01" -> "AV1"
    "video/x-vnd.on2.vp9" -> "VP9"
    "video/dolby-vision" -> "Dolby Vision"
    "audio/eac3-joc" -> "E-AC-3 JOC (Dolby Atmos)"
    "audio/eac3" -> "E-AC-3 (DD+)"
    "audio/ac3" -> "AC-3 (DD)"
    "audio/ac4" -> "AC-4"
    "audio/true-hd" -> "TrueHD"
    "audio/vnd.dts" -> "DTS"
    "audio/vnd.dts.hd" -> "DTS-HD"
    "audio/vnd.dts.uhd;profile=p2" -> "DTS:X"
    "audio/mp4a-latm" -> "AAC"
    "audio/flac" -> "FLAC"
    "audio/opus" -> "Opus"
    "audio/vorbis" -> "Vorbis"
    "audio/mpeg" -> "MP3"
    "audio/raw" -> "PCM"
    else -> mime?.substringAfter('/') ?: "?"
}
