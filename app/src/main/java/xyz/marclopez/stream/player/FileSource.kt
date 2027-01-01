@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.player

import xyz.marclopez.stream.files.Subs
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.runBlocking
import xyz.marclopez.stream.files.FileKey
import xyz.marclopez.stream.files.Reader
import xyz.marclopez.stream.files.Store
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import java.io.Closeable
import java.io.IOException
import java.io.InterruptedIOException
import java.util.ArrayDeque
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

private const val SCHEME = "stream-file"
/** The address of one of the viewer's own files, inside the player only. */
fun fileUri(key: String): Uri = FileKey.split(key)!!.let { (place, path) -> Uri.parse("$SCHEME://$place/" + Uri.encode(path, "/")) }
fun isFile(u: Uri) = u.scheme == SCHEME
private fun keyOf(u: Uri) = FileKey.make(u.authority.orEmpty(), u.path.orEmpty().removePrefix("/"))

/** Reads a little ahead, several pieces at a time, since a server answers each one only after a while. */
internal class Ahead(private val file: Reader) : Closeable {
    private class Piece(val at: Long, val size: Int, val bytes: Future<ByteArray>)
    private val lanes = Executors.newFixedThreadPool(LANES) { r -> Thread(r, "files").apply { isDaemon = true } }
    private val pieces = ArrayDeque<Piece>()
    private var next = 0L
    /** Small at first, so that a jump shows something soon. */
    private var step = FIRST
    val size get() = file.size

    private fun fill() {
        while (pieces.size < LANES && next < size) {
            val at = next; val n = minOf(step.toLong(), size - at).toInt()
            pieces += Piece(at, n, lanes.submit(Callable {
                val b = ByteArray(n); var got = 0
                while (got < n) { val r = file.read(at + got, b, got, n - got); if (r <= 0) throw IOException("shorter than it was"); got += r }
                b
            }))
            next += n; step = minOf(step * 2, LARGEST)
        }
    }

    fun read(at: Long, into: ByteArray, off: Int, len: Int): Int {
        if (at >= size) return -1
        while (pieces.isNotEmpty() && at !in pieces.first().let { it.at until it.at + it.size }) pieces.poll()!!.bytes.cancel(false)
        if (pieces.isEmpty()) { next = at; step = FIRST }
        fill()
        val p = pieces.first()
        val b = try { p.bytes.get() } catch (e: ExecutionException) { throw e.cause as? IOException ?: IOException(e.cause) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }
        val from = (at - p.at).toInt(); val n = minOf(len, b.size - from)
        System.arraycopy(b, from, into, off, n)
        return n
    }

    override fun close() { pieces.clear(); lanes.shutdownNow(); runCatching { file.close() } }

    companion object { const val LANES = 4; const val FIRST = 128 shl 10; const val LARGEST = 1 shl 20 }
}

/** Keeps the connection and the open file between jumps, each of which the player makes a new source for. */
class OpenFiles(private val open: suspend (String) -> Store) : Closeable {
    private val stores = HashMap<String, Store>()
    private val idle = LinkedHashMap<String, Ahead>()
    private var closed = false

    internal fun take(key: String): Ahead {
        val (place, path) = FileKey.split(key) ?: throw IOException(SourceException(Problem.UNAVAILABLE))
        synchronized(this) { idle.remove(key)?.let { return it } }
        return try {
            runBlocking {
                val store = synchronized(this@OpenFiles) { stores[place] } ?: open(place).let { new ->
                    synchronized(this@OpenFiles) { if (closed) { new.close(); throw IOException("closed") }; stores[place]?.also { new.close() } ?: new.also { stores[place] = it } }
                }
                Ahead(store.open(path))
            }
        } catch (e: SourceException) { throw IOException(e) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }
    }

    internal fun give(key: String, a: Ahead) {
        val old = synchronized(this) {
            if (closed) listOf(a) else {
                val l = listOfNotNull(idle.put(key, a)).toMutableList()
                while (idle.size > 2) l += idle.remove(idle.keys.first())!!
                l
            }
        }
        old.forEach { it.close() }
    }

    /** The connection may be dead: the next one starts afresh. */
    internal fun drop(key: String, a: Ahead?) {
        a?.close()
        val place = FileKey.split(key)?.first
        val (store, files) = synchronized(this) { stores.remove(place) to idle.keys.filter { FileKey.split(it)?.first == place }.map { idle.remove(it)!! } }
        files.forEach { it.close() }; runCatching { store?.close() }
    }

    /** Not on the main thread: saying goodbye to a server takes a moment. */
    override fun close() {
        val all = synchronized(this) { closed = true; (idle.values + stores.values).also { idle.clear(); stores.clear() } }
        all.forEach { runCatching { it.close() } }
    }
}

/** One of the viewer's own files. */
class FileSource(private val files: OpenFiles) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var key = ""
    private var file: Ahead? = null
    private var at = 0L
    private var left = 0L
    private var again = true
    /** A subtitle file as a whole. */
    private var text: ByteArray? = null

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        key = keyOf(spec.uri); uri = spec.uri; at = spec.position; again = true
        // A connection left from before a pause may have ended meanwhile.
        val a = try { files.take(key) } catch (e: InterruptedIOException) { throw e } catch (_: IOException) { files.drop(key, null); files.take(key) }
        if (Subs.isText(key)) {
            if (a.size > Subs.LARGEST) { a.close(); throw IOException("too long") }
            val b = ByteArray(a.size.toInt()); var got = 0
            try { while (got < b.size) got += a.read(got.toLong(), b, got, b.size - got).also { if (it <= 0) throw IOException("shorter than it was") } } finally { files.give(key, a) }
            val t = Subs.utf8(b); text = t
            if (at > t.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            left = if (spec.length != C.LENGTH_UNSET.toLong()) minOf(spec.length, t.size - at) else t.size - at
            transferStarted(spec)
            return left
        }
        file = a
        if (at > a.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        left = if (spec.length != C.LENGTH_UNSET.toLong()) minOf(spec.length, a.size - at) else a.size - at
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val want = minOf(left, length.toLong()).toInt()
        text?.let { t -> System.arraycopy(t, at.toInt(), buffer, offset, want); at += want; left -= want; bytesTransferred(want); return want }
        val n = try { file!!.read(at, buffer, offset, want) } catch (e: InterruptedIOException) { throw e } catch (e: IOException) {
            // Once more over a new connection, at the same place.
            if (!again) throw e
            again = false
            files.drop(key, file); file = null
            files.take(key).also { file = it }.read(at, buffer, offset, want)
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        at += n; left -= n; bytesTransferred(n)
        if (n > 0 && !again && at % (32L shl 20) < n) again = true // it has worked again for a good while
        return n
    }

    override fun getUri() = uri
    override fun close() {
        uri = null
        if (text != null) { text = null; transferEnded() }
        file?.let { file = null; files.give(key, it); transferEnded() }
    }
}

/** Own files from where they are, everything else from the network. */
internal class Fork(private val network: DataSource, private val files: DataSource, private val taps: DataSource) : DataSource {
    private var now: DataSource? = null
    override fun addTransferListener(l: TransferListener) { network.addTransferListener(l); files.addTransferListener(l); taps.addTransferListener(l) }
    override fun open(spec: DataSpec): Long = (if (isFile(spec.uri)) files else if (isTap(spec.uri)) taps else network).also { now = it }.open(spec)
    override fun read(b: ByteArray, off: Int, len: Int) = now!!.read(b, off, len)
    override fun getUri() = now?.uri
    override fun getResponseHeaders() = now?.responseHeaders.orEmpty()
    override fun close() { now?.close(); now = null }
}
