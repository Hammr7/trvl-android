package com.trvl.app.player

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.trvl.app.catalog.AudioTrack
import com.trvl.app.catalog.Quality
import com.trvl.app.catalog.Source
import com.trvl.app.catalog.SourceInfo
import com.trvl.app.data.Playback
import com.trvl.app.nebula.ResolvedLink
import com.trvl.app.reborn.matchingVideos
import com.trvl.app.usenet.UsenetDataSource
import com.trvl.app.usenet.UsenetStream
import com.trvl.app.usenet.usenetBudget
import java.io.IOException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/** What a file's own header says, where the catalogs say little or nothing. */
data class FileFacts(
    val quality: Quality,
    /** "HDR10", "HLG", "DV 8"; null for SDR. */
    val hdr: String?,
    /** Codec and channels, in file order: "DTS 5.1", "TrueHD 7.1". */
    val audio: List<String>,
    val languages: List<String>,
    val subtitles: List<String>,
    val playable: Boolean,
    /** Null in facts stored before 0.3.0, which didn't say which language each format was in: read once more. */
    val tracks: List<AudioTrack>?,
) {
    /** [s] with the header's word over the catalog's; what the header leaves unsaid stays. */
    fun applyTo(s: Source) = s.copy(
        quality = quality.takeIf { it != Quality.UNKNOWN } ?: s.quality, hdr = hdr != null, hdrFormat = hdr,
        audioCodecs = audio.ifEmpty { s.audioCodecs }, languages = languages.ifEmpty { s.languages },
        atmos = s.atmos || audio.any { "Atmos" in it }, subtitles = subtitles, playable = playable, audioTracks = tracks.orEmpty(),
    )

    internal fun toJson() = JSONObject().put("quality", quality.name).putOpt("hdr", hdr).put("audio", JSONArray(audio))
        .put("languages", JSONArray(languages)).put("subtitles", JSONArray(subtitles)).put("playable", playable)
        .putOpt("tracks", tracks?.let { list -> JSONArray(list.map { JSONObject().putOpt("language", it.language).put("name", it.name) }) })

    companion object {
        internal fun parse(o: JSONObject): FileFacts {
            fun list(key: String) = o.getJSONArray(key).let { a -> List(a.length()) { a.getString(it) } }
            return FileFacts(
                Quality.valueOf(o.getString("quality")), o.optString("hdr").ifEmpty { null },
                list("audio"), list("languages"), list("subtitles"), o.getBoolean("playable"),
                o.optJSONArray("tracks")?.let { a ->
                    List(a.length()) { i -> a.getJSONObject(i).let { AudioTrack(it.optString("language").ifEmpty { null }, it.getString("name")) } }
                },
            )
        }
    }
}

/** Every file read so far, kept on the device for good: a file never changes, so none is read twice. */
object FileFactsStore {
    private lateinit var prefs: SharedPreferences
    private val known = mutableStateMapOf<String, FileFacts>()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("file_facts", Context.MODE_PRIVATE)
        for ((uri, json) in prefs.all) runCatching { known[uri] = FileFacts.parse(JSONObject(json as String)) }
    }

    fun has(s: Source) = known[s.uri]?.tracks != null

    /** The file as the catalog describes it, corrected by its own header if it was read. Observable from Compose. */
    fun apply(s: Source): Source = known[s.uri]?.applyTo(s) ?: s

    internal fun put(uri: String, facts: FileFacts) {
        prefs.edit { putString(uri, facts.toJson().toString()) }
        known[uri] = facts
    }

    /** One at a time: each opens the file with every connection it may use. */
    private val turn = Mutex()

    /** Opens the file like the player would, only as far as its track list. Throws when it can't be read. Main thread. */
    suspend fun read(context: Context, s: Source) = turn.withLock {
        if (has(s)) return@withLock
        withTimeout(READ_TIMEOUT_MS) {
            var stream: UsenetStream? = null
            try {
                val link = runInterruptible(Dispatchers.IO) {
                    if (!s.uri.startsWith("reborn:")) return@runInterruptible Playback.resolveCached(s.uri)
                    val api = Playback.secrets.reborn() ?: throw IOException("Catalog disabled")
                    val file = matchingVideos(api.videos(context.cacheDir, s.uri.removePrefix("reborn:")), s.season, s.episode)
                        .firstOrNull() ?: throw IOException("No video")
                    val opened = UsenetStream(file, Playback.secrets.usenetAccounts, usenetBudget(context), Playback.secrets.usenetLimit)
                    stream = opened
                    opened.start()
                    ResolvedLink("usenet:video", file.filename, usenet = opened)
                }
                put(s.uri, facts(tracks(context.applicationContext, link)))
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { stream?.close() }
            }
        }
    }

    private const val READ_TIMEOUT_MS = 60_000L
}

@OptIn(UnstableApi::class)
private suspend fun tracks(context: Context, link: ResolvedLink): Tracks {
    val source = link.usenet?.let { UsenetDataSource.Factory(it) } ?: ParallelHttpDataSource.Factory(videoHttpFactory())
    val player = ExoPlayer.Builder(context, TrvlRenderersFactory(context, null)).build()
    try {
        // Nothing is decoded: with every type off, the player still lists the tracks and whether it could play them.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        return suspendCancellableCoroutine { done ->
            player.addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    if (!tracks.isEmpty && done.isActive) done.resumeWith(Result.success(tracks))
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (done.isActive) done.resumeWithException(error)
                }
            })
            player.setMediaSource(ProgressiveMediaSource.Factory(source).createMediaSource(MediaItem.fromUri(link.url)))
            player.prepare()
        }
    } finally {
        player.release()
    }
}

@OptIn(UnstableApi::class)
private fun facts(tracks: Tracks): FileFacts {
    fun formats(type: Int) = tracks.groups.filter { it.type == type }.flatMap { g -> (0 until g.length).map { g.getTrackFormat(it) to g.isTrackSupported(it) } }
    val (video, supported) = formats(C.TRACK_TYPE_VIDEO).firstOrNull() ?: throw IOException("No video track")
    val audio = formats(C.TRACK_TYPE_AUDIO).map { it.first }
    val dolbyVision = DvCodec.parse(video.codecs)
    return FileFacts(
        quality = qualityOf(video.width, video.height),
        hdr = when {
            dolbyVision != null -> "DV ${dolbyVision.profile}"
            video.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
            video.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
            else -> null
        },
        audio = audio.map { audioName(it.sampleMimeType, it.channelCount) }.distinct(),
        languages = languages(audio),
        subtitles = languages(formats(C.TRACK_TYPE_TEXT).map { it.first }),
        // Dolby Vision may still play converted or as its HDR10 base, and MPV takes what is small enough for the CPU.
        playable = supported || dolbyVision != null || (mpvAvailable && softwareDecodable(video.width, video.height)),
        tracks = audio.map { AudioTrack(languages(listOf(it)).firstOrNull(), audioName(it.sampleMimeType, it.channelCount)) },
    )
}

private fun languages(formats: List<Format>) = formats.mapNotNull { SourceInfo.trackLanguage(it.language, it.label) }.distinct()

/** By width first: a 2.40:1 film in 4K is only 1600 lines tall. */
internal fun qualityOf(width: Int, height: Int): Quality = when {
    width <= 0 || height <= 0 -> Quality.UNKNOWN
    width > 2600 || height > 1440 -> Quality.UHD
    width > 1300 || height > 800 -> Quality.FHD
    width > 1000 || height > 600 -> Quality.HD
    else -> Quality.SD
}

/** The names the catalog uses, plus the channels: "DD+ Atmos 5.1". */
@OptIn(UnstableApi::class)
internal fun audioName(mime: String?, channels: Int): String {
    val codec = when (mime) {
        MimeTypes.AUDIO_AC3 -> "DD"
        MimeTypes.AUDIO_E_AC3 -> "DD+"
        MimeTypes.AUDIO_E_AC3_JOC -> "DD+ Atmos"
        MimeTypes.AUDIO_TRUEHD -> "TrueHD"
        MimeTypes.AUDIO_DTS -> "DTS"
        MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS-HD"
        MimeTypes.AUDIO_DTS_X -> "DTS:X"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_RAW -> "PCM"
        else -> mime?.substringAfter('/')?.uppercase() ?: "?"
    }
    val layout = when (channels) { 1 -> "1.0"; 2 -> "2.0"; 6 -> "5.1"; 7 -> "6.1"; 8 -> "7.1"; else -> null }
    return listOfNotNull(codec, layout).joinToString(" ")
}
