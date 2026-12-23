<p align="center">
  <img src="docs/logo.svg" width="96" alt="">
</p>

<h1 align="center">trvl</h1>

<p align="center">
  Films and series on your <b>TV, tablet and phone</b>, from one native Android app.
</p>

<p align="center">
  <a href="https://github.com/Hammr7/trvl-android/releases">Download</a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="#features">Features</a> ·
  <a href="#building">Building</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-7.0%2B-6D5DF6" alt="Android 7.0 or later">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-6D5DF6" alt="Kotlin, Jetpack Compose">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--or--later-6D5DF6" alt="License: GPL-3.0-or-later"></a>
</p>

> [!IMPORTANT]
> trvl ships **no catalog, provider, key or server address**. A fresh install is empty until you add
> your own. Catalogs belong to third parties unrelated to trvl: only watch what you have the right to.

## Getting started

You need Android 7.0 or later, a catalog, and something that plays its files: a debrid account (AllDebrid or TorBox) or,
for Reborn's releases, a Usenet server.

1. Download the APK from [Releases](https://github.com/Hammr7/trvl-android/releases) and install it. The same file works
   on TVs, tablets and phones.
2. Press **Add catalog**. On a TV, *Configure from phone* does it all from a QR code, with no typing on the remote.
   - *Nebula* takes the HTTPS address of a Kodi addon's site, or of its ZIP. trvl only reads the catalog's location from
     it and never installs or runs the addon.
   - *Reborn* takes an address and an API key.
3. In **Settings → Content providers**, enter your debrid key or your Usenet servers.
4. Optional: a **TMDB** API key, for title logos and for the details of Reborn's titles.

The catalog updates each time the app opens and, optionally, once a day in the background (Wi-Fi only, battery not low).

trvl also looks for new versions of itself on GitHub each time it opens, and installs one only when you press Update.
Settings → About turns that off. Versions before 0.4.0 can't do this: install the latest by hand once.

## Features

### Browse
- Home with Continue watching, Popular, Recent and New rows, and series with new seasons.
- Films, Series, My List, Search and Random, with filters and sagas.
- Title pages with artwork, seasons, episodes, and logos in the order of languages you choose.
- Every file of a title with its quality, HDR, size and languages, with filters. Files your device can't play are marked.
- Long press a card (long OK on a remote) to mark it as watched, add it to My List, play a random episode of a series
  or take it out of Continue watching.

### Watch
- From a debrid service, or straight from your own Usenet servers over TLS, with backup servers.
- Your favourite combinations of audio and subtitles, in order: say, Japanese titles in Japanese with subtitles, the rest
  dubbed without them. Spanish from Spain and from Latin America are told apart when the file does.
- Resume where you stopped, next-episode card, and audio and subtitle choices remembered per title.
- Speed 0.25–4×, subtitle delay and style editor, volume boost up to 150 %, and Fit / Zoom / Cinema / Stretch.
- Styled ASS/SSA subtitles with the file's own fonts, positions and effects, or in your own style.
- Remote, touch, headset buttons and Google TV's now-playing card all control the player.
- An info panel with the real stream details: codecs, what was converted and why, audio route, decoder, the speed the
  file needs and the one you get.

### Picture and sound
- HDR and Dolby Vision. Profile 7 files are converted to 8.1 on devices that only decode 8.1, and play in HDR10 where
  there is no Dolby Vision.
- On ExoPlayer, Dolby, Atmos and DTS go untouched to a TV or receiver that supports them, and are decoded otherwise.
- If a device's own audio decoder gives no sound, trvl switches to its own (FFmpeg). You can also force it, for everything or for one title.
- On TVs, the screen can match the video. Both options are off by default, and the screen goes black for 1–2 s at each
  switch:
  - Refresh rate, so 24 fps films don't judder.
  - Resolution, so videos of 1080p or less go out at 1080p and your TV upscales them.
- Two engines, which back each other up if a file won't start:

| | ExoPlayer (default) | MPV (experimental) |
|---|---|---|
| Android | 7.0 or later | 8.0 or later |
| HDR and Dolby Vision | Yes | No: these files always play on ExoPlayer |
| Dolby and DTS sent untouched | Yes | No: always decoded |
| 4K at 60 fps | If the device decodes it | Can stutter: it draws every frame on the GPU |
| Best for | Everyday use | Formats the device can't decode itself |

### Every screen
- A side rail on TVs and tablets, a bottom bar on phones.
- On a TV, every setting can be changed from your phone.
- A Check button for every service, so a wrong key shows when you enter it and not when a film fails.
- Nine themes, from OLED black to light or a green terminal. Some also move the menu or change the size of the posters. Export one, change it on
  a computer and import it back: they are standard [design token files](docs/themes.md).
- Spanish and English, with a per-app language setting on Android 13 or later.

## Privacy and security

- HTTPS everywhere, and TLS for Usenet. Plain HTTP is allowed only for the video stream itself, because some hosts serve it that way.
- Keys are sealed with the Android Keystore and never logged.
- The phone configuration page runs over HTTPS with a one-time key carried in the QR code. Its passwords are write-only.
- Nebula's catalog updates are signed, verified and applied only when complete.
- An app update is installed only if it matches the SHA-256 GitHub publishes, and Android checks its signature.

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
  nebula/    Nebula catalog: boot config, signed manifests, encrypted boxes, SQLite, sync, resolver
  reborn/    Reborn catalog: a Newznab-style API
  catalog/   the one catalog the screens see, from both
  debrid/    debrid services: link unlocking
  usenet/    Usenet playback: NNTP over TLS, NZB, yEnc
  data/      library (resume points, watched, My List), preferences, TMDB images and logos, app updates
  player/    ExoPlayer and MPV engines, controls, audio route, info panel
  remote/    phone configuration page (HTTPS, QR)
  ui/        screens and the design system
  work/      daily background catalog sync (WorkManager)
```

- **Catalog sync** (Nebula): manifests must carry a valid Ed25519 signature; data is AES-CTR plus HMAC, and every object is
  checked against its hash. Each sync builds a new database file and swaps it in with an atomic rename, so the live
  catalog is never written and an interrupted sync leaves the previous one intact.
- **Playback**: both engines read through an in-process Media3 data source with parallel range requests; no local proxy
  and no open port. Usenet files go through one more source of the same kind. Expired links are re-resolved silently, at most twice, at the same position. MPV gets there through
  a `trvl://` stream protocol registered with libmpv by `native/mpvstream`.

Further design notes: [docs/ui.md](docs/ui.md) (UI standard: navigation, layout, focus, player),
[docs/usenet.md](docs/usenet.md), [docs/remote-config.md](docs/remote-config.md),
[docs/themes.md](docs/themes.md) (theme files),
[docs/dolby-vision.md](docs/dolby-vision.md) and [docs/title-logos.md](docs/title-logos.md).

## What's next

Ideas and plans, roughly in order. None of this is in the app yet, and any of it may change.

**Sound**
- Audio delay, like the one for subtitles, for soundbars and Bluetooth headphones that lag.
- Converting to Dolby Digital 5.1, for optical and ARC connections that otherwise only get stereo.
- Night mode and clearer dialogue when surround is mixed down to stereo.
- Choosing the audio output (automatic, untouched, PCM or stereo) and your speaker layout by hand. Today it is always
  automatic.
- TrueHD and DTS-HD untouched on boxes that need them packed in a special way.
- An experiment: Atmos in 3D on headphones, with [Omniphony](https://github.com/mgth/Omniphony).

**Your own files**
- A Network tab for SMB and NFS servers, with favourite folders and TMDB lookup on request.
- Subtitles in separate files next to the video.
- Later: FTP, FTPS and SFTP.

**From phone to TV**
- Play on a TV that runs trvl, even from standby (started, on hold).
- Google Cast, first for files a Chromecast can play as they are, then with the phone converting the rest.

**Catalog and files**
- Titles from TMDB that aren't in your catalogs, shown only when there is a file to play.
- More places to find files, always with your accounts used from your own device and never handed to a third party.
- Watching one file's video with another file's audio.

**Everything else**
- Background audio and lock-screen controls on phones.
- Trakt sync (built, on hold until it can be tested with a real account).
- On MPV: smooth 4K at 60 fps, HDR output, and Dolby and DTS untouched.

## License

trvl is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version
(SPDX: `GPL-3.0-or-later`). See [LICENSE](LICENSE).

The APK bundles third-party libraries under their own licences; the full list, with sources, is in the app under
Settings → About (`ui/Notices.kt`).

<details>
<summary>Native libraries and their licences</summary>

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

</details>
