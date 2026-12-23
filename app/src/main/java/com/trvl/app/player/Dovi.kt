package com.trvl.app.player

import android.util.Log

/** libdovi (native/dovi): Dolby Vision profile 7 RPU → 8.1. Null [converter] when the library didn't load. */
internal object Dovi {
    val converter: RpuConverter? by lazy {
        runCatching { System.loadLibrary("trvl_dovi") }
            .onFailure { Log.w("trvl.dv", "libdovi not available on this ABI: $it") }
            .map {
                object : RpuConverter {
                    override fun toProfile81(nal: ByteArray) = Dovi.toProfile81(nal)
                    override fun layer(nal: ByteArray) = when (enhancementLayer(nal)) { 1 -> DvLayer.MEL; 2 -> DvLayer.FEL; else -> null }
                }
            }
            .getOrNull()
    }

    /** One UNSPEC62 NAL unit (header 7C 01, emulation prevention in place), or null if it isn't a convertible P7 RPU. */
    @JvmStatic private external fun toProfile81(nal: ByteArray): ByteArray?

    /** The second layer such a NAL unit describes: 1 MEL, 2 FEL, 0 none or unreadable. */
    @JvmStatic private external fun enhancementLayer(nal: ByteArray): Int
}
