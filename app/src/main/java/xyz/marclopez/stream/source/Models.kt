package xyz.marclopez.stream.source

enum class Kind { LIVE, MOVIE, SERIES }

data class RemoteCategory(val kind: Kind, val id: String, val name: String)

data class RemoteItem(
    val kind: Kind,
    val key: String,
    val rawTitle: String,
    val categoryId: String,
    val position: Int,
    val poster: String? = null,
    val rating: Double? = null,
    val added: Long = 0,
    val year: Int? = null,
    val ext: String? = null,
    /** Only for playlists: address with credentials replaced by placeholders. */
    val url: String? = null,
    val epgId: String? = null,
    val archiveDays: Int = 0,
    val adult: Boolean = false,
    val plot: String? = null,
    /** What the provider calls a channel by, to be typed on the remote. */
    val number: Int? = null,
)

data class RemoteEpisode(
    val seriesKey: String,
    val key: String,
    val season: Int,
    val number: Int,
    val title: String,
    val plot: String? = null,
    val image: String? = null,
    val durationSecs: Int = 0,
    val ext: String? = null,
    val url: String? = null,
)

data class RemoteDetail(
    val plot: String?,
    val cast: String?,
    val director: String?,
    val genre: String?,
    val durationSecs: Int,
    val backdrop: String?,
    val poster: String?,
    val rating: Double?,
    val year: Int?,
    val trailer: String? = null,
)

data class RemoteProgramme(val channel: String, val start: Long, val stop: Long, val title: String, val desc: String?)

data class AccountInfo(val expiresAt: Long?, val maxConnections: Int?, val timezone: String?, val securePort: Int? = null)

/** Receives a catalogue while it downloads, so it is never held in memory. */
interface CatalogSink {
    suspend fun category(c: RemoteCategory)
    suspend fun item(i: RemoteItem)
    suspend fun episode(e: RemoteEpisode)
}

enum class Problem { UNREACHABLE, REJECTED, EXPIRED, TOO_MANY, UNAVAILABLE, UNSUPPORTED, BAD_DATA, EMPTY, /** No room on this device. */ FULL, /** A recording on this device needs the only connection. */ RECORDING }

/** Deliberately carries no address: messages may be shown or logged. */
class SourceException(val problem: Problem, detail: String = "") : Exception("$problem $detail".trim())
