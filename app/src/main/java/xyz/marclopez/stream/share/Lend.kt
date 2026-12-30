package xyz.marclopez.stream.share

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import javax.crypto.spec.SecretKeySpec

/** A place one device lets its viewer's others use: a [server] they go to themselves, or files they read from this device. */
@Serializable
data class SharedPlace(val id: String, val name: String, val server: Place? = null)

@Serializable
data class SharedFile(val path: String, val size: Long, val changed: Long)

/** [port]: where the sender can be asked for files, or 0. */
@Serializable
class Offer(val port: Int = 0, val places: List<SharedPlace> = emptyList())

@Serializable
internal class Ask(val place: String, /** Empty asks for the list. */ val file: String = "", val at: Long = 0, val len: Int = 0)

/** What a file is asked for by. A path is never taken from another device. */
fun fileId(place: String, path: String) = Link.hex(MessageDigest.getInstance("SHA-256").digest("$place/$path".toByteArray()).copyOf(16))

/** This device's side of sharing. */
interface Lender {
    suspend fun offer(): List<SharedPlace>
    suspend fun take(from: Paired, places: List<SharedPlace>)
    /** Whether it is shared, and may be read now. */
    suspend fun shares(place: String): Boolean
    /** Null unless the place is shared, and may be read now. */
    suspend fun files(place: String): List<SharedFile>?
    suspend fun open(place: String, file: String): Reader?
}

/** Every film, picture and subtitle in a place, and nothing else that lies there. */
suspend fun inventory(store: Store): List<SharedFile> {
    val all = ArrayList<SharedFile>()
    var folders = 0
    var skipped = false
    suspend fun look(path: List<String>) {
        if (++folders > Shelver.MOST) return
        val l = try { store.list(path.joinToString("/")) } catch (e: SourceException) { if (path.isEmpty() || e.problem == Problem.UNREACHABLE) throw e; skipped = true; return }
        for (e in l.sortedBy { it.name.lowercase() }) {
            if (e.name.startsWith(".")) continue
            if (e.folder) { if (path.size < Shelver.DEEPEST) look(path + e.name) }
            else if (all.size < Shelver.MOST && (Shelver.isVideo(e) || Still.isPicture(e.name) || Subs.isText(e.name))) all += SharedFile((path + e.name).joinToString("/"), e.size, e.changed)
        }
    }
    look(emptyList())
    // The same as in Shelver: a drive that was pulled out is not an empty one.
    if (skipped) store.list("")
    return all
}

/**
 * Reading another device's files. Each question and answer is sealed for its own number in the conversation, so none can be
 * changed, left out, repeated or swapped without being noticed.
 */
object Lend {
    const val PIECE = 1 shl 20
    private const val OK = 0; private const val GONE = 1

    private fun DataOutputStream.frame(k: SecretKeySpec, way: String, b: ByteArray) { val s = Link.seal(k, way, b); writeInt(s.size); write(s); flush() }
    private fun DataInputStream.frame(k: SecretKeySpec, way: String, most: Int): ByteArray {
        val n = readInt()
        if (n !in 28..most) throw IOException("too long")
        return Link.open(k, way, ByteArray(n).also(::readFully))
    }

    /** The side that has the files. [hold] is called once the other has proved who it is. [trusted] and what is shared are looked at before every answer: a line can stay open for hours. */
    internal suspend fun answer(i: DataInputStream, o: DataOutputStream, s: Socket, k: SecretKeySpec, lender: Lender, hold: () -> Unit, trusted: () -> Boolean) {
        var n = 0L
        var now: Pair<String, Reader>? = null
        val part = ByteArray(PIECE)
        try {
            while (true) {
                val a = Json.decodeFromString<Ask>(String(i.frame(k, "read q$n", 4096)))
                if (!trusted()) return
                if (n == 0L) { hold(); s.soTimeout = 120_000 }
                if (a.file.isEmpty()) {
                    val l = try { lender.files(a.place) } catch (_: SourceException) { null }
                    with(Link) { o.page(k, "read a$n", Json.encodeToString(l)) }
                } else {
                    val name = a.place + a.file
                    if (!lender.shares(a.place)) { now?.second?.close(); now = null }
                    if (now?.first != name) { now?.second?.close(); now = null; now = try { lender.open(a.place, a.file) } catch (_: SourceException) { null }?.let { name to it } }
                    val r = now?.second
                    if (r == null || a.at < 0 || a.len !in 0..PIECE) o.frame(k, "read a$n", byteArrayOf(GONE.toByte()))
                    else {
                        var got = 0
                        val want = minOf(a.len.toLong(), maxOf(0, r.size - a.at)).toInt()
                        while (got < want) { val x = r.read(a.at + got, part, got, want - got); if (x <= 0) break; got += x }
                        o.frame(k, "read a$n", ByteBuffer.allocate(9 + got).put(OK.toByte()).putLong(r.size).put(part, 0, got).array())
                    }
                }
                n++
            }
        } finally { now?.second?.close() }
    }

    /** The side that wants to read. One question at a time. */
    class Wire internal constructor(private val s: Socket, private val i: DataInputStream, private val o: DataOutputStream, private val k: SecretKeySpec) : Closeable {
        internal var onClose: () -> Unit = {}
        private var n = 0L
        @Synchronized fun files(place: String): List<SharedFile> {
            o.frame(k, "read q$n", Json.encodeToString(Ask(place)).toByteArray())
            s.soTimeout = 60_000 // a folder with many files takes a while to look through
            val l = try { Json.decodeFromString<List<SharedFile>?>(with(Link) { i.page(k, "read a$n") }) } catch (_: IllegalArgumentException) { throw IOException("nonsense") }
            n++; s.soTimeout = 20_000
            if (l == null) throw SourceException(Problem.UNREACHABLE)
            if (l.size > Shelver.MOST) throw SourceException(Problem.BAD_DATA)
            return l.filter { f -> f.size >= 0 && f.path.split('/').let { p -> p.size <= Shelver.DEEPEST + 1 && p.all(::plainName) } }
        }
        /** Returns the file's size and up to [len] bytes from [at]. */
        @Synchronized fun read(place: String, file: String, at: Long, len: Int): Pair<Long, ByteBuffer> {
            o.frame(k, "read q$n", Json.encodeToString(Ask(place, file, at, len)).toByteArray())
            val b = ByteBuffer.wrap(try { i.frame(k, "read a$n", PIECE + 64) } catch (e: GeneralSecurityException) { throw IOException(e) })
            n++
            if (!b.hasRemaining() || b.get().toInt() != OK || b.remaining() < 8) throw SourceException(Problem.UNAVAILABLE)
            val size = b.getLong()
            if (size < 0 || b.remaining() > len) throw IOException("nonsense")
            return size to b
        }
        override fun close() { runCatching { s.close() }; onClose() }
    }
}

/** Waits for another device in [block], but not after the caller lost interest: only closing [line] ends such a wait. */
internal suspend fun <T> unlessCancelled(line: Closeable, block: () -> T): T = coroutineScope {
    var done = false
    val watch = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { if (!done) line.close() } }
    try { withContext(Dispatchers.IO) { block() }.also { done = true } }
    // The line that was closed complains too, but that is not why this ended.
    catch (e: Exception) { ensureActive(); throw e } finally { watch.cancel() }
}

/** Files on another of the viewer's devices. */
class PeerStore(private val place: String, private val dial: suspend () -> Lend.Wire, private val known: () -> List<SharedFile>? = { null }, private val keep: (List<SharedFile>) -> Unit = {}) : Store {
    constructor(place: String, peer: String, nearby: Nearby) : this(place, { nearby.wire(peer) }, { nearby.listing(place) }, { nearby.listing(place, it) })
    private val wires = ArrayList<Lend.Wire>()
    /** Lines that are open now. */
    internal val busy get() = synchronized(wires) { wires.size }
    private var closed = false

    private suspend fun wire() = dial().also { w -> w.onClose = { synchronized(wires) { wires -= w } }; if (synchronized(wires) { closed.also { if (!it) wires += w } }) { w.close(); throw SourceException(Problem.UNAVAILABLE) } }
    private fun problem(e: Exception) = if (e is SourceException) e else SourceException(Problem.UNREACHABLE)

    private suspend fun listing(fresh: Boolean): List<SharedFile> {
        if (!fresh) known()?.let { return it }
        val w = wire()
        return try { unlessCancelled(w) { w.files(place) } }
        catch (e: IOException) { throw problem(e) } catch (e: GeneralSecurityException) { throw problem(e) } finally { w.close() }
            .also(keep)
    }

    override suspend fun list(path: String): List<Entry> {
        val under = if (path.isEmpty()) "" else "$path/"
        // Looking at the top is how a scan begins, and that wants to know what is there now.
        return listing(path.isEmpty()).filter { it.path.startsWith(under) }.groupBy { it.path.removePrefix(under).substringBefore('/') }.map { (name, l) ->
            l.singleOrNull { it.path == under + name }?.let { Entry(name, false, it.size, it.changed) } ?: Entry(name, true, 0, 0)
        }
    }

    override suspend fun open(path: String): Reader {
        val id = fileId(place, path)
        var w = wire()
        val length = try { unlessCancelled(w) { w.read(place, id, 0, 0).first } } catch (e: IOException) { w.close(); throw problem(e) } catch (e: SourceException) { w.close(); throw e }
        return object : Reader {
            override val size = length
            override fun read(at: Long, into: ByteArray, off: Int, len: Int): Int {
                if (at >= size) return -1
                val b = try { w.read(place, id, at, minOf(len, Lend.PIECE)).second } catch (e: SourceException) { throw IOException(e) }
                val n = b.remaining()
                b.get(into, off, n)
                return if (n == 0) -1 else n
            }
            override fun close() = w.close()
        }
    }

    override fun close() { val l = synchronized(wires) { closed = true; wires.toList().also { wires.clear() } }; l.forEach { it.close() } }
}
