# Handoff: 0.2.0 and what follows

This temporary checklist covers the work since 0.1.7.
[AGENTS.md](../AGENTS.md) holds the project rules. CLAUDE.md links to it. See [UI standards](ui.md) for layout and controls.

## Before starting

- Ask all foreseeable questions together and wait for the answers before editing. Keep the question panel open while waiting.
- Check the branch, worktrees and local changes. Leave Trakt alone until the user resumes that work.
- Use the phone and TV emulators for debug and performance builds. Only install production-signed releases on the
  physical Streamer with the user's approval. Never uninstall to resolve a signing mismatch.

## Repository snapshot (2026-12-23)

Last release: 0.7.2 (`v0.7.2`, versionCode 23, 2026-12-24), published and marked Latest, without Trakt. What it added since 0.7.1:
- the info panel forgets a released audio decoder: a PCM track after a DTS one no longer names FFmpeg. Unit tests only, not seen on a device

`ScreensTest` failed once on 2026-12-24 (`midnight tv`: a series opened with the focus still on its poster) and passed every other
run: not understood yet, either the test looks before the page has placed the focus or the focus is sometimes lost.

What 0.7.1 added since 0.7.0:
- themes exported and imported as design token files, DTCG 2025.10 (`docs/themes.md`, `themes/`). Tried on the phone and TV emulators
  and through the phone page; not on a real device, nor with a file from Figma or Penpot
- perf builds carry every test value the debug one has, Usenet and Reborn included; a release still carries none

What 0.7.0 added since 0.6.6:
- nine themes (`ui/Themes.kt`), four of which rearrange the screens, and the design system under them (`docs/ui.md`)
- artwork washed as much as the picture needs; pills for actions, squares for choices; a tablet's film page no longer cut
- `ScreensTest`: the real screens in every theme and size, on the JVM. The player and most dialogs are not in it
- Claro writes titles instead of logos **on purpose**: the user turned down showing the coloured ones (2026-12-23)

What 0.6.6 added since 0.6.5, only a fix:
lists on Home and the title page were set from the thread that read them, which closed the app now and then (reported on a phone).

What 0.6.5 added since 0.6.4:
- keys and logins checked with their services (`data/ServiceCheck.kt`), and pasted keys cleaned; a friend of the user's had
  one with a line break inside, **not yet confirmed that this fixes it there**
- phones: new title page (`PhoneTitle`), a layout of their own on their side, player controls in two rows upright. Checked on
  emulators of 360x640, 360x800, 411x923 and 448x997 dp, **not on a real phone**
- title logos in the user's order (`LogoKind`), a random episode from a series' card, a question before marking a whole series
- the device's screen saver starts over a paused film

What 0.6.4 added since 0.6.3:
- Dolby Vision profile 7 (`docs/dolby-vision.md`): files with extra data per frame no longer crash the converter; the
  HDR10 base plays where Dolby Vision can't, **not yet confirmed on a real screen without it**; the info panel tells
  FEL from MEL and what was changed
- an MPV core that hangs no longer freezes the app (`player/MpvCore.kt`)
- needed bandwidth and average speeds in the info panel (`player/Traffic.kt`)

What 0.6.3 added since 0.6.2:
- two or more films, or series, in My List closed the app seconds after every start (`gridKey` in `ui/Browse.kt`), found
  through the closing dialog on a Sony TV. Probably the OnePlus's closings too, **not yet confirmed there**

What 0.6.2 added since 0.6.1:
- TV boxes that run a tablet's Android get the TV interface (`ui/Device.kt`), and a setting to choose it by hand
  (`docs/ui.md`). Tried on an Android 7.1 emulator without a touchscreen, **not yet confirmed on the X96mini**

What 0.6.1 added since 0.6.0:
- a dialog that says why trvl closed by itself (AGENTS.md, Unexpected closings). **Open:** a user's OnePlus Nord 3
  (Android 16, 16 GB) closes while updating and while searching; not reproduced here, waiting for what the dialog says there
- video read-ahead scaled to the heap (`player/ReadAhead.kt`): a 192 MB heap ran out 15 s into a film

What 0.6.0 added since 0.5.0:
- audio and subtitle combinations in order (`catalog/TrackCombo.kt`, `player/DefaultTracks.kt`; rules in `docs/ui.md`)
- audio decoded in the app when the device's decoder gives only silence, a setting and a per-title switch
  (`player/AudioDecoding.kt`). Reported on an X96mini (Android 7.1); tried with a simulated silent decoder on the Streamer,
  **not yet confirmed on that box**
- the info panel shows the measured sound level

What 0.5.0 added since 0.4.0:
- screen resolution setting: 1080p videos go out at 1080p (`docs/ui.md`, Screen resolution); TVs only, off by default
- "Add catalog" on a fresh install, and a notice to accept before the first one
- phone page in sections (tested in Chrome with made-up data, not yet on a real phone); a tick on active chips
- MPV decodes all audio (passthrough hangs in libmpv 1.1.0) and keeps 4K detail; 4K at 60 fps is still not smooth on it

What 0.4.0 added since 0.3.0:
- updates from GitHub's releases, offered each time the app opens (AGENTS.md, Updates); the update itself was tested on the
  Streamer. 0.3.0 has no updater, so its users install 0.4.0 by hand
- 24p also for Usenet files, whose frame rate is read through their own stream. Screen mirroring (Android Studio's Running
  Devices, scrcpy) makes the Streamer skip 3-4 frames a second: close it before judging playback

What 0.3.0 added since 0.2.1:
- no on-screen Back in the TV player; picture format and volume boost as icons
- subtitle style options as 3 rows of 2, shorter setting chips
- TV home rows (`docs/ui.md`, TV home screen; Google TV hides them); the position is saved on leaving mid-video
- bigger logo and shadows on the title page
- info panel note when HDMI only takes stereo (never seen live: the fault can't be forced)
- Configure from phone repaired and tested, Android 17 included (`docs/remote-config.md`); not with a real phone camera
- focus comes back when the remote follows a touch or click
- 4K files first, also when they carry no language
- Reborn catalog beside Nebula, and playback from Usenet (`docs/usenet.md`), set up in Settings or on the phone page.
  Unit tests cover the connections, yEnc and accounts; the NZB parser has none (it needs Android's XML parser)
- Settings → Catalog is one list of providers with one "Add provider" form; the resolver's fields are gone
- files dialog on TV with filters, what each file's header says (kept for good), audio by language; HDR files first, and
  files the device can't decode marked and last

A production build of it is on the user's TV.

| Branch | Worktree | State |
|---|---|---|
| `main` | `trvl-android` | All finished work, including the player features below |
| `feat/play-on-tv` | none | Playing on the TV from a phone, paused: only the connection between them, not used by the app yet |
| `feat/trakt-sync` | `../trvl-android-trakt` | Trakt, paused: committed, tested only against a fake Trakt server (`docs/trakt.md` there) |

The player feature branches and their worktrees were merged and removed.

On `main` since 0.1.7, besides quality labels, debug keys and importing the catalog from the site's address:
- Two engines behind Media3's `Player`: ExoPlayer (default) and MPV (experimental). HDR and Dolby Vision always play on
  ExoPlayer. If one engine can't start a file, or ExoPlayer can't decode its video, the other tries once.
- MPV reads through the app's own data source (`trvl://`, Rust shim `native/mpvstream`).
- Dolby Vision profile 7 → 8.1 (`native/dovi`), styled ASS subtitles (libass), MediaSession, volume boost
  (100/125/150 %), zoom modes (Fit, Zoom, Cinema, Stretch), refresh rate matching ("24p").
- libmpv makes the app GPL-3.0-or-later: `LICENSE` and the notices screen are in.

## Decisions already made by the user

- 0.2.0 ships the player work, 24p and Android 7. Trakt comes later (decided 2026-12-21).
- 24p: TV only, **off by default**, restores the original mode on exit.
- MPV ships as optional and marked experimental. Researching HDR output on MPV is postponed.
- NuvioTV is a reference for ideas only: never copy its code.
- The catalog sync on every launch stays, but the cached catalog must stay on screen while it runs.
- Trakt:
  - One switch. Off means fully local. On means scrobbling, watched marks, Continue watching and My List = watchlist.
  - On linking, the user chooses: upload local history and merge, or discard local and use Trakt's.
  - On unlinking, everything stays on the device as local data.
  - One Trakt app belonging to trvl: public client ID, **no client secret**, read from `trvl.trakt.clientId` in
    `local.properties`. Without it the Trakt section is hidden. It starts in Trakt's development mode (the owner and up
    to 16 invited people).

## Previous verification through 90ef502

On emulators:

| | Result |
|---|---|
| Phone, MPV: playback, seeking, four zoom modes, info panel | Works. Boost reaches mpv (`volume=125`); not judged by ear |
| Phone, ExoPlayer with a video it can't decode (HEVC Main10) | Switches to MPV, picture shows |
| TV, ExoPlayer: playback, Zoom, Cinema, boost effect attached, info panel | Works; Stretch not checked |
| TV: media key play/pause | Acts once |
| MediaSession title | Published on both devices |
| TV: Settings → Playback | New options shown, 24p off |
| First launch with only the site's address in `trvl.catalog.zip` | Catalog imported |
| TV, release-speed build (R8, `-Ptrvl.perf=true`) | Starts and plays on ExoPlayer; MPV plays on the phone; Dolby Vision conversion not tried on it |

On the Streamer, with an earlier merged build: a Dolby Vision profile 7 file is converted and plays with picture. Which
HDR mode the TV entered was not checked.

Unit tests (134), lint, `assembleDebug` and `assembleRelease` pass on `main` (`90ef502`).

## Android 7

Minimum is Android 7.0 (API 24) since the Android 7 work; rules in AGENTS.md (Toolchain). Checked on an Android 7.0
emulator in TV mode (1080p, remote keys only), debug and release-speed builds: first-launch catalog import, posters, title
page, ExoPlayer playback, audio panel, Continue watching and resume, Back, Settings, the phone page server, 24p switched
on. Not checked: a real Android 7 box (hardware decoders, HDMI audio, 32-bit ARM, 1 GB of RAM).

Google has no ARM image of Android TV older than 12. To test 7.0 on an Apple-silicon Mac, create an AVD from
`system-images;android-24;google_apis;arm64-v8a` (1920x1080, 320 dpi), start it with `-writable-system`, then `adb root`,
`adb remount` and push an XML to `/system/etc/permissions/` declaring the features `android.hardware.type.television` and
`android.software.leanback`; restart the framework (`adb shell "stop; start"`). It boots in touch mode, so the first key
press only leaves that mode.

## Pending checks and release steps

1. **Trakt.** Paused until the user resumes it. Confirm against the typed contracts in
   `github.com/trakt/trakt-api`:
   - TMDB ids in request bodies and responses
   - whether `/scrobble/pause` exists
   - at which percentage a stop counts as watched (trvl uses 90 %)
   - pagination of `sync/*`

   Already confirmed in Trakt's docs: OAuth on `auth.trakt.tv`, data on `api.trakt.tv`, 7-day access tokens, single-use
   refresh tokens, 1 write per second, and a required "not endorsed or certified by Trakt" notice.
2. **The user must create the Trakt app** at developer.trakt.tv and add the client ID. Real linking can't be tested before.
3. Merge `main` into `feat/trakt-sync`, check it there, then fast-forward `main`. Expect overlaps in Settings, the phone
   page and the player (24p landed after Trakt branched).
4. Still to test on an emulator:
   - MPV → ExoPlayer handover for an HDR file the catalog doesn't mark as HDR, keeping position, zoom, speed and pause
   - next-episode autoplay on ExoPlayer (passed on MPV)
   - every new option from the phone page
   Passed on 2026-12-21: styled subtitles on both engines (karaoke letters overlap when the file asks for a font it
   doesn't carry), and Back while MPV connects on a throttled network. The 4K TV emulator stalls for 1-2 s at a time on
   both engines when throttled: that is the emulator, not MPV.
5. Real TV (Google TV Streamer, production 0.2.0, 2026-12-21). Passed: Dolby Vision profile 8, and profile 7 converted
   to 8.1 (0 dropped frames); 24p switch and restore; DTS-HD MA 7.1 decoded on both engines; MPV decoding 1080p H.264 in
   hardware; HDR going to ExoPlayer with MPV chosen. Left, by eye and ear:
   - 24p without judder, length of the black screen, passthrough audio after the switch
   - the TV's own Dolby Vision badge, HDR10 and HLG; what a receiver reports for Dolby and DTS
   - boost by ear; MPV has no limiter, so 150 % may clip
6. What comes next is listed in the [README](../README.md#whats-next); what was already found out is under Future work.
7. Bump, build, tag and push **only when the user asks**.

## Future work: what is already known

The list itself is in the README. Show the user the design and wait for a yes before coding any of it.

- **Audio delay:** agreed as useful for all; not designed yet. Also needed to use another file's audio.
- **Dolby Digital 5.1 conversion:** optical and many ARC links carry only stereo PCM, so decoded DTS and TrueHD lose
  their surround there. Still to find out: what can encode AC-3 (the bundled FFmpeg is a decoder build).
- **Untouched TrueHD / DTS-HD:** needs an IEC 61937 packer (AGENTS.md, Audio route).
- **Atmos positions:** Omniphony's `liborender` (GPL-3.0) with the harletty decoder bridges takes the compressed track and
  returns PCM. It compiles for Android arm64 since 2026-12-18 (16 MB); its CPU use on a device is unknown. HDMI carries 8 PCM
  channels, so the gain is for headphones. Measure it on a phone first.
- **Network tab:** SMB with `smbj` (Android's own crypto and 4 parallel 1 MB reads: 93-96 Mbps on the Streamer, all its
  Wi-Fi gave; the library's defaults, 52) and NFS with `libnfs` (97-100 Mbps). Above 100 Mbps not measured: it needs a wired
  server. Apps can't use ports below 1024, so many NFS servers need `insecure` / "non-privileged ports". One interface
  (list, read) for every protocol. Order: SMB, TMDB, NFS, external subtitles. Favourites show only in that tab (user's
  decision). Proposed, not answered: TMDB only on request, and these videos out of Home's Continue watching.
- **Play on the TV:** branch `feat/play-on-tv`; decisions and what is left in its `docs/play-on-tv.md`.
- **Google Cast:** its player doesn't list MKV (about 96 % of the catalog's films), DTS or TrueHD; Cast Connect only works for apps from
  the Play Store or registered test devices, and Google's libraries are closed (doubtful in a GPL app).
- **More sources:** no service may hold the user's debrid or Usenet credentials (user's decision). TMDB titles only if
  they can be played (user's decision).
- **Another file's audio:** Media3 can merge two sources. Same cut: a fixed delay; 25 against 24 fps: resampling; different
  cuts: no. Both files are downloaded almost whole. Try one film on the Streamer before building anything.
- **Launch test with a full library** on an emulator, offered after the My List closings: not answered.

## Known issues
- MPV can hang on 4K Dolby Vision profile 7 (Streamer, 2026-12-20 and 12-23; reproduced): its core never returns from
  `MediaCodec.dequeueOutputBuffer`, why is unknown. It no longer freezes the app (`MpvCore`): after about 16 s the other
  engine takes over or an error offers Retry, which starts a new player. The hung core can't be freed, so its memory
  and decoder stay taken until the app closes; ExoPlayer still played the same film afterwards.
- `MpvStream` reads a private field of libmpv-android 1.1.0: re-check it on every update of that library.
- With 24p on, a file without a catalog frame rate is probed first, which delays its start.

## Practical notes

- **Test devices:** use `Android_TV_4K` and `Pixel_10_Pro_XL`.
  Check `adb devices -l` for their serials, and look at a screenshot before tapping: Home rows move.
- **Wrong emulator clock:** a quick-boot snapshot restores an old date, and TLS then fails with "Chain validation failed".
  Both AVDs are now set to cold boot. To fix a running one: `adb -s <serial> shell cmd network_time_update_service
  force_refresh`. Never work around it by relaxing TLS.
- **Emulator video:** hardware decoding on the phone emulator is broken, so MPV drops frames there. That says nothing
  about real devices. The TV emulator plays 1080p H.264 on ExoPlayer, and only has a 60 Hz mode.
- **Catalog queries:** on a debug build, copy `files/nebula.sqlite` with `adb exec-out run-as com.trvl.app cat …` and
  query it with `sqlite3` instead of browsing the app. `mediainfo` holds codec, fps and HDR.
- **Player logs:** `adb logcat -s trvl.tracks trvl.dv trvl.display trvl.http trvl.sync`.
- **Builds in a worktree:** `local.properties` doesn't follow; set `ANDROID_HOME`. Such builds carry no test keys, so
  install them with `-r` over a debug build that already saved them. The native parts need NDK r30, the Rust Android
  targets and `cargo-ndk` 4.1.2.
- **Release signing:** the `TRVL_KEYSTORE*` Gradle properties (README). A debug build can't be installed over a
  release-signed one without uninstalling, which wipes the app's data.
- **The repository is public:** no names, emails, IP addresses, local paths, keys or catalog addresses in files, commits
  or logs. A local `backup/full-history` branch holds the pre-publication history and must never be pushed.
- Commits carry no AI attribution. Subagents work in their own worktree, one branch each.
