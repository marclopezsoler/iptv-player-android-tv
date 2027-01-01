package xyz.marclopez.stream.share

import android.net.NetworkRequest
import android.net.NetworkCapabilities
import android.net.Network
import android.net.ConnectivityManager
import android.app.PendingIntent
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
import kotlinx.coroutines.launch
import xyz.marclopez.stream.R
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.spoken

/**
 * Keeps a TV answering its viewer's other devices while Stream is closed. Runs only while syncing is on for one of them.
 * On a phone only while it shares files and the viewer wants that with Stream closed too, and it listens only on Wi-Fi.
 */
class Ears : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val app = application as StreamApp
        if (i?.action == STOP) { app.prefs.shareClosed = false; stopSelf(); return START_NOT_STICKY }
        if (!tv(app)) return phone(app)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, spoken().getString(R.string.sync), NotificationManager.IMPORTANCE_MIN))
        val note = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle(spoken().getString(R.string.sync)).build()
        try { ServiceCompat.startForeground(this, 1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) } catch (_: IllegalStateException) { stopSelf(); return START_NOT_STICKY }
        if (app.nearby.trusted.none { it.sync }) { stopSelf(); return START_NOT_STICKY }
        app.listen(this, true)
        return START_STICKY
    }

    private var home: ConnectivityManager.NetworkCallback? = null

    private fun phone(app: StreamApp): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(FILES, spoken().getString(R.string.share_places), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, Ears::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 2, it, PendingIntent.FLAG_IMMUTABLE) }
        val note = NotificationCompat.Builder(this, FILES).setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle(spoken().getString(R.string.share_running)).setContentIntent(open).setOngoing(true).addAction(0, spoken().getString(R.string.share_stop), stop).build()
        try { ServiceCompat.startForeground(this, 2, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) } catch (_: IllegalStateException) { stopSelf(); return START_NOT_STICKY }
        if (!app.prefs.shareClosed || app.nearby.trusted.none { it.sync }) { stopSelf(); return START_NOT_STICKY }
        if (home == null) home = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { app.listen(this@Ears, true) }
            override fun onLost(n: Network) { app.listen(this@Ears, false) }
        }.also { getSystemService(ConnectivityManager::class.java).registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), it) }
        return START_STICKY
    }

    override fun onDestroy() {
        home?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }; home = null
        (application as StreamApp).listen(this, false); super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sync"
        private const val FILES = "files"
        private const val STOP = "stop"
        private fun tv(app: StreamApp) = !xyz.marclopez.stream.ui.Hand.fingers(app)
        /** Starts or ends it, as the viewer's choice asks. A phone makes its rounds, and listens in the background only to share files. */
        fun settle(app: StreamApp) {
            val i = Intent(app, Ears::class.java)
            if (!tv(app)) {
                Rounds.settle(app)
                if (!app.prefs.shareClosed || app.nearby.trusted.none { it.sync }) app.stopService(i)
                else try { ContextCompat.startForegroundService(app, i) } catch (_: IllegalStateException) { }
                return
            }
            if (app.nearby.trusted.none { it.sync }) app.stopService(i)
            else try { ContextCompat.startForegroundService(app, i) } catch (_: IllegalStateException) { }
        }
    }
}

/** After a restart or an update of the app. Android has forgotten the alarm for reminders by then. */
class Awake : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED && i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = c.applicationContext as StreamApp
        Ears.settle(app)
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) xyz.marclopez.stream.Bell.renewed(app)
        val done = goAsync()
        app.scope.launch { try { xyz.marclopez.stream.Bell.ring(app); app.keeper.settle() } finally { done.finish() } }
    }
}
