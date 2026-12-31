package xyz.marclopez.stream

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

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

/** Looks for a newer version once a day and installs it while Stream is not in use. Only if the viewer turned that on. */
class Upkeep : JobService() {
    private var work: Job? = null

    override fun onStartJob(p: JobParameters): Boolean {
        val app = application as StreamApp
        if (!app.prefs.autoUpdate || app.prefs.closed) return false
        work = app.scope.launch { try { round(app) } finally { jobFinished(p, false) } }
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean { work?.cancel(); return false }

    companion object {
        private const val DAILY = 2
        private const val SOON = 3

        fun settle(c: Context, on: Boolean) {
            val jobs = c.getSystemService(JobScheduler::class.java)
            if (!on) { jobs.cancel(DAILY); jobs.cancel(SOON); return }
            // Asking again would start the wait anew.
            if (jobs.getPendingJob(DAILY) == null) jobs.schedule(job(c, DAILY).setPeriodic(DAY).setPersisted(true).build())
        }

        fun soon(c: Context, wait: Long) { c.getSystemService(JobScheduler::class.java).schedule(job(c, SOON).setMinimumLatency(wait).build()) }

        private fun job(c: Context, id: Int) = JobInfo.Builder(id, ComponentName(c, Upkeep::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)

        private fun busy(app: StreamApp) = app.front || app.showing != null || app.nearby.reading

        private suspend fun round(app: StreamApp) {
            val prefs = app.prefs
            val f = app.updates.look(app.spoken().resources.configuration.locales[0].toLanguageTag()) ?: return
            val n = prefs.newer?.takeIf { it.version == f.version } ?: Newer(f.version, System.currentTimeMillis()).also { prefs.newer = it }
            when (plan(n, System.currentTimeMillis(), app.updates.silent, busy(app))) {
                Plan.NOTHING -> Unit
                Plan.TELL -> prefs.newer = n.copy(tell = true)
                Plan.WAIT -> if (app.front) app.renewLater = true else soon(app, 30 * 60_000L)
                Plan.INSTALL -> when (app.updates.renew(f) { !busy(app) && prefs.autoUpdate && !prefs.closed }) {
                    Updates.Renewed.REFUSED -> prefs.newer = n.copy(refused = true, tell = !n.told)
                    Updates.Renewed.NOT_NOW -> if (app.front) app.renewLater = true
                    Updates.Renewed.FAILED -> Unit
                }
            }
        }
    }
}
