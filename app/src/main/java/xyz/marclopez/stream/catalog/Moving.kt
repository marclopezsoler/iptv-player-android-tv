package xyz.marclopez.stream.catalog

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.marclopez.stream.Prefs
import xyz.marclopez.stream.files.Place
import xyz.marclopez.stream.files.PlaceType
import xyz.marclopez.stream.source.Credentials
import xyz.marclopez.stream.source.FreeSource
import xyz.marclopez.stream.source.Guarded
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.UrlTemplate
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * All of a viewer's things, for another device. Later versions may add to it, never change what is here: old files have to stay readable.
 * It holds logins, so it only ever leaves inside a [Crate].
 */
@Serializable
data class Moved(val version: Int = 1, val profiles: List<MovedProfile> = emptyList(), val settings: Map<String, String> = emptyMap(), /** The PIN as [Locks] keeps it. */ val pin: String = "", val viewers: List<MovedViewer> = emptyList()) {
    override fun toString() = "Moved"
}

@Serializable data class MovedViewer(val id: Long, val name: String, val lastUsed: Long = 0, val locked: Boolean = false, val kids: Boolean = false)
/** A category somebody for kids can see. */
@Serializable data class MovedAllowed(val viewer: Long, val kind: String, val id: String)
/** What everybody but number 0 has in a profile. Versions before viewers pass over it, and take over number 0 alone. */
@Serializable class MovedShare(val viewer: Long, val notes: List<Note> = emptyList(), val watched: List<MovedWatch> = emptyList())

/** [notes], [locks] and [watched] of a playlist name its entries by what [Moving] can work out again anywhere. */
@Serializable
data class MovedProfile(
    val name: String, val login: String, val base: String = "", val account: Credentials = Credentials(),
    val expiresAt: Long? = null, val maxConnections: Int? = null, val timezone: String? = null, val liveFormat: String? = null,
    val notes: List<Note> = emptyList(), val locks: List<MovedLock> = emptyList(), val watched: List<MovedWatch> = emptyList(),
    val categories: List<MovedCategory> = emptyList(), val places: List<MovedPlace> = emptyList(),
    /** For an imported playlist: how much is in it, and what it is called in here. */
    val size: Int = 0, val file: String = "",
    val others: List<MovedShare> = emptyList(),
    val allowed: List<MovedAllowed> = emptyList(),
    /** Who it is for, or nobody if it is for all. */
    val given: List<Long> = emptyList(),
    /** What others than children do not see. */
    val denied: List<MovedAllowed> = emptyList(),
) { override fun toString() = "MovedProfile" }

@Serializable data class MovedLock(val kind: String, val category: Boolean, val key: String, val locked: Boolean, val name: String = "", val year: Int? = null)
@Serializable data class MovedWatch(val key: String, val times: Int, val lastAt: Long)
@Serializable data class MovedCategory(val kind: String, val id: String, val name: String, val position: Int, val hidden: Boolean, val adult: Boolean)
@Serializable data class MovedPlace(val id: String, val place: Place) { override fun toString() = "MovedPlace" }

/** Packs everything up, and unpacks it elsewhere. Unpacking only ever adds: nothing on the device is removed. */
class Moving(private val db: Db, private val secrets: Secrets, private val files: File, private val prefs: Prefs, private val filesName: () -> String, private val mainName: () -> String = { "Main viewer" }, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.dao()
    private fun list(id: Long) = File(files, "playlist-$id.m3u")
    private val json = Json { ignoreUnknownKeys = true }

    // ---- Out

    suspend fun pack(to: OutputStream) = withContext(Dispatchers.IO) {
        val order = dao.profilesByUse()
        val rows = dao.profileRows().first().map { it.open(secrets) }.sortedBy { order.indexOf(it.id) }
        val zip = ZipOutputStream(to)
        val all = Moved(profiles = rows.mapIndexed { n, p -> describe(p, n) }, settings = settings(), pin = dao.gate()?.let { secrets.show(it.pin) }.orEmpty(), viewers = dao.viewers().map { MovedViewer(it.id, it.name, it.lastUsed, it.locked, it.kids) })
        zip.putNextEntry(ZipEntry(DATA)); zip.write(json.encodeToString(Moved.serializer(), all).toByteArray()); zip.closeEntry()
        rows.forEachIndexed { n, p -> if (p.login == Login.FILE) { zip.putNextEntry(ZipEntry("list-$n.m3u")); playlist(p, zip); zip.closeEntry() } }
        zip.finish()
    }

    private suspend fun describe(p: Profile, n: Int): MovedProfile {
        val own = p.login == Login.LINK || p.login == Login.FILE
        val names = HashMap<Pair<Kind, String>, String?>()
        // The names of a playlist's entries are made with a key that stays on this device. What they were made from is not.
        suspend fun out(kind: Kind, key: String): String? = if (!own) key else names.getOrPut(kind to key) {
            if (kind == Kind.SERIES && '|' in key) SAME + key
            else (if (kind == Kind.SERIES) dao.episodeAddress(p.id, key) else dao.item(p.id, kind, key)?.url)?.let { MADE + UrlTemplate.keyOf(secrets.show(it)) }
        }
        val places = if (p.login == Login.FILES) dao.places(p.id).filter { it.type == PlaceType.SMB && !it.hidden } else emptyList()
        val here = places.mapTo(HashSet()) { it.id }
        suspend fun notes(o: Long) = dao.notes(o).filter { !it.gone && it.what != What.CLEARED && (p.login != Login.FILES || it.place() == null || it.place() in here) }.mapNotNull { named(it, ::out) }
            .filter { p.login != Login.FILES || it.what != What.LISTED || it.key.substringAfter('|').substringAfter('|').take(PLACE_ID) in here }
        suspend fun watched(o: Long) = dao.watchedRows(o).mapNotNull { w -> out(Kind.LIVE, w.key)?.let { MovedWatch(it, w.times, w.lastAt) } }
        val categories = p.login.kinds.flatMap { dao.categoriesOnce(p.id, it) }
        return MovedProfile(
            p.name, p.login.name, p.base, secrets.open(p.secret), p.expiresAt, p.maxConnections, p.timezone, p.liveFormat,
            notes(p.id),
            dao.lockRows(p.id).first().filter { p.login != Login.FILES || it.category || it.key.take(PLACE_ID) in here }.mapNotNull { l -> (if (l.category) l.key else out(l.kind, l.key))?.let { MovedLock(l.kind.name, l.category, it, l.locked, l.name, l.year) } },
            watched(p.id),
            // What the viewer changed; the rest comes with the catalogue.
            categories.filter { it.hidden != it.adult || it.position < 0 }.map { MovedCategory(it.kind.name, it.remoteId, it.name, it.position, it.hidden, it.adult) },
            places.map { MovedPlace(it.id, it.open(secrets).copy(peer = "", uri = "", loginToo = false)) },
            if (p.login == Login.FILE) size(p.id) else 0, if (p.login == Login.FILE) "list-$n.m3u" else "",
            dao.viewers().filter { it.id != 0L }.map { own(p.id, it.id).let { o -> MovedShare(it.id, notes(o), watched(o)) } },
            dao.allowedRows(p.id).map { MovedAllowed(it.viewer, it.kind.name, it.category) },
            dao.given().filter { it.profileId == p.id }.map { it.viewer },
            dao.deniedRows(p.id).map { MovedAllowed(it.viewer, it.kind.name, it.category) },
        )
    }
    private suspend fun size(p: Long) = Kind.entries.sumOf { dao.count(p, it) }

    /** An imported playlist is not kept as a file once it was read, so it is written again from the catalogue. */
    private suspend fun playlist(p: Profile, to: OutputStream) {
        val kept = list(p.id)
        if (kept.exists()) { kept.inputStream().use { it.copyTo(to) }; return }
        val c = secrets.open(p.secret); val template = UrlTemplate(c.username, c.password)
        fun clean(s: String?) = s.orEmpty().map { if (it == '"') '\'' else if (it.isISOControl()) ' ' else it }.joinToString("")
        val out = to.bufferedWriter()
        fun entry(title: String, group: String, logo: String?, epg: String?, sealed: String?) {
            val url = sealed?.let { template.fill(secrets.show(it)) }?.takeIf { it.isNotEmpty() } ?: return
            out.write("#EXTINF:-1 tvg-id=\"${clean(epg)}\" tvg-logo=\"${clean(logo)}\" group-title=\"${clean(group)}\",${title.map { if (it.isISOControl()) ' ' else it }.joinToString("")}\n$url\n")
        }
        out.write("#EXTM3U\n")
        for (kind in Kind.entries) {
            var last = 0L
            while (true) {
                val some = dao.itemsAfter(p.id, kind, last, 500).ifEmpty { null } ?: break
                last = some.last().id
                for (i in some) if (kind != Kind.SERIES) entry(i.rawTitle, i.categoryId, i.poster, i.epgId, i.url)
                else for (e in dao.episodes(p.id, i.key)) entry(if (e.season > 99 || e.number > 9999) i.rawTitle else "${i.rawTitle} S%02dE%02d ${e.title}".format(java.util.Locale.ROOT, e.season, e.number).trim(), i.categoryId, i.poster, null, e.url)
            }
        }
        out.flush()
    }

    private fun settings() = mapOf(
        "audio" to prefs.audio, "subs" to prefs.subs, "subSize" to "${prefs.subSize}", "subColour" to "${prefs.subColour}", "shape" to "${prefs.shape}", "backup" to prefs.backup.name, "matchRate" to "${prefs.matchRate}", "livePreview" to "${prefs.livePreview}",
        "startLast" to "${prefs.startLast}", "alwaysDecode" to "${prefs.alwaysDecode}", "outsideArt" to "${prefs.outsideArt}", "askArt" to "${prefs.askArt}",
        "arrival" to prefs.arrival.name, "view" to prefs.view.name, "style" to prefs.style.name,
    )

    // ---- In

    /** Reads all of it before anything is touched, so that half a file changes nothing. Returns the profile to show, or null if there was none. */
    suspend fun unpack(from: InputStream): Long? = withContext(Dispatchers.IO) {
        files.listFiles { f -> f.name.startsWith("playlist") && f.name.endsWith(".tmp") }?.forEach { it.delete() }
        val lists = HashMap<String, File>()
        try {
            var all: Moved? = null
            val zip = ZipInputStream(from)
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name == DATA && all == null) all = json.decodeFromString(Moved.serializer(), some(zip))
                else if (LISTS.matches(e.name) && e.name !in lists && all?.profiles?.any { it.file == e.name } == true)
                    { val f = File.createTempFile("playlist", ".tmp", files); lists[e.name] = f; f.outputStream().use { Guarded(zip, Guarded.LIST).copyTo(it) } }
            }
            // The end of the zip is not the end of the crate, and only that proves that nothing is missing.
            while (from.read() >= 0) Unit
            val moved = all ?: throw CrateException()
            val fresh = dao.profileRows().first().isEmpty()
            val copied = ArrayList<File>()
            // All of it or nothing, also when the storage is full or the app is closed on the way.
            val shown = try { db.withTransaction { take(moved, lists, copied) } } catch (e: Throwable) { copied.forEach { it.delete() }; throw e }
            if (fresh && shown != null) apply(moved.settings)
            shown
        } catch (e: IllegalArgumentException) { throw CrateException() } catch (e: java.util.zip.ZipException) { throw CrateException() } finally { lists.values.forEach { it.delete() } }
    }

    private fun some(s: InputStream): String {
        val out = java.io.ByteArrayOutputStream(); val part = ByteArray(1 shl 16)
        while (true) { val n = s.read(part); if (n < 0) break; out.write(part, 0, n); if (out.size() > LARGEST) throw IOException("too much data") }
        return out.toString("UTF-8")
    }

    private suspend fun take(all: Moved, lists: Map<String, File>, copied: MutableList<File>): Long? {
        val before = dao.profileRows().first().map { it.open(secrets) }
        val seats = seat(all.viewers, before.isEmpty())
        var shown: Long? = null; var order = clock()
        // The one used last comes last, and so ends up first.
        for (m in all.profiles.asReversed()) {
            val login = Login.entries.find { it.name == m.login } ?: continue
            if (!sound(m, login) || (login == Login.FILE && lists[m.file] == null)) continue
            val name = m.name.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(60).ifEmpty { login.name }
            val twin = before.find { it.login == login && same(it, m) }
            val id = twin?.id?.also { dao.touch(it, order++) } ?: dao.enter(
                Profile(name = if (login == Login.FILES) filesName() else name, login = login, base = m.base, secret = secrets.seal(m.account), lastUsed = order++, expiresAt = m.expiresAt, maxConnections = m.maxConnections, timezone = m.timezone, liveFormat = m.liveFormat).row(secrets), order,
            )
            val own = login == Login.LINK || login == Login.FILE
            fun back(key: String): String? = if (!own) key else if (key.startsWith(MADE)) secrets.id(key.drop(1)) else if (key.startsWith(SAME)) key.drop(1) else null
            if (twin == null) {
                lists[m.file]?.takeIf { login == Login.FILE }?.let { copied += list(id); it.copyTo(list(id), overwrite = true) }
                // The catalogue takes these over when it arrives.
                for ((kind, l) in m.categories.groupBy { kind(it.kind) }) if (kind != null) dao.insertCategories(l.map { Category(id, kind, it.id, it.name, it.position, it.hidden, it.adult) })
            }
            for (x in m.places) if (PLACE.matches(x.id) && dao.place(x.id) == null) dao.savePlace(xyz.marclopez.stream.files.PlaceRow(x.id, id, PlaceType.SMB, x.place.copy(peer = "", uri = "", loginToo = false).seal(secrets)))
            val locked = dao.lockRows(id).first().mapTo(HashSet()) { Triple(it.kind, it.category, it.key) }
            for (l in m.locks) {
                val kind = kind(l.kind) ?: continue; val key = (if (l.category) l.key else back(l.key)) ?: continue
                // Something opened for good elsewhere does not open here what this device keeps locked.
                if (Triple(kind, l.category, key) !in locked && (l.locked || twin == null)) dao.lock(Lock(id, kind, l.category, key, l.locked, l.name, l.year))
            }
            for (x in m.others + MovedShare(0, m.notes, m.watched)) {
                val o = own(id, seats[x.viewer] ?: continue)
                // Habits cannot be joined: whoever has some here keeps them.
                if (dao.watchedRows(o).isEmpty()) dao.saveWatched(x.watched.mapNotNull { w -> back(w.key)?.let { Watched(o, it, w.times.coerceIn(0, 1_000_000), minOf(w.lastAt, clock())) } })
                dao.merge(o, x.notes.filter { !it.gone && it.what != What.CLEARED }.mapNotNull { named(it) { _, k -> back(k) } }, clock())
            }
            // One that was here already stays with whom it was.
            if (twin == null) dao.saveGiven(m.given.mapNotNull { seats[it] }.map { Given(id, it) })
            // Whoever has something chosen here keeps to that.
            val chosen = dao.allowedRows(id).mapTo(HashSet()) { it.viewer }
            for (x in m.allowed) { val v = seats[x.viewer] ?: continue; if (v !in chosen) dao.allow(Allowed(v, id, kind(x.kind) ?: continue, x.id)) }
            val kept = dao.deniedRows(id).mapTo(HashSet()) { it.viewer }
            dao.denyAll(m.denied.mapNotNull { x -> Denied(seats[x.viewer]?.takeIf { it !in kept } ?: return@mapNotNull null, id, kind(x.kind) ?: return@mapNotNull null, x.id) })
            shown = id
        }
        dao.nobodyWithout()
        // Without it, what was locked there would lie open here.
        if (dao.gate() == null && all.pin.count { it == ':' } == 2) dao.saveGate(Gate(pin = secrets.hide(all.pin), shut = true))
        return shown
    }

    /** Whose number here each viewer in the file gets: that of the same name, or a new one. Without names on one of the two sides, its things go to a single viewer of the other. */
    private suspend fun seat(theirs: List<MovedViewer>, fresh: Boolean): Map<Long, Long> {
        if (theirs.all { it.name.isBlank() }) return mapOf(0L to dao.viewer().also { if (fresh && theirs.any { v -> v.locked }) dao.lockViewer(it, true) })
        val seats = HashMap<Long, Long>()
        val now = clock(); val nobody = dao.viewers().all { it.name.isEmpty() }
        // Never a child first: the main one cannot be one.
        for ((n, v) in theirs.sortedWith(compareBy({ it.kids }, { it.id })).withIndex()) {
            val name = listName(v.name.map { if (it.isISOControl()) ' ' else it }.joinToString(""))
            val id = when {
                // The main one here has no name yet, and is alone: the main one there.
                n == 0 && nobody -> { if (name != null) dao.renameViewer(0, name); 0L }
                // Two main ones without a name.
                name == null && dao.viewers().any { it.id == 0L && it.name.isEmpty() } -> 0L
                else -> (name ?: mainName()).let { x -> dao.viewers().find { nameKey(it.name) == nameKey(x) }?.id ?: dao.admit(x, now) } ?: continue
            }
            seats[v.id] = id
            if (v.locked) dao.lockViewer(id, true)
            if (v.kids && id != dao.viewers().minOf { it.id }) dao.setKids(id, true)
            // A new device goes on with whoever used the old one last.
            if (fresh && nobody) dao.useViewer(id, minOf(v.lastUsed, now))
        }
        // What the file has under no name at all, such as channels hidden from everybody.
        if (0L !in seats) dao.viewers().firstOrNull()?.let { seats[0] = it.id }
        return seats
    }

    /** The file may come from somebody else, together with its password. */
    private fun sound(m: MovedProfile, login: Login) = when (login) {
        Login.XTREAM -> m.base.toHttpUrlOrNull() != null
        Login.LINK -> m.account.playlistUrl.toHttpUrlOrNull() != null
        Login.FREE -> m.base in FreeSource.COUNTRIES
        Login.FILE, Login.FILES -> true
    }

    private suspend fun same(p: Profile, m: MovedProfile): Boolean = when (p.login) {
        Login.XTREAM -> p.base.toHttpUrlOrNull()?.host == m.base.toHttpUrlOrNull()?.host && secrets.open(p.secret).username == m.account.username
        Login.LINK -> secrets.open(p.secret).playlistUrl == m.account.playlistUrl
        Login.FREE -> p.base == m.base
        Login.FILES -> true
        Login.FILE -> p.name == m.name && size(p.id) == m.size
    }

    private fun apply(s: Map<String, String>) {
        fun on(k: String) = s[k]?.toBooleanStrictOrNull()
        s["audio"]?.take(20)?.let { prefs.audio = it }; s["subs"]?.take(20)?.let { prefs.subs = it }
        s["subSize"]?.toIntOrNull()?.takeIf { it in 0..2 }?.let { prefs.subSize = it }
        s["subColour"]?.toIntOrNull()?.takeIf { it in xyz.marclopez.stream.ui.SUB_COLOURS.indices }?.let { prefs.subColour = it }
        s["backup"]?.let { b -> BackupOrder.entries.find { it.name == b } }?.let { prefs.backup = it }
        s["shape"]?.toIntOrNull()?.takeIf { it in xyz.marclopez.stream.ui.SHAPES.indices }?.let { prefs.shape = it }
        on("matchRate")?.let { prefs.matchRate = it }; on("livePreview")?.let { prefs.livePreview = it }; on("startLast")?.let { prefs.startLast = it }; on("alwaysDecode")?.let { prefs.alwaysDecode = it }
        // Somebody who was never asked there is asked here.
        if (on("askArt") != true) on("outsideArt")?.let { prefs.outsideArt = it }
        xyz.marclopez.stream.ui.Arrival.entries.find { it.name == s["arrival"] }?.let { prefs.arrival = it }
        xyz.marclopez.stream.ui.View.entries.find { it.name == s["view"] }?.let { prefs.view = it }
        xyz.marclopez.stream.ui.Style.entries.find { it.name == s["style"] }?.let { prefs.style = it }
    }

    private companion object {
        const val DATA = "data.json"
        const val LARGEST = 64 shl 20
        /** In front of a name that has to be made again from what follows, and of one that is the same everywhere. */
        const val MADE = "="; const val SAME = "~"
        val LISTS = Regex("list-\\d{1,3}\\.m3u")
        val PLACE = Regex("[0-9a-f]{$PLACE_ID}")
        fun kind(s: String) = Kind.entries.find { it.name == s }
    }
}

/** The same note with every title in it called what [name] says, or null if that knows none. */
internal suspend fun named(n: Note, name: suspend (Kind, String) -> String?): Note? {
    suspend fun titled(s: String): String? { val kind = Kind.entries.find { it.name == s.substringBefore('|') } ?: return null; return name(kind, s.substringAfter('|'))?.let { keyOf(kind, it) } }
    return when (n.what) {
        What.FAVOURITE, What.CHOSEN -> n.copy(key = titled(n.key) ?: return null)
        What.PROGRESS -> n.copy(key = titled(n.key) ?: return null, text = n.text?.let { t -> titled(n.key.substringBefore('|') + "|" + t)?.substringAfter('|') ?: return null })
        What.LISTED -> n.copy(key = n.key.substringBefore('|') + "|" + (titled(n.key.substringAfter('|')) ?: return null))
        What.HIDDEN -> n.copy(key = name(Kind.LIVE, n.key) ?: return null)
        What.REMINDER -> n.copy(key = n.key.substringBefore('|') + "|" + (name(Kind.LIVE, n.key.substringAfter('|')) ?: return null))
        What.LEAD -> n.copy(key = name(Kind.SERIES, n.key) ?: return null)
        else -> n
    }
}
