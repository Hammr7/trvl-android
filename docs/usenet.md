# Usenet playback

Reborn uses a user-configured HTTPS base and a write-only API key. Requests carry X-Api-Key
and never follow redirects. Debug and perf seeds use trvl.reborn.url and trvl.reborn.key.
In Settings and on the phone page, Nebula and Reborn can be enabled independently.
Changing the Reborn endpoint requires a new key. Clearing the address while disabled removes it.

The app combines provider rankings by media type and TMDB ID. The signed catalog remains separate.
catalog.sqlite stores page positions, Reborn title data and localized metadata by type and TMDB ID.
Title opening loads releases. A release uses a reborn: identifier for resume, and NZBs are streamed
into private cache files with a limit of 256 MiB or 5% of available space, whichever is smaller.

## Connecting a catalog

Read the NZB with `parseNzb(input)` on a worker thread and close the input at the call site. The
result contains plain videos in descending estimated size. Match the requested episode before picking
a file. A packed-only release raises `PackedRelease`. No extraction, repair or zero filling is performed.
Pass the selected file as `PlayRequest.nzbFile` with a stable, non-secret release identifier in `uri`.
Only that identifier is saved with the resume position. Ambiguous choices are presented again on resume. Never put passwords or article IDs in it.

The screen owns one stream across engine changes. ExoPlayer and the MPV callback use the same
random-access reader. HTTP prefetch and URL renewal are skipped for NZBs.
The frame-rate probe (`player/FrameRateProbe.kt`) reads through that same stream before the engine opens it. Existing Android version restrictions on MPV apply.

## Servers and validation

Settings → Content providers → Usenet and the phone page edit the same ordered list. The phone API
accepts a complete `usenet` array. Existing IDs preserve passwords only when the login and endpoint
are unchanged. Passwords never appear in the response. The whole list is encrypted with the existing
Keystore key. A change applies on the next playback.

NNTP uses implicit TLS with certificate and hostname checks, port 563 by default. Each article can try
all enabled parallel accounts, followed by enabled backups in list order. Connection counts are upper
limits. Workers issue BODY by message ID. The 15 s connect, 45 s socket and 120 s reader waits follow
Replayer. A broken connection is
retried up to three times per article (after 0.25, 1 and 3 s) once every account had its turn; a missing article is not.
A connection refused while the account has others open lowers its count to those for 30 s. Missing parts stop playback when requested. A failed speculative fetch alone does not stop it.

The NZB input limit follows Replayer (32 MiB). Separate limits of 4,096 files
and 16 XML levels bound expansion. Only plain videos with contiguous numbering starting at 1 are
supported. The first decoded part defines the stride. All subsequent parts must match their yEnc
position, length and total size. Only the last may be shorter. Check part CRCs when supplied.
The raw article limit is 2 MiB, twice the previous initial read buffer. NNTP payload lines are
limited to 4 KiB. These limits can reject oversized releases. Segments have no count limit: the index budget below is the real one
(a 194 GB file has 272,782). A release with no video by extension still plays if one file without an extension outweighs
the rest together (`nzbName`); the player goes by its content.

## Memory and performance

Treat these values as initial engineering targets pending measurements on older devices.

- Parse XML incrementally. Estimate the retained index as 96 bytes of object overhead per segment
  plus two bytes per ID character. Reject an index above a third of the heap or half current headroom.
- Recalculate headroom after parsing. Use the smallest of one third of the heap, half the remaining
  headroom and 96 MiB (the existing MPV forward and backward cache total). Low-RAM devices use
  a 32 MiB ceiling. No large-heap request is required.
- Half is the engine target. MPV keeps its 2:1 forward/backward ratio. ExoPlayer uses a byte target.
  Reserve one maximum-size in-flight decode per worker within a quarter of the allowance. The rest
  goes to the recycled part window. At 32 MiB this allows four workers and 8 MiB of cached parts.
  A device with less than 8 MiB available for this budget fails early.
- Share workers across accounts, decode directly from bounded NNTP lines and bypass the small-read
  buffer for large reads. When at least three slots fit, one can retain the final part for container indexes.
- These targets exclude TLS, codec surfaces, native overhead, thread stacks and the rest of the app.
  They are not a process memory guarantee. Measure peak Java and native memory, garbage collections,
  startup time, seek latency and throughput on an older TV before tuning or moving code to Rust.
  Profile NZB parsing, yEnc decoding and cache scheduling independently.

## Connection limits

The total setting defaults to 16 (1–50) for the next playback. Each configured login also has
its own ceiling. Active accounts share work. A backup is eligible only after earlier tiers fail
for that article. A busy active account is never treated as failed.

The reader reserves one validated, stride-sized article per worker within a quarter of the playback
budget. At the 2 MiB maximum, the probe size and 32/96 MiB budgets allow at most 4/12 workers respectively.
A 512 KiB stride allows 16 in either budget. Heap pressure can reduce those numbers further. The first request probes a single part.
The target grows one worker at a time below a quarter full and shrinks above three quarters
to avoid oscillation. An uncached seek requests the available slots. Idle connections close
after the connect timeout (15 seconds) plus one second per reserved connection to stagger closure.

Debug and perf builds read numbered trvl.usenet.N groups from ignored local.properties. Each group needs
host, port, user, password, connections and role (parallel or backup). The first launch with
configured groups seeds an empty account list once. Treat that APK as sensitive.
