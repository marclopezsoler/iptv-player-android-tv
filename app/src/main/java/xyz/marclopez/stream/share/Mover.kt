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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Hands everything to another device, once. It has nothing to do with the devices that trust each other: the two compare six
 * digits each time and remember nothing of it, as one of them may be about to go to somebody else. Each time under a new name, too.
 */
class Mover(private val context: Context, private val nearby: Nearby) {
    var asking by mutableStateOf<Asking?>(null); private set
    /** The digits were the same, and it is on its way. */
    var moving by mutableStateOf(false); private set

    private fun me() = Link.Me(Link.newId(), Link.clean(Settings.Global.getString(context.contentResolver, "device_name") ?: "").ifEmpty { Link.clean(Build.MODEL) })

    private suspend fun ask(name: String, number: String): Boolean {
        val a = Asking(name, number)
        asking = a
        return try { a.answer.await().also { moving = it } } finally { if (asking === a) asking = null }
    }

    /** Until cancelled: the devices that wait for it. */
    suspend fun look(found: (List<Tv>) -> Unit) = nearby.look(TYPE, found)

    /** Whether everything arrived. */
    suspend fun give(tv: Tv, pack: suspend (OutputStream) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val s = Socket()
        try { Link.within(s, LONGEST) { s.connect(InetSocketAddress(tv.host, tv.port), 5000); s.soTimeout = 5000; Link.give(s, me(), ::ask, pack) } }
        catch (_: IOException) { false } catch (_: java.security.GeneralSecurityException) { false } catch (_: IllegalArgumentException) { false } finally { moving = false }
    }

    /** Can be found until something arrived, or until cancelled. [failed] when it did not get through. */
    suspend fun take(failed: () -> Unit, unpack: suspend (InputStream) -> Unit) = withContext(Dispatchers.IO) {
        val server = ServerSocket(0); val me = me()
        val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val sign = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) = Unit
            override fun onServiceUnregistered(i: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) = Unit
        }
        val info = NsdServiceInfo().apply { serviceName = me.id; serviceType = TYPE; port = server.localPort; setAttribute("name", me.name) }
        val up = runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, sign) }.isSuccess
        try {
            coroutineScope {
                val end = launch { try { awaitCancellation() } finally { runCatching { server.close() } } }
                while (true) {
                    val s = server.accept()
                    if (!Link.near(s.inetAddress)) { s.close(); continue }
                    s.soTimeout = 5000
                    val done = try { Link.within(s, LONGEST) { Link.take(s, me, ::ask, unpack) } }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null } finally { s.close() }
                    val began = moving; moving = false
                    if (done == true) break
                    if (began) failed()
                }
                end.cancel()
            }
        } finally { runCatching { server.close() }; if (up) runCatching { nsd.unregisterService(sign) } }
    }

    private companion object { const val TYPE = "_streammove._tcp"; const val LONGEST = 20 * 60_000L }
}
