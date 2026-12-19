# Dolby Vision profile 7 → 8.1

Status: design plus the pure-Kotlin half. The RPU conversion needs libdovi, which is not built yet (see "Toolchain"),
so the conversion is **off**: nothing wires `DolbyVisionExtractorsFactory` into the player. What runs today is the
diagnosis in `trvl.tracks`.

## What happens today with a profile 7 file (Media3 1.11.1)
- MKV: `MatroskaExtractor` reads the `dvcC`/`dvvC` block-addition mapping, sets `sampleMimeType = video/dolby-vision`
  and `codecs = dvhe.07.06` (`DolbyVisionConfig`). One track; the enhancement layer (EL) travels inside it as NAL
  units of type 63 (UNSPEC63) and the RPU as type 62 (UNSPEC62). Samples reach the decoder in Annex-B (start codes).
- `MediaCodecVideoRenderer.getDecoderInfos`: if the default display does not report `HDR_TYPE_DOLBY_VISION` it tries
  `MediaCodecUtil.getAlternativeCodecMimeType` first; otherwise it takes the `video/dolby-vision` decoders plus the
  alternatives. The alternative (HEVC base layer) exists only for profiles 4 (DvheDtr) and 8 (DvheSt), **not 7**
  (DvheDtb).
- So on a device whose Dolby Vision decoder lacks DvheDtb, the decoder is found but its profile check fails
  (format exceeds capabilities), and there is no HEVC fallback. trvl's track selector has
  `setExceedRendererCapabilitiesIfNecessary(false)`, so the video track is expected to stay **off** (audio only).
  This is reasoning from the source, not yet seen on a device: the `trvl.tracks` line `supported=` confirms it.
- Devices that do list DvheDtb (rare) play it as is.

## Capability query (asked of the hardware at playback, never per device)
`DolbyVisionDevice.query()` (`player/DolbyVision.kt`):
- `MediaCodecList(REGULAR_CODECS)`, non-encoders supporting `video/dolby-vision`, their `profileLevels`:
  `DolbyVisionProfileDvheDtb` → profile 7, `DolbyVisionProfileDvheSt` → profile 8.
- The default display's `HdrCapabilities` contains `HDR_TYPE_DOLBY_VISION` (the same test Media3 uses).

`dolbyVisionDecision(codecs, device, converterAvailable)`:
| stream | device | result |
|---|---|---|
| not DV, or DV not profile 7 | any | `NOT_NEEDED` |
| profile 7 | has P7 decoder | `NOT_NEEDED` (plays natively) |
| profile 7 | no P8 decoder or no DV display | `UNSUPPORTED` |
| profile 7 | P8 + DV display, converter present | `CONVERT` |
| profile 7 | P8 + DV display, no converter | `UNAVAILABLE` (today) |

## Where the conversion hooks in
`DolbyVisionExtractorsFactory` wraps the `ExtractorsFactory` given to `ProgressiveMediaSource.Factory`, and wraps
each video `TrackOutput` (`Profile7TrackOutput`), so it works for MKV and MP4 alike and needs no custom renderer:
1. `format()`: when the decision is `CONVERT`, `codecs` becomes `dvhe.08.<level>`. Media3 then picks the DvheSt
   decoder (or the HEVC base-layer fallback where there is no DV display). `initializationData` (hvcC) is unchanged:
   the base layer is the same HEVC Main 10 stream.
2. Each sample is buffered whole and filtered (`filterProfile7Sample`): EL NALs (type 63) are dropped, each RPU
   (type 62) is passed to an `RpuConverter`; an RPU it refuses is dropped, so that frame plays as HDR10 instead of
   carrying a profile 7 RPU into a profile 8 decoder. `sampleMetadata` gets the new size. Encrypted samples turn the
   wrapper off for that track.
3. `RpuConverter` is the JNI boundary: libdovi's `dovi_parse_unspec62_nalu` → `dovi_convert_rpu_with_mode(mode 2:
   to 8.1, drops the EL mapping)` → `dovi_write_unspec62_nalu`. Per-frame cost is one small native call.

Logging: `trvl.tracks` prints, for a DV track, the device's P7/P8/display answers and the decision; `trvl.dv`
(the wrapper, once active) prints the codecs seen, the decision, and for the first sample the EL NALs dropped and
RPUs converted/failed. A device test reads those, never an error message.

## Turning it on / off
Planned: a `UserPrefs` toggle (default on once libdovi ships, settable from Settings and the phone page as every
setting must be). Off means the factory is not used at all; with no converter the decision is never `CONVERT`.

## Risks
- Full-enhancement-layer (FEL) discs: dropping the EL loses the 12-bit detail; mode 2 is the accepted trade-off
  (it is what dovi_tool does for P7 → 8.1). MEL loses nothing visible.
- A wrong RPU on a profile 8 decoder can mean colour shifts or a decoder error: hence "refused RPU → dropped" and the
  first-sample log.
- Whole-sample buffering costs one copy per frame (4K remux: up to a few MB per keyframe) on the loading thread.
- Media3 updates may change how DV codecs/decoders are chosen: the table above is from 1.11.1 sources.

## Toolchain (checked 2026-12-19 on the build Mac)
- libdovi: crate `dolby_vision` 3.4.0 (crates.io, published 2026-08-12, MIT, repository quietvoid/dovi_tool). Built
  from source, pinned exactly, with its `capi` feature; never a prebuilt binary or someone else's AAR.
- Present: `cargo`/`rustup` (Homebrew), only the `aarch64-apple-darwin` target.
- Missing: an Android NDK (`$ANDROID_HOME/ndk` absent), `cargo-ndk`, and the Rust targets `aarch64-linux-android`,
  `armv7-linux-androideabi`, `x86_64-linux-android`. Installing them (NDK via `sdkmanager "ndk;<version>"`, targets
  via `rustup target add`, `cargo install cargo-ndk --locked`) is the user's decision; then a Gradle task builds
  `libdovi.so` per ABI into `jniLibs` and a small JNI shim implements `RpuConverter`.
- CLAUDE.md allows Rust only when a core piece needs it; libdovi is the reference implementation of the RPU format
  and rewriting it in Kotlin would be a large, risky port.
