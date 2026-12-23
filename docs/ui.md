# UI standard (phone, tablet, TV)

Shared components live in `ui/Components.kt`. The design system derives from Replayer's, rebranded.

## Design system
Three levels, each made only of the one above. **A colour, size, corner or duration is never written in a screen.**

1. **Theme** (`AppTheme`, `ui/Themes.kt`): the raw values a theme may change: `Palette`, `Corners`, typeface, glow, density, outlines,
   zoom and `Arrangements`. The one in use is `appTheme`. **Graphite** is the default.
2. **Tokens** (`Tokens`, `ui/Theme.kt`): what each value is for (`panel`, `focus`, `shapePanel`, `s2`), read from the theme in
   use. Always read them where they are used: a colour kept in a top-level `val` would not follow a change of theme.
3. **Specs** (`ui/ComponentSpecs.kt`): each component's sizes, by kind of device (`PerDevice`: TV, tablet, phone, phone on its side).

- The device decides the size; the theme decides the style.
- **No theme changes:** `Specs.touchTarget` (48 dp), the TV's `overscanH`/`overscanV`, and what is drawn over a picture (`onVideo`,
  `videoScrim`…), which has to read on any film.
- **A new theme** is one entry in `Themes` (its `id` is saved, so it never changes), its name in both `strings.xml`. `ThemesTest` refuses one that can't be read, and any screen that writes a colour, corner or size of its own.
- **Themes as files** (export, import, remove): `docs/themes.md`. An imported one is an `AppTheme` with a `name` instead of a `label`.
- `Arrangements`: the menu at the side or along the top, Home with or without the big title and its artwork, names under the
  posters, poster size. They are for wide screens, except names and poster size: a phone always has its tabs at the bottom, where
  the thumb reaches.
- A `light` theme: films stay dark (`AppTheme.overFilm`, while the player is on screen); titles are written instead of using their
  logos, which are mostly white; the phone's system bars get dark icons.
- Settings → Interface shows every theme as a sample of itself; it changes at once, with the focus where it was. The phone page
  takes the same colours, corners and typeface (`remote/PageTheme.kt`).
- Material's own components take the theme through `TrvlTheme` (colour scheme and shapes).
- Graphite: one solid violet `accentFill` `#6D5DF6` (white on it 4.62:1) and its light tint `accentText` `#B8B0FA` for text on the
  background (9.9:1). The wordmark is the plain word "trvl" in `accentText`, no gradient. Every theme must reach 4.5:1 in both.
- Corners: `shapeLabel` 4, `shapeTag` 6, `shapeChip` 8, `shapePanel` 12 (cards, rows, fields), `shapeDialog` 16, `shapePill`.
- **A pill does something, a square stays chosen:** buttons and `ActionChip` (small, beside other controls) are `shapePill`; `SelectChip` is
  `shapeChip`. A theme may change both shapes, never make them the same.
- **Each thing is drawn in one place**, and `ThemesTest` refuses a second one:
  - `Control` (`ui/Control.kt`): everything pressed that isn't a card, at rest, chosen and focused (buttons, chips, menu, player).
  - `Backdrop` (`ui/Backdrop.kt`): artwork behind text. It measures the picture and adds only the wash that secondary text needs
    to reach 4.5:1 on nineteen in twenty of its pixels; a picture that is dark enough (light, under a light theme) is left alone.
  - `Label` (and `Tag`): a word or two, one line, never split. A row that may not fit gets `Modifier.scrollIfCut()`.
- **`ScreensTest` walks the real app** in every theme and in two imported ones at the ends of every range, as TV, tablet, phone and phone on its side, on the Mac: it fails on cut, split
  or half hidden text, and on the remote's focus lost, out of sight or not where it should be. It does not cover the player,
  dialogs other than the files, or how things look. A new screen is added to its walk.
- **What a screen shows is set from the main thread**, after reading off it (`x = withContext(Dispatchers.IO) { … }`, never the
  assignment inside): a list that changes while it is being measured closes the app.
- Windows: a question is an `AskDialog`; a window with its own layout is a `WindowDialog`. No other dialog is built by hand, save
  the phone set-up one (QR).

## Navigation: one design on every device
Home, Movies, Series, My List, Search, Random and Settings are **tabs** (`Tab` in `App.kt`); Search and Random are
`iconOnly`. Routes (title page, collection, player) are pushed over the tabs and are for things opened *from* content.
- The rail's floating pill (`Tokens.panel`, hairline `outline`): focused item = white circle with black icon,
  selected = raised `surfaceHigh`, otherwise grey. TV and tablets (shorter side >= 600 dp) put it vertically on the left with
  the content beside it (`Specs.NavBar.contentStart`). Phones lay the same pill flat at the bottom with five tabs; Search and
  Random are icons in Home's header. On its side (`isPhoneSideways()`) a phone has those five at the left, as all seven don't fit
  its height, and no hero on Home; it is one layout either way, so turning it loses nothing. There is no top bar and no Collections tab.
- Sagas are a "Sagas" chip in Movies: a group of movies is a view of Movies, not a destination.
- Back is the system Back: `BackHandler` pops the in-app stack.

## Layout
- **The page never scrolls as a whole: the scrollable area (grid, list, form) fills the remaining space.** No fixed
  heights computed from the screen size.
- **Keyboard.** Touch screens resize for it and forms pad themselves (`imePadding`); a TV's floats, so there Android moves the page
  (`ADJUST_PAN`) and nothing else may shrink it. What opens or answers out of sight uses `Modifier.showItself()`.
- **Phones draw edge to edge.** System bars are not padded away; `LocalStatusInset` / `LocalNavInset` (`Device.kt`)
  give their heights, and bars and lists pad themselves by them. Tablets and TV use `safeDrawingPadding()`.
- **Fade bars.** A bar that content scrolls under (status bar, phone header, Movies/Series toolbar, Search box, bottom
  pill) is translucent (`Tokens.FADE_BAR_ALPHA`) at its outer edge and fades to clear towards the content:
  `Modifier.fadeBar()` / `fadeBarBottom()`. The scrolling area fills the screen and takes the bar's height as content
  padding (`TitleGrid(topInset = ...)`), so nothing is cut by a hard edge. New bars use these modifiers, not their own colours.
- Phone page margin `s2`. Poster grids use `GridCells.Adaptive(Specs.Poster.gridWidth())`.
- Opened tabs stay composed (the others are transparent and closed to focus), so switching is instant; idle prewarming
  opens the rest one by one (`PREWARM_DELAY_MS`). On TV a rail item opens when focus rests on it for
  `Tokens.TAB_OPEN_DELAY_MS`; OK opens it at once.

## Home
Rows: Continue watching first (only when something is in progress), then Popular / Recent / New x Movies / Series.
Rows that fail or are empty are hidden. Home is a scrolling `Column` of lazy rows, not a `LazyColumn` (building a row on
a D-pad press cost 100+ ms on the Streamer). On TV the focused card is pinned at the row's left edge (`PinStart`),
shows `ROW_PEEK` of the previous card and zooms by `ROW_FOCUS_SCALE`; every card reserves the zoomed height so rows
never move vertically. Posters crossfade in over a static placeholder (surface gradient with the title); no shimmer.

The TV hero (focused title, only on TV) uses `Specs.Hero.title` (48 sp bold, max 2 lines, ellipsis) over a `titleMedium` info
line; it fits `Specs.Hero.height` so the rows below never move. Phones and tablets have no hero. Title logo images (clearlogo)
are not used: they need an API key; see `docs/title-logos.md`.

## Random
Tab (dice icon). Three buttons: **Random** (a film or series at 50/50, opens its page), **Random movie**, **Random
episode of any series** (plays at once, autoplay next). Pool: the first 10 pages of Popular; watched films skipped,
unwatched episodes preferred. Code: `ui/Random.kt`.

## Prefetch
- **Posters:** every poster grid (`TitleGrid`, Collections) calls `PrefetchPosters`: the next `Tokens.PREFETCH_ROWS`
  rows below the visible ones, at the cell's size. Home prefetches its first `PREFETCH_HOME_CARDS` posters per row.
  Change the counts in the tokens, nowhere else.
- **Links:** the slow step before playing is resolving the link, so `LinkPrefetch` resolves ahead of Play into
  `Playback.resolveCached` (10-minute cache): the title's best file as its page opens, a file/episode row or a
  Continue-watching card after `Tokens.PREFETCH_FOCUS_MS` of focus, and the next episode in the last two minutes of
  one. One at a time, newest request wins, nothing while the player is open.
- The resolving screen, the resume dialog, the playback errors and the player before its first frame show the title's backdrop, never black. An error over it sits in a `surface` box (`ErrorView(boxed = true)`), never straight on the art.

## Colour
`background` < `surface` < `surfaceHigh`. `accentFill`: behind what is selected and primary actions, never text.
`accentText`: the accent as text or an icon. `success`: something worked. `danger` only for errors and risky settings. Text: `textPrimary`, `textSecondary` (70 %), `textMuted` (50 %).

## Focus (D-pad)
- Everything is reachable with the arrow keys. Cards and rows use `Modifier.focusCard` / `focusRow` (white ring, slight
  zoom, soft glow). Chips are always `SelectChip` (focused = white with black text, selected = accent fill and a tick, which still shows it under focus, otherwise
  outline), never Material `FilterChip`. TV buttons are `TvButton` / `TvOutlinedButton`. Error views focus Retry; playback errors also offer
  Files, the title's other files.
- Left from the content's left edge returns to the rail, on every tab; entering the rail lands on the selected tab.
- Coming back from a pushed screen, grids (`rememberFocusRestore()`) and Home restore the focused cell.
- After a touch or a mouse click (a TV can get them too: Android Studio's device mirroring, a USB mouse) Android refuses
  focus to buttons and cards until a key is pressed, so a one-off request is lost. Whatever must hold focus asks again
  when `keyInput()` turns true: `FocusOnce` does, and so does the tabs' safety net, which parks focus on the rail.
- Title cards have one secondary action set, opened by long press (touch) or long OK (remote): `PosterCard(onLongClick)`
  → `CardMenu`, drawn once by `App` (`ui/CardActions.kt`): mark watched / not watched (a series: every episode with
  files), add to / remove from My List, for a series a random episode, and, while the title is in Continue watching,
  remove it from there. The title page has all but the last as buttons.

## Watched and Continue watching
- Marking a whole series asks first (`rememberWatchedToggle`): undoing it doesn't bring back which episodes were watched.
- Watched = past 90 % of the runtime, or marked by hand. Marking takes the title (a series: all its resume points)
  out of Continue watching. A finished episode leaves the next one there at its start (`Library.upNext`, position 0,
  no resume question), and the series page's Play starts the episode Continue watching shows.
- "Remove from Continue watching" forgets the resume point (a series: every episode's, or an older one would take its
  place) and leaves the watched marks alone.

## Text fields
Use `TextInput` (Components.kt), never a bare Material text field: with a D-pad, focus rings the field and OK opens the
keyboard, so moving through a form never pops it up; D-pad Up/Down always leave it.

## States
`LoadingView`, `ErrorView` (with Retry when it helps), `EmptyView`.

## TV
- What counts as a TV (`isTv`, `ui/Device.kt`): Android's TV mode, a TV feature (Leanback, Fire TV), or no touchscreen connected, for the
  boxes that run a tablet's Android and never say they are TVs. Settings → Interface (and the phone page) overrides it. Always ask `isTv()`.
- The interface is fitted to 960 dp of width, a TV's own, because those boxes have other densities.
- The whole interface is drawn at `Tokens.TV_SCALE` (0.9) through `LocalDensity`; type is `TvTypography` (LG's scale / 2).
- Overscan: `overscanH` 48 dp / `overscanV` 27 dp. One margin, `Specs.NavBar.margin`, from the screen edge to the rail, from
  the rail to the content and from the content to the right edge (`Specs.NavBar.contentStart`, `Modifier.tvEndMargins()`). Both leave
  out `s1`, which every screen adds itself (room for the focus glow): cards, chips and fields all start on the posters'
  line. Home's backdrop and rows run under the rail and to the right edge. Tabs in `backdropTabs` sit over `HomeBackdrop` (dim 0.5,
  Home 0), the others over `screenGlow`.
- Title page: a fixed details column on the left, sources and season chips on the right.
- Player controls mirror the LG app's (`player/PlayerControls.kt`); keys reach the player through `PlayerKeys`.

## Player
- Keys: the player takes only the D-pad, OK, Back and media keys (`PLAYER_KEYS`); volume and mute go to the system.
  Touch: the seek bar is dragged or tapped (44 dp tall hit area). The back gesture (predictive back, Android 16+, never
  a key event) closes an open player menu through a `BackHandler`.
- On-screen Back button (first in the button row, or beside the title upright): phones and tablets only. TV has none, as Google's TV guidelines ask: the
  remote's Back key closes the menu, then hides the controls, then leaves.
- Button row: a phone held upright has two, playback above and subtitles, audio, speed, fit, volume boost and info below, with Back beside the
  title; landscape, tablet and TV have one. The system's bars are hidden while the player is open (not on TV).
  There, picture mode and volume boost are icons: one per mode (`FitScreen`, `ZoomOutMap`, `Theaters`, `Expand`), and
  `VolumeUp`, `accent2` above 100 %. An icon that stands for a value (`ControlButton(showLabel = true)`) draws it
  above the button while focused and for 2 s after a tap, taking no room in the row, and has it as its content
  description. Disabled, it still takes focus, so the remote can read why. Speed stays text.
  The info panel turns into one column there too.
- Info panel on a phone (shorter side < 600 dp, either orientation): mostly opaque (`infoPanelBackgroundPhone`, the
  rail pill's fill) because it sits over a small, often bright picture; it starts below the title row (`playerTitleClear`) and stops `playerControlsClearPhone` above the
  bottom so the seek bar and buttons stay visible and usable, and scrolls inside that space. Tablet and TV keep the
  translucent, unscrolled two-column panel. TV reserves the same title clearance as phone on both engines.
  It is drawn over the controls and under the side sheets (audio, subtitles, style), which cover it while open.
- The title row and the side sheets (audio, subtitles, style) start below the status bar on phones and tablets, read
  from `WindowInsets.statusBars` as `App.kt` does (`playerTopInset`); on TV the margin is `overscanV`.
- Picture (`player/VideoFit.kt`): Fit, Zoom, Cinema, Stretch, cycled by one button. Media3's content frame always lays
  out with FIT and each mode is a centred scale of it (`videoScale`, unit-tested): Zoom fills the screen keeping
  proportions, Cinema crops the black bars of a 2.39:1 film baked into a 16:9 file (×1.33 on a 16:9 screen), Stretch
  distorts. Many files are 16:9 with the bars in the picture, so on a 16:9 TV only Cinema changes anything. The
  subtitles sit inside that frame, so they get the inverse scale: they always stay in the fitted box, on screen.
  On MPV (`mpvFitProperties`) the same four modes map to `keepaspect`/`panscan`/`video-zoom`; Cinema is a fixed
  ×1.344 zoom (2.39 ÷ 16/9), identical to ExoPlayer's on a 16:9 screen and close on wider phone screens.
- Audio: the player takes audio focus (Media3 `setAudioAttributes(…, true)`), pauses when headphones are unplugged,
  and pauses when the app stops (home, another app, screen off). Nothing plays in the background.
- Screen saver: the device's own (user's decision, 2026-12-23). The screen is kept on only while a film plays or loads (`keepsScreenOn`); paused, and
  in the menus, the device's timeout runs. "Stay awake" in Android's developer options stops it in every app: check that first.
- MediaSession (`player/PlayerSession.kt`): wraps the active engine's `Player` (ExoPlayer or `MpvPlayer`; a fallback
  to the other engine recreates it), published while the player is on screen and released with it; no
  `MediaSessionService`, no notification, nothing in the background. Metadata is catalog text only (title; `SxxEyy`
  for an episode, else the year) and a TMDB backdrop (poster if none) loaded through Coil; never the file's URL
  (`mediaId` is the library key). Controllers get transport commands only (play/pause, seek, ±10 s like the buttons):
  no stop, no media item change, no volume. They act on the same player, so resume points and pause-on-stop hold.
  Media keys in `MEDIA_KEYS` are taken by `PlayerControls` on press *and* release, so they never also reach the
  session; other media keys (headset hook) go to the session.
- Controls are composed once and faded with `graphicsLayer` alpha, never added/removed on show: building them on
  every show cost 20–33 ms frames on the Streamer, a visible hitch over the video. Hidden, a transparent layer takes
  taps (show only) and focus is cleared so the next key starts from Play; the time/bar stop updating while hidden.
- Remote, controls hidden: OK plays/pauses; every other D-pad key, Left/Right included, only shows them (no 10 s
  jump: a jump freezes the picture ~350 ms while it decodes). Media fast-forward/rewind keys still jump.

- Audio decoding (`player/AudioDecoding.kt`, ExoPlayer only): Settings → Playback and the phone page, `UserPrefs.audioDecoding`.
  *Automatic* (default): untouched to the output if it takes it, else the device's decoder, else FFmpeg. It passes over
  `OMX.google.*` for Dolby (Android never had one: the box's maker added it, and an X96mini's is reported silent) and any decoder
  found silent. *Device*: never passes one over. *In software*: FFmpeg for all it can decode, and nothing goes out untouched.
  - Found silent (`DecoderRecord`, per decoder **and format**, kept until the firmware changes): 5 s under −80 dBFS from a
    decoder that never gave sound for that format switches to FFmpeg at the same position; it is remembered only if
    FFmpeg then gives sound within 1 s. Otherwise the film was silent there and the next playback uses the device again.
    A track that goes out untouched can't be measured, so it is never judged.
  - "Decode in software", under the tracks in the player's audio menu, is for that title only (a series: all its episodes)
    and remembered with it (`Library.softwareAudioFor`); it never changes the setting.
- Info panel, Audio: say what is measured and what is only asked for. "Sound level" is read from the decoded samples (peak
  of the last 1–2 s, or how long it has been silent), the one row that proves there is sound up to Android. "Sent to
  Android" is the format handed over, not what leaves by HDMI.
- Info panel, File and network (`player/Traffic.kt`): "Needs" is file size ÷ duration, an average (scenes go above it).
  "Speed" is the last second, then the averages of the last 5, 30 and 60 s, "—" until that long has been measured, sampled once a second from the
  start, panel open or not. With the buffer full only what the film uses is downloaded, so those settle at "Needs"; "max."
  (highest 5 s average) shows what the connection has managed.
- Volume boost: 100 / 125 / 150 % (`player/VolumeBoost.kt`), a volume button in the row that cycles the levels,
  also in Settings → Playback and on the phone page; one global preference (`UserPrefs.volumeBoost`, default 100 %),
  so the player's button changes it too. A platform `LoudnessEnhancer` on the player's audio session (re-attached
  when the session id changes, released with the player); gain = 10·log2(level/100) dB, its limiter keeps peaks.
  On MPV the same gain is mpv's own software `volume` (cubic, `audio_get_gain()` in mpv 0.42's `player/audio.c`: 125 % → 113, 150 % → 125, `volume-max` 150), with
  no limiter: mpv applies its volume after any user audio filter, so a limiter can't follow it; at +5.8 dB at most
  loud peaks may clip.
  It only acts on PCM the app outputs: when the audio sink is configured for an encoded format
  (`AudioRoute.bitstream` on ExoPlayer; MPV decodes everything) the button is disabled
  and its label reads "Vol. passthrough"; if the device refuses the effect it reads "Vol. unavailable". Never shown as active when it can't act.

- Default tracks (`player/DefaultTracks.kt`, both engines), for a file and series with nothing picked by hand: Settings →
  Playback → Audio and subtitles, an ordered list of combinations (`TrackCombo`: audio, "only if it is the original
  language", subtitles or none). By default the audio language without subtitles, then the original version with them.
  1. The first combination the file has whole plays; else the first whose audio it has; else the original language; else the
     file's default. Never a commentary. Then `preferBitstream`, within that language.
  2. A combination without subtitles shows the audio's forced ones (`forcedSubtitles`, on by default). When the wanted
     subtitles are missing: the first the file has of any combination (those for the hard of hearing last), then the
     other Spanish, else none.
  3. Changing the audio in the player applies 2 again, until subtitles are picked by hand for that file or its series.
  The original language comes from TMDB (the user's key); unknown, "original" combinations don't count. The Play button ranks
  files by the same list (`SourcePicker`). Spanish is two languages, `es` (Spain) and `es-419` (Latin America, flag of
  Mexico, "LAT" in subtitle lists): the tag's region or the track's name tells them apart (`SourceInfo.trackLanguage`), and
  Spanish that doesn't say is Spain's. A file that labels no audio at all counts as Spanish, as when picking the file.
- Subtitle delay: a row at the bottom of the player's subtitles menu (label and value, −/+ buttons in 100 ms steps,
  Reset; ±30 s; `+0.3 s` = subtitles show later). Remembered per file with the track pick (`TrackPick`);
  a series also remembers the last audio and subtitle pick (`SeriesTracks`: language, forced, label) for its other
  episodes, never the delay. Done by
  `player/SubtitleDelay.kt`, which renders Media3's text renderer and libass's renderer at a shifted stream position
  (renderer time minus the stream offset): it covers every kind they handle (embedded and sideloaded text, SSA/ASS,
  bitmap PGS/DVB). On MPV, `sub-delay`. Within a second of the end it is
  not shifted, or the player would never end.

- Engines: ExoPlayer (default) or MPV (always labelled "MPV (experimental)" where it is chosen), Settings → Playback → Player engine (also on the phone page; both hide it below Android 8, which MPV needs). The controls,
  menus, info panel layout and keys are the same on both; the info panel's Video section names the engine in use.
  Its channel row adds "→ stereo" when surround is playing and HDMI only takes 2 channels at that moment (Android mixes
  it down after the player, bitstream included); nothing else warns.
  If the chosen engine fails before playback starts, for a reason other than the link, the other engine tries once
  from the same position, silently. A video format the device can't decode counts as such a failure on ExoPlayer, which
  would otherwise play the sound alone; above 1080p there is no second try, since MPV would have to decode it in software
  and hangs: the error says so and offers Files.
- **HDR rule** (`player/EngineChoice.kt`, no setting): HDR10/HDR10+/HLG/Dolby Vision always play on ExoPlayer,
  because MPV renders through OpenGL and tone-maps to SDR (and only ExoPlayer converts DV profile 7). Decided before
  starting from the catalog's `Source.hdr` (carried in `PlayRequest.hdr`); when the catalog doesn't say (Continue
  watching, untagged files), MPV reads its decoded `video-params/gamma` and hands `pq`/`hlg` streams to ExoPlayer at
  the same position. If ExoPlayer then can't start the file, MPV is the fallback anyway (tone-mapped beats nothing).
  Either switch keeps the position, tracks, subtitle delay, boost, picture mode, speed and the info panel; an HDR
  handover also stays paused if it was. The new engine gets its own MediaSession and MPV's stream is closed.
  The Engine row says why: "ExoPlayer 1.x (HDR: always ExoPlayer)", "MPV … (the other engine could not start this file)".

- **Screen refresh rate** (`player/FrameRate.kt`, `UserPrefs.matchFrameRate`, Settings → Playback and the phone page,
  TVs only, **off by default**: the TV goes black 1–2 s per switch). On, the screen runs at the video's rate:
  - Which mode: same resolution always; the current one if the video already fits it (30 fps at 60 Hz stays), else the
    exact rate, else its lowest whole multiple (25 → 50, 23.976 → 47.952/119.88). 23.976 and 24 are different rates
    (tolerance 0.05 %). Nothing fits: no switch. The rule is `modeFor`, unit-tested.
  - Which rate: the catalog's `mediainfo` `video.fps` (`PlayRequest.fps`); otherwise `player/FrameRateProbe.kt` opens
    the link (or the Usenet file, through the same stream) before the player and reads MKV's DefaultDuration or MP4's average, else measures the first ~4 s of frames
    (at most 8 s or 32 MB). Only standard rates count; anything else plays without switching.
  - When: `ScreenRateGate` in `PlayScreen.kt`, **before any engine is created**, over the title's backdrop. The engine
    starts once Android reports the new mode plus 2 s (Android's advice; HDMI audio may be away until then), or after
    5 s without a switch, and then the request is withdrawn. So the rule is the same for both engines and an engine
    handover keeps the mode. OK or a media key pauses meanwhile and leaving the app too: the video starts paused.
  - Back to the original: when the player route closes (Back, the end of autoplay, leaving an error screen) and while
    the app is in the background (asked again on return, paused). The next episode replaces the route without closing
    it, so the same rate doesn't switch again; an unknown or unmatched one goes back to the original first.
  - `preferredDisplayModeId`, not `Surface.setFrameRate`: Android recommends it when a heavy (HDMI) switch is wanted;
    `setFrameRate` only does those if the user also turned on the system's "Match content frame rate", and needs an
    engine's surface. With the setting on, Media3's own `setFrameRate` is turned off so they can't disagree.
  - Log: `adb logcat -s trvl.display`; the info panel's Display row shows the mode in use.

- **Screen resolution** (`UserPrefs.matchResolution`, same places, TVs only, **off by default**): a video that fits in
  1920x1080 (720p and SD too) goes out at 1080p, so the TV upscales it. Same gate, same single switch as the refresh rate,
  and it works without it (then the rate stays the nearest to the screen's own). The size is read from the file by the
  same probe, never from the catalog's label. 4K, an unknown size, or a screen at 1080p or less: no change. Rule: `sizedMode`.
- MPV draws at its surface's size, and a TV lays the app out at 1080p, so `MpvEngine` gives a video larger than
  that a surface of the screen's real pixels, and a smaller one none (enlarged by mpv to 4K, 1080p fell to 8 a second). Measured on the Streamer: 4K at 24 fps drops nothing; at 60 fps it shows about 27 (15 on a 1080p surface). ExoPlayer needs nothing: the decoder's own buffers go to the screen.
- Subtitle style: Replayer's options and defaults (size 50-200 %, font, text colour and opacity, box colour and
  opacity; 100 %, default font, white, black at 50 %), `data/SubtitleStyle.kt`, stored by `UserPrefs.subtitleStyle`.
  The editor (`ui/SubtitleStyleEditor.kt`: one step cell per option, Reset) is 3 rows of 2 from
  560 dp (on TV Left/Right move between columns; OK opens a cell, which then shows its arrows, Left/Right change the value and
  OK or Back closes it) and one column
  below that and in the player's sheet (Left/Right or the arrows step). It is shown in
  Settings → Subtitles (`SubtitleStyleSettings()`, with a sample line) and in the player's subtitles menu under
  "Style" (compact, no sample: the video behind shows the change). Each engine's `Video` (`player/Engine.kt`) applies it.
  No "system style" option: the app never read the system CaptionManager.
- **Subtitle style rule, both engines** (one `SubtitleStyle`, no per-engine settings): plain-text subtitles (SRT,
  WebVTT, unstyled text tracks) take every option: size, font, text colour and opacity, box colour and opacity, and
  they rise above the controls while those are shown. **SSA/ASS keep the file's own styles** (fonts, colours,
  positions, karaoke and effects) and take only the user's size, as a scale. Bitmap subtitles (PGS, VobSub) are
  pictures and keep the file's look. On MPV this is `sub-ass-override=scale` (`player/MpvOptions.kt`, mapping
  below); on ExoPlayer, libass inside Media3 (next item). The setting "ASS/SSA subtitles: keep the file's own style"
  (`UserPrefs.assFileStyle`, default on) applies to both engines: off, ASS/SSA take the user's whole style (ExoPlayer:
  Media3 flattens them to plain text; MPV: `sub-ass-override=force`).
  MPV mapping: size → `sub-scale` (size/100) over `sub-font-size` 38 (Media3's 0.0533 of a 720-px-high window);
  font → `sub-font` with the matching system font linked for libass (`MpvFonts`; Roboto when the device lacks it);
  text colour/opacity → `sub-color` `#AARRGGBB`; box → `sub-border-style=background-box` + `sub-back-color`, no
  outline or shadow (ExoPlayer's `EDGE_TYPE_NONE`); position → `sub-margin-y` 8 % / 30 % of the height
  (ExoPlayer's bottom padding fractions); delay → `sub-delay` (same sign: + shows later).
- Styled ASS/SSA (`player/StyledSubtitles.kt`, peerless2012's ass-media over libass). The rule, like mpv's
  `sub-ass-override` (ExoPlayer side of the rule above): **ASS/SSA keep the file's own styling by default**; Settings → Subtitles → "ASS/SSA subtitles:
  keep the file's own style" (`UserPrefs.assFileStyle`, also on the phone page) turned off draws them as plain text in
  the user's style, through Media3 as before. Read when a player opens (takes effect on the next video). SRT and other
  plain text always use the user's style.
  - Mapping of the user's settings to libass: size (50–200 %) → libass font scale (live, also from the player's menu);
    subtitle delay → the libass renderer gets the same shifted position as the text renderer; text colour/opacity, box
    colour/opacity and font **do not apply** (the file decides); the controls lifting subtitles while visible does not
    apply either (the file positions its lines).
  - Only embedded MKV tracks go to libass (what the catalog serves); Media3's text renderer gets no cues for them, so
    nothing is drawn twice. Fonts attached to the MKV (`font/*`, `application/x-truetype-font`…) are loaded into
    libass; when the file names a font it doesn't carry, Fontconfig picks from `/system/fonts` (`sans-serif`
    default; Roboto/Noto cover Latin and accents, Noto CJK where the device has it). Attachments placed after the
    clusters (rare) are not read.
  - Rendering: the OpenGL overlay, a `TextureView` (`AssSubtitleView`) added inside Media3's `SubtitleView` (inside the
    `AspectRatioFrameLayout` content frame, so it covers exactly the visible video rectangle). With Zoom/Cinema/Stretch
    the overlay cancels the `SubtitleView`'s inverse scale (`applyFit` in `Engine.kt`), so libass lines and signs scale
    and crop with the picture they are positioned in, while Media3's own cues stay in the fitted box. The overlay is sized
    to that view and capped at 1920×1080 pixels; libass and GL drawing run on the overlay's own thread, about every third render tick,
    never on the UI thread. The fontconfig scan of the system fonts runs once per player, on the loading thread,
    when the first ASS track is found.
  - Safeguard: if the native library doesn't load, the player keeps Media3's plain SSA rendering.
  - Release builds: `app/proguard-rules.pro` keeps the two private `MatroskaExtractor` fields ass-media reads by
    reflection.

## Wide-screen grid tabs

Movies, Series, My List and Search span the full width: the tab adds no side or bottom padding, and the grid and its
bar apply `LocalContentStart` / `LocalContentEnd` themselves, so the fade bar bleeds to the screen edges instead of
showing as a box.

## TV home screen

`work/HomeRows.kt`, through Android's TV provider (no library; the platform's `TvContract`). TVs with Android 8 or later.
- **Continue watching goes to the system's own row** (Watch Next: "Play Next"), up to 20 titles, one per series, with the
  position. **trvl's one row holds recommendations** ("Recommended"): the catalog's popular films and series by turns,
  without what is being watched or has been watched. Not personalised. The two never repeat each other.
- Published when the app leaves the screen, and after the daily background sync. Only cards that changed are touched.
- A card opens its title page, as Home's do. It replaces whatever the app had open; Back goes to Home.
- What the user removes there is respected (launchers hide the card or delete it, so the app remembers what it published): a Continue watching card comes back only when that title is played again, a
  recommendation not while it is still recommended, and trvl's row is never asked for a second time.
- No setting in trvl: the launcher's own "Customize channels" turns the rows on and off.
- **Limits.** Google TV's home (checked on a Google TV Streamer, Android 14, 2026-12-21) accepts the cards and shows neither row:
  its Continue watching is for apps approved by Google, and it leaves trvl's row hidden. The app can't detect that. It
  publishes there too, for other launchers that read the same data (not tested). The Android TV home (emulator) shows
  both. Before Android 8 there are no such rows, and Fire TV is not tested. Google drops Watch Next on Google TV in the second half of 2027
  for its Engage SDK, which needs Google's approval and is a proprietary library (a licence question for a GPL app).

## Settings

Without any provider, the screens that need a catalog show "Add catalog" (Settings → Catalog with its form open) and, on
TV, "Configure from phone" (`FirstCatalog`). The first provider ever added asks to accept a notice that catalogs are third
parties' (`CatalogNotice`, `UserPrefs.catalogNotice`).

One titled section per topic (Interface with the language, Playback, Subtitles, Catalog (a row per provider with chips only, never chips mixed with buttons; "Add provider" opens one form with a type, its address, and a key if the type has one; a new type goes there, never in its own section), one per debrid account (all on the "Content providers" tab, also a new service's),
then the version line), each a title and help above a hairline card (`SettingsSection`) whose rows are
`SettingRow`: label and help left, control right (`Chips` of `SelectChip`, a button), stacked when the row is narrower
than 560 dp. A chip holds a short value (a few words); any explanation goes in the row's help, because a long chip
squeezes the label. An ordered list (`TrackCombos`) is a title row with its add button on the right, which opens the
choices below it, then a row per item with ↑, ↓ and Remove; controls stay on the right, because a remote's Down skips one
on the left. Text fields sit full width in the card (they are `surface`, the card is outlined, not filled, so they
stay visible). On tablets and TV the cards run from the rail to the right margin, like the tabs above them; phones use the `s2`
margin. The list fills the screen and takes the bars' heights as content padding (`LocalStatusInset` on top, pill +
`LocalNavInset` at the bottom on phones), so it scrolls under the fade bars and the last row clears the pill.

**Checking a service** (`KeySection`, `ServiceCheckState` in `ui/Settings.kt`): every service with a key or a login has a
"Check" button, and its answer is one line under it: plain when it works, `error` colour otherwise. Saving a key asks
first: refused, it stays in the field and is not saved; no clear answer, it is saved and the line says so. Nebula has
no button: Update already asks it.

## Title page

**Phones** (`isPhone()`: shorter side under 600 dp, so also on their side; `PhoneTitle`). Upright, one list from the title to the last
file: nothing has a scroll of its own, so nothing is squeezed by what stands above it. On its side, two columns that
scroll apart: title and actions at the left, seasons and files at the right; no poster. Turning it keeps the place, and
the chosen season is always in sight. The overview shows `TITLE_OVERVIEW_LINES_PHONE` lines and "More"; the secondary actions are one row
of icons with short names (`PhoneAction`). A file is two lines in `fileRowHeightPhone` (56 dp), filled with `fileRowBackgroundPhone` (the
rail's 88 %). The text covers the whole backdrop, so all of it is dimmed (`TITLE_BACKDROP_DIM_PHONE`). It runs under the
system bars, with a dark strip behind the clock once scrolled.

**Wide screens.** Tablets (shorter side >= 600 dp, not TV): a text column capped at
`Specs.TitlePage.columnMax` (640 dp, a readable measure) with title, meta, synopsis and buttons, then the files or
season chips and episodes below it, and the poster at the right as on TV. TV keeps its own two-column design, opens the files
or episodes in a centred dialog (`FilesDialog`: focus starts on the first file; one line per file, only the audio and subtitles may be cut
short, and they scroll on the focused file (always on touch screens); once the file is read, each language's flag stands before its own formats; on top, optional filters (`SourceFilter`), only those that would leave some files out. Resting on a file (`PREFETCH_FOCUS_MS`) reads its
header, once ever, with a band of the accent crossing the line meanwhile (`readingSweep`); after a failure, resting on it again retries; phones and tablets have a button for it instead: `FileFactsStore` keeps the result on the device and it replaces what the catalog says), and the
4-line synopsis (D-pad, 10-foot). On tablets the details block scrolls once it passes
`Specs.TitlePage.DETAILS_MAX_HEIGHT` (60 %) of the height, so the file list always keeps the rest and Play stays reachable.

**Shadows over the backdrop** (every device; tokens in `Theme.kt`), so the page reads on bright artwork:
- Text drawn straight on the backdrop uses `Tokens.textShadow`: title, info line, original title, synopsis, and the bare
  buttons and unselected season chips (`overArt = true`) until focus or selection fills them. Never on a filled surface (Play, tags, file rows). It is set
  per text style, not through `LocalTextStyle`: explicit styles ignore that, and buttons would inherit it.
- The logo uses `Modifier.logoShadow()`: dark copies of the image's own shape, not of its rectangle, on every API level.
  The edge is stepped, not blurred (blur needs API 31), and a black logo gains little from it.
- The poster is raised by `Specs.TitlePage.posterElevation`, with its rounded shape.

## Random episode (series page and card menu)

A "Random episode" button sits under Add to My List on a series page. The episode is drawn (unwatched first, specials
left out; never shown, it stays a surprise) and its link resolved the moment the button gets focus, or as the page opens on touch screens, so pressing it
starts playback at once with next-episode autoplay. Each time the button regains focus it draws again.

A series card's long-press menu has it too (`randomPlayOf`), without opening the page; there it is drawn on the press.
