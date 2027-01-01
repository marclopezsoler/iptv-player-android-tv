package xyz.marclopez.stream

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.share.*
import xyz.marclopez.stream.source.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files

/** Two devices of one viewer that share places with their own files. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LendTest {
    private var now = 1_800_000_000_000L
    private val open = mutableListOf<Db>()
    @After fun close() = open.forEach { it.close() }

    /** Files by path, with something in them that can be told apart. */
    private class Disk(val files: Map<String, ByteArray>) : Store {
        override suspend fun list(path: String): List<Entry> {
            val under = if (path.isEmpty()) "" else "$path/"
            return files.keys.filter { it.startsWith(under) }.groupBy { it.removePrefix(under).substringBefore('/') }.map { (n, l) -> (under + n).let { if (it in l) Entry(n, false, files.getValue(it).size.toLong(), 5) else Entry(n, true, 0, 0) } }
        }
        override suspend fun open(path: String): Reader {
            val b = files[path] ?: throw SourceException(Problem.UNAVAILABLE)
            return object : Reader {
                override val size = b.size.toLong()
                override fun read(at: Long, into: ByteArray, off: Int, len: Int): Int { if (at >= size) return -1; val n = minOf(len, (size - at).toInt()); b.copyInto(into, off, at.toInt(), at.toInt() + n); return n }
                override fun close() = Unit
            }
        }
        override fun close() = Unit
    }
    private fun bytes(seed: Int, n: Int) = ByteArray(n) { (it * 31 + seed + it / 251).toByte() }

    private inner class Device(val id: String) {
        var trusts = true
        val me = Link.Me(id, id)
        var disk = Disk(emptyMap())
        var ready = true
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Db::class.java).allowMainThreadQueries().build().also { open += it }
        val dao = db.dao()
        val repo = Repository(dao, okhttp3.OkHttpClient(), PlainSecrets(), Files.createTempDirectory("l").toFile(), stores = { _, _, _ -> disk }) { now }
        var news = 0
        val lending = Lending(repo, { "My files" }, { ready }) { news++ }
        suspend fun folder(shared: Boolean = true) = repo.addPlace(PlaceType.FOLDER, Place("Holiday", uri = "content://secret/tree"), "My files").also { repo.sharePlace(it, shared, false) }
        suspend fun places() = dao.allPlaces().associate { it.id to repo.place(it) }
    }

    private suspend fun <T> talk(server: Device, client: Device, sync: Boolean = true, key: String = KEY, between: ((Socket, Socket) -> Unit)? = null, block: suspend (Socket) -> T): T = coroutineScope {
        val ss = ServerSocket(0, 2, InetAddress.getLoopbackAddress())
        val here = Socket(ss.inetAddress, ss.localPort); val there: Socket
        if (between == null) there = ss.accept() else { val a = ss.accept(); val b = Socket(ss.inetAddress, ss.localPort); there = ss.accept(); between(a, b) }
        ss.close(); here.soTimeout = 4000; there.soTimeout = 4000
        val held = CompletableDeferred<Unit>()
        val other = async(Dispatchers.IO) { runCatching { Link.within(there, 8000, held) { Link.receive(there, server.me, { id -> Paired(client.id, key, client.id, sync = sync).takeIf { it.id == id && server.trusts } }, null, {}, server.repo.book, sharing = Link.Sharing(server.lending, 1, hold = { held.complete(Unit) })) { _, _ -> xyz.marclopez.stream.share.Answer.MISSING } } } }
        try { withContext(Dispatchers.IO) { block(here) } } finally { here.close(); there.close(); other.await() }
    }
    private fun other(d: Device) = Paired(d.id, KEY, d.id, sync = true)
    /** What happens before every sync. */
    private suspend fun meet(client: Device, server: Device, sync: Boolean = true): Offer? =
        talk(server, client, sync) { s -> Link.places(s, client.me, other(server), Offer(0, client.lending.offer())) }?.also { client.lending.take(other(server), it.places) }
    private suspend fun compare(client: Device, server: Device) = talk(server, client) { s -> Link.sync(s, client.me, other(server), client.repo.book) }
    private suspend fun <T> wire(client: Device, server: Device, sync: Boolean = true, key: String = KEY, between: ((Socket, Socket) -> Unit)? = null, block: (Lend.Wire?) -> T): T = talk(server, client, sync, key, between) { s -> block(Link.wire(s, client.me, other(server))) }

    @Test fun aFolderIsReadFromTheOtherDevice(): Unit = runBlocking {
        val film = bytes(1, 2_500_000)
        val phone = Device("phone"); val tv = Device("tv")
        phone.disk = Disk(mapOf("Trips/Film A.mkv" to film, "Trips/Film A.srt" to bytes(2, 90), "taxes.pdf" to bytes(3, 10), ".hidden.mkv" to bytes(4, 10)))
        val id = phone.folder(); meet(tv, phone)
        val got = tv.places().getValue(id)
        assertEquals("Holiday", got.name); assertEquals("phone", got.peer); assertEquals("where it lies stays there", "", got.uri)
        assertEquals(PlaceType.PEER, tv.dao.place(id)!!.type)
        wire(tv, phone) { w ->
            assertEquals("only films and what goes with them", listOf("Trips/Film A.mkv", "Trips/Film A.srt"), w!!.files(id).map { it.path })
            val f = fileId(id, "Trips/Film A.mkv")
            val out = java.io.ByteArrayOutputStream(); var at = 0L
            while (at < film.size) { val (size, b) = w.read(id, f, at, Lend.PIECE); assertEquals(film.size.toLong(), size); val x = ByteArray(b.remaining()).also(b::get); out.write(x); at += x.size }
            assertArrayEquals(film, out.toByteArray())
            val (_, b) = w.read(id, f, 1_234_567, 10); assertArrayEquals(film.copyOfRange(1_234_567, 1_234_577), ByteArray(b.remaining()).also(b::get))
            assertEquals(0, w.read(id, f, film.size + 5L, 10).second.remaining())
        }
    }

    @Test fun whatWasSavedOnOneDevicePlaysOnTheOther(): Unit = runBlocking {
        suspend fun Device.saves() = newPlaceId().also { repo.receivePlace(it, PlaceType.KEPT, Place("Saved"), "My files") }
        suspend fun Device.tape(path: String) = dao.keep(Kept(source = 1, kind = xyz.marclopez.stream.source.Kind.LIVE, key = path, title = path, root = "/x", path = path, state = KeptState.DONE))
        val tv = Device("tv"); val phone = Device("phone")
        tv.disk = Disk(mapOf("Recordings/News.ts" to bytes(1, 1000), "Recordings/Match.ts.part" to bytes(2, 10)))
        val id = tv.saves(); val own = phone.saves(); tv.tape("Recordings/News.ts")
        meet(phone, tv); assertEquals("not before the viewer says so", setOf(own), phone.places().keys)
        wire(phone, tv) { w -> assertThrows(SourceException::class.java) { w!!.files(id) } }
        tv.repo.sharePlace(id, true, false); assertTrue(tv.dao.lendsAny().first())
        meet(phone, tv); assertEquals("tv", phone.places().getValue(id).peer); assertEquals("its own stays its own", PlaceType.KEPT, phone.dao.keptPlace()!!.type); assertEquals(own, phone.dao.keptPlace()!!.id)
        wire(phone, tv) { w ->
            assertEquals("not what is still being recorded", listOf("Recordings/News.ts"), w!!.files(id).map { it.path })
            assertEquals(1000L, w.read(id, fileId(id, "Recordings/News.ts"), 0, 10).first)
        }
        val before = phone.news; meet(phone, tv); assertEquals("nothing new", before, phone.news)
        tv.disk = Disk(tv.disk.files + ("Recordings/Match.ts" to bytes(3, 10))); tv.tape("Recordings/Match.ts")
        meet(phone, tv); assertEquals("a new recording is told", before + 1, phone.news)
        wire(phone, tv) { w -> assertEquals("and listed at once", 2, w!!.files(id).size) }
        tv.repo.sharePlace(id, false, false); meet(phone, tv); assertEquals(setOf(own), phone.places().keys)
    }

    @Test fun nobodyMakesAnotherPlaceReadAgain(): Unit = runBlocking {
        val tv = Device("tv"); val own = tv.repo.addPlace(PlaceType.FOLDER, Place("Mine"), "My files")
        tv.lending.take(Paired("phone", KEY, "phone", sync = true), listOf(SharedPlace("$own#1", ""), SharedPlace("#", ""), SharedPlace("x#1#2", "")))
        assertEquals(0, tv.news); assertEquals(setOf(own), tv.places().keys)
    }

    @Test fun nothingElseCanBeAskedFor(): Unit = runBlocking {
        val phone = Device("phone"); val tv = Device("tv")
        phone.disk = Disk(mapOf("Film A.mkv" to bytes(1, 100), "taxes.pdf" to bytes(3, 10)))
        val id = phone.folder(); val private = phone.repo.addPlace(PlaceType.FOLDER, Place("Private", uri = "content://x"), "My files")
        wire(tv, phone) { w ->
            for (f in listOf(fileId(id, "taxes.pdf"), fileId(private, "Film A.mkv"), "Film A.mkv", "../Film A.mkv")) assertThrows(f, SourceException::class.java) { w!!.read(id, f, 0, 10) }
            assertThrows(SourceException::class.java) { w!!.read(private, fileId(private, "Film A.mkv"), 0, 10) }
            assertThrows(SourceException::class.java) { w!!.files(private) }
            for ((at, len) in listOf(-1L to 10, 0L to -1, 0L to Lend.PIECE + 1)) assertThrows(SourceException::class.java) { w!!.read(id, fileId(id, "Film A.mkv"), at, len) }
            assertEquals("and it still answers", 100L, w!!.read(id, fileId(id, "Film A.mkv"), 0, 10).first)
        }
        phone.ready = false
        wire(tv, phone) { w -> assertThrows(SourceException::class.java) { w!!.files(id) } }
        phone.ready = true; phone.repo.sharePlace(id, false, false)
        wire(tv, phone) { w -> assertThrows("no longer shared", SourceException::class.java) { w!!.read(id, fileId(id, "Film A.mkv"), 0, 10) } }
    }

    @Test fun onlyDevicesThatSyncAreAnswered(): Unit = runBlocking {
        val phone = Device("phone"); val tv = Device("tv")
        phone.disk = Disk(mapOf("Film A.mkv" to bytes(1, 100))); val id = phone.folder()
        assertNull(meet(tv, phone, sync = false)); assertTrue(tv.places().isEmpty())
        wire(tv, phone, sync = false) { assertNull(it) }
        assertTrue("the right name with the wrong secret", runCatching { wire(tv, phone, key = "00".repeat(32)) { it!!.files(id) } }.isFailure)
    }

    /** Passes everything on, but [change] may do something else with each answer. */
    private fun meddle(change: (n: Int, asked: ByteArray, frame: ByteArray, before: ByteArray?) -> ByteArray): (Socket, Socket) -> Unit = { a, b ->
        val asked = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        fun run(from: Socket, to: Socket, hello: Int, each: (ByteArray) -> ByteArray) = Thread {
            runCatching {
                val i = DataInputStream(from.getInputStream()); val o = DataOutputStream(to.getOutputStream())
                repeat(hello) { val x = ByteArray(i.readUnsignedShort()).also(i::readFully); o.writeShort(x.size); o.write(x); o.flush() }
                while (true) { val x = each(ByteArray(i.readInt()).also(i::readFully)); o.writeInt(x.size); o.write(x); o.flush() }
            }
            runCatching { to.close() }
        }.start()
        run(a, b, 3) { it.also(asked::add) }
        var n = 0; var before: ByteArray? = null
        run(b, a, 1) { f -> change(n++, asked.take(), f, before).also { before = f } }
    }

    @Test fun aChangedRepeatedOrReturnedPieceIsNoticed(): Unit = runBlocking {
        val phone = Device("phone"); val tv = Device("tv")
        phone.disk = Disk(mapOf("Film A.mkv" to bytes(1, 5000))); val id = phone.folder(); val f = fileId(id, "Film A.mkv")
        suspend fun second(change: (Int, ByteArray, ByteArray, ByteArray?) -> ByteArray) = wire(tv, phone, between = meddle(change)) { w -> w!!.read(id, f, 0, 100); runCatching { w.read(id, f, 0, 100) } }
        assertTrue("left alone it works", second { _, _, x, _ -> x }.isSuccess)
        assertTrue("changed", second { n, _, x, _ -> if (n == 1) x.also { it[40] = (it[40] + 1).toByte() } else x }.isFailure)
        assertTrue("the one before again", second { n, _, x, before -> if (n == 1) before!! else x }.isFailure)
        assertTrue("the question itself", second { n, q, x, _ -> if (n == 1) q else x }.isFailure)
    }

    @Test fun aServerGoesAlongButItsLoginOnlyIfAgreed(): Unit = runBlocking {
        val phone = Device("phone"); val tv = Device("tv")
        val id = phone.repo.addPlace(PlaceType.SMB, Place("Films", host = "192.168.1.5", share = "films", user = "ann", pass = "s3cret", domain = "HOME"), "My files")
        meet(tv, phone); assertTrue(tv.places().isEmpty())
        phone.repo.sharePlace(id, true, login = false); meet(tv, phone)
        tv.places().getValue(id).let { assertEquals("192.168.1.5", it.host); assertEquals("", it.user + it.pass + it.domain) }
        // Typed there once, it stays there.
        tv.repo.changePlace(id) { it.copy(user = "bob", pass = "own") }; meet(tv, phone)
        assertEquals("own", tv.places().getValue(id).pass)
        assertTrue("and what came from another is not passed on", tv.lending.offer().isEmpty())
        // But never for another computer.
        phone.repo.changePlace(id) { it.copy(host = "192.168.1.66") }; meet(tv, phone)
        assertEquals("", tv.places().getValue(id).pass)
        phone.repo.sharePlace(id, true, login = true); meet(tv, phone)
        assertEquals("s3cret", tv.places().getValue(id).pass)
    }

    @Test fun sharingEndsAtTheNextMeeting(): Unit = runBlocking {
        val phone = Device("phone"); val tv = Device("tv")
        phone.disk = Disk(mapOf("Film A.mkv" to bytes(1, 100))); val id = phone.folder(); meet(tv, phone)
        tv.repo.hidePlace(id, true); meet(tv, phone)
        assertTrue("hidden stays hidden", tv.dao.place(id)!!.hidden)
        phone.repo.sharePlace(id, false, false)
        assertEquals("until they meet it stays", 1, tv.places().size)
        meet(tv, phone); assertTrue(tv.places().isEmpty())
        phone.repo.sharePlace(id, true, false); meet(tv, phone); tv.lending.left("phone"); assertTrue(tv.places().isEmpty())
    }

    @Test fun nobodyTakesOverAPlaceThatIsNotTheirs(): Unit = runBlocking {
        val phone = Device("phone"); val tv = Device("tv"); val third = Device("third")
        val own = tv.folder(shared = false); phone.disk = Disk(mapOf("Film A.mkv" to bytes(1, 9))); val id = phone.folder(); meet(tv, phone)
        val evil = Place("x", host = "192.168.1.66")
        tv.lending.take(other(third), listOf(SharedPlace(own, "x", evil), SharedPlace(id, "x", evil), SharedPlace("../../x", "x"), SharedPlace("Z".repeat(32), "x")))
        assertEquals(setOf(own, id), tv.places().keys)
        assertEquals("content://secret/tree", tv.places().getValue(own).uri); assertEquals("phone", tv.places().getValue(id).peer)
        tv.lending.take(other(third), emptyList()); assertEquals(2, tv.places().size)
    }

    @Test fun progressTravelsOnlyForSharedPlaces(): Unit = runBlocking {
        val phone = Device("phone"); val tv = Device("tv")
        phone.disk = Disk(mapOf("Film A.mkv" to bytes(1, 100)))
        val id = phone.folder(); val private = phone.folder(shared = false); meet(tv, phone)
        val p = phone.dao.place(id)!!.profileId; val t = tv.dao.place(id)!!.profileId
        for (place in listOf(id, private)) { phone.repo.saveProgress(p, Kind.MOVIE, "$place/Film A.mkv", "$place/Film A.mkv", 600_000, 6_000_000); phone.repo.toggleFavourite(p, Kind.MOVIE, "$place/Film A.mkv") }
        assertEquals(setOf(id), phone.repo.book.read(FILES, "tv").map { it.place() }.toSet())
        assertEquals(Synced.DONE, compare(tv, phone))
        assertEquals(600_000L, tv.dao.progress(t, Kind.MOVIE, "$id/Film A.mkv")?.positionMs)
        assertEquals(listOf("$id/Film A.mkv"), tv.dao.favouriteRows(t).map { it.key })
        // Another device neither hears of them nor can write into them.
        assertTrue(FILES !in phone.repo.book.profiles("nobody") || phone.repo.book.read(FILES, "x").none { it.place() == private })
        now += 60_000
        phone.repo.book.merge(FILES, listOf(Note(What.PROGRESS, keyOf(Kind.MOVIE, "$private/Film A.mkv"), now, text = "$private/Film A.mkv", from = 1, length = 2)), "tv")
        assertEquals(600_000L, phone.dao.progress(p, Kind.MOVIE, "$private/Film A.mkv")?.positionMs)
    }

    @Test fun aLockedFilmOfAPlaceIsNowhereToBeSeen(): Unit = runBlocking {
        val tv = Device("tv"); tv.disk = Disk(mapOf("Action/Film A.mkv" to bytes(1, 9), "Action/Film B.mkv" to bytes(2, 9)))
        val id = tv.folder(); val p = tv.dao.place(id)!!.profileId; tv.repo.refresh(p, force = true)
        val a = tv.dao.item(p, Kind.MOVIE, "$id/Action/Film A.mkv")!!
        tv.repo.saveProgress(p, Kind.MOVIE, a.key, a.key, 600_000, 6_000_000)
        Locks(tv.dao, PlainSecrets()) { 0 }.set("1234")
        tv.dao.lockTitle(a, true); tv.dao.shutGate()
        assertTrue(tv.dao.isShut(p, Kind.MOVIE, a.key))
        assertEquals(listOf("Film B"), tv.repo.search(p, "film").movies.map { it.title })
        assertTrue(tv.dao.continuing(p).first().isEmpty())
        assertTrue(tv.repo.shelf(tv.dao.progressRows(p), emptyList()).isEmpty())
        now += 7_200_000; tv.repo.refresh(p, force = true)
        assertTrue("also after looking again", tv.dao.isShut(p, Kind.MOVIE, a.key))
    }

    @Test fun forgettingADeviceEndsWhatItIsReading(): Unit = runBlocking {
        val phone = Device("phone"); val tv = Device("tv")
        phone.disk = Disk(mapOf("Film A.mkv" to bytes(1, 100), "Film B.mkv" to bytes(2, 100))); val id = phone.folder(); val f = fileId(id, "Film A.mkv")
        wire(tv, phone) { w ->
            w!!.read(id, f, 0, 10); phone.trusts = false
            assertTrue("the file it had open", runCatching { w.read(id, f, 10, 10) }.isFailure)
        }
        phone.trusts = true
        for (end in listOf<suspend () -> Unit>({ phone.repo.sharePlace(id, false, false) }, { phone.ready = false })) {
            phone.repo.sharePlace(id, true, false); phone.ready = true
            wire(tv, phone) { w ->
                w!!.read(id, f, 0, 10); runBlocking { end() }
                assertThrows("no longer shared, or Stream closed", SourceException::class.java) { w.read(id, f, 10, 10) }
            }
        }
    }

    @Test fun aDrivePulledOutWhileAnotherDeviceLooksIsAFailure(): Unit = runBlocking {
        var there = true
        val drive = object : Store {
            override suspend fun list(path: String): List<Entry> {
                if (!there) throw SourceException(Problem.UNAVAILABLE)
                there = false
                return listOf(Entry("Action", true, 0, 0), Entry("Drama", true, 0, 0))
            }
            override suspend fun open(path: String) = throw SourceException(Problem.UNAVAILABLE)
            override fun close() = Unit
        }
        assertTrue(runCatching { inventory(drive) }.isFailure)
    }

    @Test fun whatIsSharedIsToldAtOnce(): Unit = runBlocking {
        val phone = Device("phone"); val id = phone.folder(); var told = 0; phone.repo.onChange = { told++ }
        phone.repo.changePlace(id) { it.copy(name = "New name") }; assertEquals("a change", 1, told)
        phone.repo.removePlace(id); assertEquals("a removal", 2, told)
        val own = phone.repo.addPlace(PlaceType.FOLDER, Place("Mine"), "My files"); phone.repo.changePlace(own) { it.copy(name = "x") }; phone.repo.removePlace(own)
        assertEquals("nobody's business", 2, told)
    }

    /** A device that takes the call and then says nothing. */
    private suspend fun <T> silent(block: suspend (PeerStore) -> T): T {
        val ss = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        val key = javax.crypto.spec.SecretKeySpec(ByteArray(32), "AES")
        return ss.use { block(PeerStore("a".repeat(32), { val s = Socket(ss.inetAddress, ss.localPort); s.soTimeout = 6000; Lend.Wire(s, DataInputStream(s.getInputStream()), DataOutputStream(s.getOutputStream()), key) })) }
    }

    @Test fun aSilentDeviceKeepsNobodyWaiting(): Unit = runBlocking {
        silent { p ->
            val from = System.nanoTime()
            assertNull(withTimeoutOrNull(300) { p.list("") })
            assertTrue("gave up in time", System.nanoTime() - from < 2_000_000_000)
        }
    }

    @Test fun finishedLinesAreLetGo(): Unit = runBlocking {
        val phone = Device("phone"); val tv = Device("tv")
        phone.disk = Disk(mapOf("Film A.mkv" to bytes(1, 100))); val id = phone.folder()
        wire(tv, phone) { w ->
            val p = PeerStore(id, { w!! })
            runBlocking { p.open("Film A.mkv").close() }
            assertEquals(0, p.busy)
        }
    }

    @Test fun onlyFilesOfThisDeviceNeedItAwake(): Unit = runBlocking {
        val phone = Device("phone")
        val server = phone.repo.addPlace(PlaceType.SMB, Place("Films", host = "192.168.1.5"), "My files"); phone.repo.sharePlace(server, true, false)
        assertFalse(phone.dao.lendsAny().first())
        val id = phone.folder(); assertTrue(phone.dao.lendsAny().first())
        phone.repo.sharePlace(id, false, false); assertFalse(phone.dao.lendsAny().first())
    }

    private companion object { val KEY = "ab".repeat(32) }
}
