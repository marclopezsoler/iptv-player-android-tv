package xyz.marclopez.stream.share

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.marclopez.stream.catalog.PLACE_ID
import xyz.marclopez.stream.catalog.Repository
import xyz.marclopez.stream.files.*

/** The places of this device, for the viewer's others. [ready] says whether its own files may be read now; [news] that something came or went. */
class Lending(private val repo: Repository, private val profile: () -> String, private val ready: () -> Boolean, private val news: (Long) -> Unit) : Lender {
    override suspend fun offer(): List<SharedPlace> = repo.dao.allPlaces().filter { it.shared }.let { l -> l.mapNotNull(::offered) + l.filter { it.type == PlaceType.KEPT }.map { SharedPlace(it.id + MARK + saved(), "") } }

    /** Differs whenever something was saved or deleted. Goes along as a place no version takes for one, since older ones refuse a message with a new field. */
    private suspend fun saved() = Link.hex(java.security.MessageDigest.getInstance("SHA-256").digest(repo.dao.kept().filter { it.state == KeptState.DONE }.joinToString { "${it.id}" }.toByteArray()).copyOf(8))
    private val heard = HashMap<String, String>()

    private fun offered(r: PlaceRow): SharedPlace? {
        val p = repo.place(r)
        return if (p.peer.isNotEmpty()) null // that is for its owner to share
        else SharedPlace(r.id, p.name, if (r.type != PlaceType.SMB) null else p.copy(loginToo = false).let { if (p.loginToo) it else it.copy(user = "", pass = "", domain = "") })
    }

    private val taking = Mutex()
    override suspend fun take(from: Paired, places: List<SharedPlace>) = taking.withLock {
        val rows = repo.dao.allPlaces().associateBy { it.id }
        var home: Long? = null
        val good = places.take(100).filter { it.id.length == PLACE_ID && it.id.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        for (s in good) {
            val row = rows[s.id]
            val old = row?.let(repo::place)
            // Nobody can take the place of one that is not theirs.
            if (old != null && old.peer != from.id) continue
            val name = Link.clean(s.name).ifEmpty { from.name }
            val new = s.server?.let { v ->
                val bare = Place(name, host = v.host.take(255), share = v.share.take(255), path = v.path.take(2000), user = v.user, pass = v.pass, domain = v.domain, guest = v.guest, peer = from.id, encrypted = v.encrypted)
                // A login typed here is only ever for the computer it was typed for.
                if (old != null && !v.guest && v.user.isEmpty() && old.host == bare.host) bare.copy(user = old.user, pass = old.pass, domain = old.domain, guest = old.guest) else bare
            } ?: Place(name, peer = from.id)
            val type = if (s.server != null) PlaceType.SMB else PlaceType.PEER
            if (row == null) repo.receivePlace(s.id, type, new, profile()) else if (old != new || row.type != type) repo.dao.savePlace(row.copy(type = type, sealed = repo.seal(new))) else continue
            home = repo.dao.place(s.id)?.profileId
        }
        // Something new in a place that is here already.
        for (s in places.take(100)) if (MARK in s.id) {
            val (id, mark) = s.id.split(MARK, limit = 2)
            val row = repo.dao.place(id)?.takeIf { repo.place(it).peer == from.id && !it.hidden } ?: continue
            if (heard.put(id, mark) != mark) home = row.profileId
        }
        // What is no longer offered is no longer shared.
        for (r in rows.values) if (repo.place(r).peer == from.id && good.none { it.id == r.id }) repo.removePlace(r.id)
        home?.let(news); Unit
    }

    suspend fun left(peer: String) = taking.withLock { for (r in repo.dao.allPlaces()) if (repo.place(r).peer == peer) repo.removePlace(r.id) }

    private class Known(val at: Long, val files: List<SharedFile>, val paths: Map<String, String>)
    private val known = HashMap<String, Known>()
    private val looking = Mutex()

    private suspend fun row(place: String) = if (!ready()) null else repo.dao.place(place)?.takeIf { it.shared && it.type in OWN }

    private suspend fun look(place: String, age: Long): Known? {
        val r = row(place) ?: return null
        return looking.withLock {
            val now = android.os.SystemClock.elapsedRealtime()
            known[place]?.takeIf { now - it.at < age } ?: withContext(Dispatchers.IO) { repo.store(r).use { inventory(it) } }.let { l -> Known(now, l, l.associate { fileId(place, it.path) to it.path }).also { known[place] = it } }
        }
    }
    override suspend fun shares(place: String) = row(place) != null
    override suspend fun files(place: String) = look(place, if (repo.dao.place(place)?.type == PlaceType.KEPT) 0 else 10_000)?.files
    override suspend fun open(place: String, file: String): Reader? {
        val path = look(place, 3600_000)?.paths?.get(file) ?: return null
        return repo.store(row(place) ?: return null).open(path)
    }

    private companion object {
        const val MARK = '#'
        /** What lies on this device itself. */
        val OWN = setOf(PlaceType.FOLDER, PlaceType.FILM, PlaceType.KEPT)
    }
}
