# trvl (Android: phones, tablets, Google TV)

Kotlin + Jetpack Compose (Media3 comes with the player). Package `com.trvl.app`, shown as **trvl**. One APK for
TV and phone, adaptive UI. Native rewrite of `pedrotrivi/trvl-android-tv` and `pedrotrivi/trvl-movil` (Tauri:
Rust + React in a WebView), which are design references only: no WebView, and code is rewritten, not copied.
Build setup and conventions follow `../replayer-android`.
**License: GPL-3.0-or-later** (`LICENSE`), required by the MPV engine's libmpv build (FFmpeg with GPL parts). Every
bundled library is listed with its licence and source in `ui/Notices.kt` (Settings → About): a new dependency is added
there too. The licence change does not change the rule: code from the originals and from other apps (Nuvio included)
is rewritten, never copied.

## Toolchain
- macOS host: Android SDK at `~/Library/Android/sdk` (`local.properties`, git-ignored), JDK 21.
- Versions in `gradle/libs.versions.toml`: latest stable (no alpha/beta/rc) that is **at least two weeks old**,
  checked against the registries, with the check date in the file's header. Lint's "newer version available"
  warnings for releases younger than that are expected.
- Debug builds only on devices unless asked for release.
- **Minimum Android 7.0 (API 24)**, for old TV boxes. Guard newer APIs with `SDK_INT` (lint's NewApi must stay clean);
  `java.time`/`java.nio.file` come from core library desugaring. libmpv needs API 26 (manifest `overrideLibrary`), so
  nothing may touch MPV unless `mpvAvailable`: Settings and the phone page hide the engine choice, there is no
  fallback engine, and a video the device can't decode ends in an error instead of sound without picture.
- Trust anchors: the system's plus Let's Encrypt's ISRG Root X1 (`res/raw/isrg_root_x1.pem`, SHA-256 `96:BC:EC:06…08:C6`),
  which Android only trusts from 7.1.1. TLS verification is never relaxed for old devices.
- Rust only if a core piece genuinely needs it. So far two: `native/dovi`, the JNI binding to libdovi (crate
  `dolby_vision`, MIT) for Dolby Vision profile 7 → 8.1 (`docs/dolby-vision.md`), and `native/mpvstream`, MPV's
  `trvl://` stream protocol (Player section). Gradle builds both from source on every
  build (`cargoNdk`/`cargoNdkMpvStream` tasks, `cargo ndk … --locked`, Cargo.lock committed, skipped when unchanged),
  so building the app needs: the NDK pinned by `ndkVersion` in `app/build.gradle.kts`, `cargo`/`rustup`, the targets `aarch64-linux-android`,
  `armv7-linux-androideabi`, `x86_64-linux-android`, and `cargo-ndk`. No prebuilt `.so` is committed. 32-bit x86 has
  neither library: there the conversion is off and MPV can't start.

## Commands
- Build: `./gradlew :app:assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`
- Check: `./gradlew :app:testDebugUnitTest :app:lintDebug`
- Performance build for your own devices: `./gradlew :app:assembleRelease -Ptrvl.perf=true` → `app/build/outputs/apk/release/app-release.apk`.
  Release speed (R8, not debuggable, Baseline Profile) but signed with the debug key and carrying the debug build's test values
  from `local.properties`, so `adb install -r` over a debug build keeps the data and playback works. Never distribute it;
  without `-Ptrvl.perf=true` the release build stays unsigned and unconfigured.
- Baseline Profile: `ANDROID_SERIAL=<phone emulator> ./gradlew :app:generateBaselineProfile` (about 10 min). The
  `:baselineprofile` module's `BaselineProfileGenerator` runs on the connected device (Android 13+ emulator or
  phone, catalog already synced, so launch the app once first) against a non-debuggable `nonMinifiedRelease`
  build used only by the generator, and writes `app/src/release/generated/baselineProfiles/` (committed). The nav
  bar is icon-only, so the generator taps tabs by screen fraction: re-check them if the layout changes. Packages
  `androidx.profileinstaller`, so release builds compile the profile on install. Never install those builds on the TV.
- Tests are JVM unit tests, offline (Robolectric fetches its Android image from Maven once). `ScreensTest` draws the real screens: `docs/ui.md` (Design system). The catalog tests run on real SQLite (`sqlite-bundled-jvm` ships host natives).

## Layout (`app/src/main/java/com/trvl/app/`)
- `net/Http.kt`: **the only HTTP code path** (`httpRequest`/`httpGet`): https only, size caps, timeouts, cancellation by
  thread interrupt, no CR/LF in headers. Plain http only with `allowHttp`, which only the video player sets.
- `nebula/`: the Nebula catalog. `Boot` (where it lives), `NbxCrypto` (signatures and boxes), `CatalogArchive`
  (safe tar reader), `Transport`/`HttpsTransport`, `Fetcher` (mirrors, cache), `CatalogDb` (SQLite), `NebulaSync`,
  `NebulaResolver` (`nebula://` → playable URL).
- `reborn/`: the optional Reborn catalog (Newznab-style API, the user's own address and key). `catalog/Combined.kt`:
  `CatalogRepository`, the one catalog the UI sees, merging Nebula (`NebulaReader`) and Reborn by type and TMDB id.
- `themes/`: themes as design token files (DTCG 2025.10), exported and imported: `docs/themes.md`. The names in the file are never renamed.
- `usenet/`: plays plain videos straight from the user's Usenet servers (NNTP over TLS, NZB, yEnc). Rules, limits and
  memory budget of both: `docs/usenet.md`. Their `local.properties` seeds reach debug and perf builds.

## Nebula catalog (NBX)
Same format as the Kodi addon. Boot document (`f` fingerprint, `m` mirrors, `ku` key-document URLs, optional `c`
day code). **Nothing is built in**: no catalog location, provider, key or addon URL ships in the app; a fresh install
shows "no catalog yet" until the user imports. Settings (or the phone page) can import a Kodi addon ZIP over HTTPS
(`ConfigImporter`, one code path for both), given its URL or just the site's, whose `repo/` listing is searched for the
highest `plugin.video.nebula-x.y.z.zip`: it reads only
`plugin.video.nebula/resources/sync.json`, persists `f`/`m`/`ku` and configures resolver URL `r` (optional HMAC
secret `rs`) without installing or running the addon. Requests identify as trvl. The saved boot config is used for
startup, manual, and background syncs. A sync:
1. Today's code: from the signed key document (`ku`), or typed by hand. Normalised: no dashes, upper case, `0/1/8` → `O/I/B`.
2. Manifest `<mirror>/<fingerprint>` from every mirror: `{p, s, k}`, where `sha256(k)[:8]` must equal the fingerprint
   and `s` must be k's Ed25519 signature of `p` (BouncyCastle). The newest valid one (`t`, then `q`) wins; an older
   one than the local catalog is ignored.
3. `w[HMAC(code,"nbx/slot-id")[:6]]` opened with `HMAC(code,"nbx/slot-key")` gives the data key; `b` (inside the
   manifest) opened with it gives the index: `schema` (3 tables), `seg`, `dl`, `c`, `g`, `v`, `q`.
4. Boxes: `IV(16) | AES-128-CTR | HMAC-SHA256(IV+ct)[:16]`, keys `HMAC(K,"nbx/enc")[:16]` / `HMAC(K,"nbx/mac")`;
   inside, `u32 BE length | zlib(JSON) | padding`. Objects `o/<n>` must hash to `h` (`sha256(box)[:16]`).
5. Segments replace id ranges `[k*seg, (k+1)*seg)`; deltas (by `q`) upsert `u` and delete `d`, marking segments dirty;
   a new compaction counter `c` re-downloads dirty segments. Unchanged segments are never downloaded again.

Rules, beyond the original:
- **The live database is never written.** Each sync builds `nebula.sqlite.tmp` (fresh, or a copy for an incremental
  update) and swaps it in with an atomic rename; journal/fsync are off only on that scratch file.
- **Archive (first big sync, ≥5 objects):** GitLab's `.tar.gz` is streamed to disk and only regular entries named
  exactly `<top>/o/<[A-Za-z0-9_-]{1,128}>` are written. The original's check (`starts_with("o/")`) allowed path
  traversal; that bug is in pedrotrivi's code, reported to the user, not fixed there.
- Size caps on every download and on inflated boxes; https only; table/column names from the catalog pass `quote()`.
- Own User-Agent: the original pretended to be Chrome.
- Errors are `NebulaException(NebulaError)`; the UI maps each `NebulaError` to a localised message.

### Background sync
`work/CatalogWork`: WorkManager periodic job `catalog-sync` (24 h, unique, KEEP, so re-asserting it at every start is
idempotent; Wi-Fi/unmetered + battery not low, charging not required). Setting: Settings → Catalog → background
update (`UserPrefs.backgroundSync`, default on; off cancels the job). The worker runs the app's own
`CatalogStore.refresh()`, which returns the sync already running if there is one, so the app opening and the worker
never run two syncs; it first waits for the launch-time `TrvlApp.startup`. Failure or a thrown error means
`Result.retry()` (WorkManager backoff); nothing is logged beyond the phase timings. The live database is only ever
replaced by atomic rename, so a killed worker leaves the previous catalog.

### TV home screen
`work/HomeRows.kt` publishes Continue watching (system row) and recommendations (trvl's row) through `TvContract`
(Android 8+, TVs only) when the activity stops and after a background sync. Google TV's home hides both; rules and
limits: `docs/ui.md` (TV home screen). `MainActivity` is `singleTop` so a card reaches the open app; its intent is
untrusted input (`HomeRows.requested`).

## Updates (`data/AppUpdate.kt`, `ui/UpdateDialog.kt`)
Asks GitHub's API for the latest release each time the app comes to the front (`UserPrefs.updateCheck`,
default on; also Settings → About → Check now). A newer version is offered in a dialog, never over the player; "Not now"
silences that version. Update streams the APK into a `PackageInstaller` session and commits only if size and GitHub's
SHA-256 match; Android enforces the signature, so it is off in debug and perf builds (`BuildConfig.SELF_UPDATE`).
**Every release must keep the tag `vX.Y.Z` and one asset `trvl-X.Y.Z.apk`**, or installed apps won't see it. Notes are shown
as plain text up to `**Instalación**`.

## Unexpected closings (`data/CrashLog.kt`, `ui/ClosingDialog.kt`)
The next time trvl opens after closing by itself, a dialog says why, once, with a Copy button; before the update dialog,
never over the player. Sources: Android's record (`ApplicationExitInfo`, 11+, outlives an update; a native crash's
tombstone is read by `NativeCrash`) and the app's own note of each uncaught error. Closings by the user and in the
background don't count. On the device only. Everything passes `redact` (no addresses or keys), and network and file errors keep no message.
Release builds are not obfuscated, so the details read as they are.

## Nebula resolver
`nebula://<id>` → `GET <base>/api/v1/public/resolve/<id>` (no system proxy) → `{url, filename}` or `{error|status}`.
The original posed as the official Kodi addon (its User-Agent, `X-Nebula-Client: kodi`, `X-Nebula-Version`, and an
HMAC secret taken from the addon). trvl does **not** ship that identity: the address and optional
HMAC secret come from the Nebula provider the user adds, **empty by default**, and the identity (User-Agent, client and
version headers) is trvl's own, worked out from the running version (`Playback.resolverConfig`), never stored or
editable. Never hardcode another client's identity or secret.
- Signature when a secret is set: `X-Nebula-Ts` (epoch seconds), `X-Nebula-Sig` = hex(HMAC-SHA256(secret, "<ts>:<id>")).
- The id must be `[A-Za-z0-9._~-]` (it goes into the path). Errors: `ResolveError` (404 not available, 429 rate
  limited, 401/403 rejected…) plus the server's own message for the UI.
- The resolved URL may be http: only the player accepts it.
- Settings → Catalog is provider-agnostic: a list of providers and one "Add provider" form (type Nebula: address; type
  Reborn: address and key). Neither the resolver's address nor its secret has a field of its own.

## Player (decided, built after the UI round)
- Starts from Replayer's player (PlayScreen, controls, info panel, tracks, subtitle style, resume points), with an
  in-process Media3 `DataSource` (parallel Range requests, RAM window), and another over NNTP for Usenet releases. No local proxy, no open port.
- Plain http allowed for video only. Android cannot allow cleartext per unknown host, so the platform allows it
  app-wide and `net/Http.kt` refuses it everywhere except the player.
- HDR/Dolby Vision always plays on ExoPlayer whatever engine is chosen (MPV tone-maps): catalog `Source.hdr` first,
  else MPV's decoded `video-params/gamma` (`pq`/`hlg`) hands over; MPV stays the start-failure fallback. Rule in
  `player/EngineChoice.kt`, details in `docs/ui.md`.
- Read-ahead (`player/ReadAhead.kt`): the 96 MB range window plus the engine's own buffer (~138 MB on ExoPlayer) only fit where
  Android allows the app 448 MB or more; below that both scale with the heap and stay under half of it (a 192 MB heap
  ran out 15 s into a film, 2026-12-22). A chunk that finds no memory is a read error, never a crash.
- Expired link (403/404/410/429/5xx from the CDN): up to 2 silent re-resolves at the same position, then an error
  with Retry.
- Extras: speed 0.25–4×, subtitle delay ±30 s, picture Fit/Zoom/Cinema/Stretch (`player/VideoFit.kt`, one mode list
  for both engines), volume boost 100/125/150 % (decoded audio only; LoudnessEnhancer on ExoPlayer, mpv's own
  `volume` on MPV; `player/VolumeBoost.kt`, rule in `docs/ui.md`).
- Styled ASS/SSA on ExoPlayer: libass inside Media3 (`player/StyledSubtitles.kt`, peerless2012's `ass-media`, MIT;
  bundles an LGPL FriBidi inside its own `libass.so`, see README); on MPV, mpv's own libass. One setting for both,
  `assFileStyle` (default on: the file's styling; off: the user's style). Rules and mapping: `docs/ui.md` (Player).
- MediaSession (`player/PlayerSession.kt`, media3-session): published while the player is on screen, around whichever
  engine's `Player` is active (recreated on engine fallback). No service, nothing plays in the background.
- Dolby Vision profile 7 (`player/DolbyVision*.kt`, `Dovi.kt`, `docs/dolby-vision.md`): untouched where decoder and
  display take it, else 8.1, else its HDR10 base. An extractor wrapper, so ExoPlayer only; MPV is unaffected. Setting `UserPrefs.dolbyVisionConvert`.
- Screen refresh rate ("24p", `player/FrameRate.kt`, `FrameRateProbe.kt`): TV-only setting `UserPrefs.matchFrameRate`,
  off by default; switches with `preferredDisplayModeId` before any engine exists and restores when the player closes.
  Rules: `docs/ui.md` (Player). Media3 doesn't report MKV's frame rate, so the probe reads DefaultDuration itself.
- Audio output: planned as a setting `auto` (Dolby/Atmos/DTS passed through untouched when the HDMI sink supports
  them, the rest decoded), `bitstream`, `pcm`, `stereo`. **Not in code yet** (checked 2026-12-19: no such preference
  or UI); today both engines behave as `auto`.
- Design system: Replayer's, copied into `ui/` and rebranded. All UI rules (navigation, layout, fade bars, prefetch, focus): `docs/ui.md`.
- Audio route (`player/DeviceAudio.kt`): every decision is asked of the hardware it runs on, on the playback
  thread (the sink's direct support, `AudioTrack.isDirectPlaybackSupported`), never assumed per device. A
  surround track the device can't bitstream is decoded: by Android, or in the app by FFmpeg (Jellyfin's prebuilt
  `media3-ffmpeg-decoder`) for DTS. Among same-language tracks a bitstreamable one is preferred (E-AC-3 JOC first).
  A device decoder that gives only silence is replaced by FFmpeg (`player/AudioDecoding.kt`, rules in `docs/ui.md`).
  TrueHD → MAT and DTS-HD passthrough need an IEC 61937 packer (planned, Rust).
- **Diagnose formats from the stream, never from an error message.** Playback logs every track's Format
  (`adb logcat -s trvl.tracks`) and the first bytes of each encoded frame reaching the output (`trvl.audio`); the
  info panel shows the same. Read those before naming a codec. MKV reports every DTS flavour as `audio/vnd.dts`: only
  the frame header tells core (`7ffe8001`) from DTS-HD (an ExSS `64582025` after the core). Lesson from Spider-Man,
  where a "burst too large" error was misread as DTS-HD when the track was full-rate DTS core.
- Info panel: label/value table in the app's language (Video, Audio, File and network, Device); shows the host only,
  never the full URL (debrid URLs may carry tokens).
- **Two engines** (decided 2026-12: MPV added beside ExoPlayer; ExoPlayer stays the default, MPV is labelled experimental). Setting
  `UserPrefs.playerEngine` (Settings → Playback and the phone page). Boundary: `player/Engine.kt`. Both engines are a
  Media3 `Player` (MPV through `MpvPlayer`, a `SimpleBasePlayer` over libmpv), so controls, next-episode card and the
  MediaSession only see `Player`; `PlaybackEngine` adds what differs (load a link, failure kinds, video view,
  info panel). A start failure that isn't the link (`fallbackEngine`) retries once on the other engine.
  A switch (that, or an HDR handover) rebuilds `EnginePlayer`: anything the viewer sets while playing must live in
  `ViewerState`, the library or the preferences, or it is lost.
- MPV (`dev.jdtech.mpv:libmpv`, mpv + FFmpeg + libass): reads through the **same** parallel-range `DataSource` as
  ExoPlayer (`videoHttpFactory`), not FFmpeg's HTTP. `native/mpvstream` (Rust JNI shim) registers a `trvl://`
  protocol with libmpv's `mpv_stream_cb_add_ro` (looked up by dlsym in the AAR's `libmpv.so`), whose
  open/read/seek/size/close/cancel callbacks call `player/MpvStream.kt`; mpv opens `trvl://<n>`, an opaque number,
  so the URL never reaches mpv. The `mpv_handle*` is the first word of `MPVLib.nativeInstance` (private, read by
  reflection; verified by disassembly for libmpv-android 1.1.0 on every ABI: **re-check when bumping it**). No
  protocol → MpvPlayer fails to start (fail closed). Threads: mpv's demuxer thread blocks in read; cancel (stop, new
  file) closes the source under it, and connecting runs on its own thread so cancel and `MpvStream.release` (called
  before `mpv.destroy()`, which blocks the main thread until mpv's threads end) never wait for a slow server; native threads are attached on first use and detached at exit. A seek reopens
  lazily at the new offset. **Never call mpv from the main thread** (creation aside): every call waits for its core, which can hang in a device's
  decoder; writes, surface and destroy go through `player/MpvCore.kt`, which also notices a core that stopped answering. mpv's RAM cache: 64 MB ahead, 32 MB behind (less on small heaps, below). No scripts, config files or youtube-dl hook.
  libmpv-android copies mpv's own log to logcat; it can't
  carry the URL, which mpv never has. Every open/read failure is reported as a network error, so the re-resolve
  rule applies (a failed read is flagged; a stream ending more than 30 s before its duration also counts).
  Audio is always decoded: with `audio-spdif` this libmpv (1.1.0, mpv 0.42) shows one frame and waits for audio for
  ever, whatever the codec or options (Streamer, 2026-12-21); try again when bumping it. No Dolby Vision or HDR passthrough on MPV (`vo=gpu` tone-maps).
- Subtitles on MPV are rendered by libass from the same `SubtitleStyle` (`mpvSubtitleProperties`); the rule is in
  `docs/ui.md` → Player.
- Language: ES/EN, automatic, overridable in Settings through Android's per-app language (13+).
- Images: Coil with OkHttp (for its disk cache), only for TMDB CDN URLs built by `TmdbImages`; everything else uses `net/Http.kt`.

## Security (same as Replayer)
- Secrets (debrid keys, TMDB, Trakt, resolver secret) sealed with an Android Keystore AES-GCM key; never logged.
- Test values in `local.properties` (`trvl.*`) reach debug and perf builds, all of them, and a release none (`testValues` in `app/build.gradle.kts`), through BuildConfig. Each is sealed
  into the Keystore once on first launch, the same path as a key typed in Settings, so Settings shows what is used and
  Remove sticks. Never a read-time fallback. Those APKs carry the keys in plain text: never share them.
  `trvl.catalog.zip` (the Kodi addon's site or ZIP URL) works the same way: imported once on first launch when no catalog is set.
- Configure from phone over HTTPS (self-signed cert made in memory per opening, one-time key in the QR's `#fragment`),
  passwords write-only. Rules: `docs/remote-config.md`.
  **Every Settings field must also be settable from the phone page** (`remote/`): a TV never needs the remote's
  keyboard. A new setting is added to both. The API validates the whole request before saving any of it.
- Untrusted input: https only, size caps, validated before use.

## Working agreement for this project
Every component of the originals is reviewed before it is ported, and the user decides how each is done: the
originals were written quickly and are not a spec. Done so far: the Nebula catalog core (checked once against the real catalog on 2026-12-15: 29,059 movies, 871
series, 74,725 links, 13 s), the resolver. The UI round and the player are built; remaining UI decisions are tracked in the session notes.
