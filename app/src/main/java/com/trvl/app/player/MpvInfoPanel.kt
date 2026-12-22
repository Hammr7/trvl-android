package com.trvl.app.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.trvl.app.R
import com.trvl.app.nebula.ResolvedLink
import kotlinx.coroutines.delay
import java.net.URI

/**
 * The info panel for the MPV engine: the same table as ExoPlayer's, filled from mpv's own properties (what it
 * decodes and outputs now), refreshed every second. Shows the host only, never the URL.
 */
@Composable
@androidx.annotation.RequiresApi(26)
internal fun MpvInfoPanel(player: MpvPlayer, link: ResolvedLink, reason: EngineReason, modifier: Modifier) {
    val ctx = LocalContext.current
    var sections by remember { mutableStateOf<List<InfoSection>>(emptyList()) }
    LaunchedEffect(player) {
        while (true) {
            // mpv property reads can wait on its core: off the main thread.
            sections = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { mpvSections(ctx, player, link, reason) }
            delay(1000)
        }
    }
    InfoFrame(sections, modifier)
}

@androidx.annotation.RequiresApi(26)
private fun mpvSections(ctx: android.content.Context, player: MpvPlayer, link: ResolvedLink, reason: EngineReason): List<InfoSection> {
    fun p(name: String) = player.property(name)?.takeIf { it.isNotBlank() }
    val video = listOfNotNull(
        ctx.getString(R.string.info_engine) to engineLabel(ctx, "MPV ${p("mpv-version")?.removePrefix("mpv ") ?: ""}".trim(), reason),
        p("video-codec")?.let { ctx.getString(R.string.info_codec) to it },
        p("video-params/w")?.let { w -> ctx.getString(R.string.info_resolution) to "$w × ${p("video-params/h") ?: "?"}" },
        p("container-fps")?.toDoubleOrNull()?.let { ctx.getString(R.string.info_frame_rate) to "%.3f fps".format(it) },
        p("video-params/gamma")?.let { ctx.getString(R.string.info_transfer) to it },
        ctx.getString(R.string.info_decoder) to (p("hwdec-current")?.takeIf { it != "no" } ?: ctx.getString(R.string.info_software)),
        p("frame-drop-count")?.let { ctx.getString(R.string.info_dropped) to it },
    )
    val spdif = p("audio-out-params/format")?.startsWith("spdif") == true
    val audio = listOfNotNull(
        p("audio-codec")?.let { ctx.getString(R.string.info_format) to it },
        p("audio-params/channel-count")?.let { ctx.getString(R.string.info_channels_label) to it + stereoNote(ctx, it.toIntOrNull() ?: 0) },
        ctx.getString(R.string.info_output) to ctx.getString(if (spdif) R.string.info_out_bitstream else R.string.info_out_mpv),
    )
    val name = link.filename ?: runCatching { URI(link.url).path.substringAfterLast('/') }.getOrNull()
    val host = runCatching { URI(link.url).host }.getOrNull()
    val file = listOfNotNull(
        name?.takeIf { it.isNotBlank() }?.let { ctx.getString(R.string.info_file_name) to it },
        p("file-format")?.let { ctx.getString(R.string.info_container) to it },
        // The host only: the full URL may carry a token.
        ctx.getString(R.string.info_source) to listOfNotNull(link.via, host).joinToString(" · ").ifEmpty { "—" },
        *trafficRows(ctx, player.traffic, p("duration")?.toDoubleOrNull()?.let { (it * 1000).toLong() } ?: 0).toTypedArray(),
        p("demuxer-cache-duration")?.toDoubleOrNull()?.let { ctx.getString(R.string.info_buffer) to ctx.getString(R.string.info_buffer_value, it.toInt()) },
    )
    return listOf(
        InfoSection(ctx.getString(R.string.info_video), video),
        InfoSection(ctx.getString(R.string.info_audio), audio),
        InfoSection(ctx.getString(R.string.info_file), file),
        deviceSection(ctx),
    )
}
