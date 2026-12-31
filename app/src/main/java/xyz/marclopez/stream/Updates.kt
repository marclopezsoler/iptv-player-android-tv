package xyz.marclopez.stream

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Asks for a newer version and fetches it. Each step follows a press, or comes from [Upkeep] once the viewer turned that on. */
class Updates(private val context: Context, http: OkHttpClient, check: ((File) -> Boolean)? = null) {
    private val genuine = check ?: ::ours
    /** From the press to the new version. [YES] waits for the viewer, [ANDROID] for Android's window. */
    enum class Step { LOAD, CHECK, YES, ANDROID, INSTALL }
    enum class Why { NET, ROOM, REFUSED, BROKEN }
    private class Stop(val why: Why) : IOException(why.name)

    sealed interface State {
        data object Idle : State
        data object Asking : State
        data object Latest : State
        data object Failed : State
        class Found(val version: String, val news: List<Pair<String, String>>) : State
        /** Bytes [done] of [size], which is 0 if unknown. [late]: Android has not answered for a while. */
        class Working(val found: Found, val step: Step, val done: Long = 0, val size: Long = 0, val late: Boolean = false) : State
        class Stopped(val found: Found, val why: Why) : State
    }

    var state by mutableStateOf<State>(State.Idle); private set
    private val http = http.newBuilder().followSslRedirects(false).build()

    private fun installed(): PackageInfo = context.packageManager.getPackageInfo(context.packageName, 0)

    /** GitHub sends "latest" on to the page of that version, so the address alone answers the question. [language] is for the news of that version. */
    suspend fun check(language: String) {
        state = State.Asking
        state = try { ask(language) ?: State.Latest } catch (_: IOException) { State.Failed }
    }

    /** The newest version, if it is newer than this one. For when nobody asked: it says nothing if it fails. */
    suspend fun look(): String? = try { latest().takeIf(::isNew) } catch (_: IOException) { null }

    private suspend fun ask(language: String): State.Found? = latest().takeIf(::isNew)?.let { found(it, language) }

    private suspend fun latest(): String {
        val to = withContext(Dispatchers.IO) { http.newBuilder().followRedirects(false).build().newCall(Request.Builder().url("$HOME/latest").head().build()).execute().use { it.header("Location") } }
        return version(to) ?: throw IOException("no version")
    }

    fun isNew(version: String) = newer(version, installed().versionName.orEmpty())
    suspend fun found(version: String, language: String) = State.Found(version, withContext(Dispatchers.IO) { brings(version, language) })

    /** What the version brings, from a small text file next to it. Older versions have none, and an update never waits for it. */
    private fun brings(version: String, language: String): List<Pair<String, String>> = try {
        http.newBuilder().callTimeout(6, TimeUnit.SECONDS).build().newCall(Request.Builder().url("$HOME/download/v$version/news.txt").build()).execute().use { r ->
            val source = r.body?.source()
            if (!r.isSuccessful || source == null) emptyList() else { source.request(NEWS_LARGEST); news(source.buffer.let { it.readUtf8(minOf(it.size, NEWS_LARGEST)) }, language) }
        }
    } catch (_: IOException) { emptyList() }

    /** The steps under way. Whatever an older run still has to say is not heard any more. */
    private var run = Any()
    private var file: File? = null
    private var session: Int? = null
    @Volatile private var loading: Call? = null
    /** Android's window was opened, and then came on top. */
    private var shown = false
    private var away = false
    /** The card of the update is on the screen. Android opens no window for an app that is not. */
    private var here = true
    /** Android's question, for when the viewer is back. */
    private var question: Intent? = null
    private var handed = 0L
    /** At work, so that nothing else may replace this app now. A question nobody answered does not count for ever. */
    val working get() = (state as? State.Working)?.let { it.step == Step.LOAD || it.step == Step.CHECK || it.step != Step.YES && !it.late && SystemClock.elapsedRealtime() - handed < 600_000 } == true
    /** Told the version just before Android may end this app for it, and null once that will not happen. */
    var tried: (String?) -> Unit = {}

    @Synchronized private fun begin(s: State) = Any().also { run = it; state = s }
    @Synchronized private fun put(mine: Any, s: State): Boolean { if (mine !== run) return false; state = s; return true }

    /** Downloads and checks it, and stops there: Android's question comes with [next]. */
    suspend fun fetch(found: State.Found) {
        val mine = synchronized(this) { if (state is State.Working) return; begin(State.Working(found, Step.LOAD)) }
        clear()
        var ready = false; var made: File? = null
        try {
            val apk = try { File.createTempFile("update", ".apk", context.cacheDir) } catch (_: IOException) { throw Stop(Why.ROOM) }
            made = apk
            withContext(Dispatchers.IO) {
                var told = -1L
                download(found.version, apk, { loading = it }) { done, size -> val now = if (size > 0) done * 100 / size else done shr 17; if (now != told) { told = now; put(mine, State.Working(found, Step.LOAD, done, size)) } }
                put(mine, State.Working(found, Step.CHECK))
                if (!genuine(apk)) throw Stop(Why.BROKEN)
            }
            synchronized(this) { if (mine === run) { file = apk; ready = true; state = State.Working(found, Step.YES) } }
        } catch (e: IOException) { put(mine, State.Stopped(found, (e as? Stop)?.why ?: Why.NET)) } finally { if (!ready) made?.delete() }
    }

    /** Goes on: hands the download to Android, which asks before anything is installed, or tries again what did not work. */
    suspend fun next() {
        val now = state; val apk = file?.takeIf { it.exists() }
        when {
            now is State.Stopped && apk == null -> fetch(now.found)
            // Android may empty the cache at any time.
            now is State.Working && apk == null && (now.step == Step.YES || now.late) -> { begin(State.Stopped(now.found, Why.NET)); fetch(now.found) }
            now is State.Stopped -> begin(State.Working(now.found, Step.YES))
            now is State.Working && apk != null && (now.step == Step.YES || now.late) -> hand(now.found, apk)
        }
    }

    private suspend fun hand(found: State.Found, apk: File) {
        away = false; shown = false; question = null; handed = SystemClock.elapsedRealtime()
        val mine = begin(State.Working(found, Step.ANDROID))
        abandon(); tried(found.version)
        fun stop(why: Why) { if (put(mine, State.Stopped(found, why))) tried(null) }
        try {
            withContext(Dispatchers.IO) {
                val id = install(apk, false) { i ->
                    val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                    if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) { if (status != PackageInstaller.STATUS_SUCCESS) stop(why(status)); return@install true }
                    if (mine === run) IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)?.let { if (here) ask(it) else question = it }
                    false
                }
                synchronized(this@Updates) { if (mine === run) session = id }
            }
        } catch (_: IOException) { stop(Why.ROOM) } catch (_: RuntimeException) { stop(Why.BROKEN) }
    }

    private fun ask(i: Intent) {
        question = null; shown = true
        if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) (state as? State.Working)?.let { begin(State.Stopped(it.found, Why.BROKEN)); tried(null) }
    }

    /** The card is not in front any more, as when Android asks. */
    fun left() { here = false; if (shown && (state as? State.Working)?.step == Step.ANDROID) away = true }

    /** Back in front: Android has its answer. A "no" is told at once; without one it is at work, and does not say how far. */
    suspend fun back() {
        here = true
        val now = state as? State.Working ?: return
        if (now.step == Step.ANDROID) question?.let { return ask(it) }
        if (now.late || now.step != Step.INSTALL && (now.step != Step.ANDROID || !away)) return
        val mine = run
        if (now.step == Step.ANDROID) {
            delay(500)
            if (!put(mine, State.Working(now.found, Step.INSTALL).takeIf { state === now } ?: return)) return
        }
        delay(60_000)
        if ((state as? State.Working)?.step == Step.INSTALL) put(mine, State.Working(now.found, Step.INSTALL, late = true))
    }

    /** Ends it, whatever it was doing. The version stays on offer. */
    fun drop() {
        val found = when (val s = state) { is State.Working -> s.found; is State.Stopped -> s.found; else -> return }
        begin(found); loading?.cancel(); abandon(); clear(); tried(null)
    }

    private fun abandon() { session?.let { runCatching { context.packageManager.packageInstaller.abandonSession(it) } }; session = null }
    private fun clear() { file = null; tidy(context.cacheDir) }

    /** Whether Android may let Stream replace itself without a question. It can still ask. */
    val silent get() = Build.VERSION.SDK_INT >= 31 && allowed
    /** Whether the viewer let Stream install apps, which Android wants even for its own updates. */
    val allowed get() = context.packageManager.canRequestPackageInstalls()

    enum class Renewed { REFUSED, NOT_NOW, FAILED }

    /** Replaces this app without a question, which ends it: an answer means that it did not happen. Nothing opens on the screen. Only while [free]. */
    suspend fun renew(version: String, free: () -> Boolean): Renewed {
        if (working) return Renewed.NOT_NOW
        val file = File(context.cacheDir, "renew.apk")
        var id: Int? = null
        return try {
            withContext(Dispatchers.IO) {
                download(version, file); if (!genuine(file)) throw Stop(Why.BROKEN)
                val answer = CompletableDeferred<Int>()
                id = install(file, true, free) { answer.complete(it.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)); true } ?: return@withContext Renewed.NOT_NOW
                // The installer has its own copy, and this app may end at any moment.
                file.delete()
                // Android may take a while, to scan it for one. Whoever comes back meanwhile comes first.
                val status = withTimeoutOrNull(120_000) { while (free()) { withTimeoutOrNull(500) { answer.await() }?.let { return@withTimeoutOrNull it } }; NOT_NOW }
                when (status) { NOT_NOW -> Renewed.NOT_NOW; null, PackageInstaller.STATUS_FAILURE_STORAGE -> Renewed.FAILED; else -> Renewed.REFUSED }
            }
        } catch (e: CancellationException) { throw e } catch (_: IOException) { Renewed.FAILED } catch (_: RuntimeException) { Renewed.FAILED } finally {
            file.delete()
            id?.let { runCatching { context.packageManager.packageInstaller.abandonSession(it) } }
        }
    }

    private suspend fun download(version: String, file: File, onCall: (Call) -> Unit = {}, onBytes: (Long, Long) -> Unit = { _, _ -> }) {
        http.newCall(Request.Builder().url("$HOME/download/v$version/stream.apk").build()).also(onCall).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null) throw IOException("${r.code}")
            val size = body.contentLength()
            if (size > LARGEST || context.cacheDir.usableSpace < maxOf(size, 0) * 3 + SPARE) throw Stop(Why.ROOM)
            var done = 0L
            file.outputStream().use { o ->
                val buffer = ByteArray(64 * 1024); val i = body.byteStream()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = i.read(buffer); if (n < 0) break
                    done += n
                    if (done > LARGEST) throw IOException("too large")
                    o.write(buffer, 0, n)
                    onBytes(done, maxOf(size, 0))
                }
            }
        }
    }

    /** The same app, newer, and signed with the same key. Android checks this again. */
    @Suppress("DEPRECATION")
    private fun ours(file: File): Boolean {
        val pm = context.packageManager
        val new = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return false
        val now = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val a = new.signingInfo?.apkContentsSigners?.toSet(); val b = now.signingInfo?.apkContentsSigners?.toSet()
        return new.packageName == context.packageName && !a.isNullOrEmpty() && a == b && PackageInfoCompat.getLongVersionCode(new) > PackageInfoCompat.getLongVersionCode(now)
    }

    /** [onAnswer] says whether it was the last one. Null if it was no longer [free] when all was ready. */
    private fun install(file: File, quiet: Boolean, free: () -> Boolean = { true }, onAnswer: (Intent) -> Boolean): Int? {
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName); setSize(file.length())
            if (quiet && Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        val action = "${context.packageName}.INSTALL"
        val ear = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != id) return
                if (onAnswer(i)) runCatching { c.unregisterReceiver(this) }
            }
        }
        var going = false
        try {
            ContextCompat.registerReceiver(context, ear, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            installer.openSession(id).use { s ->
                s.openWrite("stream", 0, file.length()).use { o -> file.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                if (!free()) return null
                // The installer fills in its answer, so this one intent has to be changeable; it can only reach this app.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                s.commit(PendingIntent.getBroadcast(context, id, Intent(action).setPackage(context.packageName), flags).intentSender)
                going = true
            }
            return id
        } finally { if (!going) { runCatching { context.unregisterReceiver(ear) }; runCatching { installer.abandonSession(id) } } }
    }

    companion object {
        private const val HOME = "https://github.com/marclopezsoler/iptv-player-android-tv/releases"
        private const val LARGEST = 100L * 1024 * 1024
        /** No answer of Android's. */
        private const val NOT_NOW = Int.MIN_VALUE
        private const val SPARE = 20L * 1024 * 1024
        private const val NEWS_LARGEST = 64L * 1024

        /** Downloads that were left behind. */
        fun tidy(cache: File) { cache.listFiles { f -> f.name.startsWith("update") && f.name.endsWith(".apk") }?.forEach { it.delete() } }

        fun why(status: Int) = when (status) {
            PackageInstaller.STATUS_FAILURE_STORAGE -> Why.ROOM
            PackageInstaller.STATUS_FAILURE_ABORTED, PackageInstaller.STATUS_FAILURE_BLOCKED -> Why.REFUSED
            else -> Why.BROKEN
        }

        /** Lines of "language|title|text". Only plain, short text is taken from it, in the reader's language or else in English. */
        fun news(file: String, language: String): List<Pair<String, String>> {
            val all = file.lineSequence().map { it.split('|') }.filter { it.size == 3 }.groupBy { it[0] }
            val tag = if (Regex("^zh-(TW|HK|MO)").containsMatchIn(language)) "zh-Hant" else language
            val key = all.keys.filter { tag == it || tag.startsWith("$it-") }.maxByOrNull { it.length } ?: "en"
            fun plain(s: String, most: Int) = s.filter { !it.isISOControl() && it.category != CharCategory.FORMAT }.trim().take(most)
            return all[key].orEmpty().map { plain(it[1], 60) to plain(it[2], 200) }.filter { it.first.isNotEmpty() }.take(4)
        }

        fun version(location: String?) = location?.let { Regex("^${Regex.escape(HOME)}/tag/v(\\d{1,4}(?:\\.\\d{1,4}){1,3})$").find(it) }?.groupValues?.get(1)

        fun newer(a: String, than: String): Boolean {
            val x = a.split('.').map { it.toIntOrNull() ?: 0 }; val y = than.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
            return false
        }
    }
}
