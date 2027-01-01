@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile

private const val TAP = "stream-tap"
private const val PACKET = 188
/** How much of what was already recorded the picture starts with. */
private const val HEAD = 2L shl 20
fun tapUri(id: Long) = "$TAP://$id"
fun isTap(u: Uri) = u.scheme == TAP

/** A recording that is still growing, until it is [over]. */
class Tap(val file: File, val over: () -> Boolean)

/** Reads a channel from its own recording, close to the end, and waits there for more. */
class TapSource(private val find: (Long) -> Tap?, private val patience: Long = 25_000) : BaseDataSource(true) {
    private var tap: Tap? = null
    private var file: RandomAccessFile? = null
    private var uri: Uri? = null

    private fun rest() = try { Thread.sleep(80) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }

    override fun open(spec: DataSpec): Long {
        uri = spec.uri; transferInitializing(spec)
        val t = find(spec.uri.host?.toLongOrNull() ?: -1) ?: throw IOException("no such recording")
        val since = System.nanoTime()
        while (t.file.length() < PACKET * 50) { if (t.over() || System.nanoTime() - since > patience * 1_000_000) throw IOException("nothing recorded"); rest() }
        val f = RandomAccessFile(t.file, "r"); file = f; tap = t
        // Only a transport stream can be entered anywhere, and only at a packet.
        if (f.read() == 0x47) f.seek(maxOf(0, f.length() - HEAD).let { it - it % PACKET } + spec.position) else f.seek(spec.position)
        transferStarted(spec)
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            val last = tap!!.over()
            val n = file!!.read(buffer, offset, length)
            if (n > 0) { bytesTransferred(n); return n }
            if (last) return C.RESULT_END_OF_INPUT
            rest()
        }
    }

    override fun getUri() = uri
    override fun close() { uri = null; file?.let { file = null; it.close(); transferEnded() } }
}
