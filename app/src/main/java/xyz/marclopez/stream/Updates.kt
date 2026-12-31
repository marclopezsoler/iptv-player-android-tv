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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Asks for a newer version and fetches it. Each step follows a press, or comes from [Upkeep] once the viewer turned that on. */
class Updates(private val context: Context, http: OkHttpClient) {
    sealed interface State {
        data object Idle : State
        data object Asking : State
        data object Latest : State
        data object Failed : State
        class Found(val version: String, val news: List<Pair<String, String>>) : State
        class Fetching(val version: String, val percent: Int, val news: List<Pair<String, String>>) : State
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

    /** Android itself asks before anything is installed. */
    suspend fun fetch(found: State.Found) {
        if (state is State.Fetching) return
        val version = found.version
        val file = File(context.cacheDir, "update.apk")
        state = State.Fetching(version, 0, found.news)
        try {
            withContext(Dispatchers.IO) {
                download(version, file) { percent -> if ((state as? State.Fetching)?.percent != percent) state = State.Fetching(version, percent, found.news) }
                install(file, false) { i ->
                    if (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE) != PackageInstaller.STATUS_PENDING_USER_ACTION) return@install true
                    IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { state = State.Failed } }
                    false
                }
            }
            state = found
        } catch (_: IOException) { state = State.Failed } finally { file.delete() }
    }

    /** Whether Android may let Stream replace itself without a question. It can still ask. */
    val silent get() = Build.VERSION.SDK_INT >= 31 && allowed
    /** Whether the viewer let Stream install apps, which Android wants even for its own updates. */
    val allowed get() = context.packageManager.canRequestPackageInstalls()

    enum class Renewed { REFUSED, NOT_NOW, FAILED }

    /** Replaces this app without a question, which ends it: an answer means that it did not happen. Nothing opens on the screen. Only while [free]. */
    suspend fun renew(version: String, free: () -> Boolean): Renewed {
        if (state is State.Fetching) return Renewed.NOT_NOW
        val file = File(context.cacheDir, "renew.apk")
        var id: Int? = null
        return try {
            withContext(Dispatchers.IO) {
                download(version, file) { }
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

    private suspend fun download(version: String, file: File, onPercent: (Int) -> Unit) {
        http.newCall(Request.Builder().url("$HOME/download/v$version/stream.apk").build()).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null) throw IOException("${r.code}")
            val size = body.contentLength()
            if (size > LARGEST || context.cacheDir.usableSpace < maxOf(size, 0) * 3 + SPARE) throw IOException("no room")
            var done = 0L
            file.outputStream().use { o ->
                val buffer = ByteArray(64 * 1024); val i = body.byteStream()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = i.read(buffer); if (n < 0) break
                    done += n
                    if (done > LARGEST) throw IOException("too large")
                    o.write(buffer, 0, n)
                    onPercent(if (size > 0) (done * 100 / size).toInt() else 0)
                }
            }
        }
        if (!ours(file)) throw IOException("not ours")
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
