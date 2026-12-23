package com.trvl.app.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.view.Display
import androidx.media3.common.MimeTypes
import java.io.ByteArrayOutputStream

/*
 * Dolby Vision profile 7 → 8.1 on devices that decode 8.1 but not 7. Design and status: docs/dolby-vision.md.
 * Everything here is pure except DolbyVisionDevice.query(); the RPU conversion itself is libdovi's (Dovi.kt).
 */

/** Profile and level from an RFC 6381 Dolby Vision codecs string ("dvhe.07.06"), or null if it isn't one. */
internal data class DvCodec(val prefix: String, val profile: Int, val level: Int) {
    /** The same stream described as profile 8 (HDR10-compatible base layer, BL signal compatibility id 1). */
    fun asProfile8(): String = "%s.08.%02d".format(prefix, level)

    companion object {
        fun parse(codecs: String?): DvCodec? {
            val parts = codecs?.trim()?.split('.') ?: return null
            if (parts.size < 3 || parts[0] !in setOf("dvhe", "dvh1", "dvav", "dva1", "dav1")) return null
            val profile = parts[1].toIntOrNull() ?: return null
            val level = parts[2].toIntOrNull() ?: return null
            return DvCodec(parts[0], profile, level)
        }
    }
}

/** What this device's hardware says about Dolby Vision, asked at playback time. */
internal data class DolbyVisionDevice(val profile7: Boolean, val profile8: Boolean, val display: Boolean) {
    companion object {
        /**
         * The decoders' own advertised profiles (`MediaCodecList`, `video/dolby-vision`) and the display's HDR types.
         * Never a per-device list.
         */
        fun query(context: Context): DolbyVisionDevice {
            val profiles = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder && MimeTypes.VIDEO_DOLBY_VISION in it.supportedTypes }
                .flatMap { info ->
                    runCatching { info.getCapabilitiesForType(MimeTypes.VIDEO_DOLBY_VISION).profileLevels.map { it.profile } }
                        .getOrDefault(emptyList())
                }.toSet()
            val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            @Suppress("DEPRECATION")
            val dvDisplay = display?.hdrCapabilities?.supportedHdrTypes?.contains(Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION) == true
            return DolbyVisionDevice(
                profile7 = CodecProfileLevel.DolbyVisionProfileDvheDtb in profiles,
                profile8 = CodecProfileLevel.DolbyVisionProfileDvheSt in profiles,
                display = dvDisplay,
            )
        }
    }
}

/** What happens to a video track; the ones with [base] play the profile 7 file's HDR10 picture, without Dolby Vision. */
internal enum class DvDecision(val base: Boolean = false) {
    /** Not Dolby Vision profile 7, or the device plays profile 7 itself: untouched, every layer in place. */
    NOT_NEEDED,
    /** Profile 7 → 8.1: drop the enhancement layer, rewrite the RPU and the codecs string. */
    CONVERT,
    BASE_NO_DISPLAY(base = true),
    BASE_NO_DECODER(base = true),
    BASE_SWITCHED_OFF(base = true),
    /** No libdovi for this device's ABI. */
    BASE_NO_CONVERTER(base = true),
}

/**
 * What to do with a track, from its codecs string and the device. The layers stay only where both the decoder and the
 * display say they take them: without a Dolby Vision display they can't be shown, and Media3 itself then plays the
 * HDR10 base of profiles 4 and 8. It has no such way out for profile 7, which would not play at all.
 */
internal fun dolbyVisionDecision(codecs: String?, device: DolbyVisionDevice, convert: Boolean, converterAvailable: Boolean): DvDecision = when {
    DvCodec.parse(codecs)?.profile != 7 -> DvDecision.NOT_NEEDED
    !device.display -> DvDecision.BASE_NO_DISPLAY
    device.profile7 -> DvDecision.NOT_NEEDED
    !device.profile8 -> DvDecision.BASE_NO_DECODER
    !convert -> DvDecision.BASE_SWITCHED_OFF
    !converterAvailable -> DvDecision.BASE_NO_CONVERTER
    else -> DvDecision.CONVERT
}

/** Profile 7's second layer: FEL adds picture detail, MEL is empty (only metadata). */
internal enum class DvLayer { MEL, FEL }

/** A profile 7 track as it is in the file and what was done with it, for the info panel. */
internal data class DvTrack(val codecs: String, val decision: DvDecision, val layer: DvLayer? = null, val failedFrames: Int = 0)

/** Rewrites one Dolby Vision profile 7 RPU (the payload of a NAL unit of type 62) as profile 8.1; null if it can't. */
internal interface RpuConverter {
    fun toProfile81(nal: ByteArray): ByteArray?
    /** Which second layer the RPU describes; null if it has none or can't be read. */
    fun layer(nal: ByteArray): DvLayer?
}

/** HEVC NAL unit types Dolby Vision uses in a single-track stream. */
internal object DvNal {
    /** UNSPEC62: the RPU (dynamic metadata). */
    const val RPU = 62
    /** UNSPEC63: the enhancement layer, wrapped. */
    const val EL = 63

    fun type(nal: ByteArray, start: Int): Int = (nal[start].toInt() shr 1) and 0x3F
}

/** Result of [filterProfile7Sample]. */
internal data class FilteredSample(val data: ByteArray, val droppedEl: Int, val convertedRpu: Int, val failedRpu: Int)

/**
 * Takes one Annex-B access unit (4-byte start codes, as Media3's MKV and MP4 extractors hand HEVC to the decoder)
 * and returns it with every enhancement-layer NAL removed and every RPU passed through [converter]. An RPU the
 * converter refuses is dropped (the frame then plays as HDR10) rather than passed on as profile 7. Without a
 * [converter] every RPU goes: what is left is plain HDR10.
 */
internal fun filterProfile7Sample(sample: ByteArray, length: Int, converter: RpuConverter?): FilteredSample {
    val out = ByteArrayOutputStream(length)
    var droppedEl = 0
    var converted = 0
    var failed = 0
    forEachNal(sample, length) { start, end ->
        if (start >= end) return@forEachNal
        when (DvNal.type(sample, start)) {
            DvNal.EL -> droppedEl++
            DvNal.RPU -> if (converter != null) {
                val rewritten = converter.toProfile81(sample.copyOfRange(start, end))
                if (rewritten == null) failed++ else { converted++; out.write(START_CODE); out.write(rewritten) }
            }
            else -> { out.write(START_CODE); out.write(sample, start, end - start) }
        }
    }
    return FilteredSample(out.toByteArray(), droppedEl, converted, failed)
}

/** The first RPU of an access unit, or null. */
internal fun firstRpu(sample: ByteArray): ByteArray? {
    forEachNal(sample, sample.size) { start, end -> if (start < end && DvNal.type(sample, start) == DvNal.RPU) return sample.copyOfRange(start, end) }
    return null
}

private val START_CODE = byteArrayOf(0, 0, 0, 1)

/**
 * Calls [block] with the [start, end) of each NAL unit's payload (header included, start code excluded). Start codes
 * may be 3 or 4 bytes; emulation prevention guarantees none appears inside a NAL unit. Trailing zero bytes before the
 * next start code belong to that start code.
 */
internal inline fun forEachNal(data: ByteArray, length: Int, block: (start: Int, end: Int) -> Unit) {
    var i = nextStartCode(data, 0, length)
    while (i < length) {
        val start = i + 3
        val next = nextStartCode(data, start, length)
        var end = next
        while (end > start && data[end - 1].toInt() == 0) end--
        block(start, end)
        i = next
    }
}

/** Index of the next 00 00 01 at or after [from], or [length]. */
internal fun nextStartCode(data: ByteArray, from: Int, length: Int): Int {
    var i = from
    while (i + 2 < length) {
        if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) return i
        i++
    }
    return length
}
