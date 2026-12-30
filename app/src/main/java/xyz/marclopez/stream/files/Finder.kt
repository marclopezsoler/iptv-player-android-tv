package xyz.marclopez.stream.files

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.suspendCancellableCoroutine
import xyz.marclopez.stream.share.Link
import kotlin.coroutines.resume

data class Found(val name: String, val host: String)

/** Computers that say by themselves that they share folders. It asks only while somebody looks, and never tries a login. */
class Finder(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    fun servers(): Flow<List<Found>> = flow {
        val news = Channel<Pair<NsdServiceInfo, Boolean>>(Channel.UNLIMITED)
        val ear = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(i: NsdServiceInfo) { news.trySend(i to true) }
            override fun onServiceLost(i: NsdServiceInfo) { news.trySend(i to false) }
            override fun onDiscoveryStarted(t: String) = Unit
            override fun onDiscoveryStopped(t: String) = Unit
            override fun onStartDiscoveryFailed(t: String, e: Int) = Unit
            override fun onStopDiscoveryFailed(t: String, e: Int) = Unit
        }
        val found = LinkedHashMap<String, Found>()
        emit(emptyList())
        if (runCatching { nsd.discoverServices("_smb._tcp", NsdManager.PROTOCOL_DNS_SD, ear) }.isFailure) return@flow
        try {
            for ((i, here) in news) {
                if (here) host(i)?.let { found[i.serviceName] = Found(Link.clean(i.serviceName).ifEmpty { it }, it) } else found.remove(i.serviceName)
                emit(found.values.distinctBy { it.host })
                if (found.size > 50) break
            }
        } finally { runCatching { nsd.stopServiceDiscovery(ear) } }
    }

    @Suppress("DEPRECATION")
    private suspend fun host(i: NsdServiceInfo): String? = suspendCancellableCoroutine { c: CancellableContinuation<String?> ->
        val r = object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo, e: Int) { if (c.isActive) c.resume(null) }
            override fun onServiceResolved(r: NsdServiceInfo) {
                val at = r.host?.takeIf(Link::near)?.hostAddress?.takeUnless { ':' in it }
                if (c.isActive) c.resume(at?.let { if (r.port == 445 || r.port <= 0) it else "$it:${r.port}" })
            }
        }
        if (runCatching { nsd.resolveService(i, r) }.isFailure && c.isActive) c.resume(null)
    }
}
