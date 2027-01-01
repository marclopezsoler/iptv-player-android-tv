package xyz.marclopez.stream.share

import xyz.marclopez.stream.source.SourceException
import xyz.marclopez.stream.source.Problem
import kotlinx.coroutines.CompletableDeferred
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.marclopez.stream.catalog.Secrets
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.GeneralSecurityException
import kotlin.coroutines.resume

/** A TV with Stream open on the same network. */
data class Tv(val id: String, val name: String, val host: InetAddress, val port: Int, /** It only answers for syncing and shared files; nothing can be played on it. */ val phone: Boolean = false, /** It can tell that something is playing on it. */ val asks: Boolean = false, /** It can say who watches on it. */ val tells: Boolean = false)

/** Phones and TVs find and trust each other here, without anybody in between. */
class Nearby(private val context: Context, private val secrets: Secrets, /** This device is carried around. */ private val roams: () -> Boolean = { false }) {
    /** Shares places with the viewer's other devices. Null while the session is closed. */
    var lender: () -> Lender? = { null }
    /** The recordings of this device, for the viewer's others. Null while the session is closed. */
    var tapes: () -> Tapes? = { null }
    /** Nothing more is wanted from a device: what it shared goes. */
    var left: (String) -> Unit = {}
    /** Who watches here. Null while the session is closed. */
    var people: () -> People? = { null }
    @Volatile private var port = 0
    private val store = context.getSharedPreferences("nearby", Context.MODE_PRIVATE)
    private val homes by lazy { Homes(store, secrets, roams) { Homes.around(context) } }
    /** Whether the viewer's devices may be looked for on this network without being asked to. */
    fun home() = homes.here()
    /** The same, now and whenever it changes. */
    fun homeOrNot() = homes.watch(Homes.moves(context))
    private val nsd by lazy { context.getSystemService(Context.NSD_SERVICE) as NsdManager }
    private val me by lazy {
        val id = store.getString("id", null) ?: Link.newId().also { store.edit().putString("id", it).apply() }
        Link.Me(id, Link.clean(Settings.Global.getString(context.contentResolver, "device_name") ?: "").ifEmpty { Link.clean(Build.MODEL) })
    }

    private var _trusted by mutableStateOf(try { Json.decodeFromString<List<Paired>>(secrets.show(store.getString("trusted", "")!!).ifEmpty { "[]" }) } catch (_: IllegalArgumentException) { emptyList() })
    val trusted: List<Paired> get() = _trusted
    private fun keep(l: List<Paired>) { _trusted = l; store.edit().putString("trusted", secrets.hide(Json.encodeToString(l))).apply() }
    @Synchronized private fun trust(p: Paired) = keep((listOf(p.copy(sync = syncing)) + trusted.filterNot { it.id == p.id }).take(20))
    @Synchronized fun forget(p: Paired) { keep(trusted.filterNot { it.id == p.id }); if (trusted.none { it.sync }) homes.forget(); left(p.id) }
    @Synchronized private fun change(id: String, how: (Paired) -> Paired) { if (trusted.any { it.id == id }) keep(trusted.map { if (it.id == id) how(it) else it }) }
    fun sync(p: Paired, on: Boolean) { change(p.id) { it.copy(sync = on) }; if (!on) left(p.id) }

    private val desk = object : Desk {
        override suspend fun seats(peer: String): List<Seat> {
            val who = trusted.find { it.id == peer }?.who.orEmpty()
            return people()?.all().orEmpty().map { Seat(it.id, it.name, who[it.id].orEmpty(), it.kids, it.locked) }
        }
        override suspend fun decide(peer: String, all: List<Match>): Set<String> {
            val here = people() ?: return emptySet()
            val links = LinkedHashMap<Long, String>()
            // Those that are here first: a new one with the name of one of them is that one, and nobody is two.
            for (x in all.sortedBy { it.id == null }) {
                if (!x.link.matches(LINK) || x.link in links.values) continue
                val id = if (x.id == null) here.add(Link.clean(x.name), x.kids) else x.id.takeIf { i -> here.all().any { it.id == i } }
                if (id != null && id !in links) links[id] = x.link
            }
            change(peer) { it.copy(who = links) }
            return links.values.toSet()
        }
    }
    /** Who watches on [tv], and who of them is somebody here. Null when it did not answer. */
    suspend fun seats(tv: Tv): List<Seat>? { val p = trusted.find { it.id == tv.id && it.sync } ?: return null; return reach(tv, 15_000) { Link.who(it, me, p) }?.first }
    /** Nothing has to be decided with [tv]: one viewer on each, or an older version. */
    fun simple(tv: Tv) = change(tv.id) { it.copy(who = null) }
    /**
     * Who is who: [same] are viewers here with the number they have there, [there] those to add there, by name, and [here] those from there
     * to add here. Everybody else stays on their own device. False when it could not be told; then all is as it was.
     */
    suspend fun decide(tv: Tv, same: Map<Long, Long>, there: Map<Long, String>, here: List<Seat>): Boolean = one.withLock {
        val p = trusted.find { it.id == tv.id && it.sync } ?: return false
        val kids = people()?.all().orEmpty().filter { it.kids }.mapTo(HashSet()) { it.id }
        val mine = same.mapValues { (_, id) -> Match(Link.newId(), id) } + there.mapValues { (v, name) -> Match(Link.newId(), name = name.ifEmpty { me.name }, kids = v in kids) }
        val theirs = here.associateWith { Match(Link.newId(), it.id) }
        val done = reach(tv, 20_000) { Link.who(it, me, p, mine.values + theirs.values) }?.second ?: return false
        val links = LinkedHashMap(mine.filterValues { it.link in done }.mapValues { it.value.link })
        for ((seat, x) in theirs) if (x.link in done) people()?.add(seat.name.ifEmpty { tv.name }, seat.kids)?.let { if (it !in links) links[it] = x.link }
        change(tv.id) { it.copy(who = links) }
        true
    }
    /** A viewer is deleted here. Whoever gets the number next is somebody else. */
    /** [viewer] is deleted here. Where it was never said who is who, the [main] one stood for the other device: nobody takes their place unasked. */
    @Synchronized fun unlink(viewer: Long, main: Boolean = false) { if (trusted.any { it.who?.containsKey(viewer) ?: main }) keep(trusted.map { p -> p.copy(who = p.who?.minus(viewer) ?: if (main) emptyMap() else null) }) }

    /** The screen for adding a phone is open. */
    var pairing by mutableStateOf(false)
    /** The screen for syncing is open: a device added now is one to sync with. */
    var syncing by mutableStateOf(false)
    var asking by mutableStateOf<Asking?>(null); private set

    private suspend fun ask(name: String, number: String): Boolean {
        val a = Asking(name, number)
        asking = a
        return try { a.answer.await() } finally { if (asking === a) asking = null }
    }

    /** On a TV, until cancelled: can be found by phones, and plays what a trusted one sends. */
    suspend fun serve(phone: Boolean = false, book: () -> Book?, play: suspend (Handed, Paired) -> Answer) = withContext(Dispatchers.IO) {
        // The same place every time if it is free, so that others find it without searching.
        val server = try { ServerSocket(PORT) } catch (_: IOException) { try { ServerSocket(0) } catch (_: IOException) { return@withContext } }
        val sign = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) = Unit
            override fun onServiceUnregistered(i: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) = Unit
        }
        val info = NsdServiceInfo().apply { serviceName = me.id; serviceType = TYPE; port = server.localPort; setAttribute("name", me.name); setAttribute("asks", "1"); setAttribute("viewers", "1"); if (phone) setAttribute("phone", "1") }
        port = server.localPort
        val up = runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, sign) }.isSuccess
        val seats = Semaphore(8)
        try {
            coroutineScope {
                launch { try { awaitCancellation() } finally { runCatching { server.close() } } }
                while (true) {
                    val s = server.accept()
                    if (!Link.near(s.inetAddress) || !seats.tryAcquire()) { s.close(); continue }
                    launch {
                        try {
                            s.soTimeout = 5000
                            val held = CompletableDeferred<Unit>()
                            var reads = false
                            val sharing = lender()?.let { l -> Link.Sharing(l, port, { p, at -> if (at in 1..65535) change(p.id) { it.copy(host = s.inetAddress.hostAddress.orEmpty(), port = at) } }) { if (!readers.enter()) throw IOException("busy"); reads = true; held.complete(Unit) } }
                            try { Link.within(s, 90_000, held) { Link.receive(s, me, { id -> trusted.find { it.id == id } }, if (pairing && asking == null) ::ask else null, ::trust, book(), { p -> change(p.id) { it.copy(last = System.currentTimeMillis()) } }, sharing, desk, tapes(), play) } } finally { if (reads) readers.leave() }
                        } catch (e: Exception) { if (e is CancellationException) throw e } finally { s.close(); seats.release() }
                    }
                }
            }
        } catch (_: IOException) { } finally { port = 0; runCatching { server.close() }; if (up) runCatching { nsd.unregisterService(sign) } }
    }

    /** On a phone, until cancelled: reports the TVs there are. */
    suspend fun look(found: (List<Tv>) -> Unit) = look(TYPE, found)
    internal suspend fun look(type: String, found: (List<Tv>) -> Unit) = coroutineScope {
        val tvs = LinkedHashMap<String, Tv>()
        val news = Channel<Pair<NsdServiceInfo, Boolean>>(Channel.UNLIMITED)
        val ear = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(i: NsdServiceInfo) { news.trySend(i to true) }
            override fun onServiceLost(i: NsdServiceInfo) { news.trySend(i to false) }
            override fun onDiscoveryStarted(t: String) = Unit
            override fun onDiscoveryStopped(t: String) = Unit
            override fun onStartDiscoveryFailed(t: String, e: Int) = Unit
            override fun onStopDiscoveryFailed(t: String, e: Int) = Unit
        }
        if (runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, ear) }.isFailure) return@coroutineScope
        try {
            // One at a time: older versions of Android cannot look up two at once.
            for ((i, here) in news) {
                if (i.serviceName == me.id) continue // a TV hears itself too
                if (here) details(i)?.let { tvs[i.serviceName] = it } else tvs.remove(i.serviceName)
                found(tvs.values.toList())
            }
        } finally { runCatching { nsd.stopServiceDiscovery(ear) } }
    }

    @Suppress("DEPRECATION")
    private suspend fun details(i: NsdServiceInfo): Tv? = suspendCancellableCoroutine { c ->
        val r = object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo, e: Int) { if (c.isActive) c.resume(null) }
            override fun onServiceResolved(r: NsdServiceInfo) {
                val host = r.host?.takeIf(Link::near)
                val name = r.attributes["name"]?.let { Link.clean(String(it)) }.orEmpty().ifEmpty { "TV" }
                if (c.isActive) c.resume(host?.let { Tv(i.serviceName, name, it, r.port, r.attributes["phone"] != null, r.attributes["asks"] != null, r.attributes["viewers"] != null) })
            }
        }
        if (runCatching { nsd.resolveService(i, r) }.isFailure && c.isActive) c.resume(null)
    }

    private suspend fun <T> reach(tv: Tv, ms: Long, block: suspend (Socket) -> T): T? {
        val s = Socket()
        return try { Link.within(s, ms) { s.connect(InetSocketAddress(tv.host, tv.port), 4000); s.soTimeout = 5000; block(s) } }
        catch (_: IOException) { null } catch (_: GeneralSecurityException) { null } catch (_: IllegalArgumentException) { null }
    }

    suspend fun send(tv: Tv, what: Handed): Answer {
        val p = trusted.find { it.id == tv.id } ?: return Answer.STRANGER
        // An older TV would not understand the question.
        val said = what.copy(how = if (!tv.asks) "" else what.how.ifEmpty { Handed.ASKS })
        return reach(tv, 80_000) { Link.send(it, me, p, said) } ?: Answer.SILENT
    }

    /** Asks [peer] about its recordings, where it was last or, with [search], wherever it is now. Null when it does not answer, or is too old to. */
    suspend fun book(peer: String, what: Booking, search: Boolean): Booked? {
        val p = trusted.find { it.id == peer && it.sync } ?: return null
        if (!home()) return null
        val known = p.host.takeIf { it.isNotEmpty() }?.let { h -> withContext(Dispatchers.IO) { runCatching { InetAddress.getByName(h) }.getOrNull() } }?.takeIf(Link::near)
        known?.let { h -> reach(Tv(p.id, p.name, h, p.port), 20_000) { Link.book(it, me, p, what) } }?.let { return it }
        if (!search) return null
        val tv = withTimeoutOrNull(5000) { val c = CompletableDeferred<Tv>(); val search = launch { look { l -> l.find { it.id == peer }?.let(c::complete) } }; c.await().also { search.cancel() } } ?: return null
        return reach(tv, 20_000) { Link.book(it, me, p, what) }?.also { change(peer) { it.copy(host = tv.host.hostAddress.orEmpty(), port = tv.port) } }
    }

    private val one = Mutex()
    /** Compares notes with [tv]. Null when the two do not sync. Remembers where it was, for the next time. */
    suspend fun sync(tv: Tv, book: Book): Synced? = one.withLock {
        val p = trusted.find { it.id == tv.id && it.sync } ?: return null
        // Places first: only what is in a place both have is compared.
        lender()?.let { l -> reach(tv, 30_000) { Link.places(it, me, p, Offer(port, l.offer())) }?.let { l.take(p, it.places) } }
        val how = reach(tv, 60_000) { Link.sync(it, me, p, book) } ?: Synced.SILENT
        if (how == Synced.DONE || how == Synced.NOTHING) homes.learn()
        if (how != Synced.SILENT) change(p.id) { it.copy(host = tv.host.hostAddress.orEmpty(), port = tv.port, last = if (how == Synced.DONE) System.currentTimeMillis() else it.last) }
        how
    }
    /** The same with every device whose place is known from before, without searching for it. Tells which answered. */
    suspend fun syncKnown(book: Book): Set<String> {
        val met = HashSet<String>()
        if (!home()) return met
        for (p in trusted) if (p.sync && p.host.isNotEmpty()) {
            val at = try { InetAddress.getByName(p.host) } catch (_: IOException) { continue }
            if (Link.near(at) && sync(Tv(p.id, p.name, at, p.port), book).let { it != null && it != Synced.SILENT }) met += p.id
        }
        return met
    }
    /** And then up to [ms] looking for those that were not where they used to be. */
    suspend fun syncAll(book: Book, ms: Long) {
        if (!home()) return
        val met = syncKnown(book)
        val missing = trusted.filter { it.sync && it.id !in met }.mapTo(HashSet()) { it.id }
        if (missing.isEmpty()) return
        val found = Channel<Tv>(Channel.UNLIMITED)
        withTimeoutOrNull(ms) {
            val search = launch { look { tvs -> tvs.forEach { found.trySend(it) } } }
            for (tv in found) if (tv.id in missing && sync(tv, book).let { it != null && it != Synced.SILENT }) { missing -= tv.id; if (missing.isEmpty()) break }
            search.cancel()
        }
    }

    /** Opens a line to read files of [peer], where it was last or else wherever it is now. */
    suspend fun wire(peer: String): Lend.Wire {
        val p = trusted.find { it.id == peer && it.sync } ?: throw SourceException(Problem.UNAVAILABLE)
        if (!home()) throw SourceException(Problem.UNREACHABLE)
        suspend fun dial(host: InetAddress, port: Int): Lend.Wire? {
            val s = Socket()
            return unlessCancelled(s) { try { s.connect(InetSocketAddress(host, port), 2500); s.tcpNoDelay = true; s.soTimeout = 20_000; Link.wire(s, me, p).also { if (it == null) s.close() } } catch (_: IOException) { s.close(); null } }
        }
        val known = p.host.takeIf { it.isNotEmpty() }?.let { h -> withContext(Dispatchers.IO) { runCatching { InetAddress.getByName(h) }.getOrNull() } }?.takeIf(Link::near)
        known?.let { dial(it, p.port) }?.let { return it }
        val tv = withTimeoutOrNull(5000) { val c = CompletableDeferred<Tv>(); val search = launch { look { l -> l.find { it.id == peer }?.let(c::complete) } }; c.await().also { search.cancel() } }
        val w = tv?.let { dial(it.host, it.port) } ?: throw SourceException(Problem.UNREACHABLE)
        change(peer) { it.copy(host = tv.host.hostAddress.orEmpty(), port = tv.port) }
        return w
    }
    private val listings = HashMap<String, List<SharedFile>>()
    /** What a device had when it was last looked at, so that starting a film does not ask for everything again. */
    @Synchronized fun listing(place: String) = listings[place]
    @Synchronized fun listing(place: String, l: List<SharedFile>) { listings[place] = l }

    /** Whether the two trust each other now. */
    suspend fun pair(tv: Tv): Boolean {
        val p = reach(tv, 75_000) { Link.pair(it, me, true, ::ask) } ?: return false
        // It has to be the TV that was chosen, or the next hand-over would not find its key.
        if (p.id != tv.id) return false
        // Nothing is compared before it is known who is who, see [decide] and [simple].
        trust(if (syncing) p.copy(who = emptyMap()) else p); return true
    }

    private val readers = Readers(context)
    /** Another device is reading a file from this one. */
    val reading get() = readers.any

    private companion object { const val TYPE = "_streamshare._tcp"; const val PORT = 48100; val LINK = Regex("[0-9a-f]{16}") }
}

/** Counts who is reading from this device, and keeps it awake for them. */
private class Readers(context: Context) {
    private val app = context.applicationContext
    private val awake by lazy { (app.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "stream:files").apply { setReferenceCounted(false) } }
    @Suppress("DEPRECATION")
    private val wifi by lazy { (app.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager).createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "stream:files").apply { setReferenceCounted(false) } }
    private var n = 0
    @Synchronized fun enter(): Boolean { if (n >= MOST) return false; if (n++ == 0) runCatching { awake.acquire(6 * 3600_000L); wifi.acquire() }; return true }
    @Synchronized fun leave() { if (--n == 0) runCatching { awake.release(); wifi.release() } }
    val any: Boolean @Synchronized get() = n > 0
    /** A film, its subtitles, and pictures for two screens. */
    private companion object { const val MOST = 5 }
}
