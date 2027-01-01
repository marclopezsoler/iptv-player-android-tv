package xyz.marclopez.stream.source

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64

fun JsonObject.text(vararg names: String): String? {
    for (n in names) (this[n] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.let { return it }
    return null
}
fun JsonObject.int(name: String): Int? = text(name)?.toDoubleOrNull()?.toInt()
fun JsonObject.long(name: String): Long? = text(name)?.toDoubleOrNull()?.toLong()
fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject
/** Panels send a list, a keyed object, or an empty value for the same field. */
fun JsonElement?.objects(): List<JsonObject> = when (this) {
    is JsonArray -> flatMap { if (it is JsonArray) it.objects() else listOfNotNull(it as? JsonObject) }
    is JsonObject -> values.flatMap { if (it is JsonArray) it.objects() else listOfNotNull(it as? JsonObject) }
    else -> emptyList()
}

/** Parts of an address that let whoever reads them in. */
private val LOGIN = setOf("password", "pass", "token")

/** Whether going from [from] to [to] would send a login that was encrypted in the open. A provider may send the video itself from anywhere. */
internal fun exposes(from: HttpUrl, to: HttpUrl) = from.isHttps && !to.isHttps && (from.password.isNotEmpty() ||
    from.queryParameterNames.any { n -> n.lowercase() in LOGIN && from.queryParameterValues(n).any { v -> !v.isNullOrEmpty() && (v in to.queryParameterNames.flatMap(to::queryParameterValues) || v in to.pathSegments) } })

private val keepEncrypted = Interceptor { chain ->
    val r = chain.proceed(chain.request())
    val to = r.header("Location")?.takeIf { r.isRedirect }?.let(chain.request().url::resolve)
    if (to != null && exposes(chain.request().url, to)) { r.close(); throw IOException("would send the login in the open") }
    r
}

/** Runs a request and turns every failure into a [SourceException] without addresses in it. */
suspend fun <T> OkHttpClient.fetch(url: String, most: Long = Guarded.LIST, block: suspend (InputStream) -> T): T = withContext(Dispatchers.IO) {
    val request = try { Request.Builder().url(url).build() } catch (_: IllegalArgumentException) { throw SourceException(Problem.UNREACHABLE) }
    try {
        newBuilder().addNetworkInterceptor(keepEncrypted).build().newCall(request).execute().use { r ->
            when {
                r.code == 401 || r.code == 403 -> throw SourceException(Problem.REJECTED, "http ${r.code}")
                !r.isSuccessful -> throw SourceException(Problem.UNAVAILABLE, "http ${r.code}")
            }
            block(Guarded(r.body.byteStream(), most))
        }
    } catch (e: IOException) {
        throw SourceException(Problem.UNREACHABLE, e.javaClass.simpleName)
    } catch (e: SerializationException) {
        throw SourceException(Problem.BAD_DATA)
    }
}

@OptIn(ExperimentalSerializationApi::class)
class XtreamClient(private val base: String, private val user: String, private val pass: String, private val http: OkHttpClient) {
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    /** There is none when the device could not read its key. Then the login is asked for again. */
    private fun page(name: String) = "$base/$name".toHttpUrlOrNull() ?: throw SourceException(Problem.REJECTED)

    private fun api(action: String?, vararg extra: Pair<String, String>): String =
        page("player_api.php").newBuilder().apply {
            addQueryParameter("username", user)
            addQueryParameter("password", pass)
            action?.let { addQueryParameter("action", it) }
            extra.forEach { addQueryParameter(it.first, it.second) }
        }.build().toString()

    val guideUrl: String
        get() = page("xmltv.php").newBuilder()
            .addQueryParameter("username", user).addQueryParameter("password", pass).build().toString()

    private suspend fun element(url: String): JsonElement = http.fetch(url, Guarded.PAGE) { s ->
        val body = s.reader().readText().trim().removePrefix("\uFEFF")
        if (body.isEmpty()) JsonNull else json.parseToJsonElement(body)
    }

    /** Streams a list so that large catalogues never sit in memory. */
    private suspend fun each(url: String, onItem: suspend (JsonObject) -> Unit) = http.fetch(url) { raw ->
        val s = BufferedInputStream(raw, 64 * 1024)
        when (firstChar(s)) {
            '[' -> {
                val job = currentCoroutineContext()
                for (e in json.decodeToSequence(s, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED)) {
                    job.ensureActive()
                    (e as? JsonObject)?.let { onItem(it) }
                }
            }
            '{' -> {
                val o = json.decodeFromStream(JsonElement.serializer(), s) as JsonObject
                if (o.containsKey("user_info")) throw SourceException(Problem.REJECTED)
                o.objects().forEach { onItem(it) }
            }
            null -> Unit
            else -> throw SourceException(Problem.BAD_DATA)
        }
    }

    private fun firstChar(s: BufferedInputStream): Char? {
        while (true) {
            s.mark(1)
            val c = s.read()
            if (c < 0) return null
            if (c > ' '.code && c !in setOf(0xEF, 0xBB, 0xBF)) { s.reset(); return c.toChar() }
        }
    }

    suspend fun login(): AccountInfo {
        val o = element(api(null)) as? JsonObject ?: throw SourceException(Problem.BAD_DATA)
        val u = o.obj("user_info") ?: throw SourceException(Problem.BAD_DATA)
        if (u.int("auth") == 0) throw SourceException(Problem.REJECTED)
        val expires = u.long("exp_date")?.times(1000)
        when (u.text("status")?.lowercase()) {
            "expired" -> throw SourceException(Problem.EXPIRED)
            "banned", "disabled" -> throw SourceException(Problem.REJECTED)
        }
        return AccountInfo(expires, u.int("max_connections"), o.obj("server_info")?.text("timezone"), o.obj("server_info")?.int("https_port")?.takeIf { it in 1..65535 })
    }

    /** Connections in use and allowed; no number when the provider sets no limit. */
    suspend fun connections(): Pair<Int, Int?> {
        val u = (element(api(null)) as? JsonObject)?.obj("user_info") ?: return 0 to null
        return (u.int("active_cons") ?: 0) to u.int("max_connections")?.takeIf { it > 0 }
    }

    /** True when every connection the account allows is taken. */
    suspend fun full(): Boolean = connections().let { (used, most) -> most != null && used >= most }

    suspend fun categories(kind: Kind): List<RemoteCategory> {
        val out = mutableListOf<RemoteCategory>()
        each(api(when (kind) { Kind.LIVE -> "get_live_categories"; Kind.MOVIE -> "get_vod_categories"; Kind.SERIES -> "get_series_categories" })) { o ->
            val id = o.text("category_id") ?: return@each
            out += RemoteCategory(kind, id, o.text("category_name") ?: id)
        }
        return out
    }

    suspend fun items(kind: Kind, onItem: suspend (RemoteItem) -> Unit) {
        var position = 0
        each(api(when (kind) { Kind.LIVE -> "get_live_streams"; Kind.MOVIE -> "get_vod_streams"; Kind.SERIES -> "get_series" })) { o ->
            val key = o.text(if (kind == Kind.SERIES) "series_id" else "stream_id") ?: return@each
            onItem(
                RemoteItem(
                    kind = kind,
                    key = key,
                    rawTitle = o.text("name", "title") ?: "",
                    categoryId = o.text("category_id") ?: ((o["category_ids"] as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.contentOrNull ?: "",
                    position = position++,
                    poster = o.text("stream_icon", "cover")?.takeIf { it.startsWith("http") },
                    rating = o.text("rating")?.toDoubleOrNull()?.takeIf { it > 0 },
                    added = o.long(if (kind == Kind.SERIES) "last_modified" else "added") ?: 0,
                    year = (o.text("year") ?: o.text("releaseDate", "release_date"))?.take(4)?.toIntOrNull()?.takeIf { it > 1880 },
                    ext = o.text("container_extension"),
                    epgId = o.text("epg_channel_id"),
                    archiveDays = if (o.int("tv_archive") == 1) (o.int("tv_archive_duration") ?: 1).coerceAtLeast(1) else 0,
                    adult = o.int("is_adult") == 1,
                    plot = o.text("plot"),
                    number = if (kind == Kind.LIVE) o.int("num")?.takeIf { it > 0 } else null,
                ),
            )
        }
    }

    private fun detail(info: JsonObject?, extra: JsonObject?): RemoteDetail {
        val i = info ?: JsonObject(emptyMap())
        val backdrop = when (val b = i["backdrop_path"]) {
            is JsonArray -> b.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> b.contentOrNull
            else -> null
        }
        return RemoteDetail(
            plot = i.text("plot", "description"),
            cast = i.text("cast", "actors"),
            director = i.text("director"),
            genre = i.text("genre"),
            durationSecs = i.int("duration_secs") ?: ((i.int("episode_run_time") ?: 0) * 60),
            backdrop = backdrop?.takeIf { it.startsWith("http") },
            poster = i.text("movie_image", "cover_big", "cover")?.takeIf { it.startsWith("http") },
            rating = i.text("rating")?.toDoubleOrNull()?.takeIf { it > 0 },
            year = (i.text("releasedate", "releaseDate", "release_date") ?: extra?.text("year"))?.take(4)?.toIntOrNull(),
            trailer = trailerId(i.text("youtube_trailer", "trailer")),
        )
    }

    suspend fun movie(id: String): RemoteDetail {
        val o = element(api("get_vod_info", "vod_id" to id)) as? JsonObject
        return detail(o?.obj("info"), o?.obj("movie_data"))
    }

    suspend fun series(id: String): Pair<RemoteDetail, List<RemoteEpisode>> {
        val o = element(api("get_series_info", "series_id" to id)) as? JsonObject
        val episodes = o?.get("episodes").objects().mapNotNull { e ->
            val info = e.obj("info")
            RemoteEpisode(
                seriesKey = id,
                key = e.text("id") ?: return@mapNotNull null,
                season = e.int("season") ?: 1,
                number = e.int("episode_num") ?: 0,
                title = e.text("title") ?: "",
                plot = info?.text("plot"),
                image = info?.text("movie_image", "cover_big")?.takeIf { it.startsWith("http") },
                durationSecs = info?.int("duration_secs") ?: 0,
                ext = e.text("container_extension"),
            )
        }
        return detail(o?.obj("info"), null) to episodes
    }

    private suspend fun programmes(url: String, channel: String): List<RemoteProgramme> =
        (element(url) as? JsonObject)?.get("epg_listings").objects().mapNotNull { o ->
            val start = o.long("start_timestamp") ?: return@mapNotNull null
            val stop = o.long("stop_timestamp") ?: return@mapNotNull null
            RemoteProgramme(channel, start * 1000, stop * 1000, decode(o.text("title")).ifBlank { return@mapNotNull null }, decode(o.text("description")).ifBlank { null })
        }

    suspend fun nowNext(id: String, channel: String) = programmes(api("get_short_epg", "stream_id" to id, "limit" to "6"), channel)
    suspend fun wholeGuide(id: String, channel: String) = programmes(api("get_simple_data_table", "stream_id" to id), channel)

    private fun decode(s: String?): String {
        if (s.isNullOrEmpty()) return ""
        return try { String(Base64.getMimeDecoder().decode(s)).trim() } catch (_: IllegalArgumentException) { s }
    }

    private val u = encodePath(user)
    private val p = encodePath(pass)
    fun liveUrl(id: String, format: String) = "$base/live/$u/$p/$id.$format"
    fun movieUrl(id: String, ext: String?) = "$base/movie/$u/$p/$id.${ext ?: "mp4"}"
    fun episodeUrl(id: String, ext: String?) = "$base/series/$u/$p/$id.${ext ?: "mp4"}"
    fun catchUpUrl(id: String, start: Long, stop: Long, timezone: String?): String {
        val zone = try { ZoneId.of(timezone ?: "UTC") } catch (_: Exception) { ZoneOffset.UTC }
        val at = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm").withZone(zone).format(Instant.ofEpochMilli(start))
        val minutes = ((stop - start) / 60_000).coerceAtLeast(1) + 5
        return "$base/timeshift/$u/$p/$minutes/$at/$id.ts"
    }

    companion object {
        /** Providers send the bare name or a whole address. Anything else is dropped, since it ends up in another app. */
        internal fun trailerId(raw: String?) = raw?.trim()?.let { Regex("(?:^|v=|/)([A-Za-z0-9_-]{11})(?:$|[?&#])").find(it)?.groupValues?.get(1) }
    }
}
