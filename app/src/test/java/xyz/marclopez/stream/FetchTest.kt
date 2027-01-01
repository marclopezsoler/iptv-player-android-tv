package xyz.marclopez.stream

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import okio.Buffer
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class FetchTest {
    private val server = MockWebServer()
    private val dir = Files.createTempDirectory("kept").toFile()
    private val file = File(dir, "a/b.ts.part")
    private val film = ByteArray(300_000) { (it * 7).toByte() }
    private fun fetch(room: Long = Long.MAX_VALUE / 2) = Fetch(OkHttpClient(), { room }, pause = 5)
    private fun on(answer: (RecordedRequest) -> MockResponse) { server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer(request) } }
    private fun url(path: String) = server.url(path).toString()
    private fun body(b: ByteArray) = MockResponse().setBody(Buffer().write(b))
    private fun problem(block: suspend () -> Unit): Problem? = runBlocking { try { block(); null } catch (e: SourceException) { e.problem } }
    @Before fun setUp() { server.start() }
    @After fun tearDown() { server.shutdown(); dir.deleteRecursively() }

    @Test fun aFilmGoesOnWhereItStopped() = runBlocking {
        file.parentFile!!.mkdirs(); file.writeBytes(film.copyOf(100_000))
        var asked: String? = null; var told = 0L to 0L
        on { asked = it.getHeader("Range"); body(film.copyOfRange(100_000, film.size)).setResponseCode(206) }
        fetch().film(url("/f.mp4"), file) { a, b -> told = a to b }
        assertEquals("bytes=100000-", asked); assertArrayEquals(film, file.readBytes()); assertEquals(300_000L to 300_000L, told)
    }

    @Test fun aServerThatCannotGoOnStartsOver() = runBlocking {
        file.parentFile!!.mkdirs(); file.writeBytes(ByteArray(5000)); on { body(film) }
        fetch().film(url("/f.mp4"), file) { _, _ -> }; assertArrayEquals(film, file.readBytes())
    }

    @Test fun aLostConnectionIsMended() = runBlocking {
        val n = AtomicInteger()
        on { r -> if (n.getAndIncrement() == 0) body(film).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) else { val from = r.getHeader("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0; body(film.copyOfRange(from, film.size)).setResponseCode(if (from > 0) 206 else 200) } }
        fetch().film(url("/f.mp4"), file) { _, _ -> }; assertArrayEquals(film, file.readBytes()); assertTrue(n.get() > 1)
    }

    @Test fun whatIsNoFilmIsRefused() {
        on { MockResponse().setBody("#EXTM3U").setHeader("Content-Type", "application/x-mpegURL") }; assertEquals(Problem.UNSUPPORTED, problem { fetch().film(url("/f"), file) { _, _ -> } })
        on { MockResponse().setBody("sorry").setHeader("Content-Type", "text/html") }; assertEquals(Problem.UNAVAILABLE, problem { fetch().film(url("/f"), file) { _, _ -> } })
        on { MockResponse().setResponseCode(403) }; assertEquals(Problem.UNAVAILABLE, problem { fetch().film(url("/f"), file) { _, _ -> } })
        on { body(film) }; assertEquals(Problem.FULL, problem { fetch(SPARE).film(url("/f"), file) { _, _ -> } })
        assertEquals("nowhere but where it may", Problem.UNSUPPORTED, problem { Fetch(OkHttpClient(), allowed = { false }).film(url("/f"), file) { _, _ -> } })
    }

    @Test fun aChannelIsRecordedThroughInterruptions() = runBlocking {
        val piece = ByteArray(188 * 10) { if (it % 188 == 0) 0x47 else 1 }; val n = AtomicInteger()
        on { if (n.incrementAndGet() > 4) MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) else body(piece + ByteArray(50)) }
        val until = System.currentTimeMillis() + 900
        withTimeout(10_000) { withTimeoutOrNull(1500) { fetch().channel(listOf(url("/1.ts")), file, { until }) { } } }
        val b = file.readBytes(); assertTrue("${b.size}", b.size >= piece.size * 4)
        for (i in 0 until 4) assertEquals("every connection begins on a packet", 0x47.toByte(), b[i * piece.size])
    }

    /** A packet with the stream's clock, and one with the beginning of a picture. */
    private fun packets(t: Long): ByteArray {
        val a = ByteArray(188) { -1 }; byteArrayOf(0x47, 1, 0, 0x20, 183.toByte(), 0x10, (t shr 25).toByte(), (t shr 17).toByte(), (t shr 9).toByte(), (t shr 1).toByte(), (((t and 1) shl 7) or 0x7e).toByte(), 0).copyInto(a)
        fun time(mark: Int, x: Long) = byteArrayOf((mark or ((x shr 30 and 7).toInt() shl 1) or 1).toByte(), (x shr 22).toByte(), (((x shr 15 and 0x7f) shl 1) or 1).toByte(), (x shr 7).toByte(), (((x and 0x7f) shl 1) or 1).toByte())
        val b = ByteArray(188) { -1 }; (byteArrayOf(0x47, 0x41, 0, 0x10, 0, 0, 1, 0xe0.toByte(), 0, 0, 0x80.toByte(), 0xc0.toByte(), 10) + time(0x30, t + 9000) + time(0x10, t + 3000)).copyInto(b)
        return a + b
    }
    private fun clock(b: ByteArray, i: Int): Long { val v = (6..10).map { b[i + it].toLong() and 0xff }; return (v[0] shl 25) or (v[1] shl 17) or (v[2] shl 9) or (v[3] shl 1) or (v[4] shr 7) }
    private fun clocks(b: ByteArray) = (0 until b.size step 376).map { clock(b, it) }
    private fun stream(from: Long, n: Int) = (0 until n).fold(ByteArray(0)) { b, i -> b + packets(Math.floorMod(from + i * 3600L, 1L shl 33)) }

    @Test fun theClockGoesOnAcrossAJoin() {
        for (again in listOf(0L, 5_000_000_000L, 90_000L * 3600)) {
            val c = Clock(); val out = c.feed(stream(1_000_000, 25)) + run { c.join(); c.feed(stream(again, 25)) }
            val t = clocks(out); assertEquals(50, t.size); for (i in 1 until 50) assertTrue("$again: ${t[i - 1]} ${t[i]}", t[i] - t[i - 1] in 1..90_000L)
            // Everything after the join is moved alike.
            assertArrayEquals(packets(t[40]), out.copyOfRange(40 * 376, 41 * 376))
        }
        val s = stream(77, 30); assertArrayEquals("nothing is touched without need", s, Clock().feed(s))
        val round = stream((1L shl 33) - 20_000, 30); assertArrayEquals("the counter may come round", round, Clock().feed(round))
    }

    @Test fun theClockGoesOnAfterARestartAndInAnyPortions() {
        file.parentFile!!.mkdirs(); file.writeBytes(stream(9_000_000, 20))
        val c = Clock().apply { after(file) }; val s = stream(0, 20); var out = ByteArray(0); var i = 0
        while (i < s.size) { val n = minOf(1 + i % 701, s.size - i); out += c.feed(s.copyOfRange(i, i + n)); i += n }
        val t = clocks(file.readBytes() + out); assertEquals(40, t.size); for (k in 1 until 40) assertTrue(t[k] - t[k - 1] in 1..90_000L)
    }

    @Test fun whatIsNoTransportStreamPasses() { val c = Clock(); assertArrayEquals(film, c.feed(film) + c.end()); val d = Clock(); val few = byteArrayOf(1, 2, 3); assertArrayEquals(few, d.feed(few) + d.end()) }

    @Test fun aChannelThatNeverAnswersFails() { on { MockResponse().setResponseCode(404) }; assertEquals(Problem.UNAVAILABLE, problem { fetch().channel(listOf(url("/1.ts"), url("/1.m3u8")), file, { Long.MAX_VALUE }) { } }) }

    private fun hls(key: String = "", part: (String) -> ByteArray) {
        on { r -> when (val p = r.path!!) {
            "/live.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=900\nhigh.m3u8\n")
            "/high.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:7\n$key#EXTINF:1,\na7\n#EXTINF:1,\na8\n#EXTINF:1,\na9\n#EXT-X-ENDLIST\n")
            "/low.m3u8" -> MockResponse().setResponseCode(500)
            else -> body(part(p))
        } }
    }
    private suspend fun brief(f: Fetch) { val until = System.currentTimeMillis() + 400; withTimeout(5000) { f.channel(listOf(url("/live.m3u8")), file, { until }) { } } }

    @Test fun piecesAreJoinedInTheBestQuality() = runBlocking {
        hls { it.toByteArray() }; brief(fetch()); assertTrue(file.readText(), file.readText().startsWith("/a7/a8/a9"))
    }

    @Test fun lockedPiecesAreOpenedWithTheirKey() = runBlocking {
        val key = ByteArray(16) { 3 }; val iv = ByteArray(16).also { it[15] = 9 }
        hls("#EXT-X-KEY:METHOD=AES-128,URI=\"key\",IV=0x00000000000000000000000000000009\n") { p -> if (p == "/key") key else Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }.doFinal(p.toByteArray()) }
        brief(fetch()); assertTrue(file.readText().startsWith("/a7/a8/a9"))
    }

    @Test fun soundApartCannotBeRecorded() {
        on { MockResponse().setBody("#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"x\",URI=\"s.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=900,AUDIO=\"a\"\nhigh.m3u8\n") }
        assertEquals(Problem.UNSUPPORTED, problem { fetch().channel(listOf(url("/live.m3u8")), file, { Long.MAX_VALUE }) { } })
    }

    @Test fun stoppingHangsUpAtOnce() = runBlocking {
        on { body(film).throttleBody(1000, 1, java.util.concurrent.TimeUnit.SECONDS) }
        val job = launch(Dispatchers.Default) { fetch().film(url("/f.mp4"), file) { _, _ -> } }; delay(400)
        val at = System.currentTimeMillis(); job.cancelAndJoin(); assertTrue(System.currentTimeMillis() - at < 800); assertTrue(file.length() in 1 until film.size)
    }

    @Test fun savedFilesLookLikeOneFolder() = runBlocking {
        val a = File(dir, "x").apply { resolve("Recordings").mkdirs() }; val b = File(dir, "y").apply { resolve("Recordings").mkdirs() }
        a.resolve("Recordings/One.ts").writeText("1"); b.resolve("Recordings/Two.ts").writeText("22")
        val s = KeptStore(listOf(a, b))
        assertEquals(listOf("Recordings"), s.list("").map { it.name }); assertEquals(setOf("One.ts", "Two.ts"), s.list("Recordings").mapTo(HashSet()) { it.name }); assertEquals(2L, s.open("Recordings/Two.ts").use { it.size })
        assertEquals(Problem.UNAVAILABLE, problem { s.open("Recordings/Three.ts") }); assertNotNull(problem { s.open("../y/Recordings/Two.ts") })
    }

    @Test fun namesSuitEveryDrive() {
        assertEquals("Downloads/What If (2020).mkv", KeptName.film("Downloads", "What: If?", 2020, "mkv")); assertEquals("A B/A B S01E02.mp4", KeptName.episode("A/B", 1, 2, "mp4"))
        assertEquals("Stream", KeptName.plain("...")); assertEquals("a - 3.ts", KeptName.free("a.ts") { it == "a.ts" || it == "a - 2.ts" })
    }
}
