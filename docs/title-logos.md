# Title logos (clearlogo) on the hero: research (2026-12-16)

**Now:** implemented with the user's own TMDB key (`data/TmdbLogos.kt`). One request per title brings every logo with its
language and country; the best of each kind (`LogoKind`) is kept and the user orders the kinds in Settings → TMDB: by default
Spain's, the original language's, Latin America's, English, then the title as text. Below is the research from before.

**Outcome then: not implemented.** Every source needs an API key or a service the app does not use today. The catalog carries
only `poster_path` and `backdrop_path` (`TitleCard`, `TmdbImages` in `catalog/Models.kt`), and the app never calls
the TMDB API, only the keyless image CDN `image.tmdb.org`. A logo path (`file_path`) exists only in the API response.

## Sources
| Source | How | Key | Coverage / format | Terms |
|---|---|---|---|---|
| TMDB | `GET /3/movie/{id}/images`, `/3/tv/{id}/images`: `logos[]` with `file_path`, `iso_639_1`, `width`, `height`, `vote_average`. `include_image_language=es,en,null` (a `language` param acts as a filter). URL: `https://image.tmdb.org/t/p/w500/<file_path>` (sizes w92..w500, `original`). | Free API key (bearer token), required | Best fit: same IDs as the catalog (`tmdb_id`), logos are PNG with transparency (SVG exists on some), several languages per title, `null` = text-less/international. Spanish logos exist for popular titles only; fall back to English, then `null`. | Non-commercial licence; attribution (TMDB logo + non-endorsement notice); cached data at most 6 months; no bulk scraping. API about 40-50 req/s per IP; image CDN limited by simultaneous connections (about 20), not by key. |
| fanart.tv | `GET webservice.fanart.tv/v3/movies/{tmdb_id}` (`hdmovielogo`, `movielogo`) and `/v3/tv/{tvdb_id}` (`hdtvlogo`, `clearlogo`); images on `assets.fanart.tv` | Project key (required, per app) and optional personal key (per user) | Strong for popular titles, community-uploaded, many languages; PNG with transparency. TV needs a TVDB id, which the catalog may not have (only TMDB; TMDB `/tv/{id}/external_ids` gives it, another API call). | Free; non-VIP images appear 7 days after approval (48 h with personal key). Rate limits are not published. Needs attribution to fanart.tv. |
| TheTVDB v4 | `/series/{id}/artworks`, artwork type "clearlogo" (find the id via `/artwork/types`) | Bearer token from a project key; user-supported (per-user subscription) or licensed | Good for series, thin for movies; needs TVDB ids | Free only under a revenue threshold with attribution; otherwise paid (figures from a third-party aggregator, unverified). Not a fit for an app with no user accounts. |
| Others | Kodi/Jellyfin/Plex scrapers use TMDB and fanart.tv; Infuse and Apple TV style apps use their own curated sets | n/a | Not applicable | n/a |

Latency: all are one extra JSON request per title (tens to a few hundred ms) before the image itself. Exact limits above are
from secondary sources where marked; confirm on the official pages before shipping.

## Recommendation
Use **TMDB only**: the catalog already identifies titles by TMDB id, the logos come from the CDN the app already uses, and
it adds no second service or terms. It needs one free TMDB API read token.
- **Key storage:** a read-access token is a secret. Per CLAUDE.md it must not be committed. Options: user-entered in
  Settings (like the resolver config, empty by default, stored in app prefs), or injected at build from
  `local.properties` for personal builds (the same route as the debug resolver values). Never hardcoded.
- **Offline-first:** fetch lazily and cache. On first focus of a title, call `/images?include_image_language=<ui>,en,null`,
  pick the best logo (UI language, then English, then `null`; highest `vote_average`), store `file_path` per `tmdb_id` in a
  small app-owned table or JSON next to (not inside) the catalog DB, since the live catalog DB is never written, and let Coil
  cache the PNG on disk. Absent or failed lookups are remembered (negative cache, re-check after weeks). Offline or missing,
  the hero shows the text title, as now. Re-fetch entries older than 6 months to respect the cache term.
- **UI:** logo in the hero in a fixed box (max width/height tokens) with the text title as placeholder, so nothing jumps;
  prefetch the focused row's logos like posters (`PREFETCH_HOME_CARDS`).
- Needs the user's decision: adding the key and a network call to an API the app does not use today.
