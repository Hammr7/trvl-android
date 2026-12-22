package com.trvl.app.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.nio.ByteBuffer
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.decoder.ffmpeg.FfmpegLibrary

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

    /** Read on the playback thread each time tracks are chosen; after changing it, choose them again. */
    @Volatile var decoding = AudioDecoding.AUTO

    /** The decoded sound on its way to the output; it measures nothing on a track that goes out untouched. */
    val meter = SoundMeter()

    val record = DecoderRecord.of(context)

    /** Called on the playback thread: the decoder gives sound ([atUs] after it started), or has only given silence. */
    @Volatile var onSound: (heard: Boolean, atUs: Long) -> Unit = { _, _ -> }

    init {
        // Asked only for tracks that don't go out untouched.
        setMediaCodecSelector { mime, secure, tunneling ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            if (!MimeTypes.isAudio(mime)) all
            else FfmpegLibrary.supportsFormat(mime).let { inApp -> all.filterNot { skipDecoder(decoding, mime, it.name, inApp, record.silent(it.name, mime)) } }
        }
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
            if (decoding == AudioDecoding.SOFTWARE && format.sampleMimeType?.let { it != MimeTypes.AUDIO_RAW && FfmpegLibrary.supportsFormat(it) } == true) {
                return AudioSink.SINK_FORMAT_UNSUPPORTED
            }
            val support = if (format.sampleMimeType in DTS && mode() == DtsOutput.DECODE) AudioSink.SINK_FORMAT_UNSUPPORTED
                else super.getFormatSupport(format)
            val mime = format.sampleMimeType
            if (support == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY && mime != null && mime != MimeTypes.AUDIO_RAW) bitstreamMimes += mime
            return support
        }

        /** Set on each configure for an encoded input: log the first bytes of what really reaches the output. */
        private var headerPending: String? = null

        private var pcm: Format? = null
        private var measuredUs = C.TIME_UNSET
        private var told: Boolean? = null

        /** The sink is handed the same buffer until it takes it whole: measured once. */
        private fun measure(buffer: ByteBuffer, timeUs: Long) {
            val f = pcm ?: return
            if (timeUs == measuredUs || !buffer.hasRemaining()) return
            measuredUs = timeUs
            val float = f.pcmEncoding == C.ENCODING_PCM_FLOAT
            val frames = buffer.remaining() / ((if (float) 4 else 2) * f.channelCount.coerceAtLeast(1))
            meter.add(peakLevel(buffer, float), frames * 1_000_000L / f.sampleRate.coerceAtLeast(1))
            val heard = if (meter.silentUs == 0L) true else if (meter.silentUs >= SoundMeter.BROKEN_AFTER_US) false else return
            if (told == null || (heard && told == false)) { told = heard; onSound(heard, meter.totalUs) }
        }

        override fun flush() { measuredUs = C.TIME_UNSET; super.flush() }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            headerPending?.let { mime ->
                if (buffer.remaining() > 0) {
                    headerPending = null
                    val hex = (0 until minOf(16, buffer.remaining())).joinToString("") { "%02x".format(buffer.get(buffer.position() + it)) }
                    Log.i("trvl.audio", "first $mime frame to the output: $hex (${buffer.remaining()} bytes)")
                }
            }
            measure(buffer, presentationTimeUs)
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }

        override fun configure(config: AudioSink.AudioSinkConfig) {
            headerPending = config.format.sampleMimeType?.takeIf { it != MimeTypes.AUDIO_RAW }
            route.value = AudioRoute(config.format, bitstream = config.format.sampleMimeType != MimeTypes.AUDIO_RAW)
            meter.reset(); measuredUs = C.TIME_UNSET; told = null
            pcm = config.format.takeIf { it.pcmEncoding == C.ENCODING_PCM_16BIT || it.pcmEncoding == C.ENCODING_PCM_FLOAT }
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
