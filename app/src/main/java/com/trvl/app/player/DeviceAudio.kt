package com.trvl.app.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.nio.ByteBuffer
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink

/** How this device outputs DTS, asked of the hardware at each playback (the HDMI sink can change). */
enum class DtsOutput {
    /** DTS and DTS-HD go out as is (bitstream); the receiver decodes them. */
    BITSTREAM,

    /**
     * Decoded in the app (FFmpeg) to multichannel PCM. For devices that can't pass DTS-HD, e.g. the Google TV
     * Streamer: its HAL refuses DTS and Android's S/PDIF wrapper only fits DTS frames up to 2040 bytes, so full-rate
     * DTS (1536 kbps, 2048-byte frames) and DTS-HD can't go out at all. FFmpeg also decodes DTS-HD MA losslessly.
     */
    DECODE,
}

/** What the audio output receives now, for the info panel and the audio menu. */
data class AudioRoute(val input: Format, val bitstream: Boolean)

/**
 * Renderers with the FFmpeg audio decoder after the platform ones, and an audio output that refuses DTS bitstream
 * unless the hardware can send DTS-HD out as is, so DTS falls to FFmpeg.
 */
@UnstableApi
class TrvlRenderersFactory(context: Context, private val styled: StyledSubtitles? = null) : DefaultRenderersFactory(context) {
    /** Null until the sink first asks the hardware, on the playback thread (Media3 binds the output to it). */
    @Volatile var dts: DtsOutput? = null
        private set

    /** Mime types the output takes untouched, learnt from the sink's answers on the playback thread. */
    val bitstreamMimes: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Updated from the playback thread; read by the UI. */
    val route = mutableStateOf<AudioRoute?>(null)

    init {
        setEnableDecoderFallback(true)
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
    }

    /** Subtitle delay in ms (> 0 shows them later); read on the playback thread. */
    @Volatile var subtitleDelayMs: Int = 0

    override fun buildTextRenderers(
        context: Context, output: androidx.media3.exoplayer.text.TextOutput, outputLooper: android.os.Looper,
        extensionRendererMode: Int, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
    ) {
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
        out.indices.filter { out[it] is androidx.media3.exoplayer.text.TextRenderer }.forEach { out[it] = DelayedTextRenderer(out[it]) { subtitleDelayMs } }
        styled?.let { out += DelayedTextRenderer(it.renderer()) { subtitleDelayMs } }
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? {
        val sink = super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams) ?: return null
        return DtsSink(sink)
    }

    private inner class DtsSink(sink: AudioSink) : ForwardingAudioSink(sink) {
        /** Asked once, from the playback thread. */
        private fun mode(): DtsOutput = dts ?: run {
            val m = if (directDtsHd()) DtsOutput.BITSTREAM else DtsOutput.DECODE
            Log.i("trvl.audio", "DTS on this device: $m")
            dts = m
            m
        }

        override fun supportsFormat(format: Format) = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

        override fun getFormatSupport(format: Format): Int {
            val support = if (format.sampleMimeType in DTS && mode() == DtsOutput.DECODE) AudioSink.SINK_FORMAT_UNSUPPORTED
                else super.getFormatSupport(format)
            val mime = format.sampleMimeType
            if (support == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY && mime != null && mime != MimeTypes.AUDIO_RAW) bitstreamMimes += mime
            return support
        }

        /** Set on each configure for an encoded input: log the first bytes of what really reaches the output. */
        private var headerPending: String? = null

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            headerPending?.let { mime ->
                if (buffer.remaining() > 0) {
                    headerPending = null
                    val hex = (0 until minOf(16, buffer.remaining())).joinToString("") { "%02x".format(buffer.get(buffer.position() + it)) }
                    Log.i("trvl.audio", "first $mime frame to the output: $hex (${buffer.remaining()} bytes)")
                }
            }
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }

        override fun configure(config: AudioSink.AudioSinkConfig) {
            headerPending = config.format.sampleMimeType?.takeIf { it != MimeTypes.AUDIO_RAW }
            route.value = AudioRoute(config.format, bitstream = config.format.sampleMimeType != MimeTypes.AUDIO_RAW)
            super.configure(config)
        }
    }

    private companion object {
        val DTS = setOf(MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS, MimeTypes.AUDIO_DTS_X)

        @Suppress("DEPRECATION") // getDirectPlaybackSupport (API 33) answers the same question.
        fun directDtsHd(): Boolean = android.os.Build.VERSION.SDK_INT >= 29 && runCatching {
            AudioTrack.isDirectPlaybackSupported(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_DTS_HD).setSampleRate(48_000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build(),
            )
        }.getOrDefault(false)
    }
}
