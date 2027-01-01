package xyz.marclopez.stream

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import xyz.marclopez.stream.source.playable
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Guides are seldom exact: a recording begins a little early and ends a little late. */
const val EARLY = 60_000L
const val LATER = 3 * 60_000L

/** What has to be done at [now]: every recording that is on, and one film at a time. */
fun dueKept(rows: List<Kept>, busy: Set<Long>, now: Long, held: Set<Long> = emptySet()): List<Kept> {
    val open = rows.filter { it.state == KeptState.WAITING || it.state == KeptState.RUNNING }
    val films = open.filter { !it.recording }
    return open.filter { it.recording && it.start <= now && it.id !in busy } + listOfNotNull(films.filter { it.source !in held }.minByOrNull { it.id }?.takeIf { films.none { f -> f.id in busy } })
}
/** When the next recording begins. */
fun nextKept(rows: List<Kept>, now: Long): Long? = rows.filter { it.recording && it.state == KeptState.WAITING && it.start > now }.minOfOrNull { it.start }

/** A recording read while it runs. Before its first byte there is no file yet, so only its state tells whether it is over. */
fun tapOf(id: Long, rows: () -> List<Kept>): xyz.marclopez.stream.player.Tap? = rows().find { it.id == id }?.let { x ->
    xyz.marclopez.stream.player.Tap(x.part) { rows().find { it.id == id }?.state.let { it != KeptState.RUNNING && it != KeptState.WAITING } }
}

/** Saves films and episodes to watch without the internet, and records channels. Goes on while Stream is closed. */
class Keeper(private val app: StreamApp) {
    private val dao get() = app.repo.dao
    val rows by lazy { dao.keptFlow().stateIn(app.scope, SharingStarted.Eagerly, emptyList()) }
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val stops = ConcurrentHashMap<Long, Long>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val fetch by lazy { Fetch(app.http, allowed = ::playable) }

    /** Where the next one goes: the place chosen, if it is there, or else the device itself. */
    fun root(): File? = keptRoots(app).let { l -> l.find { it.path == app.prefs.keepOn } ?: l.firstOrNull() }

    /** Whether a recording of this source leaves no connection for [key]. */
    fun blocks(p: Profile, key: String?) = p.maxConnections == 1 && rows.value.any { it.recording && it.state == KeptState.RUNNING && it.source == p.id && it.key != key }
    /** Whether a picture beside the real one would take the only connection away from something being saved. */
    fun busy(p: Profile) = p.maxConnections == 1 && (rows.value.any { it.state == KeptState.RUNNING && it.source == p.id } || app.plans.all.value.any { it.running && it.source == p.id })

    /** The source that is being watched. A download that would need its only connection waits, and goes on afterwards from where it was. */
    @Volatile private var watched: Pair<Any, Long>? = null
    suspend fun watch(by: Any, p: Profile) {
        watched = by to p.id
        if (p.maxConnections == 1) for (x in dao.kept()) if (!x.recording && x.source == p.id) jobs[x.id]?.let { it.cancelAndJoin(); if (row(x.id)?.state == KeptState.RUNNING) dao.keptIs(x.id, KeptState.WAITING) }
    }
    /** The next screen may have begun before the last one is gone, so only who set it ends it. */
    fun unwatch(by: Any) { if (watched?.first === by) { watched = null; wake.trySend(Unit) } }
    private suspend fun held(all: List<Kept>) = all.mapTo(HashSet()) { it.source }.filterTo(HashSet()) { s -> (s == watched?.second || all.any { it.recording && it.source == s && jobs.containsKey(it.id) }) && app.repo.profile(s)?.maxConnections == 1 }

    /** The recording of this channel that is running or about to. */
    fun recording(c: Item, now: Long = System.currentTimeMillis()) = rows.value.find { it.recording && it.source == c.profileId && it.key == c.key && it.start <= now && (it.state == KeptState.RUNNING || it.state == KeptState.WAITING && it.stop > now) }

    /** The file of a recording that is running, for the player to read along: the same channel needs no second connection. */
    fun tap(id: Long) = tapOf(id) { rows.value }

    private suspend fun path(root: File, wanted: String): String {
        val taken = dao.kept().mapTo(HashSet()) { it.path.substringBeforeLast('.') }
        return KeptName.free(wanted) { it.substringBeforeLast('.') in taken || File(root, it).exists() }
    }

    /** False when there is no storage at all. */
    suspend fun download(p: Profile, item: Item, e: Episode? = null): Boolean {
        val root = root() ?: return false
        val key = e?.key ?: item.key; val kind = if (e != null) Kind.SERIES else Kind.MOVIE
        if (dao.kept().any { it.source == p.id && it.kind == kind && it.key == key && it.state != KeptState.FAILED }) return true
        dao.kept().filter { it.source == p.id && it.kind == kind && it.key == key }.forEach { remove(it) }
        val ext = (if (p.login == Login.FILES) Shelver.extension(key) else if (e != null) e.ext ?: e.url?.let { "mp4" } else item.ext ?: item.url?.let { "mp4" })?.lowercase()?.takeIf { it in Shelver.video } ?: "mp4"
        val name = if (e != null) KeptName.episode(item.title, e.season, e.number, ext) else KeptName.film(app.spoken().getString(R.string.kept_films), item.title, item.year, ext)
        dao.keep(Kept(source = p.id, kind = kind, key = key, series = if (e != null) item.key else "", title = item.title, detail = if (e != null) app.spoken().getString(R.string.season_episode, e.season, e.number) else "", root = root.path, path = path(root, name), addedAt = System.currentTimeMillis()))
        settle()
        return true
    }

    /** Records [c] from [start], now or later, until [stop]. */
    suspend fun record(c: Item, title: String, start: Long, stop: Long): Boolean {
        val root = root() ?: return false
        val name = KeptName.plain(app.spoken().getString(R.string.kept_recordings)) + "/" + KeptName.plain(title) + SimpleDateFormat(" yyyy-MM-dd HH-mm", Locale.ROOT).format(Date(maxOf(start, System.currentTimeMillis()))) + ".ts"
        dao.keep(Kept(source = c.profileId, kind = Kind.LIVE, key = c.key, title = title, detail = c.title, root = root.path, path = path(root, name), start = start, stop = stop, addedAt = System.currentTimeMillis()))
        settle()
        return true
    }

    /** Ends a recording now. What there is of it stays. */
    suspend fun end(x: Kept) { val now = System.currentTimeMillis(); dao.keptUntil(x.id, now); stops[x.id] = now; jobs[x.id]?.cancelAndJoin() ?: if (x.state == KeptState.WAITING) remove(x) else settle() }

    /** Forgets it, and deletes the file. */
    suspend fun remove(x: Kept) {
        dao.dropKept(x.id)
        jobs[x.id]?.cancelAndJoin()
        withContext(Dispatchers.IO) { x.part.delete(); if (x.state == KeptState.DONE) x.file.delete(); x.file.parentFile?.takeIf { it.path != x.root }?.delete() } // a folder only goes when it is empty
        if (x.state == KeptState.DONE) reread()
        settle()
    }
    suspend fun again(x: Kept) { dao.keptIs(x.id, KeptState.WAITING); settle() }

    private suspend fun row(id: Long) = withContext(NonCancellable) { dao.kept(id) }
    /** What is saved here has changed. Other devices it is shared with hear it too. */
    private suspend fun reread() { dao.keptPlace()?.let { app.repo.refresh(it.profileId, force = true); if (it.shared) app.syncSoon() } }
    private val placing = Mutex()

    private suspend fun finish(x: Kept) {
        val done = withContext(Dispatchers.IO) {
            // What a channel sends is only known now.
            val head = ByteArray(8); x.part.inputStream().use { it.read(head) }
            val path = if (x.recording && head[0] != 0x47.toByte() && String(head, 4, 4, Charsets.ISO_8859_1) in setOf("ftyp", "styp", "moof")) x.path.substringBeforeLast('.') + ".mp4" else x.path
            path.takeIf { x.part.renameTo(File(x.root, it)) }
        } ?: throw SourceException(Problem.UNAVAILABLE)
        dao.keptAt(x.id, done); dao.keptIs(x.id, KeptState.DONE)
        placing.withLock { if (dao.keptPlace() == null) app.repo.receivePlace(newPlaceId(), PlaceType.KEPT, Place(app.spoken().getString(R.string.kept)), app.spoken().getString(R.string.my_files)) }
        reread()
    }

    private suspend fun one(x: Kept) {
        var told = 0L
        suspend fun tell(done: Long, size: Long) { val now = System.currentTimeMillis(); if (now - told > 1000) { told = now; dao.keptHas(x.id, done, size) } }
        try {
            dao.keptIs(x.id, KeptState.RUNNING)
            val p = app.repo.profile(x.source) ?: throw SourceException(Problem.UNAVAILABLE)
            if (x.recording) {
                stops[x.id] = x.stop
                try {
                    val c = dao.item(x.source, Kind.LIVE, x.key) ?: throw SourceException(Problem.UNAVAILABLE)
                    if (x.stop > System.currentTimeMillis()) fetch.channel(app.repo.playChannel(p, c).urls.map { it.first }, x.part, { stops[x.id] ?: 0 }) { tell(it, 0) }
                } catch (e: SourceException) { if (x.part.length() == 0L) throw e } catch (e: CancellationException) {
                    // Ended by the viewer, and not because Stream is closing.
                    if ((stops[x.id] ?: Long.MAX_VALUE) > System.currentTimeMillis() || row(x.id) == null) throw e
                    if (x.part.length() == 0L) { withContext(NonCancellable) { dao.dropKept(x.id) }; throw e }
                }
            } else {
                if (p.login == Login.FILES) own(x, ::tell)
                else {
                    val url = if (x.kind == Kind.MOVIE) app.repo.playMovie(p, dao.item(p.id, Kind.MOVIE, x.key) ?: throw SourceException(Problem.UNAVAILABLE))
                    else app.repo.playEpisode(p, dao.item(p.id, Kind.SERIES, x.series) ?: throw SourceException(Problem.UNAVAILABLE), dao.episodes(p.id, x.series).find { it.key == x.key } ?: throw SourceException(Problem.UNAVAILABLE))
                    fetch.film(url.urls.first().first, x.part, ::tell)
                }
            }
            withContext(NonCancellable) { val n = x.part.length(); dao.keptHas(x.id, n, n); finish(x) }
        } catch (e: SourceException) { dao.keptIs(x.id, KeptState.FAILED, e.problem) } catch (_: java.io.IOException) { dao.keptIs(x.id, KeptState.FAILED, Problem.UNAVAILABLE) }
    }

    /** From a computer at home or another device, with the subtitles beside it. */
    private suspend fun own(x: Kept, tell: suspend (Long, Long) -> Unit) {
        val (place, path) = FileKey.split(x.key) ?: throw SourceException(Problem.UNAVAILABLE)
        val store = app.repo.store(place)
        try {
            store.open(path).let { r -> try { fetch.own(r, x.part, tell) } finally { withContext(NonCancellable + Dispatchers.IO) { r.close() } } }
            val folder = path.substringBeforeLast('/', ""); val base = path.substringAfterLast('/').substringBeforeLast('.')
            val words = try { Subs.of(path.substringAfterLast('/'), store.list(folder)) } catch (_: SourceException) { emptyList() }
            for (s in words) try {
                val to = File(x.root, x.path.substringBeforeLast('.') + s.name.removePrefix(base))
                store.open(if (folder.isEmpty()) s.name else "$folder/${s.name}").let { r -> try { fetch.own(r, to) { _, _ -> } } finally { withContext(NonCancellable + Dispatchers.IO) { r.close() } } }
            } catch (_: SourceException) { } // the film is worth having without them
        } finally { withContext(NonCancellable + Dispatchers.IO) { store.close() } }
    }

    /** Works until there is nothing left that is due. [told] hears how it goes. */
    suspend fun work(told: (List<Kept>) -> Unit) = coroutineScope {
        val watch = launch { dao.keptFlow().collect { l -> told(l.filter { jobs.containsKey(it.id) }) } }
        try {
            while (!app.prefs.closed) {
                val now = System.currentTimeMillis()
                val all = dao.kept()
                // A recording that is due takes the connection from a download.
                for (x in all) if (x.recording && x.state == KeptState.WAITING && x.start <= now && app.repo.profile(x.source)?.maxConnections == 1) for (y in all) if (!y.recording && y.source == x.source) jobs[y.id]?.let { it.cancelAndJoin(); dao.keptIs(y.id, KeptState.WAITING) }
                for (x in dueKept(all, jobs.keys, now, held(all))) {
                    if (x.recording && x.stop <= now && x.part.length() == 0L) { dao.keptIs(x.id, KeptState.FAILED, Problem.UNAVAILABLE); continue }
                    jobs[x.id] = launch(start = CoroutineStart.LAZY) { try { one(x) } finally { jobs.remove(x.id); stops.remove(x.id); wake.trySend(Unit) } }.also { it.start() }
                }
                if (jobs.isEmpty() && dueKept(dao.kept(), jobs.keys, System.currentTimeMillis()).isEmpty()) break
                withTimeoutOrNull((nextKept(dao.kept(), now)?.minus(now) ?: 60_000).coerceIn(200, 60_000)) { wake.receive() }
            }
        } finally { watch.cancel(); coroutineContext.cancelChildren() }
    }

    /** Sets the alarm for the next recording, and begins at once with what is due. */
    suspend fun settle(woken: Boolean = false) {
        wake.trySend(Unit)
        val alarms = app.getSystemService(AlarmManager::class.java)
        val alarm = PendingIntent.getBroadcast(app, 7, Intent(app, KeepAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (app.prefs.closed) { alarms.cancel(alarm); app.stopService(Intent(app, KeepService::class.java)); return }
        val now = System.currentTimeMillis(); val all = dao.kept()
        val next = nextKept(all, now)
        if (next == null) alarms.cancel(alarm) else try {
            if (Bell.exact(app)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm)
        } catch (_: SecurityException) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm) }
        // Android may not allow it from behind: then it goes on when Stream is opened.
        if (dueKept(all, emptySet(), now).isNotEmpty()) try { ContextCompat.startForegroundService(app, Intent(app, KeepService::class.java)) } catch (_: IllegalStateException) {
            // Another device asked while Stream is closed here. An exact alarm may begin what Stream by itself may not.
            if (!woken && Bell.exact(app)) try { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, now + 300, alarm) } catch (_: SecurityException) { }
        }
    }
}

/** A recording is about to begin. */
class KeepAlarm : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { val app = c.applicationContext as StreamApp; val done = goAsync(); app.scope.launch { try { app.keeper.settle(woken = true) } finally { done.finish() } } }
}

/** Keeps Stream at work while it saves something, with a message that says so. */
class KeepService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var work: Job? = null
    private var awake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    private fun note(l: List<Kept>): android.app.Notification {
        val c = spoken(); val m = getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("keep", c.getString(R.string.kept), NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 8, it, PendingIntent.FLAG_IMMUTABLE) }
        val x = l.firstOrNull { it.recording } ?: l.firstOrNull()
        // Anybody can read a phone that lies on the table, but nothing locked can be saved.
        return NotificationCompat.Builder(this, "keep").setSmallIcon(if (x?.recording == true) R.drawable.ball_sign else android.R.drawable.stat_sys_download)
            .setContentTitle(c.getString(if (x?.recording == true) R.string.kept_recording else R.string.kept_saving)).setContentText(x?.let { if (l.size > 1) "${it.title} +${l.size - 1}" else it.title })
            .apply { if (x != null && !x.recording && x.size > 0) setProgress(100, (x.done * 100 / x.size).toInt(), false) }
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build()
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val app = application as StreamApp
        // The kind for "saving" may only run six hours a day from Android 15 on, which is too little for recordings.
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        try { ServiceCompat.startForeground(this, 3, note(emptyList()), type) } catch (_: IllegalStateException) { stopSelf(); return START_NOT_STICKY }
        if (work?.isActive == true) return START_STICKY
        @Suppress("DEPRECATION")
        if (awake == null) { awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "stream:keep").apply { acquire(12 * 3_600_000L) }; wifi = getSystemService(WifiManager::class.java)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "stream:keep")?.apply { acquire() } }
        work = scope.launch {
            app.opened.first { it == true }
            val m = getSystemService(NotificationManager::class.java)
            app.keeper.work { l -> if (l.isNotEmpty()) m.notify(3, note(l)) }
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel(); awake?.takeIf { it.isHeld }?.release(); wifi?.takeIf { it.isHeld }?.release()
        val app = application as StreamApp; app.scope.launch { app.keeper.settle() }
        super.onDestroy()
    }
}
