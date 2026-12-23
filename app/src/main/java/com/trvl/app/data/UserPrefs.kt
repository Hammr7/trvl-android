package com.trvl.app.data

import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.edit
import com.trvl.app.catalog.PlaybackPrefs
import com.trvl.app.catalog.Quality
import com.trvl.app.catalog.SourceInfo
import com.trvl.app.catalog.TrackCombo
import com.trvl.app.nebula.Boot
import org.json.JSONArray
import org.json.JSONObject

/**
 * The user's Settings choices, on this device only (not secret: plain app-private preferences, like [Library]).
 * [revision] is Compose state, so screens that read a value redraw when it changes.
 */
class UserPrefs(private val sp: SharedPreferences) {
    val revision = mutableIntStateOf(0)

    /** Most wanted first: they pick the file, its audio and its subtitles. Until set: the audio language of versions up to 0.5.0. */
    var trackCombos: List<TrackCombo>
        get() = sp.getString("track_combos", null)?.let { TrackCombo.parse(JSONArray(it)) }
            ?: TrackCombo.defaults(sp.getString("audio_language", null)?.takeIf { it in SourceInfo.CHOICES } ?: "es")
        set(v) = put { putString("track_combos", JSONArray(v.map { it.toJson() }).toString()) }

    /** A combination without subtitles still gets the audio's forced ones (what is said in other languages). */
    var forcedSubtitles: Boolean
        get() = sp.getBoolean("forced_subtitles", true)
        set(v) = put { putBoolean("forced_subtitles", v) }

    /** Never pick a file above this; null = whatever the device supports. */
    var maxQuality: Quality?
        get() = sp.getString("max_quality", null)?.let { n -> Quality.entries.firstOrNull { it.name == n } }
        set(v) = put { if (v == null) remove("max_quality") else putString("max_quality", v.name) }

    var preferAtmos: Boolean
        get() = sp.getBoolean("prefer_atmos", true)
        set(v) = put { putBoolean("prefer_atmos", v) }

    var preferRemux: Boolean
        get() = sp.getBoolean("prefer_remux", true)
        set(v) = put { putBoolean("prefer_remux", v) }

    /** Volume boost in percent, one of [com.trvl.app.player.BOOST_LEVELS]; 100 = off. Set in Settings or the player. */
    var volumeBoost: Int
        get() = sp.getInt("volume_boost", 100).takeIf { it in com.trvl.app.player.BOOST_LEVELS } ?: 100
        set(v) = put { putInt("volume_boost", v) }

    /** Subtitle look (Replayer's options and defaults); each field is validated against its presets on read. */
    var subtitleStyle: SubtitleStyle
        get() {
            val d = SubtitleStyle()
            return SubtitleStyle(
                size = sp.getInt("sub_size", d.size).takeIf { it in SubtitleStyle.SIZES } ?: d.size,
                text = sp.getString("sub_text", d.text)?.takeIf { it in SubtitleStyle.COLOURS } ?: d.text,
                textOpacity = sp.getInt("sub_text_opacity", d.textOpacity).takeIf { it in SubtitleStyle.TEXT_OPACITIES } ?: d.textOpacity,
                background = sp.getString("sub_bg", d.background)?.takeIf { it in SubtitleStyle.COLOURS } ?: d.background,
                backgroundOpacity = sp.getInt("sub_bg_opacity", d.backgroundOpacity).takeIf { it in SubtitleStyle.BACKGROUND_OPACITIES } ?: d.backgroundOpacity,
                font = sp.getString("sub_font", d.font)?.takeIf { it in SubtitleStyle.FONTS } ?: d.font,
            )
        }
        set(v) = put {
            putInt("sub_size", v.size).putString("sub_text", v.text).putInt("sub_text_opacity", v.textOpacity)
            putString("sub_bg", v.background).putInt("sub_bg_opacity", v.backgroundOpacity).putString("sub_font", v.font)
        }

    /** TV or touch interface (ui/Device.kt). */
    var interfaceMode: com.trvl.app.ui.InterfaceMode
        get() = com.trvl.app.ui.InterfaceMode.entries.firstOrNull { it.name == sp.getString("interface_mode", null) } ?: com.trvl.app.ui.InterfaceMode.AUTO
        set(v) = put { putString("interface_mode", v.name) }

    /** The theme's id (ui/Themes.kt). */
    var theme: String
        get() = com.trvl.app.ui.themeOf(sp.getString("theme", null)).id
        set(v) = put { putString("theme", v) }

    /** Which logo a title shows, most wanted first. */
    var logoOrder: List<LogoKind>
        get() = sp.getString("logo_order", null)?.let { LogoKind.parse(it.split(',')) } ?: LogoKind.entries
        set(v) = put { putString("logo_order", v.joinToString(",") { it.name }) }

    /** Which library plays video (ExoPlayer by default); unknown values read as the default. */
    var playerEngine: com.trvl.app.player.EngineKind
        get() = if (!com.trvl.app.player.mpvAvailable) com.trvl.app.player.EngineKind.EXO else sp.getString("player_engine", null)?.let { n -> com.trvl.app.player.EngineKind.entries.firstOrNull { it.name == n } }
            ?: com.trvl.app.player.EngineKind.EXO
        set(v) = put { putString("player_engine", v.name) }

    /** Who decodes the audio (player/AudioDecoding.kt); a title can differ ([Library.softwareAudioFor]). */
    var audioDecoding: com.trvl.app.player.AudioDecoding
        get() = com.trvl.app.player.AudioDecoding.entries.firstOrNull { it.name == sp.getString("audio_decoding", null) } ?: com.trvl.app.player.AudioDecoding.AUTO
        set(v) = put { putString("audio_decoding", v.name) }

    /**
     * SSA/ASS keep their own styling (drawn by libass) instead of [subtitleStyle]; like mpv's `sub-ass-override=no`.
     * Off: they are drawn as plain text in the user's style. Read when a player opens.
     */
    var assFileStyle: Boolean
        get() = sp.getBoolean("ass_file_style", true)
        set(v) = put { putBoolean("ass_file_style", v) }

    /**
     * Play Dolby Vision profile 7 as 8.1 (enhancement layer dropped, RPU converted) on devices whose decoders lack
     * profile 7 but have 8. Only acts when the hardware says so (docs/dolby-vision.md).
     */
    var dolbyVisionConvert: Boolean
        get() = sp.getBoolean("dv_convert", true)
        set(v) = put { putBoolean("dv_convert", v) }

    /** TVs only: switch the screen to the video's refresh rate while it plays (player/FrameRate.kt). */
    var matchFrameRate: Boolean
        get() = sp.getBoolean("match_frame_rate", false)
        set(v) = put { putBoolean("match_frame_rate", v) }

    /** TVs: videos of 1080p or less go out at 1080p, so the TV upscales them instead of the player. */
    var matchResolution: Boolean
        get() = sp.getBoolean("match_resolution", false)
        set(v) = put { putBoolean("match_resolution", v) }

    /** Update the catalog about once a day in the background (Wi-Fi, battery not low). */
    var backgroundSync: Boolean
        get() = sp.getBoolean("background_sync", true)
        set(v) = put { putBoolean("background_sync", v) }

    /** Ask GitHub each time the app opens whether there is a newer trvl ([AppUpdates]). */
    var updateCheck: Boolean
        get() = sp.getBoolean("update_check", true)
        set(v) = put { putBoolean("update_check", v) }

    var updateFound: String?
        get() = sp.getString("update_found", null)
        set(v) = put { putString("update_found", v) }

    /** The version the user said "Not now" to. */
    var updateDeclined: String?
        get() = sp.getString("update_declined", null)
        set(v) = put { putString("update_declined", v) }

    /** The user accepted, once, that catalogs are other people's ([com.trvl.app.ui] asks before the first one is added). */
    var catalogNotice: Boolean
        get() = sp.getBoolean("catalog_notice", false)
        set(v) = put { putBoolean("catalog_notice", v) }

    /** Catalog location imported from the provider's addon package; null until one is imported (nothing is built in). */
    var catalogBoot: Boot?
        get() = sp.getString("catalog_boot", null)?.let { Boot.parse(JSONObject(it)) }
        set(v) = put { if (v == null) remove("catalog_boot") else putString("catalog_boot", v.toJson().toString()) }

    /** [original]: the title's original language, null when unknown. */
    fun playback(original: String? = null) = PlaybackPrefs(
        combos = trackCombos, original = original,
        maxQuality = maxQuality, preferAtmos = preferAtmos, preferRemux = preferRemux,
    )

    private fun put(change: SharedPreferences.Editor.() -> Unit) {
        sp.edit(action = change)
        revision.intValue++
    }
}
