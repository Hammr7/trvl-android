package com.trvl.app.catalog

/** As the catalog stores `media_type`. */
enum class MediaType(val db: String) {
    MOVIE("movie"),
    SERIES("series"),
    ;

    companion object {
        fun of(db: String) = if (db == SERIES.db) SERIES else MOVIE
    }
}

/** A link's resolution class. The catalog writes `4K`, `1080p`, `720p`, `HD`, `SD` or nothing. */
enum class Quality(val rank: Int) {
    UNKNOWN(0),
    SD(1),
    HD(2),
    FHD(3),
    UHD(4),
    ;

    companion object {
        /**
         * The catalog's quality text is not always a bare "1080p": it may be "1080p WEB-DL", "2160p HDR", "FullHD"…
         * Matched by the resolution it names, highest first ("uhd" before "hd").
         */
        fun of(text: String): Quality {
            val t = text.lowercase()
            return when {
                "2160" in t || "4k" in t || "uhd" in t -> UHD
                "1080" in t || "fullhd" in t || "full hd" in t || "fhd" in t -> FHD
                "720" in t || Regex("\\bhd\\b").containsMatchIn(t) -> HD
                "576" in t || "480" in t || "360" in t || Regex("\\bsd\\b").containsMatchIn(t) -> SD
                else -> UNKNOWN
            }
        }

        fun ofRank(rank: Int): Quality = entries.firstOrNull { it.rank == rank } ?: UNKNOWN

        /** SQL that maps a link's `quality` column to [rank] (keep in step with [of]). */
        fun rankSql(column: String): String {
            val c = "(' ' || lower($column) || ' ')"
            return "CASE WHEN $c LIKE '%2160%' OR $c LIKE '%4k%' OR $c LIKE '%uhd%' THEN 4 " +
                "WHEN $c LIKE '%1080%' OR $c LIKE '%fullhd%' OR $c LIKE '%full hd%' OR $c LIKE '%fhd%' THEN 3 " +
                "WHEN $c LIKE '%720%' OR $c GLOB '*[^a-z]hd[^a-z]*' THEN 2 " +
                "WHEN $c LIKE '%576%' OR $c LIKE '%480%' OR $c LIKE '%360%' OR $c GLOB '*[^a-z]sd[^a-z]*' THEN 1 ELSE 0 END"
        }
    }
}

/** What a poster card shows. Paths are TMDB image paths; see [TmdbImages]. */
data class TitleCard(
    val titleId: Long,
    val tmdbId: Long,
    val type: MediaType,
    val title: String,
    val year: Int?,
    val posterPath: String?,
    val backdropPath: String?,
    /** 0–10, null when the catalog has none. */
    val rating: Double?,
    /** Best quality among its files. */
    val best: Quality,
    val hasHdr: Boolean,
)

data class SeasonInfo(val number: Int, val name: String, val posterPath: String?, val episodeCount: Int, val airDate: String?)

data class TitleDetail(
    val card: TitleCard,
    val originalTitle: String,
    val overview: String,
    val releaseDate: String?,
    val durationSec: Int?,
    val genres: List<String>,
    val category: String,
    /** Raw collection name (`"TRON - Colección"`); see [CollectionInfo.displayName]. */
    val collection: String?,
    val imdbId: String?,
    /** Series only: seasons that have at least one file, with the catalog's names and posters where it has them. */
    val seasons: List<SeasonInfo>,
    /** ISO 639-1, from TMDB; null without the user's key. */
    val originalLanguage: String? = null,
)

data class CollectionInfo(val name: String, val count: Int, val posterPath: String?) {
    /** The catalog appends " - Colección" to every name. */
    val displayName: String get() = displayName(name)

    companion object {
        fun displayName(name: String) = name.removeSuffix(" - Colección").removeSuffix(" - Collection").trim()
    }
}

/** One playable file. */
data class Source(
    val linkId: Long,
    /** `nebula://…`, a magnet or a URL. */
    val uri: String,
    val quality: Quality,
    val hdr: Boolean,
    val remux: Boolean,
    /** ISO 639-1 codes, in file order. Empty when the catalog does not say. */
    val languages: List<String>,
    /** Audio codecs as shown to people ("DD+ Atmos", "DTS-HD MA"), in file order, at most 3. */
    val audioCodecs: List<String>,
    val atmos: Boolean,
    val sizeBytes: Long,
    /** Channels of the first audio track, when the catalog's ffprobe data has it. */
    val channels: Int? = null,
    /** "hevc", "h264", "av1"… when known. */
    val videoCodec: String? = null,
    /** Frames per second as the catalog has it (not checked), when known. */
    val fps: Double? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** "HDR10", "HLG", "DV 8": read from the file itself ([com.trvl.app.player.FileFacts]), as are the next three. */
    val hdrFormat: String? = null,
    val subtitles: List<String> = emptyList(),
    val audioTracks: List<AudioTrack> = emptyList(),
    /** False once the file was read and this device can't decode its video. */
    val playable: Boolean = true,
)

/** One audio track: its ISO 639-1 language (null when the file doesn't say) and its name, "DD+ 5.1". */
data class AudioTrack(val language: String?, val name: String)

/** What can be heard in each language, both in file order. */
fun List<AudioTrack>.byLanguage(): Map<String?, List<String>> = groupBy({ it.language }, { it.name }).mapValues { it.value.distinct() }

data class Episode(val season: Int, val episode: Int, val sources: List<Source>)

/** Posters and backdrops are TMDB paths; their public image CDN needs no API key. */
object TmdbImages {
    private const val BASE = "https://image.tmdb.org/t/p/"
    private val PATH = Regex("/[A-Za-z0-9_-]{1,100}\\.(jpg|jpeg|png|webp)")

    fun poster(path: String?) = url(path, "w342")
    fun posterLarge(path: String?) = url(path, "w500")
    fun backdrop(path: String?) = url(path, "w1280")

    /** Null unless [path] is a plain TMDB image path (catalog input is not trusted to build URLs). */
    private fun url(path: String?, size: String): String? = path?.trim()?.takeIf { PATH.matches(it) }?.let { BASE + size + it }
}
