package xyz.marclopez.stream

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import xyz.marclopez.stream.ui.Hand

/** A newer version found while nobody asked. [refused]: it cannot be installed without the viewer. [tell]: they are to be told; [told]: they were. */
@Serializable data class Newer(val version: String, val since: Long, val refused: Boolean = false, val tell: Boolean = false, val told: Boolean = false)

enum class Plan { NOTHING, WAIT, INSTALL, TELL }

private const val DAY = 24 * 3_600_000L

/** [silent]: Android lets Stream replace itself without a question. [busy]: somebody is using it, here or from another device. */
fun plan(n: Newer, now: Long, silent: Boolean, busy: Boolean): Plan = when {
    !silent || n.refused -> if (n.told) Plan.NOTHING else Plan.TELL
    !busy -> Plan.INSTALL
    now - n.since >= 3 * DAY && !n.told -> Plan.TELL
    else -> Plan.WAIT
}

/** Whether GitHub may be asked again. A little early is fine: Android does not run jobs to the minute. */
fun due(looked: Long, now: Long) = now < looked || now - looked >= DAY - 3_600_000L * 4

/** Looks for a newer version once a day and installs it while Stream is not in use. Only if the viewer turned that on. */
class Upkeep : JobService() {
    private val work = HashMap<Int, Job>()

    override fun onStartJob(p: JobParameters): Boolean {
        val app = application as StreamApp
        if (!app.prefs.autoUpdate || app.prefs.closed) return false
        work[p.jobId] = app.scope.launch { try { turn.withLock { round(app) } } finally { jobFinished(p, false) } }
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean { work.remove(p.jobId)?.cancel(); return false }

    companion object {
        private const val DAILY = 2
        private const val SOON = 3
        private const val HALF_HOUR = 30 * 60_000L
        private val turn = Mutex()

        fun settle(c: Context, on: Boolean) {
            val jobs = c.getSystemService(JobScheduler::class.java)
            if (!on) { jobs.cancel(DAILY); jobs.cancel(SOON); return }
            // Asking again would start the wait anew.
            if (jobs.getPendingJob(DAILY) == null) jobs.schedule(job(c, DAILY).setPeriodic(DAY).setPersisted(true).build())
        }

        fun soon(c: Context, wait: Long) { c.getSystemService(JobScheduler::class.java).schedule(job(c, SOON).setMinimumLatency(wait).build()) }

        /** Behind a VPN too, which Android otherwise leaves out. */
        private fun job(c: Context, id: Int) = JobInfo.Builder(id, ComponentName(c, Upkeep::class.java)).setRequiredNetwork(
            NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .apply { if (Hand.fingers(c)) addTransportType(NetworkCapabilities.TRANSPORT_WIFI) }.build())

        /** Not one that costs by the amount. Android takes every VPN for such a one. */
        private fun free(app: StreamApp): Boolean {
            val net = app.getSystemService(ConnectivityManager::class.java)
            val can = net.getNetworkCapabilities(net.activeNetwork ?: return false) ?: return false
            return !can.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && (can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) || can.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
        }

        private fun busy(app: StreamApp) = app.front || app.showing != null || app.nearby.reading

        /** Once whoever is using it has gone. */
        private fun later(app: StreamApp) { if (app.front) app.renewLater = true else soon(app, HALF_HOUR) }

        private suspend fun round(app: StreamApp) {
            val prefs = app.prefs
            if (!free(app)) return
            if (due(prefs.looked, System.currentTimeMillis())) {
                val v = app.updates.look()
                prefs.looked = System.currentTimeMillis()
                if (v != null && prefs.newer?.version != v) prefs.newer = Newer(v, System.currentTimeMillis())
            }
            val n = prefs.newer ?: return
            if (!app.updates.isNew(n.version)) { prefs.newer = null; return }
            when (plan(n, System.currentTimeMillis(), app.updates.silent, busy(app))) {
                Plan.NOTHING -> Unit
                Plan.TELL -> prefs.newer = n.copy(tell = true)
                Plan.WAIT -> later(app)
                Plan.INSTALL -> when (app.updates.renew(n.version) { !busy(app) && prefs.autoUpdate && !prefs.closed }) {
                    Updates.Renewed.REFUSED -> prefs.newer = n.copy(refused = true, tell = !n.told)
                    Updates.Renewed.NOT_NOW -> later(app)
                    Updates.Renewed.FAILED -> Unit
                }
            }
        }
    }
}
