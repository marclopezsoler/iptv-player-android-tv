package xyz.marclopez.stream

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.files.Place
import xyz.marclopez.stream.files.PlaceType
import xyz.marclopez.stream.share.Link
import xyz.marclopez.stream.source.Credentials
import xyz.marclopez.stream.source.Kind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Everything somebody has, packed up on one device and unpacked on another. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class MovingTest {
    private var now = 1_800_000_000_000L
    private val open = mutableListOf<Db>()

    /** Its own keys, as on a real device: nothing sealed here can be read there. */
    private class OwnSecrets(seed: Int) : Secrets {
        private val v = LinkVault(ByteArray(LinkVault.SIZE) { (it + seed).toByte() })
        override fun seal(c: Credentials) = v.hide(Json.encodeToString(Credentials.serializer(), c))
        override fun open(s: String) = Json.decodeFromString(Credentials.serializer(), v.show(s))
        override fun hide(text: String) = v.hide(text)
        override fun show(text: String) = v.show(text)
        override fun id(text: String) = v.id(text)
    }

    private inner class Device(name: String, seed: Int) {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Db::class.java).allowMainThreadQueries().build().also { open += it }
        val dao = db.dao(); val secrets = OwnSecrets(seed); val files = Files.createTempDirectory(name).toFile()
        val repo = Repository(dao, OkHttpClient(), secrets, files) { now }
        val prefs = Prefs(object : android.content.ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun getSharedPreferences(n: String, mode: Int) = super.getSharedPreferences("$name-$n", mode)
        })
        val moving = Moving(db, secrets, files, prefs, { "My files" }) { now }
        suspend fun add(login: Login, title: String = "x", base: String = "", c: Credentials = Credentials()) = dao.addProfile(Profile(name = title, login = login, base = base, secret = secrets.seal(c), lastUsed = now++).row(secrets))
        suspend fun profiles() = dao.profileRows().first().map { it.open(secrets) }
        suspend fun out() = ByteArrayOutputStream().also { moving.pack(it) }.toByteArray()
        suspend fun into(b: ByteArray) = moving.unpack(ByteArrayInputStream(b))
    }
    private val a by lazy { Device("a", 1) }
    private val b by lazy { Device("b", 90) }

    @After fun close() = open.forEach { it.close() }

    private val m3u = """#EXTM3U
#EXTINF:-1 tvg-id="tv3" tvg-logo="http://l.example/3.png" group-title="News, all",TV3 "HD"
http://s.example/live/ann/secret/1.ts
#EXTINF:-1 group-title="Films",A film (2010)
http://s.example/movie/ann/secret/2.mkv
#EXTINF:-1 group-title="Shows",Lost S01E02 Second
http://s.example/series/ann/secret/3.mkv
#EXTINF:-1 group-title="Other",Radio
https://r.example/stream?id=5
"""

    private fun crate(b: ByteArray, password: String = "long enough") = ByteArrayOutputStream().also { o -> Crate.write(o, password, 1000) { it.write(b) } }.toByteArray()
    private fun opened(b: ByteArray, password: String = "long enough") = Crate.read(ByteArrayInputStream(b), password).readBytes()
    private fun refuses(what: String, block: () -> Unit) = assertTrue(what, runCatching(block).exceptionOrNull() is CrateException)

    // ---- The crate

    @Test fun onlyThePasswordOpensIt() {
        for (size in listOf(0, 1, 256 * 1024 - 1, 256 * 1024, 256 * 1024 + 1, 700_000)) { val x = ByteArray(size) { (it * 7).toByte() }; assertArrayEquals("$size", x, opened(crate(x))) }
        val c = crate("ann:secret".toByteArray())
        assertFalse(String(c, Charsets.ISO_8859_1).contains("secret"))
        refuses("another password") { opened(c, "long enougH") }
        assertFalse("never twice the same", c.contentEquals(crate("ann:secret".toByteArray())))
        assertArrayEquals("é as one sign or as two", byteArrayOf(1), opened(crate(byteArrayOf(1), "contrase\u00f1a\u00e9"), "contrasen\u0303ae\u0301"))
    }

    @Test fun anyChangeIsNoticed() {
        val c = crate(ByteArray(600_000) { it.toByte() }); val piece = 256 * 1024 + 20; val head = 29
        for (at in listOf(0, 8, 12, 20, head, head + 4, head + piece + 9, c.size - 1)) refuses("byte $at") { opened(c.clone().also { it[at] = (it[at].toInt() xor 1).toByte() }) }
        refuses("cut between two pieces") { opened(c.copyOf(head + piece)) }
        refuses("cut inside one") { opened(c.copyOf(c.size - 5)) }
        refuses("one left out") { opened(c.copyOf(head) + c.copyOfRange(head + piece, c.size)) }
        refuses("two swapped") { opened(c.copyOf(head) + c.copyOfRange(head + piece, head + 2 * piece) + c.copyOfRange(head, head + piece) + c.copyOfRange(head + 2 * piece, c.size)) }
        refuses("something else") { opened("#EXTM3U and so on, long enough for a head".toByteArray()) }
        refuses("nothing") { opened(ByteArray(0)) }
    }

    @Test fun aFileCannotKeepTheDeviceBusy() {
        val c = crate(byteArrayOf(1)); java.nio.ByteBuffer.wrap(c).putInt(9, Int.MAX_VALUE)
        val t = System.nanoTime(); refuses("two billion rounds") { opened(c) }; assertTrue(System.nanoTime() - t < 2_000_000_000)
    }

    /** Made by the first version that could. Whatever changes, this has to open. */
    @Test fun theFirstFormatStaysReadable() = runBlocking {
        val id = b.moving.unpack(Crate.read(javaClass.getResourceAsStream("/moved-1.stream")!!, "contraseña 1"))!!
        val all = b.profiles(); assertEquals(listOf("Casa", "List"), all.map { it.name }.sorted())
        val casa = all.first { it.id == id }
        assertEquals("Casa", casa.name); assertEquals(Credentials("ann", "secret"), b.secrets.open(casa.secret)); assertEquals(setOf("7"), b.dao.favouriteRows(id).map { it.key }.toSet())
        val list = all.first { it.name == "List" }; b.repo.refresh(list.id)
        assertEquals("TV3 \"HD\"", b.dao.item(list.id, Kind.LIVE, b.dao.favouriteRows(list.id).single().key)?.rawTitle)
    }

    // ---- What is in it

    @Test fun everythingOfAnAccountComesAlong() = runBlocking {
        val p = a.add(Login.XTREAM, "Casa", "http://tv.example:8080", Credentials("ann", "secret"))
        a.repo.toggleFavourite(p, Kind.LIVE, "7"); a.repo.saveProgress(p, Kind.MOVIE, "10", "10", 40 * 60_000L, 100 * 60_000L); a.repo.choose(p, Kind.MOVIE, "10", audio = "es"); a.repo.hideChannel(p, "9", true)
        a.repo.toggleListed(a.repo.listNamed(p, "Kids")!!, Kind.MOVIE, "11")
        a.dao.lock(Lock(p, Kind.MOVIE, true, "2", true)); a.dao.saveWatched(Watched(p, "7", 5, now)); a.dao.insertCategories(listOf(Category(p, Kind.LIVE, "3", "Sport", -4, true, false), Category(p, Kind.LIVE, "4", "Rest", 1, false, false)))
        a.prefs.audio = "ca"; a.prefs.subSize = 2; a.prefs.subColour = 1; a.prefs.shape = 2; a.prefs.backup = BackupOrder.HIGHER; a.prefs.soundDelay = 150; assertTrue(Locks(a.dao, a.secrets) { 0 }.set("1234"))
        val q = b.into(a.out())!!
        val x = b.profiles().single()
        assertEquals("Casa", x.name); assertEquals("http://tv.example:8080", x.base); assertEquals(Credentials("ann", "secret"), b.secrets.open(x.secret))
        assertEquals(a.dao.notes(p).toSet(), b.dao.notes(q).toSet())
        assertEquals(listOf("2"), b.dao.lockRows(q).first().map { it.key }); assertEquals(5, b.dao.watchedRows(q).single().times)
        assertEquals(listOf("3" to -4), b.dao.categoriesOnce(q, Kind.LIVE).map { it.remoteId to it.position }); assertTrue(b.dao.categoriesOnce(q, Kind.LIVE).single().hidden)
        assertEquals("ca", b.prefs.audio); assertEquals(2, b.prefs.subSize); assertEquals(1, b.prefs.subColour); assertEquals(2, b.prefs.shape); assertEquals(BackupOrder.HIGHER, b.prefs.backup); assertEquals("that is about the speakers there", 0, b.prefs.soundDelay)
        assertTrue("locked there, locked here", b.dao.gate()!!.shut); assertEquals(Tried.Right, Locks(b.dao, b.secrets) { 0 }.open("1234"))
    }

    @Test fun aPlaylistKeepsWhatBelongsToItsEntries() = runBlocking {
        for (login in listOf(Login.FILE, Login.LINK)) {
            val from = Device("from$login", 3); val to = Device("to$login", 50)
            val web = okhttp3.mockwebserver.MockWebServer().apply { dispatcher = object : okhttp3.mockwebserver.Dispatcher() { override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = okhttp3.mockwebserver.MockResponse().setBody(m3u) }; start() }
            try {
                val p = if (login == Login.FILE) from.repo.addFile("List", m3u.byteInputStream()).id else from.add(login, "List", c = Credentials(playlistUrl = web.url("/l.m3u").toString()))
                from.repo.refresh(p)
                val live = from.dao.itemsAfter(p, Kind.LIVE, 0, 9); val film = from.dao.itemsAfter(p, Kind.MOVIE, 0, 9).single(); val show = from.dao.itemsAfter(p, Kind.SERIES, 0, 9).single(); val part = from.dao.episodes(p, show.key).single()
                assertEquals(2, live.size)
                live.forEach { from.repo.toggleFavourite(p, Kind.LIVE, it.key) }; from.repo.toggleListed(from.repo.listNamed(p, "Mine")!!, Kind.MOVIE, film.key)
                from.repo.saveProgress(p, Kind.MOVIE, film.key, film.key, 40 * 60_000L, 100 * 60_000L); from.repo.saveProgress(p, Kind.SERIES, part.key, show.key, 10 * 60_000L, 50 * 60_000L); from.dao.lockTitle(film, true)
                val q = to.into(from.out())!!; to.repo.refresh(q)
                suspend fun titles(d: Device, id: Long) = Kind.entries.flatMap { k -> d.dao.itemsAfter(id, k, 0, 99).map { listOf(k, it.rawTitle, it.categoryId, it.poster, it.epgId) } }.toSet()
                assertEquals("$login", titles(from, p), titles(to, q))
                assertEquals(setOf("TV3 \"HD\"", "Radio"), to.dao.favouriteRows(q).mapNotNull { to.dao.item(q, Kind.LIVE, it.key)?.rawTitle }.toSet())
                val film2 = to.dao.itemsAfter(q, Kind.MOVIE, 0, 9).single(); assertNotEquals("made with another key", film.key, film2.key)
                assertEquals(40 * 60_000L, to.dao.progress(q, Kind.MOVIE, film2.key)?.positionMs); assertEquals(film2.key, to.dao.listedRows(q).single().key); assertEquals(film2.key, to.dao.lockRows(q).first().single().key)
                val part2 = to.dao.episodes(q, show.key).single(); assertEquals("Second", part2.title); assertEquals(10 * 60_000L, to.dao.progress(q, Kind.SERIES, part2.key)?.positionMs)
                assertEquals("the address with its login", "http://s.example/movie/ann/secret/2.mkv", to.secrets.open(to.profiles().single().secret).let { xyz.marclopez.stream.source.UrlTemplate(it.username, it.password).fill(to.secrets.show(film2.url!!)) })
            } finally { web.shutdown() }
        }
    }

    @Test fun theBallStaysOnItsDevice() = runBlocking {
        a.add(Login.XTREAM); a.prefs.ball = "gone"; a.prefs.hints = false; a.prefs.hinted = setOf("last"); a.prefs.hintDay = 9
        b.into(a.out())
        assertEquals("", b.prefs.ball); assertTrue(b.prefs.hints); assertEquals(emptySet<String>(), b.prefs.hinted); assertEquals(0, b.prefs.hintDay)
    }

    @Test fun whatOnlyExistsOnTheOldDeviceStaysThere() = runBlocking {
        val nas = a.repo.addPlace(PlaceType.SMB, Place("NAS", host = "10.0.0.2", share = "v", user = "ann", pass = "nas-pass", peer = "someone", loginToo = true), "My files")
        val folder = a.repo.addPlace(PlaceType.FOLDER, Place("Phone", uri = "content://x"), "My files")
        val p = a.dao.place(nas)!!.profileId
        a.repo.toggleFavourite(p, Kind.MOVIE, nas + "/a.mkv"); a.repo.toggleFavourite(p, Kind.MOVIE, folder + "/b.mkv")
        val l = a.repo.listNamed(p, "Mine")!!; a.repo.toggleListed(l, Kind.MOVIE, "$nas/c | d.mkv"); a.repo.toggleListed(l, Kind.MOVIE, "$folder/e.mkv")
        val q = b.into(a.out())!!
        assertEquals(listOf("$nas/c | d.mkv"), b.dao.listedRows(q).map { it.key })
        val x = b.dao.places(q).single(); assertEquals(nas, x.id); assertEquals(Place("NAS", host = "10.0.0.2", share = "v", user = "ann", pass = "nas-pass"), x.open(b.secrets))
        assertEquals(listOf(nas + "/a.mkv"), b.dao.favouriteRows(q).map { it.key })
    }

    @Test fun twiceIsTheSameAsOnce() = runBlocking {
        val p = a.add(Login.XTREAM, "Casa", "http://tv.example:8080", Credentials("ann", "secret")); a.add(Login.LINK, "L", c = Credentials(playlistUrl = "http://l.example/a")); a.add(Login.FREE, "Free", "ES"); a.repo.addFile("List", m3u.byteInputStream()).also { a.repo.refresh(it.id) }
        a.repo.toggleFavourite(p, Kind.LIVE, "7"); a.repo.toggleListed(a.repo.listNamed(p, "Kids")!!, Kind.MOVIE, "11")
        val all = a.out(); b.into(all); b.profiles().forEach { if (it.login == Login.FILE) b.repo.refresh(it.id) }
        val order = b.profiles().map { it.name }; assertEquals("the same one first", a.profiles().map { it.name }, order)
        val c = b.profiles().first { it.login == Login.XTREAM }.id; val notes = b.dao.notes(c)
        now += 1000; b.into(all)
        assertEquals(order, b.profiles().map { it.name }); assertEquals(notes, b.dao.notes(c)); assertEquals(1, b.dao.listRows(c).size)
    }

    @Test fun whatIsAlreadyThereWins() = runBlocking {
        val p = a.add(Login.XTREAM, "Old", "http://tv.example:8080", Credentials("ann", "old")); a.prefs.audio = "ca"; a.repo.toggleFavourite(p, Kind.LIVE, "7"); a.dao.lock(Lock(p, Kind.MOVIE, true, "2", false)); assertTrue(Locks(a.dao, a.secrets) { 0 }.set("1234"))
        val q = b.add(Login.XTREAM, "New", "http://tv.example:8080", Credentials("ann", "new")); b.prefs.audio = "fr"; b.repo.toggleFavourite(q, Kind.LIVE, "8"); b.dao.lock(Lock(q, Kind.MOVIE, true, "2", true)); assertTrue(Locks(b.dao, b.secrets) { 0 }.set("9999"))
        assertEquals(q, b.into(a.out()))
        val x = b.profiles().single(); assertEquals("New", x.name); assertEquals("new", b.secrets.open(x.secret).password); assertEquals("fr", b.prefs.audio)
        assertEquals(setOf("7", "8"), b.dao.favouriteRows(q).map { it.key }.toSet()); assertTrue(b.dao.lockRows(q).first().single().locked)
        assertEquals(Tried.Right, Locks(b.dao, b.secrets) { 0 }.run { shut(); open("9999") })
    }

    // ---- Files that are not as they should be

    private fun zip(vararg e: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> e.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()

    @Test fun laterVersionsMayAddThings() = runBlocking {
        b.into(zip("data.json" to """{"version":7,"new":{"x":1},"settings":{"audio":"es","later":"1"},"profiles":[{"name":"A","login":"XTREAM","base":"http://t.example","account":{"username":"u","password":"p"},"more":[1],"notes":[{"what":"LATER","key":"1","at":1}]},{"name":"B","login":"TELEPATHY"}]}""", "later.bin" to "x"))
        assertEquals(listOf("A"), b.profiles().map { it.name }); assertEquals("es", b.prefs.audio)
    }

    @Test fun nonsenseChangesNothing() = runBlocking {
        for (bad in listOf(zip("data.json" to "{"), zip("other" to "x"), zip("data.json" to """{"profiles":5}"""), ByteArray(0), "text".toByteArray()))
            assertTrue(runCatching { b.into(bad) }.exceptionOrNull() is IOException)
        assertNull(b.into(zip("data.json" to """{"profiles":[{"name":"A","login":"XTREAM","base":"file:///etc"},{"name":"B","login":"LINK","account":{"playlistUrl":"content://x"}},{"name":"C","login":"FILE","file":"../../x"},{"name":"D","login":"FREE","base":"Nowhere"}]}""", "../../x" to "#EXTM3U")))
        assertTrue(b.profiles().isEmpty()); assertEquals(0, b.files.listFiles()!!.size)
    }

    @Test fun halfAFileChangesNothing() = runBlocking {
        a.add(Login.XTREAM, "Casa", "http://tv.example:8080", Credentials("ann", "secret")); a.repo.addFile("List", ("#EXTM3U\n" + (1..30_000).joinToString("\n") { "#EXTINF:-1,C$it\nhttp://s.example/${java.util.UUID(it * 0x5DEECE66DL * 7919, it * -0x61c8864680b583ebL)}" }).byteInputStream())
        val c = crate(a.out()); assertTrue("more than one piece", c.size > 300 * 1024)
        assertTrue(runCatching { b.moving.unpack(Crate.read(ByteArrayInputStream(c.copyOf(c.size - 10)), "long enough")) }.exceptionOrNull() is IOException)
        assertTrue(b.profiles().isEmpty()); assertEquals(0, b.files.listFiles()!!.size)
        b.moving.unpack(Crate.read(ByteArrayInputStream(c), "long enough")); assertEquals(2, b.profiles().size)
    }

    // ---- Straight to another device

    private suspend fun hand(say: (Boolean) -> Boolean = { true }, unpack: suspend (java.io.InputStream) -> Unit = { b.moving.unpack(it) }): Pair<Boolean?, List<String>> = kotlinx.coroutines.coroutineScope {
        val s = ServerSocket(0, 1, InetAddress.getLoopbackAddress()); val x = Socket(s.inetAddress, s.localPort); val y = s.accept(); s.close(); x.soTimeout = 4000; y.soTimeout = 4000
        val seen = java.util.Collections.synchronizedList(ArrayList<String>())
        val other = async(Dispatchers.IO) { runCatching { Link.within(y, 20_000) { Link.take(y, Link.Me("b".repeat(32), "New"), { _, n -> seen += n; say(false) }, unpack) } }; y.close() }
        val r = runCatching { Link.within(x, 20_000) { Link.give(x, Link.Me("a".repeat(32), "Old"), { _, n -> seen += n; say(true) }) { a.moving.pack(it) } } }.getOrNull()
        other.await(); x.close(); r to seen.toList()
    }

    @Test fun itGoesStraightToAnotherDevice() = runBlocking {
        a.add(Login.XTREAM, "Casa", "http://tv.example:8080", Credentials("ann", "secret"))
        val (ok, seen) = hand(); assertEquals(true, ok); assertEquals("both show the same", 1, seen.toSet().size); assertEquals(2, seen.size)
        assertEquals("Casa", b.profiles().single().name)
    }

    @Test fun nothingLeavesUnlessBothAgree() = runBlocking {
        a.add(Login.XTREAM, "Casa", "http://tv.example:8080", Credentials("ann", "secret"))
        for (no in listOf(true, false)) { var got = false; assertNotEquals(true, hand({ it != no }) { got = true }.first); assertFalse(got) }
        assertNotEquals("said only once it is put away", true, hand(unpack = { throw IOException("full") }).first)
        assertTrue(b.profiles().isEmpty())
    }
}
