package xyz.marclopez.stream.share

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import xyz.marclopez.stream.R
import xyz.marclopez.stream.StreamApp

/** Keeps a TV answering its viewer's other devices while Stream is closed. Runs only while syncing is on for one of them. */
class Ears : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val app = application as StreamApp
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.sync), NotificationManager.IMPORTANCE_MIN))
        val note = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle(getString(R.string.sync)).build()
        try { ServiceCompat.startForeground(this, 1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) } catch (_: IllegalStateException) { stopSelf(); return START_NOT_STICKY }
        if (app.nearby.trusted.none { it.sync }) { stopSelf(); return START_NOT_STICKY }
        app.listen(this, true)
        return START_STICKY
    }

    override fun onDestroy() { (application as StreamApp).listen(this, false); super.onDestroy() }

    companion object {
        private const val CHANNEL = "sync"
        /** Starts or ends it, as the viewer's choice asks. A phone never listens in the background: it makes its rounds. */
        fun settle(app: StreamApp) {
            if (!app.packageManager.hasSystemFeature("android.software.leanback")) return Rounds.settle(app)
            val i = Intent(app, Ears::class.java)
            if (app.nearby.trusted.none { it.sync }) app.stopService(i)
            else try { ContextCompat.startForegroundService(app, i) } catch (_: IllegalStateException) { }
        }
    }
}

/** After a restart or an update of the app. */
class Awake : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) Ears.settle(c.applicationContext as StreamApp)
    }
}
