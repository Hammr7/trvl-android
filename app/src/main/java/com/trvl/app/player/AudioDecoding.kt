package com.trvl.app.player

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import org.json.JSONArray
import org.json.JSONObject

/** Who decodes the audio on ExoPlayer (MPV always decodes in the app). */
enum class AudioDecoding {
    /** The device's decoder, except those known or found to give silence: then FFmpeg, in the app. */
    AUTO,

    /** Always the device's decoder where there is one. */
    DEVICE,

    /** Always FFmpeg where it can, and nothing goes out untouched: for outputs that claim Dolby and play nothing. */
    SOFTWARE,
}

private val DOLBY = setOf("audio/ac3", "audio/eac3", "audio/eac3-joc")

/**
 * Whether the platform decoder [name] is passed over for [mime], so the track falls to FFmpeg ([inApp]: it can decode it).
 * [silent]: [DecoderRecord.silent].
 * Android itself never had a Dolby decoder: one called `OMX.google.*` was added by the maker of the box, and on an
 * X96mini (Android 7.1) it takes AC-3 and plays silence.
 */
fun skipDecoder(mode: AudioDecoding, mime: String, name: String, inApp: Boolean, silent: Boolean): Boolean = inApp && when (mode) {
    AudioDecoding.DEVICE -> false
    AudioDecoding.SOFTWARE -> true
    AudioDecoding.AUTO -> silent || (mime in DOLBY && name.startsWith("OMX.google.", ignoreCase = true))
}

/**
 * Which of the device's decoders give sound, for each format, kept for good. One is broken only with proof: nothing but
 * silence, never any sound before, and FFmpeg giving sound from the same point. Anything less is a suspicion that ends
 * with the playback (the film itself may be silent there). [system] is the firmware: an update may mend a decoder.
 */
class DecoderRecord(private val system: String, json: String?, private val persist: (String) -> Unit) {
    private val sounded = mutableSetOf<Pair<String, String>>()
    private val broken = mutableSetOf<Pair<String, String>>()
    private var suspect: Pair<String, String>? = null

    init {
        runCatching {
            val o = JSONObject(json ?: "{}")
            if (o.optString("system") == system) {
                fun read(key: String, into: MutableSet<Pair<String, String>>) = o.getJSONArray(key).let { a ->
                    for (i in 0 until a.length()) a.getJSONArray(i).let { into += it.getString(0) to it.getString(1) }
                }
                read("sounded", sounded); read("broken", broken)
            }
        }
    }

    @Synchronized fun silent(name: String, mime: String): Boolean = (name to mime).let { it in broken || it == suspect }

    /** Whether some decoder of the device was passed over for [mime] because of its silence. */
    @Synchronized fun anySilent(mime: String): Boolean = suspect?.second == mime || broken.any { it.second == mime }

    @Synchronized fun newPlayback() { suspect = null }

    @Synchronized fun heard(name: String, mime: String) { if (sounded.add(name to mime)) save() }

    /** Only silence from [name]: true when it wasn't known, so the decoder has to be chosen again. */
    @Synchronized fun silence(name: String, mime: String): Boolean {
        val d = name to mime
        if (d in sounded || d in broken || d == suspect) return false
        suspect = d
        return true
    }

    /** FFmpeg gave sound for [mime], [afterUs] into its turn: straight away means the silence was the decoder's. */
    @Synchronized fun heardInApp(mime: String, afterUs: Long) {
        val d = suspect?.takeIf { it.second == mime && afterUs <= PROOF_US } ?: return
        broken += d
        suspect = null
        save()
    }

    private fun save() {
        fun write(s: Set<Pair<String, String>>) = JSONArray(s.map { JSONArray(listOf(it.first, it.second)) })
        persist(JSONObject().put("system", system).put("sounded", write(sounded)).put("broken", write(broken)).toString())
    }

    companion object {
        private const val PROOF_US = 1_000_000L
        @Volatile private var instance: DecoderRecord? = null

        fun of(context: Context): DecoderRecord = instance ?: synchronized(this) {
            instance ?: context.applicationContext.getSharedPreferences("audio_decoders", Context.MODE_PRIVATE).let { sp ->
                DecoderRecord(Build.FINGERPRINT, sp.getString("record", null)) { sp.edit { putString("record", it) } }
            }.also { instance = it }
        }
    }
}

/** The level of the decoded sound handed to the output, by its own samples. Written on the playback thread, read by the UI. */
class SoundMeter {
    /** Highest sample of the last one to two seconds, 0–1; null before any sound data. */
    @Volatile var peak: Float? = null
        private set

    /** How long every sample has been under [SILENCE]. */
    @Volatile var silentUs = 0L
        private set

    /** Sound data measured since the output was configured. */
    var totalUs = 0L
        private set

    private var before = 0f
    private var now = 0f
    private var windowUs = 0L

    fun reset() { peak = null; silentUs = 0; totalUs = 0; before = 0f; now = 0f; windowUs = 0 }

    fun add(level: Float, durationUs: Long) {
        silentUs = if (level < SILENCE) silentUs + durationUs else 0
        totalUs += durationUs
        now = maxOf(now, level)
        windowUs += durationUs
        peak = maxOf(before, now)
        if (windowUs >= 1_000_000) { before = now; now = 0f; windowUs = 0 }
    }

    companion object {
        /** −80 dBFS: about 3 steps of a 16-bit sample. */
        const val SILENCE = 0.0001f

        /** Long enough for a pause between lines, short enough not to miss a scene. */
        const val BROKEN_AFTER_US = 5_000_000L
    }
}

fun decibels(peak: Float): Int = (20 * log10(peak.coerceAtLeast(1e-6f))).toInt()

/** The highest sample in [buffer], 0–1, leaving its position alone. */
fun peakLevel(buffer: ByteBuffer, float: Boolean): Float {
    val b = buffer.duplicate().order(ByteOrder.nativeOrder())
    var max = 0f
    if (float) while (b.remaining() >= 4) max = maxOf(max, abs(b.getFloat()))
    else {
        var m = 0
        while (b.remaining() >= 2) m = maxOf(m, abs(b.getShort().toInt()))
        max = m / 32768f
    }
    return max
}
