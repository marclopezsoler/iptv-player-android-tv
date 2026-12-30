package xyz.marclopez.stream.files

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okio.Buffer
import okio.FileSystem
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import xyz.marclopez.stream.ui.blank
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Chooses the picture for a film or series, and names it for [Stills]. */
object Still {
    const val SCHEME = "stream-still"
    private val pictures = setOf("jpg", "jpeg", "png", "webp")
    private val general = listOf("poster", "folder", "cover", "movie", "show")

    fun isPicture(name: String) = Shelver.extension(name) in pictures
    /** [changed] makes it a new picture once the file is another. */
    fun address(key: String, changed: Long): String = FileKey.split(key)!!.let { (place, path) -> "$SCHEME://$place/${Uri.encode(path, "/")}?v=${changed.toString(36)}" }

    /** A picture with the video's own name. */
    fun named(video: String, beside: List<Entry>): Entry? {
        val base = video.substringBeforeLast('.').lowercase()
        return listOf(base, "$base-poster", "$base-thumb").firstNotNullOfOrNull { want -> beside.find { isPicture(it.name) && it.name.substringBeforeLast('.').lowercase() == want } }
    }
    /** One that stands for everything in its folder. */
    fun general(beside: List<Entry>): Entry? = general.firstNotNullOfOrNull { want -> beside.find { isPicture(it.name) && it.name.substringBeforeLast('.').lowercase() == want } }
}

/** Gets pictures out of the viewer's own places: the one beside a film, or else a moment of the film itself. */
class Stills(private val dir: File, private val scope: CoroutineScope, private val open: suspend (String) -> Store) : Fetcher.Factory<coil3.Uri> {
    private val disk by lazy { DiskCache.Builder().directory(dir).maxSizeBytes(200L shl 20).build() }
    /** One film at a time: each needs a decoder, and a lot of reading. */
    private val frames = Semaphore(1)
    private val files = Semaphore(2)

    override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? = if (data.scheme != Still.SCHEME) null else Fetcher { fetch(data.toString()) }

    internal suspend fun fetch(address: String): FetchResult {
        withContext(Dispatchers.IO) { saved(address) }?.let { return result(it, DataSource.DISK) }
        val u = Uri.parse(address)
        val place = u.authority.orEmpty(); val path = u.path.orEmpty().removePrefix("/")
        val bytes = if (Still.isPicture(path)) files.withPermit { using(place) { picture(it, path) } } else frames.withPermit { using(place) { frame(it, path) } }
        withContext(Dispatchers.IO) { save(address, bytes) }
        return result(bytes, DataSource.NETWORK)
    }

    private fun result(b: ByteArray, from: DataSource): FetchResult {
        if (b.isEmpty()) throw IOException("no picture")
        return SourceFetchResult(ImageSource(Buffer().write(b), FileSystem.SYSTEM), null, from)
    }

    /** Empty where there was nothing to be had, so that it is not tried again. */
    private fun saved(address: String): ByteArray? = runCatching { disk.openSnapshot(address)?.use { it.data.toFile().readBytes() } }.getOrNull()
    private fun save(address: String, b: ByteArray) {
        val e = runCatching { disk.openEditor(address) }.getOrNull() ?: return
        runCatching { e.data.toFile().writeBytes(b); e.commit() }.onFailure { runCatching { e.abort() } }
    }

    private suspend fun picture(s: Store, path: String): ByteArray = s.open(path).use { r ->
        if (r.size > LARGEST) return@use ByteArray(0)
        runInterruptible(Dispatchers.IO) { all(r) }
    }

    private suspend fun frame(s: Store, path: String): ByteArray = coroutineScope {
        val job = coroutineContext.job
        s.open(path).use { r -> withContext(Dispatchers.IO) {
            val source = Film(r) { job.isActive }
            val m = MediaMetadataRetriever()
            try {
                m.setDataSource(source)
                val length = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                fun at(part: Int): Bitmap? = m.getScaledFrameAtTime(length * 1000 * part / 100, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 640)
                val shot = at(10)?.let { if (blank(it)) at(35) ?: it else it }
                ensureActive()
                if (source.failed) throw IOException("could not be read")
                if (shot == null) ByteArray(0) else ByteArrayOutputStream().also { shot.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
            } catch (e: RuntimeException) {
                ensureActive()
                if (source.failed) throw IOException("could not be read")
                ByteArray(0) // a film this device cannot decode
            } finally { runCatching { m.release() } }
        } }
    }

    /** What Android asks for in many small pieces, read in larger ones. */
    private class Film(private val r: Reader, private val wanted: () -> Boolean) : MediaDataSource() {
        private val kept = object : LinkedHashMap<Long, ByteArray>(8, .75f, true) { override fun removeEldestEntry(e: Map.Entry<Long, ByteArray>) = size > 6 }
        private var left = 96L shl 20
        @Volatile var failed = false
        override fun getSize() = r.size
        @Synchronized override fun readAt(at: Long, into: ByteArray, off: Int, len: Int): Int {
            if (at >= r.size || len <= 0) return if (len == 0) 0 else -1
            val b = kept.getOrPut(at / BLOCK) {
                // A film without an index would be read from end to end.
                if (!wanted() || left <= 0) return -1
                try { part(r, at / BLOCK * BLOCK, minOf(BLOCK, r.size - at / BLOCK * BLOCK).toInt()).also { left -= it.size } } catch (e: IOException) { failed = true; throw e }
            }
            val from = (at % BLOCK).toInt(); val n = minOf(len, b.size - from)
            System.arraycopy(b, from, into, off, n)
            return n
        }
        override fun close() = Unit
        companion object { const val BLOCK = 256L shl 10 }
    }

    // One connection to each place, closed when nobody has looked at pictures for a while.
    private val lock = Mutex()
    private val stores = HashMap<String, Store>()
    private val bad = HashMap<String, Long>()
    private var used = 0L
    private var closing: Job? = null

    private suspend fun <T> using(place: String, block: suspend (Store) -> T): T {
        val s = lock.withLock {
            val now = System.nanoTime() / 1_000_000
            // A computer that is off would hold up every picture for some seconds.
            if (bad[place]?.let { now - it < 60_000 } == true) throw IOException("not reachable")
            used = now
            if (closing?.isActive != true) closing = scope.launch { while (true) { delay(30_000); if (tidy()) break } }
            stores[place] ?: try { open(place).also { stores[place] = it } } catch (e: SourceException) { bad[place] = now; throw IOException(e) }
        }
        return try { block(s) } catch (e: IOException) { drop(place, s); throw e } catch (e: SourceException) {
            if (e.problem != Problem.UNAVAILABLE) { drop(place, s); lock.withLock { bad[place] = System.nanoTime() / 1_000_000 } }
            throw IOException(e)
        }
    }
    private suspend fun drop(place: String, s: Store) { lock.withLock { if (stores[place] === s) stores.remove(place) }; withContext(NonCancellable + Dispatchers.IO) { runCatching { s.close() } } }
    private suspend fun tidy(): Boolean {
        val old = lock.withLock { if (System.nanoTime() / 1_000_000 - used < 30_000) return false; stores.values.toList().also { stores.clear() } }
        withContext(Dispatchers.IO) { old.forEach { runCatching { it.close() } } }
        return true
    }
    /** After a place was changed, or read again. */
    suspend fun fresh() = lock.withLock { bad.clear() }

    companion object {
        private const val LARGEST = 20L shl 20
        internal fun part(r: Reader, at: Long, n: Int): ByteArray {
            val b = ByteArray(n); var got = 0
            while (got < n) { val k = r.read(at + got, b, got, n - got); if (k <= 0) throw IOException("shorter than it was"); got += k }
            return b
        }
        fun all(r: Reader) = part(r, 0, r.size.toInt())
    }
}
