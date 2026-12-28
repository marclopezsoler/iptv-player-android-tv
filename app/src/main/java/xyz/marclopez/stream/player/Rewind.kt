@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException

private const val MB = 1024L * 1024

/** How much storage a paused channel may use: never the last 400 MB, and none at all when little is left. */
fun rewindBudget(free: Long): Long = (free - 400 * MB).let { if (it < 64 * MB) 0 else minOf(it / 2, 256 * MB) }

/**
 * The last stretch of a live channel. It stays in memory and only moves to storage while the viewer is behind,
 * so ordinary watching writes nothing. The oldest part goes first when either limit is reached.
 */
class Rewind(private val dir: File, private val ram: Long, private val disk: Long, private val size: Int = MB.toInt(), private val clock: () -> Long = System::currentTimeMillis) {
    private class Chunk(val index: Long, var data: ByteArray?) { var file: File? = null }

    private val lock = Object()
    private val chunks = ArrayDeque<Chunk>()
    /** Position in the stream and when it arrived, twice a second. */
    private val marks = ArrayDeque<LongArray>()
    private var end = 0L
    private var over = false
    private var failure: IOException? = null
    @Volatile private var closed = false
    private var reader = 0L
    private var from = 0L
    private var started = false
    /** A file of known length: it can be read normally. */
    @Volatile var direct = false; private set
    /** Ends the connection at once. */
    @Volatile var hangUp: () -> Unit = {}

    private val first get() = (chunks.firstOrNull()?.index ?: 0) * size
    val oldest: Long? get() = synchronized(lock) { marks.firstOrNull()?.get(1) }
    internal val stored: Long get() = synchronized(lock) { chunks.count { it.file != null } * size.toLong() }
    internal val held: Long get() = synchronized(lock) { chunks.count { it.data != null } * size.toLong() }

    /** The next opening starts with what arrived at [time]. Returns when that really was. */
    fun startFrom(time: Long): Long? = synchronized(lock) {
        val m = marks.lastOrNull { it[1] <= time } ?: marks.firstOrNull() ?: return null
        from = m[0]; reader = m[0]
        m[1]
    }

    /** Returns where reading begins, or null when [source] should be read directly. */
    fun open(source: () -> DataSource, spec: DataSpec): Long? {
        synchronized(lock) {
            if (closed) throw IOException("closed")
            if (started && failure == null && !direct) return from + spec.position
            if (direct) return null
            chunks.forEach { it.file?.delete() }
            chunks.clear(); marks.clear(); end = 0; from = 0; reader = 0; failure = null; over = false; started = true
        }
        val s = source()
        val length = try { s.open(spec) } catch (e: IOException) { s.close(); synchronized(lock) { started = false }; throw e }
        if (length != C.LENGTH_UNSET.toLong()) { s.close(); direct = true; return null }
        Thread({
            val buffer = ByteArray(32 * 1024)
            try {
                while (!closed) {
                    val n = s.read(buffer, 0, buffer.size)
                    if (n == C.RESULT_END_OF_INPUT) break
                    write(buffer, n)
                }
                synchronized(lock) { over = true; lock.notifyAll() }
            } catch (e: IOException) { synchronized(lock) { failure = e; lock.notifyAll() } } finally { try { s.close() } catch (_: IOException) { } }
        }, "rewind").start()
        return 0
    }

    internal fun write(from: ByteArray, count: Int): Unit = synchronized(lock) {
        if (closed) return@synchronized
        val now = clock()
        if (marks.isEmpty() || now - marks.last()[1] >= 500) marks += longArrayOf(end, now)
        var done = 0
        while (done < count) {
            val at = (end % size).toInt()
            if (at == 0) { chunks += Chunk(end / size, ByteArray(size)); trim() }
            val n = minOf(count - done, size - at)
            from.copyInto(chunks.last().data!!, at, done, done + n)
            done += n; end += n
        }
        lock.notifyAll()
    }

    private fun trim() {
        while (chunks.count { it.data != null } * size.toLong() > ram) {
            val i = chunks.indexOfFirst { it.data != null }
            if (i == chunks.lastIndex) break
            val c = chunks[i]
            if (reader < (c.index + 1) * size && store(c)) { c.data = null; while (chunks.count { it.file != null } * size.toLong() > disk) chunks.removeFirst().file?.delete() }
            else repeat(i + 1) { chunks.removeFirst().file?.delete() }
        }
        while (marks.size > 1 && marks[0][0] < first) marks.removeFirst()
    }

    /** False when storage is full or not to be used. */
    private fun store(c: Chunk): Boolean {
        if (disk < size) return false
        val f = File(dir, "${c.index}")
        return try { dir.mkdirs(); f.writeBytes(c.data!!); c.file = f; true } catch (_: IOException) { f.delete(); false }
    }

    /** Waits for more when it has caught up. Returns the new position too, which jumps ahead if that part is gone. */
    fun read(at: Long, into: ByteArray, offset: Int, length: Int): Pair<Int, Long> {
        synchronized(lock) { while (true) {
            if (closed) throw InterruptedIOException()
            val pos = maxOf(at, first)
            if (pos < end) {
                val c = chunks[(pos / size - chunks.first().index).toInt()]
                val inside = (pos % size).toInt()
                val n = minOf(length.toLong(), end - pos, (size - inside).toLong()).toInt()
                val data = c.data
                if (data != null) data.copyInto(into, offset, inside, inside + n)
                else java.io.RandomAccessFile(c.file!!, "r").use { it.seek(inside.toLong()); it.readFully(into, offset, n) }
                reader = pos + n
                return n to reader
            }
            failure?.let { throw it }
            if (over) return C.RESULT_END_OF_INPUT to pos
            try { lock.wait() } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }
        } }
    }

    fun close() {
        closed = true
        hangUp()
        // The recording thread may be busy with a write; the files go once it is done.
        Thread { synchronized(lock) { chunks.clear(); marks.clear(); lock.notifyAll() }; dir.deleteRecursively() }.start()
    }
}

/** What the player reads a live channel through. */
class RewindSource(private val rewind: Rewind, private val source: () -> DataSource) : BaseDataSource(true) {
    private var plain: DataSource? = null
    private var at = 0L
    private var uri: Uri? = null
    private var open = false

    override fun open(spec: DataSpec): Long {
        uri = spec.uri
        transferInitializing(spec)
        val start = rewind.open(source, spec)
        if (start == null) return source().also { plain = it }.open(spec)
        at = start; open = true
        transferStarted(spec)
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        plain?.let { return it.read(buffer, offset, length) }
        if (length == 0) return 0
        val (n, next) = rewind.read(at, buffer, offset, length)
        at = next
        if (n > 0) bytesTransferred(n)
        return n
    }

    override fun getUri() = plain?.uri ?: uri
    override fun close() { plain?.close(); plain = null; if (open) { open = false; transferEnded() } }
}
