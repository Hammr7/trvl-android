package com.trvl.app.ui

/**
 * Third-party software shipped inside the APK, its licence and where its source is. Shown in Settings → About.
 * Native libraries come from these places: libmpv-android (`dev.jdtech.mpv:libmpv`; versions read from the binaries of
 * the pinned release), libass-android (`io.github.peerless2012:ass-media`, its own `libass.so` for ExoPlayer),
 * and native/dovi and native/mpvstream (built from source; their Rust crates are the runtime ones in each Cargo.lock,
 * proc-macro crates used only at build time are left out). Keep this list in step with those when a version changes.
 */
data class Notice(val name: String, val licence: String, val source: String)

val NOTICES = listOf(
    Notice("mpv 0.42 (libmpv)", "LGPL-2.1-or-later (GPL-3.0 as built here)", "https://github.com/mpv-player/mpv"),
    Notice("libmpv-android", "GPL-3.0-or-later", "https://github.com/jarnedemeulemeester/libmpv-android"),
    Notice("FFmpeg 9.0 (in libmpv, built with --enable-gpl --enable-version3)", "GPL-3.0-or-later", "https://ffmpeg.org"),
    Notice("libass", "ISC", "https://github.com/libass/libass"),
    Notice("libplacebo", "LGPL-2.1-or-later", "https://code.videolan.org/videolan/libplacebo"),
    Notice("dav1d", "BSD-2-Clause", "https://code.videolan.org/videolan/dav1d"),
    Notice("Mbed TLS", "Apache-2.0 OR GPL-2.0-or-later", "https://github.com/Mbed-TLS/mbedtls"),
    Notice("libxml2", "MIT", "https://gitlab.gnome.org/GNOME/libxml2"),
    Notice("FreeType", "FTL OR GPL-2.0-or-later", "https://freetype.org"),
    Notice("HarfBuzz", "MIT", "https://github.com/harfbuzz/harfbuzz"),
    Notice("FriBidi", "LGPL-2.1-or-later", "https://github.com/fribidi/fribidi"),
    Notice("Fontconfig", "MIT-style (HPND)", "https://gitlab.freedesktop.org/fontconfig/fontconfig"),
    Notice("Lua 5.2", "MIT", "https://www.lua.org"),
    Notice("libass-android: ass-media, ass-kt 0.5.1 (styled subtitles on ExoPlayer)", "MIT", "https://github.com/peerless2012/libass-android"),
    Notice("In its libass.so: libass, FreeType, HarfBuzz, Fontconfig, Expat, libunibreak", "ISC; FTL (portions © The FreeType Project, www.freetype.org); MIT; MIT-style; MIT; zlib", "https://github.com/peerless2012/libass-cmake"),
    Notice("In its libass.so: GNU FriBidi (statically linked; source and rebuild scripts at the link)", "LGPL-2.1-or-later", "https://github.com/peerless2012/libass-cmake"),
    Notice("LLVM libc++ (libc++_shared.so)", "Apache-2.0 WITH LLVM-exception", "https://github.com/llvm/llvm-project"),
    Notice("libdovi (crate dolby_vision 3.4.0, Dolby Vision RPU conversion)", "MIT", "https://github.com/quietvoid/dovi_tool"),
    Notice("Rust crates in libtrvl_dovi.so: bitvec, bitvec_helpers, funty, radium, tap, wyz", "MIT", "https://crates.io"),
    Notice("Rust crates in libtrvl_dovi.so: anyhow, bitstream-io, crc, crc-catalog, jni-sys, no_std_io2", "MIT OR Apache-2.0", "https://crates.io"),
    Notice("Rust crates in libtrvl_dovi.so: memchr (Unlicense OR MIT), tinyvec (Zlib OR Apache-2.0 OR MIT)", "Unlicense OR MIT; Zlib OR Apache-2.0 OR MIT", "https://crates.io"),
    Notice("Rust crate in libtrvl_mpvstream.so: jni-sys", "MIT OR Apache-2.0", "https://crates.io"),
    Notice("Rust standard library (in libtrvl_dovi.so and libtrvl_mpvstream.so)", "MIT OR Apache-2.0", "https://github.com/rust-lang/rust"),
    Notice("Jellyfin media3-ffmpeg-decoder (FFmpeg audio decoders)", "GPL-3.0", "https://github.com/jellyfin/jellyfin-androidx-media"),
    Notice("AndroidX, Jetpack Compose, Media3 (ExoPlayer)", "Apache-2.0", "https://android.googlesource.com/platform/frameworks/support"),
    Notice("Kotlin, kotlinx.coroutines", "Apache-2.0", "https://github.com/JetBrains/kotlin"),
    Notice("Android core library desugaring (desugar_jdk_libs_nio, from OpenJDK)", "GPL-2.0 WITH Classpath-exception-2.0", "https://github.com/google/desugar_jdk_libs"),
    Notice("SQLite (androidx.sqlite bundled)", "Public domain", "https://sqlite.org"),
    Notice("Bouncy Castle", "MIT", "https://www.bouncycastle.org"),
    Notice("NanoHTTPD", "BSD-3-Clause", "https://github.com/NanoHttpd/nanohttpd"),
    Notice("ZXing core", "Apache-2.0", "https://github.com/zxing/zxing"),
    Notice("Coil, OkHttp", "Apache-2.0", "https://github.com/coil-kt/coil"),
    Notice("Jackson core", "Apache-2.0", "https://github.com/FasterXML/jackson-core"),
)
