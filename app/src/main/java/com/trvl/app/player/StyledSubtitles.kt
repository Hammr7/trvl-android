package com.trvl.app.player

import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.ui.SubtitleView
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.AssHandlerConfig
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.render.AssRenderer
import io.github.peerless2012.ass.media.type.AssRenderType

/**
 * SSA/ASS drawn by libass with the file's own styling (fonts, positions, colours, karaoke, signs), through
 * peerless2012's ass-media. Embedded tracks in MKV only reach libass (Media3's text renderer gets no cues for them);
 * fonts attached to the MKV are loaded, the rest falls back to the system's (/system/fonts, via Fontconfig).
 *
 * Rendering is the OpenGL overlay: a TextureView inside Media3's SubtitleView (so it covers the video's content
 * frame exactly), drawn on its own thread from the libass bitmaps, never on the UI thread.
 */
@UnstableApi
class StyledSubtitles private constructor() {
    private val handler = AssHandler(AssRenderType.OVERLAY_OPEN_GL, AssHandlerConfig(maxRenderPixels = MAX_RENDER_PIXELS))
    private val parsers = AssSubtitleParserFactory(handler)
    @Volatile private var fontScale = 1f

    init {
        // The renderer appears with the first ASS track (on the loading thread); give it the current size.
        handler.renderCallback = { it?.setFontScale(fontScale) }
    }

    /** MKV extraction that hands SSA/ASS samples and font attachments to libass. */
    fun extractors(): ExtractorsFactory = DefaultExtractorsFactory().withAssMkvSupport(parsers, handler)

    /** Feeds libass the playback position; wrapped by [DelayedTextRenderer] so subtitle delay applies. */
    fun renderer(): Renderer = AssRenderer(handler)

    /** Once, after the player is built (it must be the player's thread). */
    fun bind(player: ExoPlayer) = handler.init(player)

    /** Adds the overlay to the player's SubtitleView, once, when the view is created. */
    fun attach(view: SubtitleView) = view.withAssSupport(handler)

    /** The user's size setting (50–200 %) scales the file's fonts; nothing else of the user's style applies. */
    fun setSizePercent(percent: Int) {
        fontScale = percent / 100f
        handler.render?.setFontScale(fontScale)
    }

    companion object {
        /** The views are 1080p even on a 4K TV; this caps the libass canvas if one ever is not. */
        private const val MAX_RENDER_PIXELS = 1920 * 1080

        /**
         * Null when the native library can't load (an ABI without it, a broken install): the player then keeps
         * Media3's plain SSA rendering instead of failing on the first ASS track.
         */
        fun createOrNull(): StyledSubtitles? = try {
            System.loadLibrary("asskt")
            StyledSubtitles()
        } catch (e: UnsatisfiedLinkError) {
            Log.w("trvl.subs", "libass unavailable, plain SSA rendering: ${e.message}")
            null
        }
    }
}
