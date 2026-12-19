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
        fun of(text: String): Quality = when (text.trim().lowercase()) {
            "4k", "2160p", "uhd" -> UHD
            "1080p", "1080i" -> FHD
            "720p", "hd" -> HD
            "sd", "576p", "480p", "360p" -> SD
            else -> UNKNOWN
        }

        fun ofRank(rank: Int): Quality = entries.firstOrNull { it.rank == rank } ?: UNKNOWN

        /** SQL that maps a link's `quality` column to [rank] (keep in step with [of]). */
        fun rankSql(column: String) =
            "CASE lower(trim($column)) WHEN '4k' THEN 4 WHEN '2160p' THEN 4 WHEN 'uhd' THEN 4 WHEN '1080p' THEN 3 WHEN '1080i' THEN 3 " +
                "WHEN '720p' THEN 2 WHEN 'hd' THEN 2 WHEN 'sd' THEN 1 WHEN '576p' THEN 1 WHEN '480p' THEN 1 WHEN '360p' THEN 1 ELSE 0 END"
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
    val season: Int? = null,
    val episode: Int? = null,
)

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
