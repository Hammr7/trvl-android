package com.trvl.app.ui

/**
 * Third-party software shipped inside the APK, its licence and where its source is. Shown in Settings → About.
 * The native libraries come in libmpv-android (`dev.jdtech.mpv:libmpv`, see gradle/libs.versions.toml); the
 * versions noted are the ones read from the binaries of the pinned release.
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
    Notice("Jellyfin media3-ffmpeg-decoder (FFmpeg audio decoders)", "GPL-3.0", "https://github.com/jellyfin/jellyfin-androidx-media"),
    Notice("AndroidX, Jetpack Compose, Media3 (ExoPlayer)", "Apache-2.0", "https://android.googlesource.com/platform/frameworks/support"),
    Notice("Kotlin, kotlinx.coroutines", "Apache-2.0", "https://github.com/JetBrains/kotlin"),
    Notice("SQLite (androidx.sqlite bundled)", "Public domain", "https://sqlite.org"),
    Notice("Bouncy Castle", "MIT", "https://www.bouncycastle.org"),
    Notice("NanoHTTPD", "BSD-3-Clause", "https://github.com/NanoHttpd/nanohttpd"),
    Notice("ZXing core", "Apache-2.0", "https://github.com/zxing/zxing"),
    Notice("Coil, OkHttp", "Apache-2.0", "https://github.com/coil-kt/coil"),
    Notice("Jackson core", "Apache-2.0", "https://github.com/FasterXML/jackson-core"),
)
