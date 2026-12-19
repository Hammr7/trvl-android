package com.trvl.app.player

import android.util.Log

/** libdovi (native/dovi): Dolby Vision profile 7 RPU → 8.1. Null [converter] when the library didn't load. */
internal object Dovi {
    val converter: RpuConverter? by lazy {
        runCatching { System.loadLibrary("trvl_dovi") }
            .onFailure { Log.w("trvl.dv", "libdovi not available on this ABI: $it") }
            .map { RpuConverter { nal -> toProfile81(nal) } }
            .getOrNull()
    }

    /** One UNSPEC62 NAL unit (header 7C 01, emulation prevention in place), or null if it isn't a convertible P7 RPU. */
    @JvmStatic private external fun toProfile81(nal: ByteArray): ByteArray?
}
