# Dolby Vision profile 7 → 8.1

Status: implemented; works on a Google TV Streamer (2026-12-21: a profile 7.6 film, 0 dropped frames). A profile 7 track is converted to 8.1 when the setting is on
(default), libdovi loaded for the device's ABI, and the hardware has a profile 8 decoder and a Dolby Vision display
but no profile 7 decoder. Everything else plays exactly as before. ExoPlayer only: the conversion is an extractor
wrapper (`ExoEngine` in `player/Engine.kt`, layered over libass's MKV extractors), and the MPV engine demuxes with
FFmpeg, so a profile 7 file on MPV plays as it always did there (base layer, tone-mapped by `vo=gpu`).

## What Media3 1.11.1 does with a profile 7 file on its own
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
| profile 7 | P8 + DV display, setting off or no libdovi | `UNAVAILABLE` |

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
   A track with extra data per block (MKV BlockAdditions, e.g. HDR10+; the track only has to declare it) comes with a
   4-byte picture size before each sample and the extra data after it, both counted in the sample's size: every part
   is buffered in order and that size rewritten. Missing this crashed the extractor on the first frame and sent the
   film to MPV (Streamer, 2026-12-23).
3. `RpuConverter` is `Dovi` (`player/Dovi.kt`) → `native/dovi` (Rust, JNI by hand through `jni-sys`):
   `DoviRpu::parse_unspec62_nalu` → profile 7 only → `convert_with_mode(ConversionMode::To81)` →
   `write_hevc_unspec62_nalu`. It uses libdovi's Rust API directly, so the crate's `capi` feature (C headers, serde) is
   not needed. Inputs over 64 KiB are refused; a Rust panic is caught and becomes "refused". One small native call per
   frame.

Logging: `trvl.tracks` prints, for a DV track, the device's P7/P8/display answers and the decision; `trvl.dv`
(the wrapper, once active) prints the codecs seen, the decision, and for the first sample the EL NALs dropped and
RPUs converted/failed. A device test reads those, never an error message.

## Turning it on / off
Settings → Playback → "Dolby Vision profile 7: Convert to 8.1 when needed" (`UserPrefs.dolbyVisionConvert`, default
on), also on the phone page (`playback.dolbyVisionConvert`). Off means the default extractors are used untouched. It
applies to the next playback.

## Risks
- Full-enhancement-layer (FEL) discs: dropping the EL loses the 12-bit detail; mode 2 is the accepted trade-off
  (it is what dovi_tool does for P7 → 8.1). MEL loses nothing visible.
- A wrong RPU on a profile 8 decoder can mean colour shifts or a decoder error: hence "refused RPU → dropped" and the
  first-sample log.
- Whole-sample buffering costs one copy per frame (4K remux: up to a few MB per keyframe) on the loading thread.
- Media3 updates may change how DV codecs/decoders are chosen: the table above is from 1.11.1 sources.

## Build
- `native/dovi/Cargo.toml` pins `dolby_vision = "=3.4.0"` (crates.io, 2026-08-12, MIT, quietvoid/dovi_tool) and
  `jni-sys = "=0.4.1"` (2026-01-09, MIT OR Apache-2.0; the newest release at least two weeks old). Versions and
  licences checked on crates.io on 2026-12-19. `Cargo.lock` is committed and the build uses `--locked`.
- Gradle task `cargoNdk` (`app/build.gradle.kts`) runs `cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -P <minSdk>
  build --release --locked` with the NDK pinned by `ndkVersion` (30.0.16248370) and feeds the output to the APK's
  jniLibs. Built from source on every build rather than committed binaries: a cold build takes about 20 s, after that
  Gradle skips it, and nobody has to trust a committed `.so`. NDK r28+ aligns to 16 KB pages by default.
- Size: about 1.2 MB of `.so` (arm64 418 KB, armv7 317 KB, x86_64 439 KB). All three are always built; the APK
  keeps only the ABIs of the app's `abiFilters` (release: arm64-v8a + armeabi-v7a; debug adds x86_64).
- Rust tests (`cd native/dovi && cargo test`) convert dovi_tool's own test RPUs (`tests/assets`, from tag
  libdovi-3.4.0): MEL → 8.1 byte-identical to dovi_tool's reference, FEL → a valid profile 8 RPU.
- No 32-bit x86 binding (`i686-linux-android` is not built): there `Dovi.converter` is null and nothing changes.
