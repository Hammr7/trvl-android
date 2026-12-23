# Configure from phone

Settings → Configure from phone (TVs only) opens a QR code. The phone scans it and gets a page with every Settings
field, so a TV never needs the remote's keyboard. Code: `remote/RemoteConfigServer.kt` (server and API),
`remote/RemotePage.kt` (the page).

## Rules
- **Open only while the dialog is.** Random port, HTTPS with a self-signed certificate made in memory for each opening
  and never stored. The browser warns about it once per opening; there is no way round that without a public name.
- **Key:** 128 random bits per opening, in the QR's `#fragment`, which browsers never send. The page adds it as a
  Bearer header; `/api/settings` answers 401 without it. Compared in constant time.
- **Secrets are write-only:** the API says whether one is set, never its value.
- **All or nothing:** the whole request is validated before any of it is saved. A refusal is a 400 with a reason that
  names the field and never repeats what was sent. Unexpected failures are a 500, logged by class name only.
- **Size:** a request must announce its length, at most 128 KB, checked before the body is read.
- **A field left out stays as it is; an empty one is cleared.** The page leaves out an empty secret (unchanged).
- **Services are asked** (`data/ServiceCheck.kt`): a new debrid or TMDB key is shown to its service before anything is
  saved; one it refuses is a 400, and without a clear answer it is saved. `check` (`service`, and `server` for Usenet, as
  typed) asks about what is saved and saves nothing. Both answers carry `checked` (`service`, `result`), put into words by the page.
- **Updates:** `app.updateCheck`, absent in builds that can't update themselves.
- **Catalog providers:** `catalog.importUrl` adds Nebula, `catalog.removeNebula` forgets it; `reborn` holds Reborn's address
  and key (an empty `url` removes it) and both on/off switches (`enabled` for Reborn, `nebula`). Adding either needs `catalog.acceptNotice: true` once
  (`catalog.noticeAccepted` says whether it was given), the same notice as in Settings.

## The page
- A list of the TV's Settings sections; each opens alone, and the phone's Back returns to the list (`history` state, the
  address and its key untouched). A new field goes in its section with `put`.
- Rebuilt from the API's answer after each save. Text typed and not yet saved survives that (`drafts`), and so does focus.
- While the catalog syncs it asks every 3 s and changes only the catalog card.
- **Themes:** `theme.id` chooses one, `theme.import` (a file's text, with `theme.fileName`) adds and chooses one, `theme.remove` (an id) removes an
  imported one. The answer carries the chosen one as a file (`theme.file`), which the page saves. Rules: `docs/themes.md`.
- The theme changes in place, on the TV and on the page, whose CSS variables come with the settings (`PageTheme.kt`).
- The app's language changes in place (`locale` in the activity's `configChanges`): a restart would close the server.

## Android 17
Apps targeting 37 receive no local network connections without `ACCESS_LOCAL_NETWORK`. It is asked for when the dialog
is opened; if refused, Settings says why the page can't open.
