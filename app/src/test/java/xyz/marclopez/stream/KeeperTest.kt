package xyz.marclopez.stream

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.player.*
import xyz.marclopez.stream.source.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.concurrent.thread

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class KeeperTest {
    private fun film(id: Long, state: KeptState = KeptState.WAITING) = Kept(id, 1, Kind.MOVIE, "$id", title = "F$id", root = "/r", path = "$id.mp4", state = state)
    private fun tape(id: Long, start: Long, stop: Long, state: KeptState = KeptState.WAITING) = Kept(id, 1, Kind.LIVE, "$id", title = "R$id", root = "/r", path = "$id.ts", state = state, start = start, stop = stop)
    private fun ids(rows: List<Kept>, busy: Set<Long> = emptySet(), now: Long = 100) = dueKept(rows, busy, now).map { it.id }

    @Test fun filmsGoOneByOneAndRecordingsOnTime() {
        assertEquals(listOf(1L), ids(listOf(film(2), film(1))))
        assertEquals("one at a time", emptyList<Long>(), ids(listOf(film(1, KeptState.RUNNING), film(2)), setOf(1)))
        assertEquals("a recording waits for nobody", listOf(3L), ids(listOf(film(1, KeptState.RUNNING), tape(3, 90, 200), tape(4, 150, 200)), setOf(1)))
        assertEquals("the connection is taken", listOf(2L), dueKept(listOf(film(1), film(2).copy(source = 2)), emptySet(), 100, setOf(1)).map { it.id })
        assertEquals("left behind by a closed app", listOf(1L), ids(listOf(film(1, KeptState.RUNNING))))
        assertEquals(emptyList<Long>(), ids(listOf(film(1, KeptState.DONE), film(2, KeptState.FAILED), tape(3, 1, 200, KeptState.DONE))))
        assertEquals(150L, nextKept(listOf(tape(1, 90, 200), tape(2, 300, 400), tape(3, 150, 200)), 100)); assertNull(nextKept(listOf(film(1)), 100))
    }

    private val dir = Files.createTempDirectory("tap").toFile()
    @After fun tidy() { dir.deleteRecursively() }
    private fun packets(n: Int, mark: Byte) = ByteArray(188 * n) { if (it % 188 == 0) 0x47 else mark }

    @Test fun aRunningRecordingIsReadAlong() {
        val f = File(dir, "a.part").apply { writeBytes(packets(60, 1)) }; var over = false
        val s = TapSource({ if (it == 5L) Tap(f) { over } else null })
        assertEquals(C.LENGTH_UNSET.toLong(), s.open(DataSpec(android.net.Uri.parse(tapUri(5)))))
        val b = ByteArray(188 * 60); var got = 0; while (got < b.size) got += s.read(b, got, b.size - got)
        thread { Thread.sleep(200); f.appendBytes(packets(1, 2)); Thread.sleep(200); over = true }
        val more = ByteArray(188); got = 0; while (got < 188) got += s.read(more, got, 188 - got)
        assertEquals("it waited for what came later", 2.toByte(), more[1]); assertEquals(C.RESULT_END_OF_INPUT, s.read(more, 0, 1)); s.close()
    }

    @Test fun aLongOneIsEnteredNearItsEndAtAPacket() {
        val f = File(dir, "a.part").apply { writeBytes(packets(30_000, 1)) }; val s = TapSource({ Tap(f) { true } })
        s.open(DataSpec(android.net.Uri.parse(tapUri(1)))); val b = ByteArray(1 shl 20); assertTrue(s.read(b, 0, b.size) > 0); assertEquals(0x47.toByte(), b[0])
        var n = b.size; while (true) { val r = s.read(b, 0, b.size); if (r < 0) break; n += r }; assertTrue("$n", n < 3 shl 20); s.close()
    }

    @Test fun aRecordingWithoutAFileYetIsWaitedFor() {
        var row = tape(1, 0, 10, KeptState.RUNNING).copy(root = dir.path); val t = tapOf(1) { listOf(row) }!!
        assertFalse(t.file.exists()); assertFalse(t.over())
        thread { Thread.sleep(300); t.file.parentFile!!.mkdirs(); t.file.writeBytes(packets(60, 1)) }
        val s = TapSource({ t }); s.open(DataSpec(android.net.Uri.parse(tapUri(1)))); assertEquals(188, s.read(ByteArray(188), 0, 188)); s.close()
        row = row.copy(state = KeptState.DONE); assertTrue(t.over()); assertNull(tapOf(2) { listOf(row) })
    }

    @Test fun nothingRecordedIsAnError() {
        try { TapSource({ Tap(File(dir, "none")) { true } }).open(DataSpec(android.net.Uri.parse(tapUri(1)))); fail() } catch (_: IOException) { }
        try { TapSource({ null }).open(DataSpec(android.net.Uri.parse(tapUri(1)))); fail() } catch (_: IOException) { }
    }

    @Test fun aSavedFilmPlaysFromHere() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Db::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.dao(); val secrets = PlainSecrets()
            val repo = Repository(dao, OkHttpClient(), secrets, dir, stores = { _, _, _ -> KeptStore(listOf(dir)) }) { 1L }
            val p = Profile(1, "A", Login.XTREAM, "http://t.example", secrets.seal(Credentials("u", "p"))); dao.addProfile(p.row(secrets))
            val item = Item(profileId = 1, kind = Kind.MOVIE, key = "7", title = "Film", rawTitle = "Film", searchText = "film", categoryId = "c", position = 0)
            val id = dao.keep(film(0).copy(key = "7", root = dir.path, path = "Downloads/Film.mp4"))
            assertTrue(repo.playMovie(p, item).urls.single().first.startsWith("http://t.example/movie/"))
            val here = newPlaceId(); repo.receivePlace(here, PlaceType.KEPT, Place("Here"), "My files"); dao.keptIs(id, KeptState.DONE)
            assertTrue("the file has to be there", repo.playMovie(p, item).urls.single().first.startsWith("http"))
            File(dir, "Downloads").mkdirs(); File(dir, "Downloads/Film.mp4").writeText("x")
            assertEquals(fileUri("$here/Downloads/Film.mp4").toString(), repo.playMovie(p, item).urls.single().first)
        } finally { db.close() }
    }
}
