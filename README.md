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
- Two engines, chosen in Settings: ExoPlayer (default) or MPV (libmpv: styled SSA/ASS subtitles with libass, more
  formats). If one can't start a file, the other tries once.
- Styled ASS/SSA subtitles (anime fansubs, signs, karaoke) drawn by libass with the file's own fonts, positions and
  effects, or in your own style if you prefer.
- Subtitle style editor and subtitle delay (±30 s), speed 0.25–4×, fit / zoom / fill.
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

- Android 10 (API 29) or later. Built against API 37.
- For playback, a debrid account; for artwork, a TMDB API key. Both are entered by the user, never bundled.

## Configuration

Everything is set in **Settings**, or from a phone through the QR code on the TV:

1. **Catalog**: import a Kodi addon ZIP over HTTPS. trvl only reads its `sync.json` (catalog location, mirrors and key
   documents) and never installs or runs the addon. The catalog then syncs at startup and, optionally, once a day in the
   background (Wi-Fi only, battery not low).
2. **Resolver** (optional fields): URL, User-Agent, client headers and HMAC secret. Empty by default; blank fields send
   trvl's own User-Agent and nothing else.
3. **Accounts**: debrid key and TMDB key.

Secrets are sealed with an Android Keystore key and never logged. The phone configuration page runs over HTTPS with a
self-signed Keystore certificate and a one-time key carried in the QR code; passwords are write-only.

## Building

Requirements: JDK 21 and the Android SDK (`local.properties` points at it; that file is git-ignored).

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
- **Playback**: ExoPlayer uses an in-process Media3 data source with parallel range requests; no local proxy and no open port.
  Expired links are re-resolved silently, at most twice, at the same position. MPV opens the stream itself (FFmpeg,
  one connection), so it does not get the parallel range requests.

Further design notes: [docs/ui.md](docs/ui.md) (UI standard: navigation, layout, focus, player) and
[docs/title-logos.md](docs/title-logos.md).

## Third-party licences

trvl uses only permissively licensed components, plus one LGPL library linked into a separate native library:
- Styled subtitles: [libass-android](https://github.com/peerless2012/libass-android) 0.5.1 (MIT), whose `libass.so`
  bundles [libass](https://github.com/libass/libass) (ISC), [FreeType](https://freetype.org) (FreeType License; "Portions
  of this software are copyright © The FreeType Project (www.freetype.org). All rights reserved."),
  [HarfBuzz](https://github.com/harfbuzz/harfbuzz) (MIT), [Fontconfig](https://www.freedesktop.org/wiki/Software/fontconfig/)
  and [Expat](https://libexpat.github.io) (MIT), [libunibreak](https://github.com/adah1972/libunibreak) (zlib) and
  [GNU FriBidi](https://github.com/fribidi/fribidi) (LGPL-2.1-or-later). FriBidi is statically linked into that
  `libass.so`, which the app loads as a separate shared library; its complete source, and the build scripts to rebuild
  and replace `libass.so`, are public at [libass-cmake](https://github.com/peerless2012/libass-cmake). libc++ (Apache-2.0
  with LLVM exception).
- Jellyfin's Media3 FFmpeg decoder (DTS), AndroidX Media3, Compose, BouncyCastle, NanoHTTPD, ZXing, Coil, Jackson:
  Apache-2.0, MIT or BSD-style licences.

## Possible next steps

- **MPV follow-ups.** MediaSession, volume boost and Dolby Vision work are ExoPlayer-first; MPV already is a Media3
  `Player`, so a MediaSession can wrap it unchanged. Not on MPV yet: an audio-output setting (`audio-spdif` /
  `audio-channels=stereo` are the mpv equivalents), HDR/Dolby Vision passthrough, frame-rate matching.

- **System media integration (MediaSession).** Publish a Media3 `MediaSession` from the player, so Android knows what is
  playing and where: title, artwork and a progress bar in the phone's media notification and lock screen, the Google TV
  "now playing" card, Bluetooth and headset buttons, and voice commands ("pause", "skip 30 seconds"). Optionally a
  `MediaSessionService` to keep audio running in the background, if that is ever wanted.
- **Fit / zoom / fill has no visible effect.** Reported on devices; to investigate. With 16:9 video on a 16:9 screen
  the three modes look the same by design, so check first with a 2.39:1 film and on a phone in portrait, then check
  that the mode reaches the `PlayerView` (`AspectRatioFrameLayout`).
- **Volume boost (up to 150 %).** A player option to amplify quiet audio beyond the system maximum, for example a
  Media3 audio processor applying gain with a limiter to avoid clipping. Only possible on decoded (PCM) audio: Dolby or
  DTS passed through to a receiver cannot be amplified by the app. This reverses an earlier decision ("no volume
  boost"), so it needs a deliberate yes first.
- **Frame-rate matching on TV.** Switch the display to the video's rate (24, 25, 50 Hz…) during playback to remove the
  slight judder of 24 fps films on a 60 Hz output. Considered and left out for now: the TV blanks for 1–2 s on each
  switch.

## License

trvl is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version
(SPDX: `GPL-3.0-or-later`). See [LICENSE](LICENSE).

The APK bundles third-party libraries under their own licences, listed in the app under Settings → About. The MPV
engine's native libraries (mpv, FFmpeg built with GPL components, libass and others) come from
[libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android), GPL-3.0-or-later.
