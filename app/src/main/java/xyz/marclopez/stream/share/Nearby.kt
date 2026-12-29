package xyz.marclopez.stream.share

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
data class Tv(val id: String, val name: String, val host: InetAddress, val port: Int)

/** Phones and TVs find and trust each other here, without anybody in between. */
class Nearby(private val context: Context, private val secrets: Secrets) {
    private val store = context.getSharedPreferences("nearby", Context.MODE_PRIVATE)
    private val nsd by lazy { context.getSystemService(Context.NSD_SERVICE) as NsdManager }
    private val me by lazy {
        val id = store.getString("id", null) ?: Link.newId().also { store.edit().putString("id", it).apply() }
        Link.Me(id, Link.clean(Settings.Global.getString(context.contentResolver, "device_name") ?: "").ifEmpty { Link.clean(Build.MODEL) })
    }

    private var _trusted by mutableStateOf(try { Json.decodeFromString<List<Paired>>(secrets.show(store.getString("trusted", "")!!).ifEmpty { "[]" }) } catch (_: IllegalArgumentException) { emptyList() })
    val trusted: List<Paired> get() = _trusted
    private fun keep(l: List<Paired>) { _trusted = l; store.edit().putString("trusted", secrets.hide(Json.encodeToString(l))).apply() }
    @Synchronized private fun trust(p: Paired) = keep((listOf(p.copy(sync = syncing)) + trusted.filterNot { it.id == p.id }).take(20))
    @Synchronized fun forget(p: Paired) = keep(trusted.filterNot { it.id == p.id })
    @Synchronized private fun change(id: String, how: (Paired) -> Paired) { if (trusted.any { it.id == id }) keep(trusted.map { if (it.id == id) how(it) else it }) }
    fun sync(p: Paired, on: Boolean) = change(p.id) { it.copy(sync = on) }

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
    suspend fun serve(book: () -> Book?, play: suspend (Handed) -> Boolean?) = withContext(Dispatchers.IO) {
        // The same place every time if it is free, so that others find it without searching.
        val server = try { ServerSocket(PORT) } catch (_: IOException) { try { ServerSocket(0) } catch (_: IOException) { return@withContext } }
        val sign = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) = Unit
            override fun onServiceUnregistered(i: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) = Unit
        }
        val info = NsdServiceInfo().apply { serviceName = me.id; serviceType = TYPE; port = server.localPort; setAttribute("name", me.name) }
        val up = runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, sign) }.isSuccess
        val seats = Semaphore(4)
        try {
            coroutineScope {
                launch { try { awaitCancellation() } finally { runCatching { server.close() } } }
                while (true) {
                    val s = server.accept()
                    if (!Link.near(s.inetAddress) || !seats.tryAcquire()) { s.close(); continue }
                    launch {
                        try {
                            s.soTimeout = 5000
                            Link.within(s, 90_000) { Link.receive(s, me, { id -> trusted.find { it.id == id } }, if (pairing && asking == null) ::ask else null, ::trust, book(), { p -> change(p.id) { it.copy(last = System.currentTimeMillis()) } }, play) }
                        } catch (e: Exception) { if (e is CancellationException) throw e } finally { s.close(); seats.release() }
                    }
                }
            }
        } catch (_: IOException) { } finally { runCatching { server.close() }; if (up) runCatching { nsd.unregisterService(sign) } }
    }

    /** On a phone, until cancelled: reports the TVs there are. */
    suspend fun look(found: (List<Tv>) -> Unit) = coroutineScope {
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
        if (runCatching { nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, ear) }.isFailure) return@coroutineScope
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
                if (c.isActive) c.resume(host?.let { Tv(i.serviceName, name, it, r.port) })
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
        return reach(tv, 40_000) { Link.send(it, me, p, what) } ?: Answer.SILENT
    }

    private val one = Mutex()
    /** Compares notes with [tv]. Null when the two do not sync. Remembers where it was, for the next time. */
    suspend fun sync(tv: Tv, book: Book): Synced? = one.withLock {
        val p = trusted.find { it.id == tv.id && it.sync } ?: return null
        val how = reach(tv, 60_000) { Link.sync(it, me, p, book) } ?: Synced.SILENT
        if (how != Synced.SILENT) change(p.id) { it.copy(host = tv.host.hostAddress.orEmpty(), port = tv.port, last = if (how == Synced.DONE) System.currentTimeMillis() else it.last) }
        how
    }
    /** The same with every device whose place is known from before, without searching for it. Tells which answered. */
    suspend fun syncKnown(book: Book): Set<String> {
        val met = HashSet<String>()
        for (p in trusted) if (p.sync && p.host.isNotEmpty()) {
            val at = try { InetAddress.getByName(p.host) } catch (_: IOException) { continue }
            if (Link.near(at) && sync(Tv(p.id, p.name, at, p.port), book).let { it != null && it != Synced.SILENT }) met += p.id
        }
        return met
    }
    /** And then up to [ms] looking for those that were not where they used to be. */
    suspend fun syncAll(book: Book, ms: Long) {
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

    /** Whether the two trust each other now. */
    suspend fun pair(tv: Tv): Boolean {
        val p = reach(tv, 75_000) { Link.pair(it, me, true, ::ask) } ?: return false
        // It has to be the TV that was chosen, or the next hand-over would not find its key.
        if (p.id != tv.id) return false
        trust(p); return true
    }

    private companion object { const val TYPE = "_streamshare._tcp"; const val PORT = 48100 }
}
