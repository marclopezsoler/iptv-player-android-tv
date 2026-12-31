package xyz.marclopez.stream

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.marclopez.stream.catalog.LATE
import xyz.marclopez.stream.catalog.Reminder
import xyz.marclopez.stream.catalog.ShelfLink
import xyz.marclopez.stream.catalog.sourceOf
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.ui.Hand
import xyz.marclopez.stream.ui.meta
import java.text.DateFormat
import java.util.Date

/** How long before its start a programme is announced. */
const val AHEAD = 5 * 60_000L

/** What a reminder is called among those already shown on this device. */
val Reminder.told get() = "$profile|$key"

/** What has to be announced now, the earliest first. */
fun due(list: List<Reminder>, profile: Long?, told: Set<String>, now: Long): List<Reminder> =
    list.filter { it.profile == profile && it.start - AHEAD <= now && now < it.start + LATE && it.told !in told }.sortedBy { it.start }

/** When there is something to announce next. */
fun nextBell(list: List<Reminder>, profile: Long?, told: Set<String>, now: Long): Long? =
    list.filter { it.profile == profile && it.start - AHEAD > now && it.told !in told }.minOfOrNull { it.start - AHEAD }

/**
 * Tells about reminders on a phone or tablet while Stream is not on the screen. The device's own alarm wakes it: nobody else is asked.
 * On a TV, which hardly shows such messages, there is only the card inside Stream.
 */
class Bell : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == DISMISS) return c.getSystemService(NotificationManager::class.java).cancel(TAG, i.getIntExtra("id", 0))
        val app = c.applicationContext as StreamApp
        val done = goAsync()
        app.scope.launch { try { ring(app) } finally { done.finish() } }
    }

    companion object {
        private const val TAG = "bell"
        private const val DISMISS = "xyz.marclopez.stream.DISMISS"
        private val one = Mutex()

        fun exact(c: Context) = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

        /** Whether a message would be seen: not if the viewer refused them all, or silenced this kind. */
        private fun heard(c: Context) = NotificationManagerCompat.from(c).areNotificationsEnabled() &&
            c.getSystemService(NotificationManager::class.java).getNotificationChannel(TAG)?.importance != NotificationManager.IMPORTANCE_NONE

        /** Announces what is due and sets the alarm for what comes next. */
        suspend fun ring(app: StreamApp) = one.withLock {
            if (!Hand.fingers(app)) return@withLock
            val alarms = app.getSystemService(AlarmManager::class.java)
            val alarm = PendingIntent.getBroadcast(app, 0, Intent(app, Bell::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val p = app.repo.profiles().first().firstOrNull()?.own
            if (p == null || app.prefs.closed) return@withLock alarms.cancel(alarm)
            val list = app.repo.dao.reminderRows(p).filter(app.diary::rings)
            val now = System.currentTimeMillis()
            // On the screen the card inside Stream does it.
            if (!app.seen && heard(app)) for (r in due(list, p, app.prefs.told, now)) { show(app, r, now); app.prefs.tell(r) }
            val next = nextBell(list, p, app.prefs.told, now) ?: return@withLock alarms.cancel(alarm)
            try {
                if (exact(app)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm)
                else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm)
            } catch (_: SecurityException) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm) } // taken back in this very moment
        }

        private suspend fun show(app: StreamApp, r: Reminder, now: Long) {
            val c = app.spoken()
            // Anybody can read a phone that lies on the table.
            val veiled = app.repo.dao.isPrivate(sourceOf(r.profile), Kind.LIVE, r.channel) || app.repo.dao.item(sourceOf(r.profile), Kind.LIVE, r.channel)?.adult == true
            val clock = DateFormat.getTimeInstance(DateFormat.SHORT, c.resources.configuration.locales[0]).format(Date(r.start))
            val time = if (r.start > now) c.getString(R.string.starts_at, clock) else clock
            val link = ShelfLink(sourceOf(r.profile), Kind.LIVE, r.channel, r.start)
            val id = id(link)
            val open = PendingIntent.getActivity(app, id, link.intent(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val dismiss = PendingIntent.getBroadcast(app, id, Intent(app, Bell::class.java).setAction(DISMISS).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val m = app.getSystemService(NotificationManager::class.java)
            m.createNotificationChannel(NotificationChannel(TAG, c.getString(R.string.reminders), NotificationManager.IMPORTANCE_HIGH))
            m.notify(TAG, id, NotificationCompat.Builder(app, TAG).setSmallIcon(R.drawable.ball_sign)
                // From Android 16 the system puts the app's icon there by itself.
                .apply { if (Build.VERSION.SDK_INT < 36) setLargeIcon(Icon.createWithResource(app, R.mipmap.launcher)) }
                .setContentTitle(if (veiled) c.getString(R.string.reminder_private) else r.title.ifEmpty { r.name })
                .setContentText(meta(time, r.name.takeIf { !veiled && r.title.isNotEmpty() }))
                .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setWhen(now).setShowWhen(true).setAutoCancel(true).setContentIntent(open)
                .addAction(0, c.getString(R.string.watch), open).addAction(0, c.getString(R.string.dismiss), dismiss).build())
        }

        private const val UPDATE = "update"
        /** The viewer started an update, which closed Stream. Not every Android opens it again. */
        fun renewed(app: StreamApp) {
            val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
            if (app.front || !Hand.fingers(app) || !xyz.marclopez.stream.ui.renewed(app.prefs.updating, version) || !NotificationManagerCompat.from(app).areNotificationsEnabled()) return
            val c = app.spoken(); val m = app.getSystemService(NotificationManager::class.java)
            val open = PendingIntent.getActivity(app, 0, app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            m.createNotificationChannel(NotificationChannel(UPDATE, c.getString(R.string.check_updates), NotificationManager.IMPORTANCE_HIGH))
            m.notify(UPDATE, 0, NotificationCompat.Builder(app, UPDATE).setSmallIcon(R.drawable.ball_sign).setContentTitle(c.getString(R.string.up_done, version)).setContentText(c.getString(R.string.up_kept))
                .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(open).build())
        }
        fun seen(c: Context) = c.getSystemService(NotificationManager::class.java).cancel(UPDATE, 0)

        private fun id(l: ShelfLink) = "${l.profileId}|${l.start}|${l.key}".hashCode()
        /** Its button was pressed, which does not take a message away by itself. */
        fun answered(c: Context, l: ShelfLink) { if (l.start > 0) c.getSystemService(NotificationManager::class.java).cancel(TAG, id(l)) }
    }
}
