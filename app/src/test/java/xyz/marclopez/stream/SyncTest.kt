package xyz.marclopez.stream

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.share.*
import xyz.marclopez.stream.source.Credentials
import xyz.marclopez.stream.source.Kind
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SyncTest {
    private var now = 1_800_000_000_000L
    private val open = mutableListOf<Db>()

    /** One device with its own storage and one profile. */
    private inner class Device(val id: String, user: String = "ann", base: String = "http://tv.example:8080", login: Login = Login.XTREAM) {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Db::class.java).allowMainThreadQueries().build().also { open += it }
        val dao = db.dao()
        val repo = Repository(dao, OkHttpClient(), PlainSecrets(), Files.createTempDirectory("s").toFile()) { now }
        val me = Link.Me(id, id)
        val p = runBlocking { dao.addProfile(Profile(name = "x", login = login, base = base, secret = PlainSecrets().seal(Credentials(user, "pw"))).row(PlainSecrets())) }
        suspend fun favourites() = dao.favouriteRows(p).map { it.key }.toSet()
        suspend fun lists() = dao.listRows(p).associate { l -> l.name to dao.listedRows(p).filter { it.listId == l.id }.map { it.key }.toSet() }
        suspend fun at(key: String) = dao.progress(p, Kind.MOVIE, key)?.positionMs
        suspend fun watch(key: String, minute: Int) = repo.saveProgress(p, Kind.MOVIE, key, key, minute * 60_000L, 100 * 60_000L)
        suspend fun list(name: String, vararg keys: String) = repo.listNamed(p, name)!!.also { l -> keys.forEach { repo.toggleListed(l, Kind.MOVIE, it) } }
    }

    @After fun close() = open.forEach { it.close() }
    private fun later() { now += 60_000 }

    private suspend fun meet(a: Device, b: Device, on: Boolean = true, keyB: String = KEY): Synced? = coroutineScope {
        val s = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val here = Socket(s.inetAddress, s.localPort); val there = s.accept(); s.close()
        here.soTimeout = 4000; there.soTimeout = 4000
        val other = async(Dispatchers.IO) { runCatching { Link.within(there, 8000) { Link.receive(there, b.me, { id -> Paired(a.id, keyB, a.id, sync = on).takeIf { it.id == id } }, null, {}, b.repo.book) { _, _ -> xyz.marclopez.stream.share.Answer.MISSING } } } }
        val r = runCatching { Link.within(here, 8000) { Link.sync(here, a.me, Paired(b.id, KEY, b.id, sync = true), a.repo.book) } }.getOrNull()
        other.await(); r
    }
    private suspend fun same(vararg d: Device) {
        val all = d.map { it.dao.notes(it.p).toSet() }; val common = all.reduce { x, y -> x intersect y }
        assertEquals("all hold the same", List(d.size) { emptySet<Note>() }, all.map { it - common })
    }

    @Test fun whatWasWatchedHereGoesOnThere() = runBlocking {
        val a = Device("living"); val b = Device("bed")
        a.watch("10", 40); a.repo.toggleFavourite(a.p, Kind.LIVE, "7"); a.repo.choose(a.p, Kind.MOVIE, "10", audio = "es"); a.repo.hideChannel(a.p, "9", true); a.list("Kids", "10", "11")
        assertEquals(Synced.DONE, meet(b, a))
        assertEquals(40 * 60_000L, b.at("10")); assertEquals(setOf("7"), b.favourites()); assertEquals("es", b.dao.chosen(b.p, Kind.MOVIE, "10")?.audio)
        assertEquals(listOf("9"), b.dao.hiddenRows(b.p).map { it.key }); assertEquals(mapOf("Kids" to setOf("10", "11")), b.lists())
        assertEquals("10", b.dao.continuing(b.p).first().single().key)
        same(a, b)
        later(); b.watch("10", 70); meet(b, a); assertEquals(70 * 60_000L, a.at("10")); same(a, b)
    }

    @Test fun theLatestWinsWhoeverAsks() = runBlocking {
        val a = Device("a"); val b = Device("b")
        a.watch("1", 20); later(); b.watch("1", 50); b.watch("2", 10); later(); a.watch("2", 30)
        meet(a, b)
        for (d in listOf(a, b)) { assertEquals(50 * 60_000L, d.at("1")); assertEquals(30 * 60_000L, d.at("2")) }
        same(a, b)
    }

    @Test fun removalsStayRemovedAlsoThroughAThird() = runBlocking {
        val tv = Device("tv"); val phone = Device("phone"); val bed = Device("bed")
        tv.repo.toggleFavourite(tv.p, Kind.MOVIE, "1"); val l = tv.list("Old", "1"); tv.list("Keep", "1", "2"); tv.repo.hideChannel(tv.p, "5", true)
        meet(phone, tv); meet(phone, bed); same(tv, phone, bed)
        later(); tv.repo.toggleFavourite(tv.p, Kind.MOVIE, "1"); tv.repo.deleteList(l); tv.repo.hideChannel(tv.p, "5", false); tv.repo.toggleListed(tv.dao.listRows(tv.p).single().id, Kind.MOVIE, "2")
        meet(phone, bed); meet(phone, tv); meet(phone, bed); meet(phone, tv)
        for (d in listOf(tv, phone, bed)) { assertTrue(d.favourites().isEmpty()); assertEquals(mapOf("Keep" to setOf("1")), d.lists()); assertTrue(d.dao.hiddenRows(d.p).isEmpty()) }
        same(tv, phone, bed)
        later(); bed.repo.toggleFavourite(bed.p, Kind.MOVIE, "1"); meet(bed, tv); assertEquals("and can come back", setOf("1"), tv.favourites())
    }

    /** Which id is the smallest is chance, so every order comes by. */
    @Test fun listsOfTheSameNameBecomeOne() = runBlocking { repeat(12) {
        val a = Device("a"); val b = Device("b"); val c = Device("c")
        a.list("Kids", "1"); later(); b.list("kids", "2"); later(); c.list("KIDS", "3")
        meet(a, b); meet(b, c); meet(a, c); meet(a, b); meet(b, c); meet(a, b)
        for (d in listOf(a, b, c)) assertEquals(setOf("1", "2", "3"), d.lists().values.single())
        same(a, b, c)
        later(); a.repo.toggleListed(a.dao.listRows(a.p).single().id, Kind.MOVIE, "2"); a.repo.renameList(a.dao.listRows(a.p).single().id, "Children"); meet(a, b); meet(b, c)
        for (d in listOf(b, c)) assertEquals(mapOf("Children" to setOf("1", "3")), d.lists())
    } }

    @Test fun aClearedHistoryIsClearedEverywhereButNotWhatCameAfter() = runBlocking {
        val a = Device("a"); val b = Device("b")
        a.watch("1", 20); a.repo.choose(a.p, Kind.MOVIE, "1", subs = "ca"); a.repo.toggleFavourite(a.p, Kind.MOVIE, "1"); meet(a, b); later()
        a.repo.forgetHistory(a.p); later(); b.watch("2", 30); meet(b, a)
        for (d in listOf(a, b)) { assertNull(d.at("1")); assertNull(d.dao.chosen(d.p, Kind.MOVIE, "1")); assertEquals(30 * 60_000L, d.at("2")); assertEquals(setOf("1"), d.favourites()) }
        same(a, b)
    }

    @Test fun whenTheNextEpisodeIsOfferedIsTheSameEverywhere() = runBlocking {
        val tv = Device("tv"); val phone = Device("phone")
        suspend fun Device.lead() = dao.lead(p, "s1").first()
        tv.repo.setLead(tv.p, "s1", 120); meet(phone, tv); assertEquals(120, phone.lead()); same(tv, phone)
        // Apart from each other, one changes the sound and the other the time: both stay.
        later(); phone.repo.setLead(phone.p, "s1", 10); later(); tv.repo.choose(tv.p, Kind.SERIES, "s1", audio = "es"); meet(tv, phone)
        for (d in listOf(tv, phone)) { assertEquals(10, d.lead()); assertEquals("es", d.dao.chosen(d.p, Kind.SERIES, "s1")?.audio) }
        same(tv, phone)
        // It is a setting, not history.
        later(); tv.repo.forgetHistory(tv.p); meet(phone, tv); for (d in listOf(tv, phone)) assertEquals(10, d.lead())
        later(); assertTrue(!tv.dao.merge(tv.p, listOf(Note(What.LEAD, "s1", now, length = -5), Note(What.LEAD, "s1", now, length = 1L shl 40)), now)); assertEquals(10, tv.lead())
    }

    @Test fun aClockRunningAheadDoesNotWinForEver() = runBlocking {
        val a = Device("a"); val b = Device("b"); val real = now
        now = real + 90L * 86_400_000; a.watch("1", 20); now = real; meet(a, b)
        assertTrue(b.dao.progress(b.p, Kind.MOVIE, "1")!!.updatedAt <= real)
        later(); b.watch("1", 60); assertEquals(60 * 60_000L, b.at("1"))
        val c = Device("c"); meet(c, b); assertEquals(60 * 60_000L, c.at("1"))
    }

    @Test fun onlyTheSameLoginIsShared() = runBlocking {
        val a = Device("a"); a.watch("1", 20)
        for (other in listOf(Device("b", user = "bob"), Device("c", base = "http://else.example"), Device("d", login = Login.LINK))) { assertEquals(Synced.NOTHING, meet(other, a)); assertNull(other.at("1")) }
        val moved = Device("e", base = "https://TV.example"); assertEquals(Synced.DONE, meet(moved, a)); assertEquals("the same server, encrypted", 20 * 60_000L, moved.at("1"))
        val spain = Device("f", login = Login.FREE, base = "es", user = ""); val too = Device("g", login = Login.FREE, base = "es", user = "")
        spain.repo.toggleFavourite(spain.p, Kind.LIVE, "x"); meet(too, spain); assertEquals(setOf("x"), too.favourites())
    }

    @Test fun nothingIsSaidToWhoDidNotTurnItOnOrHasAnotherSecret() = runBlocking {
        val a = Device("a"); val b = Device("b"); a.watch("1", 20); b.watch("2", 20)
        assertEquals(Synced.REFUSED, meet(a, b, on = false)); assertNull(meet(a, b, keyB = "11".repeat(32)))
        assertNull(b.at("1")); assertNull(a.at("2"))
    }

    @Test fun strangeNotesAreLeftOut() = runBlocking {
        val a = Device("a")
        a.dao.merge(a.p, listOf(Note("fav", "NOPE|1", now), Note("fav", "1", now), Note("what", "x", now), Note("in", "zz|MOVIE|1", now), Note("list", "u", now, text = "  "), Note("in", "", now)), now)
        assertTrue(a.dao.notes(a.p).isEmpty())
    }

    @Test fun yearsOfWatchingFit() = runBlocking {
        val a = Device("a"); val b = Device("b")
        a.dao.merge(a.p, (1..20_000).map { Note(What.PROGRESS, "SERIES|$it", now - it, text = "${it / 10}", from = it * 1000L, length = 3_000_000, season = 1, number = it % 10) }, now)
        val t = System.nanoTime(); assertEquals(Synced.DONE, meet(b, a)); println("20000 notes: ${(System.nanoTime() - t) / 1_000_000} ms")
        same(a, b)
    }

    @Test fun deletingAProfileTakesItsNotes() = runBlocking {
        val a = Device("a"); a.repo.toggleFavourite(a.p, Kind.MOVIE, "1"); a.dao.deleteProfile(a.p); assertTrue(a.dao.changes(a.p).isEmpty())
    }

    private companion object { val KEY = "ab".repeat(32) }
}
