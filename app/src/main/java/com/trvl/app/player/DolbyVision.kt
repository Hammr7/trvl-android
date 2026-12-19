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
 * Everything here is pure except DolbyVisionDevice.query(); the RPU conversion itself needs libdovi (not built yet),
 * so nothing turns the conversion on today.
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

internal enum class DvDecision {
    /** Not Dolby Vision profile 7, or the device plays profile 7 itself: untouched. */
    NOT_NEEDED,
    /** Profile 7 that would play as 8.1, but the conversion is switched off or not available in this build. */
    UNAVAILABLE,
    /** Profile 7 and the device has no profile 8 decoder or no Dolby Vision display: converting would not help. */
    UNSUPPORTED,
    /** Profile 7 → 8.1: drop the enhancement layer, rewrite the RPU and the codecs string. */
    CONVERT,
}

/** Whether to convert a track, from its codecs string, the device and whether a converter is present. */
internal fun dolbyVisionDecision(codecs: String?, device: DolbyVisionDevice, converterAvailable: Boolean): DvDecision {
    val dv = DvCodec.parse(codecs) ?: return DvDecision.NOT_NEEDED
    if (dv.profile != 7 || device.profile7) return DvDecision.NOT_NEEDED
    if (!device.profile8 || !device.display) return DvDecision.UNSUPPORTED
    return if (converterAvailable) DvDecision.CONVERT else DvDecision.UNAVAILABLE
}

/** Rewrites one Dolby Vision profile 7 RPU (the payload of a NAL unit of type 62) as profile 8.1; null if it can't. */
internal fun interface RpuConverter {
    fun toProfile81(nal: ByteArray): ByteArray?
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
 * converter refuses is dropped (the frame then plays as HDR10) rather than passed on as profile 7.
 */
internal fun filterProfile7Sample(sample: ByteArray, length: Int, converter: RpuConverter): FilteredSample {
    val out = ByteArrayOutputStream(length)
    var droppedEl = 0
    var converted = 0
    var failed = 0
    forEachNal(sample, length) { start, end ->
        if (start >= end) return@forEachNal
        when (DvNal.type(sample, start)) {
            DvNal.EL -> droppedEl++
            DvNal.RPU -> {
                val rewritten = converter.toProfile81(sample.copyOfRange(start, end))
                if (rewritten == null) failed++ else { converted++; out.write(START_CODE); out.write(rewritten) }
            }
            else -> { out.write(START_CODE); out.write(sample, start, end - start) }
        }
    }
    return FilteredSample(out.toByteArray(), droppedEl, converted, failed)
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
