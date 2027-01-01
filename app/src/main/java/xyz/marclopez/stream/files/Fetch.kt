@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.files

import android.net.Uri
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Never the last of the device's space. */
const val SPARE = 300L shl 20
private const val PACKET = 188

/** Brings films and channels from the network into files. [allowed] says which addresses may be asked. */
class Fetch(http: OkHttpClient, private val room: (File) -> Long = { it.parentFile?.usableSpace ?: 0 }, private val allowed: (String) -> Boolean = { true }, private val clock: () -> Long = System::currentTimeMillis, private val pause: Long = 1000) {
    private val calls = http.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()

    /** Asks, and hangs up at once when the work is stopped. */
    private suspend fun <T> ask(url: String, from: Long = 0, use: suspend (Response) -> T): T = withContext(Dispatchers.IO) {
        if (!allowed(url)) throw SourceException(Problem.UNSUPPORTED)
        val call = try { calls.newCall(Request.Builder().url(url).apply { if (from > 0) header("Range", "bytes=$from-") }.build()) } catch (_: IllegalArgumentException) { throw SourceException(Problem.UNSUPPORTED) }
        val watch = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
        try { call.execute().use { use(it) } } catch (e: IOException) { ensureActive(); throw e } finally { watch.cancel() }
    }

    private suspend fun copy(from: InputStream, to: FileOutputStream, file: File, until: Long = Long.MAX_VALUE, time: Clock? = null, wrote: suspend (Int) -> Unit) {
        val b = ByteArray(64 * 1024); var since = 0L
        while (clock() < until) {
            currentCoroutineContext().ensureActive()
            val n = from.read(b); if (n < 0) break
            val m = time?.feed(b, n)
            try { if (m != null) to.write(m) else to.write(b, 0, n) } catch (e: IOException) { throw if (room(file) < SPARE) SourceException(Problem.FULL) else e }
            since += n
            if (since >= 8L shl 20) { since = 0; if (room(file) < SPARE) throw SourceException(Problem.FULL) }
            wrote(m?.size ?: n)
        }
        time?.end()?.let { if (it.isNotEmpty()) { to.write(it); wrote(it.size) } }
    }

    /** A whole film into [file], going on where an earlier try ended. [told] gets how much there is, and of how much. */
    suspend fun film(url: String, file: File, told: suspend (Long, Long) -> Unit) {
        file.parentFile?.mkdirs()
        var tries = 0
        while (true) {
            val before = file.length()
            try {
                val whole = ask(url, before) { r ->
                    if (r.code == 416) return@ask r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() == before
                    if (!r.isSuccessful) throw SourceException(Problem.UNAVAILABLE)
                    val type = r.body?.contentType()
                    // A list of pieces is not a film, and a web page is an excuse.
                    if (type?.subtype.orEmpty().contains("mpegurl", true)) throw SourceException(Problem.UNSUPPORTED)
                    if (type?.type == "text") throw SourceException(Problem.UNAVAILABLE)
                    val on = r.code == 206
                    val length = r.body?.contentLength() ?: -1
                    val size = if (length < 0) 0 else length + if (on) before else 0
                    if (size > 0 && room(file) - (size - if (on) before else 0) < SPARE) throw SourceException(Problem.FULL)
                    var done = if (on) before else 0L
                    FileOutputStream(file, on).use { out -> told(done, size); copy(r.body!!.byteStream(), out, file) { done += it; told(done, size) } }
                    size == 0L || done >= size
                }
                if (whole) return
            } catch (e: IOException) { if (tries >= 5) throw SourceException(Problem.UNREACHABLE) }
            tries = if (file.length() > before) 1 else tries + 1
            if (tries > 5) throw SourceException(Problem.UNREACHABLE)
            delay(pause shl tries)
        }
    }

    /** One of the viewer's own files, from wherever it is. */
    suspend fun own(from: Reader, file: File, told: suspend (Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        var at = file.length().takeIf { it <= from.size } ?: 0
        if (room(file) - (from.size - at) < SPARE) throw SourceException(Problem.FULL)
        FileOutputStream(file, at > 0).use { out ->
            val b = ByteArray(512 * 1024); told(at, from.size)
            while (at < from.size) {
                ensureActive()
                val n = from.read(at, b, 0, b.size); if (n <= 0) throw SourceException(Problem.UNAVAILABLE)
                out.write(b, 0, n); at += n; told(at, from.size)
            }
        }
    }

    /**
     * A channel into [file] until [stop], through every interruption. Each of [urls] is another way to the same channel.
     * Fails only when nothing ever arrived; what there is when it ends is the recording.
     */
    suspend fun channel(urls: List<String>, file: File, stop: () -> Long, told: suspend (Long) -> Unit) {
        file.parentFile?.mkdirs()
        var done = file.length(); var way = 0; var wait = 1; var last: SourceException? = null
        val time = Clock().apply { withContext(Dispatchers.IO) { after(file) } }
        suspend fun wrote(n: Int) { done += n; wait = 1; told(done) }
        while (clock() < stop()) {
            val url = urls[way % urls.size]; val before = done
            try {
                ask(url) { r ->
                    if (!r.isSuccessful) throw SourceException(Problem.UNAVAILABLE)
                    val type = r.body?.contentType()?.toString().orEmpty(); val at = r.request.url.toString()
                    if (type.contains("mpegurl", true) || r.request.url.encodedPath.endsWith(".m3u8", true)) return@ask at to r.body!!.string()
                    if (type.startsWith("text/")) throw SourceException(Problem.UNAVAILABLE)
                    if (type.contains("dash+xml")) throw SourceException(Problem.UNSUPPORTED)
                    FileOutputStream(file, true).use { out ->
                        // A new connection begins with a new packet, so a torn one before it goes.
                        if (done % PACKET != 0L) { out.channel.truncate(done - done % PACKET); done -= done % PACKET }
                        time.join(); copy(r.body!!.byteStream(), out, file, stop(), time, ::wrote)
                    }
                    null
                }?.let { (at, text) -> pieces(at, text, file, stop, time, ::wrote) }
            } catch (e: SourceException) { last = e; if (e.problem == Problem.FULL) break } catch (_: IOException) { last = SourceException(Problem.UNREACHABLE) }
            // What once worked is tried again first.
            if (done == before) { way++; if (done == 0L && way >= urls.size * 4) break }
            if (clock() >= stop()) break
            delay(minOf(pause * wait, maxOf(0, stop() - clock()))); wait = minOf(wait * 2, 30)
        }
        if (done == 0L) throw last ?: SourceException(Problem.UNAVAILABLE)
        if (last?.problem == Problem.FULL) throw last
    }

    private fun parse(at: String, text: String) = try { HlsPlaylistParser().parse(Uri.parse(at), text.byteInputStream()) } catch (_: IOException) { throw SourceException(Problem.UNAVAILABLE) }

    /** A channel that comes as a list of short pieces, which is asked for again and again. */
    private suspend fun pieces(url: String, text: String, file: File, stop: () -> Long, time: Clock, wrote: suspend (Int) -> Unit) {
        var at = url; var list = parse(at, text)
        if (list is HlsMultivariantPlaylist) {
            val apart = list.audios.filter { it.url != null }.mapTo(HashSet()) { it.groupId }
            // Sound in a stream of its own cannot be put into the same file here.
            val best = list.variants.filter { it.audioGroupId == null || it.audioGroupId !in apart }.maxByOrNull { it.format.bitrate } ?: throw SourceException(Problem.UNSUPPORTED)
            at = best.url.toString()
            list = ask(at) { r -> if (!r.isSuccessful) throw SourceException(Problem.UNAVAILABLE); at = r.request.url.toString(); parse(at, r.body!!.string()) }
        }
        var next = -1L; var head: String? = null; var still = 0
        val keys = HashMap<String, ByteArray>()
        suspend fun bytes(u: String, from: Long = 0, length: Long = -1): ByteArray = ask(u, from) { r ->
            if (!r.isSuccessful) throw SourceException(Problem.UNAVAILABLE)
            val all = r.body!!.bytes(); val skip = if (from > 0 && r.code != 206) from.toInt() else 0
            if (length < 0 && skip == 0) all else all.copyOfRange(minOf(skip, all.size), minOf(all.size.toLong(), if (length < 0) all.size.toLong() else skip + length).toInt())
        }
        while (clock() < stop()) {
            val now = list as? HlsMediaPlaylist ?: throw SourceException(Problem.UNAVAILABLE)
            if (now.protectionSchemes != null) throw SourceException(Problem.UNSUPPORTED)
            val first = now.mediaSequence
            // The list began anew, or this fell behind.
            if (next < first || next > first + now.segments.size) next = if (next < 0) maxOf(first, first + now.segments.size - 3) else first
            var some = false
            for (s in now.segments.drop((next - first).toInt())) {
                if (clock() >= stop()) return
                fun whole(u: String) = androidx.media3.common.util.UriUtil.resolve(now.baseUri, u)
                if (s.drmInitData != null) throw SourceException(Problem.UNSUPPORTED)
                var b = bytes(whole(s.url), s.byteRangeOffset.coerceAtLeast(0), s.byteRangeLength)
                s.fullSegmentEncryptionKeyUri?.let { k ->
                    val key = keys[k] ?: bytes(whole(k)).also { keys[k] = it }
                    val iv = s.encryptionIV!!.removePrefix("0x").removePrefix("0X").padStart(32, '0').takeLast(32).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                    b = try { Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }.doFinal(b) } catch (_: java.security.GeneralSecurityException) { throw SourceException(Problem.UNSUPPORTED) }
                }
                if (room(file) < SPARE) throw SourceException(Problem.FULL)
                withContext(Dispatchers.IO) { FileOutputStream(file, true).use { out ->
                    val init = s.initializationSegment
                    // An MP4 needs its beginning once, also if the connection was lost in between.
                    if (init != null && init.url != head) { head = init.url; if (file.length() == 0L) bytes(whole(init.url), init.byteRangeOffset.coerceAtLeast(0), init.byteRangeLength).let { out.write(it); wrote(it.size) } }
                    if (init == null) { time.join(); b = time.feed(b) + time.end() }
                    out.write(b)
                } }
                wrote(b.size); next++; some = true
            }
            if (now.hasEndTag) return
            still = if (some) 0 else still + 1
            if (still > 12) throw SourceException(Problem.UNAVAILABLE)
            delay(minOf((now.targetDurationUs / 2000).coerceIn(200, 5000), maxOf(1, stop() - clock())))
            list = ask(at) { r -> if (!r.isSuccessful) throw SourceException(Problem.UNAVAILABLE); parse(r.request.url.toString(), r.body!!.string()) }
        }
    }
}
