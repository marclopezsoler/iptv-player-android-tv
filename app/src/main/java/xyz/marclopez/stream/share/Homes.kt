package xyz.marclopez.stream.share

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import xyz.marclopez.stream.catalog.Secrets
import java.net.Inet4Address
import java.net.InetAddress

/**
 * The networks where this device has synced before. A phone goes along to other people's, and there it neither looks for the
 * viewer's devices nor answers, which would show them its id. A TV stays where it is, so for it every network counts.
 * The name of a Wi-Fi is only told to apps that may know the location, so a network is recognised by its router's address,
 * its range and its domain. Two homes can be alike in that: this keeps a phone quiet in most places, not in every one.
 */
class Homes(private val store: SharedPreferences, private val secrets: Secrets, private val roams: () -> Boolean, private val around: () -> Set<String>) {
    private var known by mutableStateOf(secrets.show(store.getString("homes", "")!!).split('\n').filter { it.isNotEmpty() })
    private fun keep(l: List<String>) { known = l; store.edit().putString("homes", secrets.hide(l.joinToString("\n"))).apply() }

    /** Before the first sync there is nothing to compare with. */
    fun here() = !roams() || known.isEmpty() || around().any { it in known }
    /** A device of the viewer's has proven itself here. */
    @Synchronized fun learn() { if (roams()) around().toList().let { now -> if (now.isNotEmpty() && known.take(now.size) != now) keep((now + known).distinct().take(MOST)) } }
    @Synchronized fun forget() { if (known.isNotEmpty()) keep(emptyList()) }

    /** [here], now and whenever it changes. [moves] tells that the network did. */
    fun watch(moves: Flow<Unit>): Flow<Boolean> = combine(moves, snapshotFlow { known }) { _, _ -> here() }.distinctUntilChanged()

    companion object {
        private const val MOST = 8

        fun mark(address: InetAddress, length: Int, router: String, domains: String): String {
            val range = address.address.mapIndexed { n, b -> b.toInt() and (0xFF00 shr (length - n * 8).coerceIn(0, 8)) and 255 }.joinToString(".")
            return "$range/$length $router ${domains.lowercase()}".trim().replace('\n', ' ')
        }

        private fun mark(l: LinkProperties): String? {
            val a = l.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
            return mark(a.address, a.prefixLength, l.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress.orEmpty(), l.domains.orEmpty())
        }

        private fun manager(c: Context) = c.getSystemService(ConnectivityManager::class.java)

        /** Wi-Fi and cable, also underneath a VPN. */
        @Suppress("DEPRECATION")
        fun around(c: Context): Set<String> = manager(c).let { m ->
            m.allNetworks.filter { n -> m.getNetworkCapabilities(n)?.let { !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) } == true }
                .mapNotNullTo(LinkedHashSet()) { n -> m.getLinkProperties(n)?.let(::mark) }
        }

        fun moves(c: Context): Flow<Unit> = callbackFlow {
            val ear = object : ConnectivityManager.NetworkCallback() {
                override fun onLinkPropertiesChanged(n: Network, l: LinkProperties) { trySend(Unit) }
                override fun onLost(n: Network) { trySend(Unit) }
            }
            trySend(Unit)
            manager(c).registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), ear)
            awaitClose { manager(c).unregisterNetworkCallback(ear) }
        }.conflate()
    }
}
