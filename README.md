# trvl

A native Android app for browsing a film and series catalog and playing it, built for **Google TV / Android TV,
tablets and phones** from a single APK. Kotlin and Jetpack Compose, with a Media3 (ExoPlayer) player.

trvl ships **no catalog, provider, key or server address**. A fresh install shows "no catalog yet" until you import
your own configuration (see [Configuration](#configuration)).

## Features

**Browsing**
- Home with Continue watching, plus Popular / Recent / New rows for films and series, and a "Series: new seasons" row
  (series with a season aired in the last 12 months).
- Films, Series, My List, Search and Random, with filters and sagas.
- Title pages with TMDB artwork, title logos, seasons and episodes.
- Mark films or whole series as watched, from the title page or with a long press on any card (long OK on a remote).
  The same menu adds a title to My List or removes it.
- Finishing an episode leaves the next one in Continue watching.

**Player**
- Resume points, next-episode card, audio and subtitle track choice remembered per title.
- Two engines, chosen in Settings: ExoPlayer (default) or MPV (libmpv, experimental: more formats). If one can't start
  a file, the other tries once. HDR and Dolby Vision always play on ExoPlayer (MPV would tone-map them to SDR); the info
  panel's Engine row says which engine plays and why.
- Styled ASS/SSA subtitles (anime fansubs, signs, karaoke) drawn by libass with the file's own fonts, positions and
  effects, or in your own style if you prefer, on both engines.
- Subtitle style editor and subtitle delay (±30 s), speed 0.25–4×, picture Fit / Zoom / Cinema / Stretch, volume
  boost up to 150 % (decoded audio, both engines).
- On TVs, optional frame-rate matching (off by default): the screen switches to the video's rate (23.976, 24, 25, 50 Hz…)
  before it starts and back when the player closes, so 24 fps films don't judder. The TV goes black for 1–2 s each time.
- Dolby Vision profile 7 files play as profile 8.1 on devices that only decode 8.1 (ExoPlayer).
- Media session: Google TV's now-playing card, Bluetooth/headset buttons and Assistant control the player.
- Audio: surround (Dolby, Atmos, DTS) passed through untouched when the TV or receiver supports it, otherwise decoded
  (FFmpeg for DTS). The route is asked of the hardware it runs on, never assumed per device.
- Touch: drag or tap the seek bar. Remote: D-pad, OK, Back and media keys; volume keys always reach the system.
- Takes audio focus, pauses for calls, unplugged headphones and when the app goes to the background.
- An info panel with the real stream details (codecs, audio route, decoder, buffer, device).

**One app, every screen**
- The same navigation on every device: a side rail on TV and tablets, a bottom bar on phones.
- TV-first focus handling, overscan-safe layout, no remote keyboard needed: every setting can also be set from a phone
  by scanning the QR code shown on the TV.
- Spanish and English, automatic, with a per-app language override (Android 13+).

## Requirements

- Android 7.0 (API 24) or later. Built against API 37. The MPV engine needs Android 8.0; below it, only ExoPlayer is offered.
- For playback, a debrid account; for artwork, a TMDB API key. Both are entered by the user, never bundled.

## Configuration

Everything is set in **Settings**, or from a phone through the QR code on the TV:

1. **Catalog**: import a Kodi addon over HTTPS, from its site's address (newest version in `repo/`) or its ZIP URL. trvl only reads its `sync.json` (catalog location, mirrors and key
   documents) and never installs or runs the addon. The catalog then syncs at startup and, optionally, once a day in the
   background (Wi-Fi only, battery not low).
2. **Resolver** (optional fields): URL, User-Agent, client headers and HMAC secret. Empty by default; blank fields send
   trvl's own User-Agent and nothing else.
3. **Accounts**: debrid key and TMDB key.

Secrets are sealed with an Android Keystore key and never logged. The phone configuration page runs over HTTPS with a
self-signed Keystore certificate and a one-time key carried in the QR code; passwords are write-only.

## Building

Requirements: JDK 21 and the Android SDK (`local.properties` points at it; that file is git-ignored). The Rust JNI
libraries (`native/dovi`, Dolby Vision; `native/mpvstream`, MPV's stream protocol) are built from
source on every build, so you also need the NDK the build pins
(`ndkVersion` in `app/build.gradle.kts`, via `sdkmanager "ndk;<version>"`), Rust (`rustup`), the targets
`rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android`, and
`cargo install cargo-ndk --locked`.

```sh
./gradlew :app:assembleDebug                      # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest :app:lintDebug   # unit tests (JVM, offline) and lint
```

A release build is signed with the keystore given by the Gradle properties `TRVL_KEYSTORE`, `TRVL_KEYSTORE_PASSWORD`
and `TRVL_KEY_ALIAS`. Without them the release stays unsigned.
`-Ptrvl.perf=true` builds a release-speed APK signed with the debug key, for testing on your own devices only.

The Baseline Profile (`:baselineprofile`) is generated on an Android 13+ phone or emulator with the catalog already
synced:

```sh
ANDROID_SERIAL=<device> ./gradlew :app:generateBaselineProfile
```

## How it works

```
app/src/main/java/com/trvl/app/
  net/       the only HTTP code path: https only, size caps, timeouts
  nebula/    catalog: boot config, signed manifests, encrypted boxes, SQLite, sync, resolver
  catalog/   queries over the local catalog database
  debrid/    debrid services: link unlocking
  data/      library (resume points, watched, My List), preferences, TMDB images and logos
  player/    Media3 player, controls, audio route, info panel
  remote/    phone configuration page (HTTPS, QR)
  ui/        screens and the design system
  work/      daily background catalog sync (WorkManager)
```

- **Catalog sync**: manifests must carry a valid Ed25519 signature; data is AES-CTR plus HMAC, and every object is
  checked against its hash. Each sync builds a new database file and swaps it in with an atomic rename, so the live
  catalog is never written and an interrupted sync leaves the previous one intact.
- **Network**: HTTPS everywhere. Plain HTTP is allowed only for the video stream itself, because some hosts serve it
  that way.
- **Playback**: both engines read through an in-process Media3 data source with parallel range requests; no local proxy and no open port.
  Expired links are re-resolved silently, at most twice, at the same position. MPV gets there
  through a `trvl://` stream protocol registered with libmpv by `native/mpvstream`.

Further design notes: [docs/ui.md](docs/ui.md) (UI standard: navigation, layout, focus, player) and
[docs/title-logos.md](docs/title-logos.md).

## Possible next steps

- **MPV follow-ups.** The MediaSession already wraps MPV. Not on MPV yet: an audio-output setting
  (`audio-spdif` / `audio-channels=stereo` are the mpv equivalents), HDR/Dolby Vision passthrough (`vo=gpu`
  tone-maps, so those files go to ExoPlayer).
- **Audio output setting** (`auto` / `bitstream` / `pcm` / `stereo`): designed, not built; today both engines behave
  as `auto`.
- **Phone media controls and background audio.** The player publishes a MediaSession while it is on screen; the
  phone's media notification / lock-screen controls need a `MediaSessionService` with a media notification, which
  would also allow background audio. Not done: nothing plays in the background today.

## License

trvl is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version
(SPDX: `GPL-3.0-or-later`). See [LICENSE](LICENSE).

The APK bundles third-party libraries under their own licences; the full list, with sources, is in the app under
Settings → About (`ui/Notices.kt`). The native parts:
- MPV engine: [libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android) (mpv, FFmpeg built with GPL
  components, libass, libplacebo and others), GPL-3.0-or-later.
- Styled subtitles on ExoPlayer: [libass-android](https://github.com/peerless2012/libass-android) 0.5.1 (MIT), whose
  `libass.so` bundles [libass](https://github.com/libass/libass) (ISC), [FreeType](https://freetype.org) (FreeType
  License; "Portions of this software are copyright © The FreeType Project (www.freetype.org). All rights reserved."),
  [HarfBuzz](https://github.com/harfbuzz/harfbuzz) (MIT), [Fontconfig](https://www.freedesktop.org/wiki/Software/fontconfig/)
  and [Expat](https://libexpat.github.io) (MIT), [libunibreak](https://github.com/adah1972/libunibreak) (zlib) and
  [GNU FriBidi](https://github.com/fribidi/fribidi) (LGPL-2.1-or-later, statically linked into that `libass.so`; its
  source and the scripts to rebuild and replace the library are at
  [libass-cmake](https://github.com/peerless2012/libass-cmake)). libc++ (Apache-2.0 with LLVM exception).
- Dolby Vision conversion: `native/dovi`, built from source, wraps [libdovi](https://github.com/quietvoid/dovi_tool)
  (`dolby_vision`, MIT); its Rust dependencies (`native/dovi/Cargo.lock`) are MIT and/or Apache-2.0 (memchr also
  Unlicense, tinyvec also Zlib).
- MPV stream protocol: `native/mpvstream`, built from source; its only runtime dependency is `jni-sys` (MIT/Apache-2.0).
- DTS decoding: Jellyfin's Media3 FFmpeg decoder, GPL-3.0.
