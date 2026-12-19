package com.trvl.app.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.trvl.app.catalog.TmdbImages
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/** What the system is told is playing. Only catalog text and a TMDB image: never the file's URL. */
internal data class SessionInfo(val title: String, val subtitle: String?, val artworkUrl: String?)

internal fun sessionInfo(req: PlayRequest): SessionInfo {
    val episode = if (req.season != null && req.episode != null) "S%02dE%02d".format(req.season, req.episode) else null
    val subtitle = episode ?: req.card.year?.toString()
    // Landscape art suits the TV's now-playing card and the phone's media controls; the poster when there is none.
    val artwork = TmdbImages.backdrop(req.card.backdropPath) ?: TmdbImages.posterLarge(req.card.posterPath)
    return SessionInfo(req.card.title, subtitle, artwork)
}

internal fun sessionMetadata(info: SessionInfo): MediaMetadata = MediaMetadata.Builder()
    .setTitle(info.title)
    .setDisplayTitle(info.title)
    .setSubtitle(info.subtitle)
    .setArtist(info.subtitle)
    .setArtworkUri(info.artworkUrl?.let(Uri::parse))
    .setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO)
    .build()

/** Media3 wants every live session id in a process to differ; a new player may start before the old one is gone. */
private val sessionIds = AtomicInteger()

/**
 * Publishes a MediaSession while the player is on screen, so the system knows what plays: Google TV's now-playing,
 * Bluetooth/headset buttons, Assistant commands. Released with the screen: no service, nothing in the background.
 * Its commands act on the same [player] as the on-screen controls, so the resume point (read from the player) and
 * the pause on stop still apply.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun PlayerSession(player: Player) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(player) {
        val session = MediaSession.Builder(context, player)
            .setId("trvl-player-${sessionIds.incrementAndGet()}")
            .setBitmapLoader(CoilBitmapLoader(context, scope))
            .setCallback(LimitedCommands)
            .build()
        onDispose { session.release() }
    }
}

/**
 * Only transport commands. A controller may not swap the media item (it would bypass resolving and the resume
 * point), stop the player (it would leave the screen idle with no error or retry) or change the volume.
 */
@OptIn(UnstableApi::class)
private object LimitedCommands : MediaSession.Callback {
    private val allowed = Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_PREPARE,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_SEEK_BACK,
        Player.COMMAND_SEEK_FORWARD,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA,
        Player.COMMAND_GET_AUDIO_ATTRIBUTES,
    ).build()

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
        MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailablePlayerCommands(allowed).build()
}

/** Artwork through Coil, as every other image (CLAUDE.md), and only TMDB URLs built by [TmdbImages]. */
@OptIn(UnstableApi::class)
private class CoilBitmapLoader(private val context: Context, private val scope: CoroutineScope) : BitmapLoader {
    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        BitmapFactory.decodeByteArray(data, 0, data.size)?.let { Futures.immediateFuture(it) }
            ?: Futures.immediateFailedFuture(IllegalArgumentException("not an image"))

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        if (!uri.toString().startsWith(TMDB_IMAGES)) return Futures.immediateFailedFuture(IllegalArgumentException("not a TMDB image"))
        val result = SettableFuture.create<Bitmap>()
        scope.launch {
            // Software bitmap: the session hands it to other processes.
            val request = coil3.request.ImageRequest.Builder(context).data(uri.toString())
                .size(ARTWORK_PX, ARTWORK_PX).allowHardware(false).build()
            val image = (coil3.SingletonImageLoader.get(context).execute(request) as? coil3.request.SuccessResult)?.image
            if (image != null) result.set(image.toBitmap()) else result.setException(IllegalStateException("artwork not loaded"))
        }.invokeOnCompletion { if (it != null) result.setException(it) }
        return result
    }

    private companion object {
        const val TMDB_IMAGES = "https://image.tmdb.org/t/p/"
        const val ARTWORK_PX = 512
    }
}
