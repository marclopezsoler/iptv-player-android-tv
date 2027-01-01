package xyz.marclopez.stream.catalog

import xyz.marclopez.stream.player.fileUri
import java.util.concurrent.TimeUnit
import androidx.sqlite.db.SimpleSQLiteQuery
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

enum class Sort(val sql: String) {
    ADDED("i.added DESC, i.position"), TITLE("i.searchText"), YEAR("i.year DESC, i.searchText"), RATING("i.rating DESC, i.searchText")
}

data class RefreshState(val busy: Set<Kind> = emptySet(), val problems: Map<Kind, Problem> = emptyMap(), val version: Int = 0)

data class Continue(val item: Item, val progress: Progress)

data class SearchResults(val movies: List<Item> = emptyList(), val series: List<Item> = emptyList(), val channels: List<Item> = emptyList(), val airing: List<OnAir> = emptyList(), val coming: List<OnAir> = emptyList()) {
    val isEmpty get() = movies.isEmpty() && series.isEmpty() && channels.isEmpty() && airing.isEmpty() && coming.isEmpty()

    /** What was most likely meant: the title closest to the words typed. */
    fun best(text: String): Item? {
        val plain = TitleCleaner.normalise(text)
        return listOfNotNull(movies.firstOrNull(), series.firstOrNull(), channels.firstOrNull()).minByOrNull {
            val t = TitleCleaner.normalise(it.title)
            if (t == plain) 0 else if (t.startsWith("$plain ")) 1 else if (t.startsWith(plain)) 2 else 3
        }
    }
}

/** What the player needs for one stream. */
data class Playable(val urls: List<Pair<String, String?>>, val title: String, val subtitle: String?, val subtitles: List<Sub> = emptyList())
/** Subtitles in a file of their own. */
data class Sub(val uri: String, val language: String?, val mime: String, val label: String? = null)

private const val HOUR = 3_600_000L
/** How far ahead programmes can be searched. */
private const val AHEAD = 72 * HOUR

data class OnAir(val channel: Item, val programme: Programme, val genre: Genre)

/** A category to look around in, with a picture of something from it. */
data class Corner(val category: Category, val poster: String?)

sealed interface Refusal {
    data class Limit(val most: Int) : Refusal
    data object Busy : Refusal
}

private const val SITTING = 30 * 60_000L

fun listName(typed: String): String? = typed.replace(Regex("\\s+"), " ").trim().take(40).trim().ifEmpty { null }

/** A programme to be told about shortly before it starts. [profile] is one viewer's, see [own]. */
@androidx.room.Entity(primaryKeys = ["profile", "channel", "start"])
@kotlinx.serialization.Serializable
data class Reminder(val profile: Long, val channel: String, val name: String, val title: String, val start: Long) {
    /** What devices call it among themselves. */
    val key get() = "$start|$channel"
}

/** How long after its start a programme is still announced, when Android was late. */
const val LATE = 10 * 60_000L

/** Where a programme went, by a [fresh] guide of its channel. Null if it stayed, or if that cannot be told for sure. */
fun movedTo(r: Reminder, fresh: List<Programme>, now: Long): Long? {
    if (fresh.any { it.start == r.start && it.title == r.title }) return null
    // A guide that does not reach that far says nothing about it.
    if (fresh.none { it.start <= r.start && it.stop > r.start }) return null
    return fresh.filter { it.title == r.title && it.start in r.start - 3 * HOUR..r.start + 3 * HOUR }.map { it.start }.distinct().singleOrNull()?.takeIf { it > now - LATE }
}

private fun newPlaceId() = ByteArray(16).also(java.security.SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

class Repository(
    val dao: CatalogDao,
    private val http: OkHttpClient,
    private val secrets: Secrets,
    private val files: File,
    private val free: FreeSource = FreeSource(),
    private val stores: Stores = Stores { _, _, _ -> throw SourceException(Problem.UNSUPPORTED) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val locks = ConcurrentHashMap<Long, Mutex>()
    private val _refresh = MutableStateFlow(RefreshState())
    val refresh: StateFlow<RefreshState> = _refresh

    private fun client(p: Profile, c: Credentials = secrets.open(p.secret)) = XtreamClient(p.base, c.username, c.password, http)
    fun credentials(p: Profile) = secrets.open(p.secret)
    private fun playlistFile(id: Long) = File(files, "playlist-$id.m3u")

    // ---- Viewers

    /** There is always one, the main one, who comes first. Without a name until given one. */
    val viewers: Flow<List<Viewer>> = dao.viewersFlow().map { it.ifEmpty { listOf(Viewer(0, "")) } }.distinctUntilChanged()
    private val watching = viewers.map { l -> l.minWithOrNull(compareByDescending<Viewer> { it.lastUsed }.thenBy { it.id })?.id ?: 0 }.distinctUntilChanged()
    /** Whether there was room, and nobody else of that name. */
    suspend fun addViewer(name: String): Boolean = (dao.admit(listName(name) ?: return false, clock()) != null).also { if (it) onChange() }
    suspend fun renameViewer(id: Long, name: String): Boolean = dao.renameViewer(id, listName(name) ?: return false).also { if (it) onChange() }
    /** For another device, see [xyz.marclopez.stream.share.People]. */
    val people = object : xyz.marclopez.stream.share.People {
        override suspend fun all() = viewers.first()
        override suspend fun add(name: String, kids: Boolean): Long? {
            val n = listName(name) ?: return null
            // Somebody who is here already stays as they are.
            return dao.viewers().find { nameKey(it.name) == nameKey(n) }?.id ?: dao.admit(n, clock())?.also { if (kids) dao.setKids(it, true) }
        }
    }
    /** What was decided with a paired device about who is who. Null while nothing was. */
    var links: (peer: String) -> Map<Long, String>? = { null }
    suspend fun useViewer(id: Long) = dao.switchTo(id, clock())
    /** With all that is theirs, on this device only. */
    suspend fun deleteViewer(id: Long): Boolean = dao.deleteViewer(id)

    // ---- Profiles

    /** Those of whoever is watching, the one in use first. */
    fun profiles(): Flow<List<Profile>> = combine(everyProfile(), dao.givenFlow().distinctUntilChanged()) { l, given -> l.filter { it.isFor(it.viewer, given) } }
    /** Opened off the main thread, and only when something about a profile changed. */
    fun everyProfile(): Flow<List<Profile>> = combine(
        dao.profileRows().distinctUntilChanged().map { l -> l.map { it.open(secrets).let { p -> p.copy(empty = lacking(p)) } } },
        dao.usedFlow().distinctUntilChanged(), dao.deniedFlow().distinctUntilChanged(), watching, viewers,
    ) { l, used, denied, v, all ->
        val at = used.filter { it.viewer == v }.associate { it.profileId to it.at }
        val off = if (all.any { it.id == v && it.kids }) emptySet() else denied.filter { it.viewer == v }.mapTo(HashSet()) { it.profileId to it.kind }
        // Sorted again for whoever is watching; those they never chose keep their order.
        l.sortedByDescending { at[it.id] ?: 0 }.map { p -> p.copy(viewer = v, limited = off.isNotEmpty(), empty = p.empty + off.filter { it.first == p.id && it.second !in p.empty && !dao.anyLeft(v, p.id, it.second) }.map { it.second }) }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)
    /** A section counts as empty only once it has been loaded: one that failed may well have something. */
    private suspend fun lacking(p: Profile): Set<Kind> =
        listOf(Kind.MOVIE to p.moviesAt, Kind.SERIES to p.seriesAt, Kind.LIVE to p.liveAt).filter { (k, at) -> at > 0 && !dao.holds(p.id, k) }.mapTo(HashSet()) { it.first }
    suspend fun profile(id: Long): Profile? = dao.profileRow(id)?.open(secrets)?.copy(viewer = dao.viewer())

    suspend fun addXtream(name: String, server: String, user: String, pass: String, editing: Profile? = null): Profile {
        val (url, c, account) = secureFirst(server) { address, http ->
            val url = ServerUrl.parse(address) ?: throw SourceException(Problem.UNREACHABLE)
            val c = Credentials(user.trim().ifEmpty { url.username.orEmpty() }, pass.ifEmpty { url.password.orEmpty() })
            Triple(url, c, XtreamClient(url.base, c.username, c.password, http).login())
        }
        return save(
            (editing ?: Profile(name = "", login = Login.XTREAM, base = "", secret = "")).copy(
                name = name.trim().ifEmpty { c.username }, login = Login.XTREAM, base = url.base, secret = secrets.seal(c),
                expiresAt = account.expiresAt, maxConnections = account.maxConnections, timezone = account.timezone,
            ),
        )
    }

    /** Without http:// or https:// in front, the encrypted connection is tried before the open one. */
    private suspend fun <T> secureFirst(typed: String, block: suspend (String, OkHttpClient) -> T): T {
        val address = typed.trim()
        if ("://" in address) return block(address, http)
        val quick = http.newBuilder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
        try { return block("https://$address", quick) } catch (e: SourceException) {
            // The provider itself said no, as opposed to some other server at that address.
            if ((e.problem == Problem.REJECTED || e.problem == Problem.EXPIRED) && "http" !in e.message.orEmpty()) throw e
        }
        return block("http://$address", http)
    }

    /**
     * The same server's encrypted address, when it has one that accepts this login and really plays a channel.
     * The certificate must be valid for the server's name. The app never goes back to the open address on its own.
     */
    private suspend fun encrypted(p: Profile, a: AccountInfo): String? {
        val open = p.base.toHttpUrlOrNull() ?: return null
        val some = dao.someChannels(p.id).ifEmpty { return null }
        val c = secrets.open(p.secret)
        val quick = http.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).followRedirects(false).build()
        val play = quick.newBuilder().followRedirects(true).followSslRedirects(true).build()
        for (port in listOfNotNull(a.securePort, 443, open.port).distinct()) {
            val base = open.newBuilder().scheme("https").port(port).build().toString().trimEnd('/')
            val client = XtreamClient(base, c.username, c.password, quick)
            try {
                client.login()
                // Trying a channel takes a connection, which someone may be watching on.
                if (client.full()) return null
            } catch (_: SourceException) { continue }
            for (key in some) try { if (play.fetch(client.liveUrl(key, "ts")) { it.read() } >= 0) return base } catch (_: SourceException) { }
        }
        return null
    }

    suspend fun addLink(name: String, link: String, guide: String, editing: Profile? = null): Profile {
        val (full, url) = secureFirst(link) { address, http ->
            val url = ServerUrl.parse(address) ?: throw SourceException(Problem.UNREACHABLE)
            http.fetch(address) { s -> checkPlaylist(s) }
            address to url
        }
        val c = Credentials(url.username.orEmpty(), url.password.orEmpty(), full, guide.trim())
        return save(
            (editing ?: Profile(name = "", login = Login.LINK, base = "", secret = "")).copy(
                name = name.trim().ifEmpty { "M3U" }, login = Login.LINK, base = if (url.secure) "https://" else "http://", secret = secrets.seal(c),
            ),
        )
    }

    suspend fun addFile(name: String, content: InputStream, editing: Profile? = null): Profile = withContext(Dispatchers.IO) {
        files.listFiles { f -> f.name.startsWith("playlist") && f.name.endsWith(".tmp") }?.forEach { it.delete() }
        val temp = File.createTempFile("playlist", null, files)
        try {
            Guarded(content, Guarded.LIST).use { i -> temp.outputStream().use { i.copyTo(it) } }
            temp.inputStream().use { checkPlaylist(it) }
            val p = save(
                editing?.copy(moviesAt = 0, seriesAt = 0, liveAt = 0)
                    ?: Profile(name = name.trim().ifEmpty { "M3U" }, login = Login.FILE, base = "", secret = secrets.seal(Credentials())),
            )
            temp.copyTo(playlistFile(p.id), overwrite = true)
            p
        } finally { temp.delete() }
    }

    suspend fun addFree(country: String, name: String, editing: Profile? = null): Profile = save(
        (editing ?: Profile(name = "", login = Login.FREE, base = "", secret = secrets.seal(Credentials()))).copy(name = name, base = country),
    )

    private fun checkPlaylist(s: InputStream) {
        val head = s.bufferedReader().lineSequence().map { it.trim().removePrefix("\uFEFF") }.filter { it.isNotEmpty() }.firstOrNull()
        if (head == null || !(head.startsWith("#EXTM3U", true) || head.startsWith("#EXTINF", true))) throw SourceException(Problem.BAD_DATA)
    }

    private suspend fun save(p: Profile): Profile {
        val now = clock()
        return if (p.id == 0L) p.copy(id = dao.enter(p.copy(lastUsed = now).row(secrets), now), lastUsed = now)
        else p.copy(lastUsed = now, moviesAt = 0, seriesAt = 0, liveAt = 0, guideAt = 0).also { dao.updateProfile(it.row(secrets)); dao.touch(it.id, now) }
    }

    /** Who is left without a profile, and so keeps it from happening. */
    suspend fun give(p: Long, to: Set<Long>): Viewer? = dao.give(p, to)

    suspend fun rename(p: Profile, name: String) = dao.account(p.id, secrets) { it.copy(name = name) }

    suspend fun delete(p: Profile) = locks.getOrPut(p.id) { Mutex() }.withLock {
        dao.deleteProfile(p.id)
        withContext(Dispatchers.IO) { playlistFile(p.id).delete() }
    }

    // ---- Refresh

    private fun due(p: Profile, kind: Kind): Boolean = when (kind) {
        Kind.MOVIE -> clock() - p.moviesAt > 12 * HOUR
        Kind.SERIES -> clock() - p.seriesAt > 12 * HOUR
        Kind.LIVE -> clock() - p.liveAt > 24 * HOUR
    }

    suspend fun refresh(id: Long, force: Boolean = false) = locks.getOrPut(id) { Mutex() }.withLock {
        val p = profile(id) ?: return@withLock
        val all = p.login.kinds
        // Folders are read as a whole, and more often than a provider is asked.
        val kinds = if (p.login == Login.FILES) all.takeIf { force || clock() - p.moviesAt > HOUR }.orEmpty() else all.filter { force || due(p, it) }
        if (kinds.isEmpty()) return@withLock
        // An imported file is read once and not kept.
        if (p.login == Login.FILE && !playlistFile(id).exists()) return@withLock
        _refresh.update { it.copy(busy = kinds.toSet(), problems = it.problems - kinds.toSet()) }
        try {
            if (p.login == Login.XTREAM) {
                var c = client(p)
                try {
                    val a = c.login()
                    val better = if (p.base.startsWith("http://")) encrypted(p, a) else null
                    if (better != null) c = client(p.copy(base = better))
                    dao.account(id, secrets) { it.copy(base = better ?: it.base, expiresAt = a.expiresAt, maxConnections = a.maxConnections, timezone = a.timezone) }
                } catch (e: SourceException) {
                    kinds.forEach { failed(it, e.problem) }
                    return@withLock
                }
                for (k in kinds) attempt(k) {
                    val stage = Stage(id, listOf(k))
                    c.categories(k).forEach { stage.category(it) }
                    c.items(k, stage::item)
                    stage.publish()
                }
            } else if (p.login == Login.FILES) {
                val stage = Stage(id, kinds, mayBeEmpty = true)
                val problem = readPlaces(id, stage)
                stage.publish()
                kinds.forEach { if (problem == null) done(it) else failed(it, problem) }
                changed()
            } else if (p.login == Login.FREE) attempt(Kind.LIVE) {
                val stage = Stage(id, kinds)
                readFree(p, stage)
                stage.publish()
            } else {
                // A playlist arrives as one piece, so all its sections share one download.
                try {
                    val stage = Stage(id, Kind.entries)
                    readPlaylist(p, stage)
                    stage.publish()
                    if (p.login == Login.FILE) playlistFile(id).delete()
                    Kind.entries.forEach(::done)
                } catch (e: SourceException) { kinds.forEach { failed(it, e.problem) } }
            }
        } catch (e: android.database.SQLException) {
            // What was there before stays.
            if (!noRoom(e)) throw e
            _refresh.value.busy.forEach { failed(it, Problem.FULL) }
        } finally {
            _refresh.update { it.copy(busy = emptySet()) }
        }
    }

    /** What may be seen is another than before, so screens read again. */
    fun changed() = _refresh.update { it.copy(version = it.version + 1) }
    private suspend fun attempt(k: Kind, block: suspend () -> Unit) = try { block(); done(k) } catch (e: SourceException) { failed(k, e.problem) }
    private fun done(k: Kind) = _refresh.update { it.copy(busy = it.busy - k, version = it.version + 1) }
    private fun failed(k: Kind, why: Problem) = _refresh.update { it.copy(busy = it.busy - k, problems = it.problems + (k to why)) }

    private inner class Stage(val p: Long, val kinds: List<Kind>, val mayBeEmpty: Boolean = false) : CatalogSink {
        private val categories = LinkedHashMap<Pair<Kind, String>, RemoteCategory>()
        private val items = ArrayList<Item>(BATCH)
        private val episodes = ArrayList<Episode>(BATCH)
        private val seen = HashMap<Kind, Int>()
        private var ready = false

        private suspend fun prepare() {
            if (ready) return
            kinds.forEach { dao.deleteItems(-p, it) }
            if (Kind.SERIES in kinds) dao.deleteEpisodes(-p)
            ready = true
        }

        override suspend fun category(c: RemoteCategory) { categories.putIfAbsent(c.kind to c.id, c) }

        override suspend fun item(i: RemoteItem) {
            prepare()
            categories.getOrPut(i.kind to i.categoryId) { RemoteCategory(i.kind, i.categoryId, "") }
            val live = i.kind == Kind.LIVE
            val t = if (live) CleanTitle(i.rawTitle.trim().ifEmpty { "?" }, null, null) else TitleCleaner.clean(i.rawTitle)
            items += Item(
                profileId = -p, kind = i.kind, key = i.key, title = t.title, rawTitle = i.rawTitle,
                searchText = TitleCleaner.normalise(t.title), categoryId = i.categoryId, position = i.position,
                year = t.year ?: i.year, quality = t.quality, poster = i.poster, rating = i.rating, added = i.added, ext = i.ext,
                url = i.url, epgId = i.epgId?.lowercase(), archiveDays = i.archiveDays, adult = i.adult, plot = i.plot, number = i.number,
            )
            seen.merge(i.kind, 1, Int::plus)
            if (items.size >= BATCH) flushItems()
        }

        override suspend fun episode(e: RemoteEpisode) {
            prepare()
            episodes += e.toRow(-p)
            if (episodes.size >= BATCH) { dao.insertEpisodes(episodes.toList()); episodes.clear() }
        }

        private suspend fun flushItems() { dao.insertItems(items.toList()); items.clear() }

        /** What is known of a place that cannot be reached now stays as it is. */
        suspend fun keep(place: String) {
            prepare(); flushItems()
            if (episodes.isNotEmpty()) { dao.insertEpisodes(episodes.toList()); episodes.clear() }
            val old = dao.itemsIn(p, place)
            for (k in kinds) {
                val used = old.filter { it.kind == k }.mapTo(HashSet()) { it.categoryId }
                dao.categoriesOnce(p, k).filter { it.remoteId in used }.forEach { category(RemoteCategory(k, it.remoteId, it.name)) }
                if (used.isNotEmpty()) seen.merge(k, used.size, Int::plus)
            }
            old.chunked(BATCH).forEach { l -> dao.insertItems(l.map { it.copy(id = 0, profileId = -p) }) }
            dao.episodesIn(p, place).chunked(BATCH).forEach { l -> dao.insertEpisodes(l.map { it.copy(profileId = -p) }) }
        }

        suspend fun publish() {
            prepare()
            flushItems()
            if (episodes.isNotEmpty()) dao.insertEpisodes(episodes.toList())
            // An empty answer where there used to be content is a provider fault, not a real change.
            if (!mayBeEmpty) for (k in kinds) if ((seen[k] ?: 0) == 0 && dao.count(p, k) > 0) throw SourceException(Problem.EMPTY)
            val playlist = kinds.size > 1
            for (k in kinds) {
                val list = categories.values.filter { it.kind == k }.mapIndexed { n, c ->
                    val adult = TitleCleaner.isAdultCategory(c.name)
                    Category(p, k, c.id, TitleCleaner.category(c.name), n, hidden = adult, adult = adult)
                }
                dao.publish(p, k, list, episodes = playlist && k == Kind.SERIES, now = clock())
            }
        }
    }

    private fun RemoteEpisode.toRow(p: Long) =
        Episode(p, seriesKey, key, season, number, title, plot, image, durationSecs, ext, url)

    // ---- The viewer's own files

    private val _trouble = MutableStateFlow(emptyMap<String, Problem>())
    /** Places that could not be read the last time, by their id. */
    val trouble: StateFlow<Map<String, Problem>> = _trouble

    /** Reads every place. Returns what is wrong when none of them could be read. */
    private suspend fun readPlaces(p: Long, stage: Stage): Problem? {
        val rows = dao.places(p).filterNot { it.hidden }
        var last: Problem? = null
        var good = 0
        for (row in rows) try {
            val place = row.open(secrets)
            withContext(Dispatchers.IO) { store(row).use { Shelver(row.id, place.shelf.ifEmpty { place.name }, stage).shelve(it) } }
            dao.scanned(row.id, clock()); _trouble.update { it - row.id }; good++
        } catch (e: SourceException) {
            stage.keep(row.id)
            _trouble.update { it + (row.id to e.problem) }; last = e.problem
        }
        return last.takeIf { good == 0 }
    }

    /** For the player. A place that was removed is simply not there. */
    suspend fun store(id: String): Store = store(dao.place(id) ?: throw SourceException(Problem.UNAVAILABLE))
    fun store(row: PlaceRow): Store = stores.open(row.id, row.type, row.open(secrets))
    fun place(row: PlaceRow): Place = row.open(secrets)
    fun seal(place: Place) = place.seal(secrets)

    /** Adds it to the profile with the viewer's files, which is made and called [profile] if there is none yet. Returns the place's id. */
    suspend fun addPlace(type: PlaceType, place: Place, profile: String, id: String = newPlaceId()): String {
        val home = everyProfile().first().find { it.login == Login.FILES }
        val p = save(home ?: Profile(name = profile, login = Login.FILES, base = "", secret = secrets.seal(Credentials())))
        dao.savePlace(PlaceRow(id, p.id, type, place.seal(secrets)))
        dao.letIn(p.id, dao.viewer())
        return id
    }
    /** One that another device shares. It does not become the profile in use. */
    suspend fun receivePlace(id: String, type: PlaceType, place: Place, profile: String) {
        val home = everyProfile().first().find { it.login == Login.FILES }?.id ?: dao.addProfile(Profile(name = profile, login = Login.FILES, base = "", secret = secrets.seal(Credentials())).row(secrets))
        dao.savePlace(PlaceRow(id, home, type, place.seal(secrets)))
    }
    suspend fun sharePlace(id: String, on: Boolean, login: Boolean) {
        changePlace(id) { it.copy(loginToo = login) }
        dao.place(id)?.let { dao.savePlace(it.copy(shared = on)) }
    }
    /** Hiding one takes its films away, but remembers it, or its owner would bring it back. */
    suspend fun hidePlace(id: String, hidden: Boolean) {
        val row = dao.place(id) ?: return
        if (hidden) locks.getOrPut(row.profileId) { Mutex() }.withLock { dao.removePlace(row.profileId, id); dao.savePlace(row.copy(hidden = true, scannedAt = 0)) } else dao.savePlace(row.copy(hidden = false))
        _trouble.update { it - id }; changed()
    }
    suspend fun changePlace(id: String, change: (Place) -> Place) { dao.place(id)?.let { dao.savePlace(it.copy(sealed = change(it.open(secrets)).seal(secrets))); if (it.shared) onChange() } }

    /** Forgets the place and everything about its films. The files themselves are never touched. */
    suspend fun removePlace(id: String) {
        val row = dao.place(id) ?: return
        // Not while it is being read, or it would come back.
        locks.getOrPut(row.profileId) { Mutex() }.withLock { dao.removePlace(row.profileId, id) }
        _trouble.update { it - id }; changed()
        if (row.shared) onChange()
    }

    /** One list out of reach is no reason to go without the other, unless that would take away channels already here. */
    private suspend fun readFree(p: Profile, sink: CatalogSink) {
        var n = 0
        val seen = HashSet<String>()
        val add: suspend (FreeSource.Channel) -> Unit = { c ->
            val key = UrlTemplate.keyOf(c.url)
            if (playable(c.url) && c.title.isNotEmpty() && seen.add(c.group + "|" + c.title) && seen.add(key)) {
                sink.category(RemoteCategory(Kind.LIVE, c.group, c.group))
                sink.item(RemoteItem(Kind.LIVE, key, c.title, c.group, ++n, c.logo, ext = M3uParser.extension(c.url), url = c.url, epgId = c.epgId))
            }
        }
        var problem: SourceException? = null
        for (part in free.parts(p.base)) try {
            http.fetch(part.url) { s ->
                if (part.stations) free.stations(s.reader().readText()).forEach { add(it) }
                else M3uParser.parse(s.bufferedReader().lineSequence().iterator()) { e ->
                    currentCoroutineContext().ensureActive()
                    free.channel(e, p.base)?.let { add(it) }
                }
            }
        } catch (e: SourceException) { problem = e }
        problem?.let { if (n == 0 || dao.count(p.id, Kind.LIVE) > 0) throw it }
    }

    private suspend fun readPlaylist(p: Profile, sink: CatalogSink) {
        val c = secrets.open(p.secret)
        var user = c.username
        var pass = c.password
        var template = UrlTemplate(user, pass)
        val positions = HashMap<Kind, Int>()
        val series = HashSet<String>()
        val read: suspend (InputStream) -> String? = { s ->
            M3uParser.parse(s.bufferedReader().lineSequence().iterator()) { e ->
                currentCoroutineContext().ensureActive()
                if (!playable(e.url)) return@parse
                if (user.isEmpty()) UrlTemplate.detect(e.url)?.let { user = it.first; pass = it.second; template = UrlTemplate(user, pass) }
                val hidden = template.hide(e.url)
                val key = secrets.id(UrlTemplate.keyOf(hidden))
                val sealed = secrets.hide(hidden)
                val ext = M3uParser.extension(e.url)
                val ref = M3uParser.episodeOf(e.title)
                val kind = M3uParser.kindOf(e.url, e.title)
                val n = positions.merge(kind, 1, Int::plus)!!
                sink.category(RemoteCategory(kind, e.group, e.group))
                if (kind == Kind.SERIES) {
                    val name = ref?.series ?: e.title
                    val seriesKey = TitleCleaner.normalise(e.group) + "|" + TitleCleaner.normalise(name)
                    if (series.add(seriesKey)) sink.item(RemoteItem(kind, seriesKey, name, e.group, n, e.logo))
                    sink.episode(RemoteEpisode(seriesKey, key, ref?.season ?: 1, ref?.number ?: n, ref?.rest.orEmpty(), ext = ext, url = sealed))
                } else sink.item(RemoteItem(kind, key, e.title, e.group, n, e.logo, ext = ext, url = sealed, epgId = e.epgId, number = e.number.takeIf { kind == Kind.LIVE }))
            }
        }
        val guide = try {
            if (p.login == Login.FILE) withContext(Dispatchers.IO) { playlistFile(p.id).inputStream().use { read(it) } }
            else http.fetch(c.playlistUrl) { read(it) }
        } catch (_: java.io.FileNotFoundException) { throw SourceException(Problem.UNAVAILABLE) }
        val updated = c.copy(username = user, password = pass, guideUrl = c.guideUrl.ifEmpty { guide.orEmpty() })
        if (updated != c) secrets.seal(updated).let { sealed -> dao.account(p.id, secrets) { it.copy(secret = sealed) } }
    }

    // ---- Browse

    suspend fun page(p: Long, kind: Kind, category: String?, sort: Sort, offset: Int, limit: Int, year: Int? = null, text: String = ""): List<Item> {
        val words = TitleCleaner.normalise(text)
        if (words.isEmpty() && text.isNotBlank()) return emptyList()
        val args = mutableListOf<Any>(p, kind.name)
        val filter = if (category != null) { args += category; "AND i.categoryId = ? " } else ""
        val made = if (year != null) { args += year; "AND i.year = ? " } else ""
        val named = if (words.isNotEmpty()) { args += matching(words); "AND i.id IN (SELECT rowid FROM ItemFts WHERE ItemFts MATCH ?) " } else ""
        args += limit; args += offset
        return dao.page(
            SimpleSQLiteQuery(
                "SELECT i.* FROM Item i CROSS JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
                    "WHERE i.profileId = ? AND i.kind = ? AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) $FREE $filter $made $named ORDER BY ${sort.sql} LIMIT ? OFFSET ?",
                args.toTypedArray(),
            ),
        )
    }

    /** This year's titles, or those of the closest year before it. A year with only a few waits until it has a row's worth. */
    suspend fun ofTheYear(p: Long, kind: Kind, now: Int, limit: Int): List<Item> {
        val year = dao.newestYear(p, kind, now, 6) ?: dao.newestYear(p, kind, now, 1) ?: return emptyList()
        return page(p, kind, null, Sort.ADDED, 0, limit, year)
    }

    /** Quoted so that words such as OR and NEAR are searched for, not obeyed. */
    private fun matching(plain: String) = plain.split(' ').joinToString(" ") { "\"$it*\"" }

    suspend fun search(p: Long, text: String): SearchResults = coroutineScope {
        val plain = TitleCleaner.normalise(text)
        if (plain.isEmpty()) return@coroutineScope SearchResults()
        val match = matching(plain)
        val m = async { dao.search(p, Kind.MOVIE, match, plain, 40) }
        val s = async { dao.search(p, Kind.SERIES, match, plain, 40) }
        val l = async { dao.search(p, Kind.LIVE, match, plain, 40) }
        SearchResults(m.await(), s.await(), l.await())
    }

    /** Programmes on now or in the next days with every word typed, in any order, in their name or description. Those that name one of the words come first, then the soonest. */
    suspend fun searchGuide(p: Profile, text: String): List<OnAir> {
        val plain = TitleCleaner.normalise(text)
        if (plain.length < 3) return emptyList()
        val words = plain.split(' ').distinct().sortedByDescending { it.length }
        fun like(n: Int) = words.getOrNull(n)?.let { "% $it%" } ?: "%"
        val now = clock()
        val found = dao.findProgrammes(p.id, now, now + AHEAD, like(0), like(1), like(2), 400).filter { x -> words.all { " $it" in x.words } }
        if (found.isEmpty()) return emptyList()
        val channels = dao.channelsOf(p.id, Kind.LIVE, found.map { it.channel }.distinct()).groupBy(::channelKey)
        val place = channels.keys.withIndex().associate { (n, k) -> k to n }
        val names = dao.categoriesOnce(p.id, Kind.LIVE).associate { it.remoteId to it.name }
        // At the same time, in the order of the channels.
        return found.sortedWith(compareBy({ it.start }, { place[it.channel] ?: 0 })).mapNotNull { x -> channels[x.channel]?.first()?.let { c -> OnAir(c, x, genreOf(x.title, x.desc, c.title, names[c.categoryId].orEmpty())) } }
            // The same channel is often there in several qualities, each with a guide of its own.
            .distinctBy { (c, x) -> Triple(x.start, x.title, TitleCleaner.normalise(TitleCleaner.clean(c.title).title)) }
            .sortedBy { (_, x) -> " ${TitleCleaner.normalise(x.title)}".let { t -> words.none { " $it" in t } } }
    }

    /** Categories to begin with when nothing has been typed yet. */
    suspend fun corners(p: Profile): List<Corner> {
        val used = HashSet<String>()
        val shut = dao.shutCategories(p.id).first().mapTo(HashSet()) { it.kind to it.remoteId }
        return listOf(Kind.LIVE to 12, Kind.MOVIE to 9, Kind.SERIES to 6).filter { (k, _) -> k in p.login.kinds && (k != Kind.LIVE || p.login == Login.FREE) }.flatMap { (kind, most) ->
            dao.ownCategories(p.id, kind).first().filter { !it.hidden && !it.adult && (kind to it.remoteId) !in shut }.take(most).map { c ->
                Corner(c, if (kind == Kind.LIVE) null else dao.row(p.id, kind, c.remoteId, 12).filter { !it.adult }.mapNotNull { it.poster }.firstOrNull { used.add(it) })
            }
        }
    }

    /** Saves the shown order. Negative positions mark an order chosen by the user. */
    suspend fun reorder(list: List<Category>) = dao.insertCategories(list.mapIndexed { i, c -> c.copy(position = i - list.size) })

    // ---- Details

    suspend fun detail(p: Profile, item: Item): Detail? {
        val saved = dao.detail(p.id, item.kind, item.key)
        val stale = saved == null || saved.fetchedAt == 0L || (item.kind == Kind.SERIES && clock() - saved.fetchedAt > 12 * HOUR)
        if (p.login != Login.XTREAM || !stale) return saved
        return try {
            val r = if (item.kind == Kind.MOVIE) client(p).movie(item.key) else {
                val (d, eps) = client(p).series(item.key)
                if (eps.isNotEmpty()) dao.replaceEpisodes(p.id, item.key, eps.map { it.toRow(p.id) })
                d
            }
            Detail(p.id, item.kind, item.key, r.plot, r.cast, r.director, r.genre, r.durationSecs, r.backdrop, r.poster, r.rating, r.year, clock(), r.trailer).also { dao.saveDetail(it) }
        } catch (e: SourceException) { saved ?: throw e }
    }

    /** What to offer after [item], best first: names like its own, the same people, and the newest of its category. */
    suspend fun related(p: Long, item: Item, detail: Detail?): List<Pair<String, List<Item>>> {
        // "Night Harbour 2: The Return" is looked for as "night harbour".
        val words = TitleCleaner.normalise(item.title.substringBefore(':').substringBefore(" - ")).split(' ').filter { it.isNotEmpty() && !it.all(Char::isDigit) }
        val match = words.take(3).joinToString(" ") { "\"$it*\"" }
        val named = if (words.sumOf { it.length } < 4) emptyList() else dao.search(p, item.kind, match, words.joinToString(" "), 60)
        val cast = detail?.cast.orEmpty().split(',').map { it.trim() }.filter { it.length > 4 }
        val director = detail?.director?.substringBefore(',')?.trim()?.takeIf { it.length > 4 }
        // Stands for "nobody": no name contains it.
        fun who(n: String?) = n ?: "\u0001"
        val people = if (cast.isEmpty() && director == null) emptyList() else dao.samePeople(p, item.kind, item.key, who(cast.getOrNull(0)), who(cast.getOrNull(1)), who(cast.getOrNull(2)), who(director))
        // The same film is often listed several times, in other categories or qualities.
        fun plainName(i: Item) = TitleCleaner.normalise(i.title)
        return listOf("name" to named, "people" to people, "category" to dao.row(p, item.kind, item.categoryId, 30))
            .map { (id, l) -> id to l.filter { it.key != item.key && plainName(it) != plainName(item) }.distinctBy(::plainName).take(20) }.filter { it.second.isNotEmpty() }
    }

    // ---- Library. Here p is one viewer's, see [own], except for hidden channels.

    suspend fun toggleFavourite(p: Long, kind: Kind, key: String) {
        val now = clock()
        val gone = dao.removeFavourite(p, kind, key) > 0
        if (!gone) dao.addFavourite(Favourite(p, kind, key, now))
        dao.mark(Change(p, What.FAVOURITE, keyOf(kind, key), now, gone)); onChange()
    }

    /** Applies the 2% and 95% rules. [done] counts as watched before that. Finishing an episode queues [next] so the series stays in "Continue watching". */
    suspend fun saveProgress(p: Long, kind: Kind, key: String, group: String, position: Long, duration: Long, episode: Episode? = null, next: Episode? = null, done: Boolean = false) {
        if (duration <= 0) return
        val part = position.toDouble() / duration
        if (part < 0.02) return
        val now = clock()
        val watched = done || part > 0.95
        dao.saveProgress(Progress(p, kind, key, group, if (watched) 0 else position, duration, watched, now, episode?.season ?: 0, episode?.number ?: 0))
        if (watched && next != null) {
            val existing = dao.progress(p, kind, next.key)
            dao.saveProgress(
                (existing ?: Progress(p, kind, next.key, group, 0, next.durationSecs * 1000L, false, 0, next.season, next.number))
                    .copy(watched = false, positionMs = if (existing?.watched == true) 0 else existing?.positionMs ?: 0, updatedAt = now + 1),
            )
        }
    }

    suspend fun sawChannel(p: Long, key: String) {
        val now = clock()
        val before = dao.watched(p, key)
        // Pausing or coming back shortly after is still the same sitting.
        if (before == null || now - before.lastAt > SITTING) dao.saveWatched(Watched(p, key, (before?.times ?: 0) + 1, now))
        dao.saveProgress(Progress(p, Kind.LIVE, key, key, 0, 0, false, now))
    }

    /** Remembers one choice and leaves the other as it was. */
    suspend fun choose(p: Long, kind: Kind, key: String, audio: String? = null, subs: String? = null): Chosen {
        val old = dao.chosen(p, kind, key) ?: Chosen(p, kind, key)
        return old.copy(audio = audio ?: old.audio, subs = subs ?: old.subs).also { dao.saveChosen(it); dao.mark(Change(p, What.CHOSEN, keyOf(kind, key), clock(), false)) }
    }

    /** From now on the next episode of [series] is offered this many [seconds] before the end. */
    suspend fun setLead(p: Long, series: String, seconds: Int) {
        dao.saveLead(Lead(p, series, seconds)); dao.mark(Change(p, What.LEAD, series, clock(), false)); onChange()
    }

    /** The list called [name], new unless there is one already. Null when there is no name. */
    suspend fun listNamed(p: Long, name: String): Long? {
        val n = listName(name) ?: return null
        return dao.lists(p).first().find { it.name.equals(n, true) }?.id ?: dao.addList(MyList(profileId = p, name = n, createdAt = clock()))
    }

    suspend fun toggleListed(id: Long, kind: Kind, key: String) {
        val list = dao.listRow(id) ?: return
        val now = clock()
        val gone = dao.removeListed(id, kind, key) > 0
        if (!gone) dao.addListed(Listed(id, kind, key, now))
        dao.mark(Change(list.profileId, What.LISTED, "${list.uid}|${keyOf(kind, key)}", now, gone)); onChange()
    }

    suspend fun renameList(id: Long, name: String) {
        val list = dao.listRow(id) ?: return
        dao.renameList(id, name); dao.mark(Change(list.profileId, What.LIST, list.uid, clock(), false)); onChange()
    }

    suspend fun deleteList(id: Long) {
        val list = dao.listRow(id) ?: return
        dao.deleteList(id); dao.forgetEntries(list.profileId, list.uid + "|"); dao.mark(Change(list.profileId, What.LIST, list.uid, clock(), true)); onChange()
    }

    suspend fun hideChannel(p: Long, key: String, hidden: Boolean) {
        if (hidden) dao.hideChannel(HiddenChannel(p, key)) else dao.showChannel(p, key)
        dao.mark(Change(p, What.HIDDEN, key, clock(), !hidden)); onChange()
    }

    /** Sets a reminder or takes it back. Returns whether it is now set. */
    suspend fun remind(r: Reminder): Boolean { val now = clock(); dao.forgetReminders(now - LATE); return dao.toggleReminder(r, now).also { onChange() } }
    /** Takes over the reminders an earlier version kept elsewhere. */
    suspend fun adopt(old: List<Reminder>) { val now = clock(); for (r in old) if (r.start > now && dao.profileRow(r.profile) != null && dao.reminderRows(r.profile).none { it.key == r.key }) dao.toggleReminder(r, now) }
    /** Lets reminders go along with programmes that a [fresh] guide shows at another time. */
    suspend fun follow(p: Long, fresh: List<Programme>) {
        if (fresh.isEmpty()) return
        val now = clock(); var moved = false
        for (r in dao.seats().flatMap { dao.reminderRows(own(p, it)) }) {
            val key = channelKey(dao.item(p, Kind.LIVE, r.channel) ?: continue)
            movedTo(r, fresh.filter { it.channel == key }, now)?.let { onMove(r, it); dao.moveReminder(r, it, now); moved = true }
        }
        if (moved) onChange()
    }

    suspend fun forgetHistory(p: Long) { dao.forgetHistory(p, clock()); onChange() }

    // ---- Between devices

    /** Something the viewer's other devices should hear about. */
    var onChange: () -> Unit = {}
    /** A reminder is about to go to another time. */
    var onMove: (Reminder, Long) -> Unit = { _, _ -> }

    /** What other devices may compare with: the profiles by what identifies them, never shown to anyone who is not paired. */
    val book = object : xyz.marclopez.stream.share.Book {
        /** One viewer of one profile, or nobody: some names only say something about this device. */
        private inner class Mine(val own: Long?, val files: Boolean)
        private suspend fun mine(peer: String): Map<String, Mine> {
            val viewers = dao.viewers(); val links = links(peer)
            return this@Repository.everyProfile().first().asReversed().flatMap { p ->
                val id = p.identity(secrets) ?: return@flatMap emptyList()
                (if (links == null) viewerNames(id, viewers) else linkedNames(id, viewers.ifEmpty { listOf(Viewer(0, "")) }, links)).map { (name, v) -> name to Mine(v?.let { own(p.id, it) }, p.login == Login.FILES) }
            }.toMap()
        }
        /** Places this device shares, and those it got from [peer]: a name of a film in any other never leaves. */
        private suspend fun common(peer: String) = dao.allPlaces().filter { r -> place(r).peer.let { if (it.isEmpty()) r.shared else it == peer } }.mapTo(HashSet()) { it.id }
        override fun settle(both: Set<String>) = settled(both)
        override suspend fun profiles(peer: String) = mine(peer).let { all -> if (all.values.any { it.files } && common(peer).isEmpty()) all.filterValues { !it.files } else all }.keys
        override suspend fun read(profile: String, peer: String): List<Note> {
            val m = mine(peer)[profile] ?: return emptyList()
            val now = clock(); dao.forgetReminders(now - LATE)
            val l = dao.notes(m.own ?: return emptyList()).filter { it.what != What.REMINDER || (it.key.substringBefore('|').toLongOrNull() ?: 0) > now }
            return if (m.files) common(peer).let { c -> l.filter { it.place() in c } } else l
        }
        override suspend fun merge(profile: String, notes: List<Note>, peer: String) {
            val m = mine(peer)[profile] ?: return
            val l = if (m.files) common(peer).let { c -> notes.filter { it.place() in c && (it.what != What.PROGRESS || it.text == null || it.text.take(PLACE_ID) == it.place()) } } else notes
            dao.merge(m.own ?: return, l, clock())
        }
    }

    /** For the TV's home screen, where anyone in the room can see it: nothing adult and nothing from a hidden category. */
    suspend fun shelf(watching: List<Progress>, channels: List<Progress>): List<ShelfEntry> {
        val shown = HashMap<Kind, Set<String>>()
        suspend fun entry(x: Progress): ShelfEntry? {
            val p = sourceOf(x.profileId)
            val item = dao.item(p, x.kind, x.group) ?: return null
            val allowed = shown.getOrPut(x.kind) { dao.categoriesOnce(p, x.kind).filter { !it.adult && !it.hidden }.mapTo(HashSet()) { it.remoteId } }
            if (item.adult || item.categoryId !in allowed || dao.isPrivate(p, x.kind, x.group)) return null
            val detail = dao.detail(p, x.kind, x.group)
            return ShelfEntry(p, x.kind, x.group, item.title, x.season, x.number, x.positionMs, x.durationMs, x.updatedAt, detail?.backdrop, item.poster ?: detail?.poster)
        }
        return watching.mapNotNull { entry(it) }.take(6) + channels.mapNotNull { entry(it) }.take(3)
    }

    /** Whether a picture of it may be kept for that screen. */
    suspend fun mayShow(item: Item) = !item.adult && !dao.isPrivate(item.profileId, item.kind, item.key) && dao.categoriesOnce(item.profileId, item.kind).any { it.remoteId == item.categoryId && !it.adult && !it.hidden }

    // ---- Playback

    suspend fun playMovie(p: Profile, item: Item): Playable {
        if (p.login == Login.FILES) return own(item.key, item.title, item.year?.toString())
        saved(p, Kind.MOVIE, item.key)?.let { return own(it, item.title, item.year?.toString()) }
        val c = credentials(p)
        val url = item.url?.let { UrlTemplate(c.username, c.password).fill(secrets.show(it)) } ?: client(p, c).movieUrl(item.key, item.ext)
        return Playable(listOf(url to null), item.title, item.year?.toString())
    }

    /** Its copy on this device, which needs no internet. */
    private suspend fun saved(p: Profile, kind: Kind, key: String): String? = dao.keptCopy(p.id, kind, key)?.takeIf { it.file.isFile && dao.place(KEPT_PLACE) != null }?.let { FileKey.make(KEPT_PLACE, it.path) }

    private suspend fun own(key: String, title: String, subtitle: String?) = Playable(listOf(fileUri(key).toString() to null), title, subtitle, subtitles(key))

    /** Subtitles are looked for when the film starts, so that new ones are there at once. The film does without if that takes long. */
    private suspend fun subtitles(key: String): List<Sub> {
        val (place, path) = FileKey.split(key) ?: return emptyList()
        val folder = path.substringBeforeLast('/', "")
        val beside = try { withTimeoutOrNull(4000) { val s = store(place); try { s.list(folder) } finally { withContext(NonCancellable + Dispatchers.IO) { s.close() } } } } catch (_: SourceException) { null }
        return Subs.of(path.substringAfterLast('/'), beside.orEmpty()).map { Sub(fileUri(FileKey.make(place, if (folder.isEmpty()) it.name else "$folder/${it.name}")).toString(), it.language, it.mime, it.label) }
    }

    suspend fun playEpisode(p: Profile, series: Item, e: Episode): Playable {
        if (p.login == Login.FILES) return own(e.key, series.title, null)
        saved(p, Kind.SERIES, e.key)?.let { return own(it, series.title, null) }
        val c = credentials(p)
        val url = e.url?.let { UrlTemplate(c.username, c.password).fill(secrets.show(it)) } ?: client(p, c).episodeUrl(e.key, e.ext)
        return Playable(listOf(url to null), series.title, null)
    }

    /** Transport stream first, then HLS, starting with whatever worked last time. */
    suspend fun playChannel(p: Profile, item: Item): Playable {
        val c = credentials(p)
        item.url?.let { return Playable(listOf(UrlTemplate(c.username, c.password).fill(secrets.show(it)) to null), item.title, null) }
        val preferred = profile(p.id)?.liveFormat
        val formats = listOf("ts", "m3u8").sortedByDescending { it == preferred }
        return Playable(formats.map { client(p, c).liveUrl(item.key, it) to it }, item.title, null)
    }

    fun playCatchUp(p: Profile, item: Item, x: Programme) =
        Playable(listOf(client(p).catchUpUrl(item.key, x.start, x.stop, p.timezone) to null), x.title, item.title)

    /** Who can stand in for [channel], the best first, from any source the viewer has but those in [down]. */
    suspend fun standIns(channel: Item, order: BackupOrder, height: Int = 0, most: Int = Int.MAX_VALUE, down: Set<Long> = emptySet()): List<StandIn> {
        val sources = profiles().first().filter { it.login != Login.FILES && it.id !in down }.map { it.id }
        // The index knows names without their signs, so "Canal+" is looked for as "canal".
        val words = Backup.name(channel.title).loose.split(' ').filter { it.isNotEmpty() && it != "plus" }
        if (order == BackupOrder.OFF || sources.isEmpty() || words.isEmpty()) return emptyList()
        return Backup.rank(channel, dao.namesakes(sources, words.joinToString(" ") { "\"$it\"" }), order, height, most)
    }

    /** Whether nothing of this source would play now, as opposed to one channel being off. */
    suspend fun isDown(p: Profile): Boolean = p.login == Login.XTREAM && whyRefused(p) != Problem.UNAVAILABLE

    /** A provider refuses a stream for several reasons; its account page says which. */
    suspend fun whyRefused(p: Profile): Problem {
        if (p.login != Login.XTREAM) return Problem.UNAVAILABLE
        return try { val c = client(p); c.login(); if (c.full()) Problem.TOO_MANY else Problem.UNAVAILABLE } catch (e: SourceException) { e.problem }
    }

    /** Whether one more channel may play when [mine] of this account's already do: null when it may, otherwise what to say. */
    suspend fun room(p: Profile, mine: Int, wait: Long = 2500): Refusal? {
        if (p.login != Login.XTREAM) return null
        repeat(3) { n ->
            // A provider can take a few seconds to notice that a channel was closed.
            if (n > 0) kotlinx.coroutines.delay(wait)
            val (used, most) = try { client(p).connections() } catch (_: SourceException) { mine to p.maxConnections?.takeIf { it > 0 } }
            if (most == null) return null
            if (mine >= most) return Refusal.Limit(most)
            if (used < most) return null
        }
        return Refusal.Busy
    }

    /** Everything the saved guide has on right now, the same programme only once however many versions of the channel there are. */
    suspend fun onAir(p: Profile): List<OnAir> {
        val now = clock()
        val on = dao.onAir(p.id, now).associateBy { it.channel }
        val names = dao.categoriesOnce(p.id, Kind.LIVE).associate { it.remoteId to it.name }
        return dao.channelsOnAir(p.id, Kind.LIVE, now)
            .mapNotNull { c -> (on[channelKey(c)])?.let { x -> OnAir(c, x, genreOf(x.title, x.desc, c.title, names[c.categoryId].orEmpty())) } }
            .distinctBy { (c, x) -> x.start to x.title to if (x.channel.startsWith("#")) c.title else x.channel }
            .distinctBy { (_, x) -> Triple(x.start, x.stop, x.title) }
    }

    private val wholeAt = ConcurrentHashMap<Long, Long>()
    /** The next hours for every channel, not only the ones usually watched. Asked for at most every three hours. */
    suspend fun refreshOnAir(id: Long) {
        val now = clock()
        if (now - (wholeAt[id] ?: 0) < 3 * HOUR) return
        wholeAt[id] = now
        val p = profile(id) ?: return
        if (!download(p, dao.allGuide(id, Kind.LIVE).toSet(), now, now + 6 * HOUR)) wholeAt.remove(id)
    }

    private val aheadAt = ConcurrentHashMap<Long, Long>()
    /** The next days for every channel, to search in. Asked for at most every three hours. */
    suspend fun refreshAhead(id: Long) {
        val now = clock()
        if (now - (aheadAt[id] ?: 0) < 3 * HOUR) return
        aheadAt[id] = now
        val p = profile(id) ?: return
        dao.forgetUnwatched(id, now - 24 * HOUR, now - 14 * 24 * HOUR)
        if (download(p, dao.allGuide(id, Kind.LIVE).toSet(), now, now + AHEAD)) wholeAt[id] = now else aheadAt.remove(id)
    }

    // ---- Guide

    private val _guideVersion = MutableStateFlow(0)
    /** Changes whenever a whole guide has been imported. */
    val guideVersion: StateFlow<Int> = _guideVersion
    private val guideSlots = Semaphore(2)
    private val guideLocks = ConcurrentHashMap<String, Mutex>()
    private val asked = ConcurrentHashMap<String, Long>()
    fun channelKey(item: Item) = item.epgId ?: "#${item.key}"

    /** Saved guide for a channel, fetched from the provider when nothing is saved. */
    suspend fun guide(p: Profile, item: Item, from: Long, to: Long, whole: Boolean = false): List<Programme> {
        val key = channelKey(item)
        val now = clock()
        fun enough(saved: List<Programme>) =
            if (whole) saved.isNotEmpty() && saved.last().stop > minOf(to, now + 3 * HOUR) && saved.first().start <= maxOf(from, now - HOUR)
            else saved.any { it.start <= now && it.stop > now }
        val memo = "${p.id}/${item.key}/$whole"
        // Several parts of a screen may want the same channel; they share one request.
        return guideLocks.getOrPut(memo) { Mutex() }.withLock {
            val saved = dao.programmes(p.id, key, from, to)
            if (enough(saved) || p.login != Login.XTREAM || now - (asked[memo] ?: 0) < HOUR / 2) return@withLock saved
            try {
                val got = guideSlots.withPermit { if (whole) client(p).wholeGuide(item.key, key) else client(p).nowNext(item.key, key) }
                asked[memo] = now
                val fresh = got.map { Programme(p.id, it.channel, it.start, it.stop, it.title, it.desc) }
                dao.insertProgrammes(fresh)
                if (whole) follow(p.id, fresh)
                dao.programmes(p.id, key, from, to)
            } catch (_: SourceException) { asked[memo] = now; saved }
        }
    }

    /** Whole-guide download, kept only for favourites and recently opened categories. */
    suspend fun refreshGuide(id: Long, force: Boolean = false) {
        val p = profile(id) ?: return
        val now = clock()
        if (!force && now - p.guideAt < 12 * HOUR) return
        dao.forgetProgrammes(now - 7 * 24 * HOUR)
        val wanted = dao.wantedGuide(id, now - 14 * 24 * HOUR).toSet() + dao.remindedGuide(id)
        if (download(p, wanted, now - 24 * HOUR, now + 72 * HOUR)) dao.guideAt(id, now)
    }

    private suspend fun download(p: Profile, wanted: Set<String>, from: Long, to: Long): Boolean {
        val id = p.id
        val c = credentials(p)
        val url = when (p.login) {
            Login.XTREAM -> try { client(p, c).guideUrl } catch (_: SourceException) { "" }
            Login.FREE -> free.guide(p.base)
            else -> c.guideUrl
        }
        if (wanted.isEmpty() || url.isEmpty()) return false
        return try {
            val told = dao.remindedGuide(id).toSet(); val fresh = ArrayList<Programme>()
            http.fetch(url) { s ->
                val batch = ArrayList<Programme>(BATCH)
                XmltvParser.parse(s, wanted, from, to) {
                    batch += Programme(id, it.channel, it.start, it.stop, it.title, it.desc)
                    if (it.channel in told) fresh += batch.last()
                    if (batch.size >= BATCH) { dao.insertProgrammes(batch.toList()); batch.clear() }
                }
                dao.insertProgrammes(batch)
            }
            follow(id, fresh)
            _guideVersion.update { it + 1 }
            true
        } catch (_: SourceException) { false /* Channels simply show no guide. */ }
    }

    private companion object { const val BATCH = 500 }
}

/** Whether [viewer] has this profile. */
fun Profile.isFor(viewer: Long, given: List<Given>) = given.filter { it.profileId == id }.let { l -> l.isEmpty() || l.any { it.viewer == viewer } }
