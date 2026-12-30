package xyz.marclopez.stream

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.player.*
import xyz.marclopez.stream.source.*
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class FilePlayTest {
    private fun byteAt(p: Long) = (p * 31 + (p shr 13)).toByte()
    private val opened = AtomicInteger(); private val files = AtomicInteger(); private val shut = AtomicInteger(); private val furthest = AtomicLong()
    @Volatile private var failAt = -1L

    private inner class Made(val length: Long) : Store {
        override suspend fun list(path: String) = emptyList<Entry>()
        override suspend fun open(path: String): Reader {
            if (path != "a b/Why? 100% #1.mkv") throw SourceException(Problem.UNAVAILABLE)
            files.incrementAndGet()
            return object : Reader {
                override val size = length
                override fun read(at: Long, into: ByteArray, off: Int, len: Int): Int {
                    if (failAt in at until at + len) { failAt = -1; throw IOException("gone") }
                    if (at >= length) return -1
                    val n = minOf(len.toLong(), length - at, 70_000).toInt()
                    for (i in 0 until n) into[off + i] = byteAt(at + i)
                    furthest.accumulateAndGet(at + n, ::maxOf)
                    return n
                }
                override fun close() { shut.incrementAndGet() }
            }
        }
        override fun close() { shut.incrementAndGet() }
    }
    private val size = 50L shl 20
    private val pool = OpenFiles { place -> if (place != "p1") throw SourceException(Problem.UNAVAILABLE); opened.incrementAndGet(); Made(size) }
    private val uri = fileUri("p1/a b/Why? 100% #1.mkv")

    private fun check(at: Long, n: Int, length: Long = -1) {
        val s = FileSource(pool)
        assertEquals(if (length >= 0) length else size - at, s.open(DataSpec(uri, at, length)))
        val b = ByteArray(n); var got = 0
        while (got < n) { val r = s.read(b, got, n - got); if (r < 0) break; got += r }
        assertEquals(minOf(n.toLong(), if (length >= 0) length else size - at).toInt(), got)
        for (i in 0 until got) if (b[i] != byteAt(at + i)) fail("wrong byte at ${at + i}")
        s.close()
    }

    @Test fun readsFromAnyPosition() {
        val r = java.util.Random(4)
        check(0, 3_000_000)
        repeat(25) { check((r.nextDouble() * size).toLong(), 200_000) }
        check(size - 1000, 5000); check(size, 10); check(1_000_000, 500, length = 300)
        assertEquals("one connection and one file for all of it", 1 to 1, opened.get() to files.get())
    }

    @Test fun aSmallJumpUsesWhatIsThere() { check(0, 200_000); check(210_000, 100_000); check(100_000, 1000) }

    @Test fun readsAheadButStopsWhenClosed() {
        check(0, 10)
        Thread.sleep(300)
        assertTrue("" + furthest.get(), furthest.get() in 10..(4L shl 20))
        pool.close(); assertEquals(2, shut.get())
        assertThrows(IOException::class.java) { FileSource(pool).open(DataSpec(uri)) }
    }

    @Test fun aDroppedConnectionIsOpenedAgain() {
        failAt = 1_500_000; check(0, 4_000_000)
        assertEquals(2, opened.get())
    }

    @Test fun unknownPlaceIsRefused() {
        for (u in listOf("stream-file://p2/a", "stream-file://p1/other.mkv", "stream-file:///x")) {
            val e = assertThrows(IOException::class.java) { FileSource(pool).open(DataSpec(Uri.parse(u))) }
            assertEquals(Problem.UNAVAILABLE, generateSequence<Throwable>(e) { it.cause }.filterIsInstance<SourceException>().first().problem)
        }
    }

    @Test fun playlistCannotNameAFile() {
        for (u in listOf("stream-file://p1/a", "STREAM-FILE://p1/a", "file:///a", "content://a")) assertFalse(playable(u))
        assertTrue(isFile(uri)); assertFalse(isFile(Uri.parse("https://p1/a")))
    }
}
