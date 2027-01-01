package xyz.marclopez.stream

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.files.Kept
import xyz.marclopez.stream.files.KeptState
import xyz.marclopez.stream.share.*
import xyz.marclopez.stream.source.Kind

/** A recording that is planned or running, here or, with a [device], on another one of the viewer's. */
data class Planned(val id: Long, val source: Long, val key: String, val channel: String, val title: String, val start: Long, val stop: Long, val running: Boolean, val device: String? = null, val where: String = "") {
    /** Made for the programme [x], and not merely long enough to have it too. */
    fun isFor(x: Programme) = start == x.start - EARLY
    fun has(x: Programme) = start <= x.start && stop >= x.stop
}

private val Kept.open get() = recording && (state == KeptState.WAITING || state == KeptState.RUNNING)

/** The recordings of this device and of the others that answered, in the order they begin. */
fun planned(here: List<Kept>, far: Map<String, List<Planned>>, now: Long): List<Planned> =
    (here.filter { it.open }.map { Planned(it.id, it.source, it.key, it.detail, it.title, it.start, it.stop, it.state == KeptState.RUNNING) } + far.values.flatten().filter { it.stop > now }).sortedWith(compareBy({ it.start }, { it.id }))

/** The one that says most about the channel [key]: what runs, or else what comes first. */
fun List<Planned>.on(source: Long, key: String): Planned? = filter { it.source == source && it.key == key }.let { l -> l.firstOrNull { it.running } ?: l.firstOrNull() }
/** The one that will have the programme [x]. One made for it goes before one that only happens to. */
fun List<Planned>.of(source: Long, key: String, x: Programme): Planned? = filter { it.source == source && it.key == key }.let { l -> l.firstOrNull { it.isFor(x) } ?: l.firstOrNull { it.has(x) } }

/** What other devices may do with the recordings of this one: see those of sources both have, add one and take one back. */
class TapeDesk(private val repo: Repository, private val secrets: Secrets, private val record: suspend (Item, String, Long, Long) -> Boolean, private val drop: suspend (Kept) -> Unit, private val told: (Paired, List<Tape>) -> Unit = { _, _ -> }, private val clock: () -> Long = System::currentTimeMillis) : Tapes {
    override suspend fun sources(): Map<Long, String> = repo.everyProfile().first().mapNotNull { p -> p.identity(secrets)?.takeIf { p.login != Login.FILES }?.let { p.id to it } }.toMap()
    private suspend fun rows() = repo.dao.kept().filter { it.open }
    override suspend fun plans(): List<Tape> = rows().filter { x -> repo.dao.item(x.source, Kind.LIVE, x.key)?.let { repo.mayShow(it) } == true }
        .map { Tape(it.id, it.source, it.key, it.detail, it.title, it.start, it.stop, it.state == KeptState.RUNNING) }

    override suspend fun add(source: Long, w: Wish): Outcome {
        val now = clock()
        if (w.stop <= now || w.stop <= w.start || w.stop - maxOf(w.start, now) > LONGEST || w.start > now + AHEAD) return Outcome.UNKNOWN
        // Numbers alone may mean something else after the provider changed its list, so the name has to agree.
        val c = (repo.dao.item(source, Kind.LIVE, w.key)?.takeIf { it.rawTitle == w.channel } ?: repo.dao.titled(source, Kind.LIVE, w.channel))?.takeIf { repo.mayShow(it) } ?: return Outcome.UNKNOWN
        val open = rows()
        if (open.any { it.source == source && it.key == c.key && it.start == w.start }) return Outcome.DONE
        if (open.size >= MOST) return Outcome.NOWHERE
        return if (record(c, w.title.filterNot { it.isISOControl() }.take(200).ifBlank { c.title }, w.start, w.stop)) Outcome.DONE else Outcome.NOWHERE
    }
    override suspend fun drop(id: Long) { if (plans().any { it.id == id }) rows().find { it.id == id }?.let { drop.invoke(it) } }

    override fun told(peer: Paired, plans: List<Tape>) = told.invoke(peer, plans)

    private companion object { const val LONGEST = 12 * 3_600_000L; const val AHEAD = 30 * 86_400_000L; const val MOST = 200 }
}

/** Every recording there is to come, wherever it will be made, and the way to ask another device for one. */
class Plans(private val app: StreamApp) {
    /** The sources each device that answered has too. */
    private val shared = java.util.concurrent.ConcurrentHashMap<String, Set<Long>>()
    private val far = MutableStateFlow<Map<String, List<Planned>>>(emptyMap())
    val all: StateFlow<List<Planned>> by lazy { combine(app.keeper.rows, far) { a, b -> planned(a, b, System.currentTimeMillis()) }.stateIn(app.scope, SharingStarted.Eagerly, emptyList()) }
    val desk by lazy { TapeDesk(app.repo, app.secrets, app.keeper::record, app.keeper::end, ::told) }

    /** Devices that can record [source] for this one, as they have answered since Stream was opened. */
    fun others(source: Long): List<Paired> = app.nearby.trusted.filter { it.sync && source in shared[it.id].orEmpty() }

    /** The same, after asking once more those that have not answered. They may have been switched on since. */
    suspend fun othersNow(source: Long): List<Paired> {
        if (app.nearby.trusted.any { it.sync && !shared.containsKey(it.id) }) withTimeoutOrNull(1500) { look(true) }
        return others(source)
    }

    private fun told(p: Paired, l: List<Tape>) = far.update { m -> m + (p.id to l.map { Planned(it.id, it.source, it.key, Link.clean(it.channel), it.title.filterNot { c -> c.isISOControl() }.take(200), it.start, it.stop, it.running, p.id, p.name) }) }

    /** Tells the others whenever something changes in what this device will record. */
    suspend fun tell() = app.keeper.rows.map { l -> l.filter { it.open }.map { Triple(it.id, it.state, it.stop) } }.distinctUntilChanged().drop(1).collectLatest { delay(1500); look(true) }

    private suspend fun ask(p: Paired, search: Boolean, add: ((String) -> Wish)? = null, of: Long = 0, drop: Long? = null): Outcome? {
        val names = desk.sources().mapValues { Link.sourceName(p, it.value) }
        // It hears only of sources it is known to have.
        val own = desk.plans(); val known = shared[p.id].orEmpty()
        val r = app.nearby.book(p.id, Booking(names.values.toSet(), add?.let { it(names[of] ?: return Outcome.UNKNOWN) }, drop, own.filter { it.source in known }.mapNotNull { x -> names[x.source]?.let { Plan(x.id, it, x.key, x.channel, x.title, x.start, x.stop, x.running) } }), search) ?: return null
        val mine = names.entries.associate { it.value to it.key }
        val now = r.sources.mapNotNullTo(HashSet()) { mine[it] }
        shared[p.id] = now
        told(p, r.plans.take(200).mapNotNull { x -> mine[x.source]?.let { Tape(x.id, it, x.key, x.channel, x.title, x.start, x.stop, x.running) } })
        if (own.any { it.source in now && it.source !in known }) ask(p, false)
        return Outcome.entries.find { it.name == r.how } ?: Outcome.UNKNOWN
    }

    private val looking = Mutex()
    private var looked = 0L
    /** Asks the other devices what they have planned. One that is off keeps what it said last. */
    suspend fun look(force: Boolean = false) = looking.withLock {
        val now = android.os.SystemClock.elapsedRealtime()
        if (app.prefs.closed || !force && looked > 0 && now - looked < 20_000) return@withLock
        looked = now
        val l = app.nearby.trusted.filter { it.sync }
        far.update { m -> m.filterKeys { k -> l.any { it.id == k } } }
        coroutineScope { l.map { p -> async { ask(p, false) } }.awaitAll() }; Unit
    }

    /** Null when the device did not answer. */
    suspend fun add(device: String, c: Item, title: String, start: Long, stop: Long): Outcome? {
        val p = app.nearby.trusted.find { it.id == device } ?: return null
        return ask(p, true, { Wish(it, c.key, c.rawTitle, title, start, stop) }, c.profileId).also { if (it == Outcome.DONE) soon() }
    }
    /** Ends a recording, of which what there is stays, or takes back one still to come. False when its device did not answer. */
    suspend fun cancel(x: Planned): Boolean {
        if (x.device == null) { app.repo.dao.kept(x.id)?.let { app.keeper.end(it) }; return true }
        val p = app.nearby.trusted.find { it.id == x.device } ?: return false
        return (ask(p, true, drop = x.id) != null).also { if (it) soon() }
    }
    /** What was asked for takes a moment to begin or end. */
    private fun soon() { app.scope.launch { delay(4000); look(true) } }
}
