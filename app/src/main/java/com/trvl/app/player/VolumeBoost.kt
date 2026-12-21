package com.trvl.app.player

import android.media.audiofx.LoudnessEnhancer
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/** Volume boost levels in percent; 100 is off. */
val BOOST_LEVELS = listOf(100, 125, 150)

/** The level after [current] in [BOOST_LEVELS], wrapping; an unknown level starts over at off. */
fun nextBoost(current: Int): Int = BOOST_LEVELS[(BOOST_LEVELS.indexOf(current) + 1) % BOOST_LEVELS.size]

/**
 * Target gain in millibels for a level. "150 %" is read as 1.5× as loud, not 1.5× the amplitude: perceived loudness
 * roughly doubles every +10 dB, so gain = 10·log2(level/100) dB (125 % → +3.2 dB, 150 % → +5.8 dB). Amplitude
 * (20·log10) would give only +1.9 / +3.5 dB, barely audible. LoudnessEnhancer's own compressor/limiter keeps peaks
 * from clipping hard at these gains.
 */
fun boostGainMb(level: Int): Int = if (level <= 100) 0 else (1000 * log2(level / 100.0)).roundToInt()

/**
 * The same gain as mpv's `volume` property. mpv's software volume is cubic: amplitude = (volume/100)³, i.e.
 * 60·log10(volume/100) dB, so volume = 100·10^(dB/60): 125 % → 113 (+3.2 dB), 150 % → 125 (+5.8 dB).
 * Source: mpv 0.42 `audio_get_gain()`, `gain = pow(volume / 100, 3)`
 * (https://github.com/mpv-player/mpv/blob/v0.42.0/player/audio.c); the manual only says 130 is "about double" (2.2×).
 */
fun mpvBoostVolume(level: Int): Int = if (level <= 100) 100 else (100 * 10.0.pow(boostGainMb(level) / 6000.0)).roundToInt()

/** mpv's `volume-max`: room for [mpvBoostVolume] of the top level. */
const val MPV_VOLUME_MAX = 150

/** mpv's `audio-out-params/format`: `spdif-<codec>` when mpv sends the track out encoded, null before audio starts. */
fun mpvOutputBitstream(format: String?): Boolean? = if (format.isNullOrEmpty()) null else format.startsWith("spdif")

/**
 * Whether the boost can act on the current audio. It works only on PCM the app hands to the output; a track sent
 * out untouched (Dolby/DTS bitstream to the TV or receiver) can't be changed. [bitstream] is the output's own
 * configuration ([AudioRoute.bitstream]), null before the first configure; [effect] is false when the device
 * refused to create the effect.
 */
fun boostAvailable(bitstream: Boolean?, effect: Boolean): Boolean = effect && bitstream == false

/** A [LoudnessEnhancer] on the player's audio session; re-created when the session changes. Main thread only. */
class VolumeBooster {
    private var enhancer: LoudnessEnhancer? = null
    private var session = 0
    private var level = 100

    /** False once the device refused the effect for the current session; Compose state. */
    var working by mutableStateOf(true)
        private set

    fun attach(sessionId: Int) {
        if (sessionId == session && enhancer != null) return
        enhancer?.release()
        enhancer = null
        session = sessionId
        if (sessionId == 0) return
        enhancer = runCatching { LoudnessEnhancer(sessionId) }
            .onFailure { Log.w("trvl.audio", "LoudnessEnhancer unavailable: $it") }.getOrNull()
        working = enhancer != null
        apply()
    }

    fun setLevel(percent: Int) {
        level = percent
        apply()
    }

    private fun apply() {
        val e = enhancer ?: return
        runCatching {
            e.setTargetGain(boostGainMb(level))
            e.enabled = level > 100
        }.onFailure { Log.w("trvl.audio", "LoudnessEnhancer failed: $it") }
    }

    fun release() {
        enhancer?.release()
        enhancer = null
        session = 0
    }
}
