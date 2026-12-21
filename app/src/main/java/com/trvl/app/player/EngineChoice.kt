package com.trvl.app.player

/** Why the engine on screen is playing: shown in the info panel's Engine row. */
enum class EngineReason {
    /** The engine chosen in Settings. */
    CHOSEN,
    /** HDR or Dolby Vision: ExoPlayer, whatever the setting, because MPV tone-maps it to SDR (OpenGL output). */
    HDR,
    /** The other engine could not start this file. */
    FALLBACK,
}

data class EngineChoice(val kind: EngineKind, val reason: EngineReason)

/** The first engine for a file: ExoPlayer when the catalog says the file is HDR, else the chosen one. */
fun startEngine(chosen: EngineKind, catalogHdr: Boolean): EngineChoice =
    if (catalogHdr) EngineChoice(EngineKind.EXO, if (chosen == EngineKind.EXO) EngineReason.CHOSEN else EngineReason.HDR)
    else EngineChoice(chosen, EngineReason.CHOSEN)

/**
 * Whether MPV, now that it has decoded the stream, should hand it to ExoPlayer: the video's transfer is PQ (HDR10,
 * HDR10+, Dolby Vision) or HLG and the catalog didn't say so. Never when MPV is itself the fallback for an ExoPlayer
 * that could not start the file: tone-mapped is better than nothing.
 */
fun hdrHandover(current: EngineChoice, mpvGamma: String?): Boolean =
    current.kind == EngineKind.MPV && current.reason != EngineReason.FALLBACK && isHdrTransfer(mpvGamma)

/** mpv's `video-params/gamma` names for HDR transfers. */
fun isHdrTransfer(mpvGamma: String?): Boolean = mpvGamma?.lowercase() in setOf("pq", "hlg")
