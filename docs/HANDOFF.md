# Handoff: work in progress towards 0.2.0

State on 2026-12-21, for an AI agent continuing this work. Temporary: delete it once 0.2.0 is out. Lasting rules live in
`CLAUDE.md` (authoritative; an untracked `AGENTS.md` in the checkout is an older copy) and `docs/ui.md`. The versions on
`feat/player-integration` are newer than the ones on `main`: read those for anything about the player.

## Where things are

Last release: 0.1.7 (`v0.1.7`, versionCode 8). Everything below is unreleased and **not pushed**; `main` is 4 commits
ahead of `origin/main`, plus the one adding this file.

| Branch | Worktree | State |
|---|---|---|
| `main` | `trvl-android` | Quality labels, debug keys and catalog seeding, catalog import from the site's address |
| `feat/player-integration` | `../trvl-android-integration` | **All player work merged, head `fecb318`.** Contains `main` up to `8358c04` |
| `feat/trakt-sync` | `../trvl-android-trakt` | Trakt, **in progress**: uncommitted work, no commits yet (branched at `7393249`) |

Already merged into `feat/player-integration`, so nothing is left to take from them: the worktrees `zoom`, `boost`,
`session`, `libass`, `dv7`, `mpv`, `engine-choice`, `mpv-boost`, `mpv-datasource`, `infopanel` and `framerate`. Do not
remove worktrees or branches without the user's explicit yes.

In `feat/player-integration`:
- Two engines behind Media3's `Player`: ExoPlayer (default) and MPV (experimental). HDR and Dolby Vision always play on
  ExoPlayer. If one engine can't start a file, or ExoPlayer can't decode its video, the other tries once.
- MPV reads through the app's own data source (`trvl://`, Rust shim `native/mpvstream`).
- Dolby Vision profile 7 → 8.1 (`native/dovi`), styled ASS subtitles (libass), MediaSession, volume boost
  (100/125/150 %), zoom modes (Fit, Zoom, Cinema, Stretch), refresh rate matching ("24p").
- libmpv makes the app GPL-3.0-or-later: `LICENSE` and the notices screen are in the branch.

## Decisions already made by the user

- 0.2.0 ships everything: the player work, 24p and Trakt.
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

## Tested so far

On the merged branch, on emulators:

| | Result |
|---|---|
| Phone, MPV: playback, seeking, four zoom modes, info panel | Works. Boost reaches mpv (`volume=125`); not judged by ear |
| Phone, ExoPlayer with a video it can't decode (HEVC Main10) | Switches to MPV, picture shows |
| TV, ExoPlayer: playback, Zoom, Cinema, boost effect attached, info panel | Works; Stretch not checked |
| TV: media key play/pause | Acts once |
| MediaSession title | Published on both devices |
| TV: Settings → Playback | New options shown, 24p off |
| First launch with only the site's address in `trvl.catalog.zip` | Catalog imported (tested on `main`) |

On the Streamer, with an earlier merged build: a Dolby Vision profile 7 file is converted and plays with picture. Which
HDR mode the TV entered was not checked.

Unit tests, lint and `assembleDebug` pass at `fecb318`. `assembleRelease` last passed on the two sides before that merge,
not after it.

## Remaining work

1. **Trakt.** A subagent was building it when this was written. Check whether it is still running before touching its
   worktree; if it stopped, continue from the uncommitted files. Confirm against the typed contracts in
   `github.com/trakt/trakt-api`:
   - TMDB ids in request bodies and responses
   - whether `/scrobble/pause` exists
   - at which percentage a stop counts as watched (trvl uses 90 %)
   - pagination of `sync/*`

   Already confirmed in Trakt's docs: OAuth on `auth.trakt.tv`, data on `api.trakt.tv`, 7-day access tokens, single-use
   refresh tokens, 1 write per second, and a required "not endorsed or certified by Trakt" notice.
2. **The user must create the Trakt app** at developer.trakt.tv and add the client ID. Real linking can't be tested before.
3. Merge `main` and `feat/trakt-sync` into `feat/player-integration`. Expect overlaps in Settings, the phone page and
   the player.
4. Finish the emulator tests:
   - MPV → ExoPlayer handover for an HDR file started from Continue watching, keeping position, zoom, speed and pause
   - styled subtitles; next-episode autoplay on both engines
   - every new option from the phone page
   - pressing Back while MPV is still connecting on a slow network (must not freeze)
   - playback with 24p switched on where the display has a single mode (must start normally)
   - the release build (R8 with Rust, JNI and reflection)
5. Test on a real TV; the emulators can't do these:
   - 24p: right mode, no judder, length of the black screen, passthrough audio after the switch, restore on exit
   - HDR10, HLG and Dolby Vision output; Dolby and DTS passthrough on both engines
   - whether MPV decodes ordinary SDR files in hardware (not known yet)
   - boost by ear; MPV has no limiter, so 150 % may clip
6. Fast-forward `main` to the integrated branch once the tests pass, bump to 0.2.0, build, tag. **Push only when the user
   asks**, and ask then whether `main` goes too.

Known and not fixed:
- On TV the translucent info panel covers the title.
- `MpvStream` reads a private field of libmpv-android 1.1.0: re-check it on every update of that library.
- With 24p on, a file without a catalog frame rate is probed first, which delays its start.

## Practical notes

- **Test devices:** the user asked for the two emulators for now, `Android_TV_4K` and `Pixel_10_Pro_XL`, both running.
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
