package xyz.marclopez.stream.share

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import xyz.marclopez.stream.StreamApp

/**
 * A phone compares notes with its viewer's TVs now and then, only on Wi-Fi, even while Stream is closed.
 * Away from Wi-Fi a round falls due and waits, so Android runs it soon after coming home.
 */
class Rounds : JobService() {
    private var work: Job? = null

    override fun onStartJob(p: JobParameters): Boolean {
        val app = application as StreamApp
        if (app.prefs.closed || app.nearby.trusted.none { it.sync }) return false
        work = app.scope.launch { try { app.nearby.syncAll(app.repo.book, 15_000); xyz.marclopez.stream.Bell.ring(app) } finally { jobFinished(p, false) } }
        return true
    }

    /** Wi-Fi is gone or time is up. The next round makes up for it. */
    override fun onStopJob(p: JobParameters): Boolean { work?.cancel(); return false }

    companion object {
        private const val ID = 1
        fun settle(app: StreamApp) {
            val jobs = app.getSystemService(JobScheduler::class.java)
            if (app.nearby.trusted.none { it.sync }) return jobs.cancel(ID)
            // Asking again would start the wait anew.
            if (jobs.getPendingJob(ID) != null) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(app, Rounds::class.java))
                    .setRequiredNetwork(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build())
                    .setPeriodic(JobInfo.getMinPeriodMillis()).setPersisted(true).build(),
            )
        }
    }
}
