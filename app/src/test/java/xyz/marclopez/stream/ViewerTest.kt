package xyz.marclopez.stream

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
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
import xyz.marclopez.stream.ui.asks
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files

/** Several people on one device: what is everyone's own, and what they share. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ViewerTest {
    private var now = 1_800_000_000_000L
    private val open = mutableListOf<Db>()

    private inner class Device(val id: String, withProfile: Boolean = true) {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Db::class.java).allowMainThreadQueries().build().also { open += it }
        val dao = db.dao()
        val files = Files.createTempDirectory("v").toFile()
        val repo = Repository(dao, OkHttpClient(), PlainSecrets(), files) { now }
        val me = Link.Me(id, id)
        val prefs = Prefs(object : android.content.ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun getSharedPreferences(n: String, mode: Int) = super.getSharedPreferences("$id-$n", mode)
        })
        val moving = Moving(db, PlainSecrets(), files, prefs, { "My files" }) { now }
        val p = if (withProfile) runBlocking { dao.addProfile(Profile(name = "x", login = Login.XTREAM, base = "http://tv.example:8080", secret = PlainSecrets().seal(Credentials("ann", "pw"))).row(PlainSecrets())) } else 0
        suspend fun viewer(name: String) = dao.viewers().single { it.name == name }.id
        suspend fun of(name: String) = own(dao.profileIds().single(), viewer(name))
        suspend fun likes(o: Long) = dao.favouriteRows(o).map { it.key }.toSet()
        suspend fun like(o: Long, vararg keys: String) = keys.forEach { repo.toggleFavourite(o, Kind.MOVIE, it) }
        suspend fun watch(o: Long, key: String, minute: Int) = repo.saveProgress(o, Kind.MOVIE, key, key, minute * 60_000L, 100 * 60_000L)
        /** The first is the main viewer, who gets a name. */
        suspend fun people(vararg names: String) = names.forEachIndexed { n, it -> assertTrue(it, if (n == 0) repo.renameViewer(0, it) else repo.addViewer(it)) }
        suspend fun current() = repo.profiles().first().first()
    }

    private companion object { val KEY = "ab".repeat(32) }

    @After fun close() = open.forEach { it.close() }
    private fun later() { now += 60_000 }

    private suspend fun meet(a: Device, b: Device): Synced? = coroutineScope {
        val s = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val here = Socket(s.inetAddress, s.localPort); val there = s.accept(); s.close()
        here.soTimeout = 4000; there.soTimeout = 4000
        val other = async(Dispatchers.IO) { runCatching { Link.within(there, 8000) { Link.receive(there, b.me, { id -> Paired(a.id, KEY, a.id, sync = true).takeIf { it.id == id } }, null, {}, b.repo.book) { _, _ -> Answer.MISSING } } } }
        val r = runCatching { Link.within(here, 8000) { Link.sync(here, a.me, Paired(b.id, KEY, b.id, sync = true), a.repo.book) } }.getOrNull()
        other.await(); r
    }

    private suspend fun catalogue(d: Device) {
        d.dao.insertCategories(listOf(Category(d.p, Kind.MOVIE, "c", "Drama", 0), Category(d.p, Kind.LIVE, "l", "News", 0)))
        fun item(kind: Kind, key: String, c: String, epg: String? = null) = Item(profileId = d.p, kind = kind, key = key, title = "T$key", rawTitle = "T$key", searchText = "t$key", categoryId = c, position = key.toInt(), epgId = epg)
        d.dao.insertItems(listOf(item(Kind.MOVIE, "1", "c"), item(Kind.MOVIE, "2", "c"), item(Kind.LIVE, "7", "l", "seven"), item(Kind.LIVE, "8", "l", "eight"), item(Kind.LIVE, "9", "l", "nine")))
    }

    @Test fun thereIsAMainViewerFromTheStartAndAddingMakesASecond() = runBlocking {
        val d = Device("a"); d.like(d.p, "1"); d.watch(d.p, "2", 40)
        assertEquals(listOf(Viewer(0, "")), d.repo.viewers.first()); assertEquals(d.p, d.current().own)
        assertTrue(d.repo.addViewer("Sara"))
        assertEquals(listOf(0L to "", 1L to "Sara"), d.repo.viewers.first().map { it.id to it.name })
        assertEquals("the main one goes on watching", d.p, d.current().own)
        assertEquals(setOf("1"), d.likes(d.p)); assertEquals(emptySet<String>(), d.likes(d.of("Sara")))
        d.repo.useViewer(d.viewer("Sara"))
        assertEquals(d.of("Sara"), d.current().own); assertEquals(d.p, d.current().id)
        assertTrue(d.repo.renameViewer(0, "Marc")); assertEquals(setOf("1"), d.likes(d.of("Marc")))
    }

    @Test fun theMainViewerCannotBeDeleted() = runBlocking {
        val d = Device("a"); d.like(d.p, "1")
        assertFalse(d.repo.deleteViewer(0)); d.repo.addViewer("Sara"); assertFalse(d.repo.deleteViewer(0))
        assertEquals(setOf("1"), d.likes(d.p)); assertEquals(2, d.repo.viewers.first().size)
        assertTrue(d.repo.deleteViewer(1)); assertFalse(d.repo.deleteViewer(0)); assertEquals(listOf(Viewer(0, "")), d.repo.viewers.first().map { it.copy(lastUsed = 0) })
        // In 2.16 the first could be deleted: then whoever is first now stays.
        val e = Device("b"); e.people("Marc", "Sara", "Pere"); e.dao.dropViewer(0)
        assertFalse(e.repo.deleteViewer(e.viewer("Sara"))); assertTrue(e.repo.deleteViewer(e.viewer("Pere")))
    }

    @Test fun theMainViewerCanGoOnceSomebodyElseIsWatching() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara", "Leo"); d.dao.setKids(d.viewer("Leo"), true); d.like(d.p, "1"); d.like(d.of("Sara"), "2"); d.dao.saveGiven(listOf(Given(d.p, 0)))
        assertFalse("still watching", d.repo.deleteViewer(0)); d.repo.useViewer(d.viewer("Sara"))
        assertTrue(d.repo.deleteViewer(0)); assertEquals(listOf("Sara", "Leo"), d.repo.viewers.first().map { it.name })
        assertEquals(emptySet<String>(), d.likes(d.p)); assertEquals(setOf("2"), d.likes(d.of("Sara")))
        assertEquals("the source is not lost", d.of("Sara"), d.current().own)
        assertFalse("a child is never left alone", d.repo.deleteViewer(d.viewer("Sara")))
        // On a new device a child does not become the main one.
        val b = Device("b", withProfile = false); d.repo.renameViewer(d.viewer("Sara"), "Sara"); assertNotNull(move(d, b))
        assertEquals(listOf("Sara" to false, "Leo" to true), b.dao.viewers().map { it.name to it.kids })
    }

    @Test fun whoeverIsLeftAloneStillSyncs() = runBlocking {
        val tv = Device("tv7"); val phone = Device("ph7"); phone.repo.addViewer("Sara"); phone.repo.useViewer(1); assertTrue(phone.repo.deleteViewer(0))
        tv.like(tv.p, "1"); phone.like(phone.of("Sara"), "3")
        paired(tv, phone) { _, b, at -> b.simple(at); b.sync(at, phone.repo.book); assertEquals(setOf("1", "3"), tv.likes(tv.p)); assertEquals(setOf("1", "3"), phone.likes(phone.of("Sara"))) }
    }

    @Test fun nobodyTakesThePlaceOfADeletedMainViewerUnasked() = runBlocking {
        val tv = Device("tv8"); val phone = Device("ph8"); tv.like(tv.p, "1")
        paired(tv, phone) { _, b, at ->
            b.simple(at); b.sync(at, phone.repo.book); phone.repo.addViewer("Sara"); phone.repo.useViewer(1)
            b.unlink(0, main = true); assertTrue(phone.repo.deleteViewer(0)); phone.like(phone.of("Sara"), "3"); b.sync(at, phone.repo.book)
            assertEquals(setOf("3"), phone.likes(phone.of("Sara"))); assertEquals(setOf("1"), tv.likes(tv.p))
        }
    }

    @Test fun switchingWorksWithAClockThatWentBack() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara")
        now -= 86_400_000L * 365
        for (n in listOf("Sara", "Marc", "Sara")) { d.repo.useViewer(d.viewer(n)); assertEquals(n, d.of(n), d.current().own) }
    }

    @Test fun everyoneHasTheirOwnAndAllShareTheCatalogue() = runBlocking {
        val d = Device("a"); catalogue(d); d.people("Marc", "Sara"); val marc = d.of("Marc"); val sara = d.of("Sara")
        d.watch(marc, "1", 40); d.watch(sara, "1", 70); d.like(sara, "2")
        d.repo.listNamed(sara, "Later")!!.let { d.repo.toggleListed(it, Kind.MOVIE, "1") }
        repeat(3) { d.repo.sawChannel(sara, "7"); now += 3_600_000 }
        d.repo.choose(sara, Kind.MOVIE, "1", audio = "ca"); d.repo.setLead(sara, "s", 40)
        assertEquals(40 * 60_000L, d.dao.progress(marc, Kind.MOVIE, "1")?.positionMs); assertEquals(70 * 60_000L, d.dao.progress(sara, Kind.MOVIE, "1")?.positionMs)
        assertEquals(listOf("2"), d.dao.favourites(sara, Kind.MOVIE).first().map { it.key }); assertEquals(emptyList<Item>(), d.dao.favourites(marc, Kind.MOVIE).first())
        assertEquals(listOf("1"), d.dao.listed(sara).first().map { it.item.key }); assertEquals(emptyList<ListedItem>(), d.dao.listed(marc).first())
        assertEquals(listOf("7"), d.dao.mostWatched(sara).first().map { it.key }); assertEquals(emptyList<Item>(), d.dao.mostWatched(marc).first())
        assertEquals("1", d.dao.seenLast(d.p, Kind.MOVIE, 0, sara)?.key); assertNull(d.dao.seenLast(d.p, Kind.LIVE, 0, marc))
        assertNull(d.dao.chosen(marc, Kind.MOVIE, "1")); assertNull(d.dao.lead(marc, "s").first())
        // The card on the TV's home screen leads to the title itself.
        assertEquals(d.p, d.repo.shelf(d.dao.continuing(sara).first(), emptyList()).single().profileId)
        d.repo.forgetHistory(sara); assertEquals(emptyList<Progress>(), d.dao.continuing(sara).first()); assertEquals(1, d.dao.continuing(marc).first().size)
    }

    @Test fun whatIsHiddenOrLockedIsSoForAll() = runBlocking {
        val d = Device("a"); catalogue(d); d.people("Marc", "Sara"); val sara = d.of("Sara")
        d.repo.sawChannel(sara, "7"); d.repo.sawChannel(sara, "8"); d.watch(sara, "1", 40); d.like(sara, "1")
        d.repo.hideChannel(d.p, "7", true)
        assertEquals(listOf("8"), d.dao.recentChannels(sara).first().map { it.key })
        val locks = Locks(d.dao, PlainSecrets()) { 0 }
        assertTrue(locks.set("1234")); d.dao.lock(Lock(d.p, Kind.MOVIE, true, "c", true)); locks.shut()
        assertEquals(emptyList<Progress>(), d.dao.continuing(sara).first()); assertEquals(emptyList<Item>(), d.dao.favourites(sara, Kind.MOVIE).first())
    }

    @Test fun theGuideIsKeptForEverybodysChannels() = runBlocking {
        val d = Device("a"); catalogue(d); d.people("Marc", "Sara")
        d.repo.toggleFavourite(d.of("Marc"), Kind.LIVE, "7"); d.repo.toggleFavourite(d.of("Sara"), Kind.LIVE, "8")
        assertEquals(setOf("seven", "eight"), d.dao.wantedGuide(d.p, now).toSet())
        assertTrue(d.repo.remind(Reminder(d.of("Sara"), "9", "Nine", "Match", now + 3_600_000)))
        assertEquals(listOf("nine"), d.dao.remindedGuide(d.p))
        // It goes along when the programme moves, whoever is watching.
        d.repo.follow(d.p, listOf(Programme(d.p, "nine", now, now + 5_400_000, "Before", null), Programme(d.p, "nine", now + 5_400_000, now + 9_000_000, "Match", null)))
        assertEquals(listOf(now + 5_400_000), d.dao.reminderRows(d.of("Sara")).map { it.start })
    }

    @Test fun namesAreDifferentAndFew() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara")
        assertFalse(d.repo.addViewer(" MARC ")); assertFalse(d.repo.addViewer("  ")); assertFalse(d.repo.renameViewer(d.viewer("Sara"), "marc"))
        assertTrue(d.repo.renameViewer(d.viewer("Sara"), "SARA"))
        for (n in 3..MOST_VIEWERS) assertTrue(d.repo.addViewer("V$n"))
        assertFalse(d.repo.addViewer("One more"))
    }

    @Test fun deletingLeavesNothingAndTheLastOneStays() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara"); val sara = d.of("Sara")
        d.like(sara, "1"); d.watch(sara, "1", 40); d.repo.listNamed(sara, "Later")!!.let { d.repo.toggleListed(it, Kind.MOVIE, "1") }; d.repo.remind(Reminder(sara, "9", "Nine", "Match", now + 3_600_000))
        d.like(d.p, "2"); d.repo.useViewer(d.viewer("Sara"))
        assertTrue(d.repo.deleteViewer(d.viewer("Sara")))
        assertEquals(emptyList<Note>(), d.dao.notes(sara)); assertEquals(emptyList<Change>(), d.dao.changes(sara)); assertEquals(emptyList<MyList>(), d.dao.listRows(sara))
        assertEquals("the other one goes on", d.p, d.current().own); assertEquals(setOf("2"), d.likes(d.p))
        assertFalse(d.repo.deleteViewer(d.viewer("Marc")))
        // Somebody new begins with nothing, even if a film was still noted down for the one before.
        d.watch(sara, "1", 50); assertTrue(d.repo.addViewer("Pere")); assertEquals(sara, d.of("Pere")); assertEquals(emptyList<Progress>(), d.dao.progressRows(sara))
    }

    @Test fun aProfileGoesWithEverybodysThings() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara"); val sara = d.of("Sara"); d.like(sara, "1"); d.like(d.p, "1")
        d.repo.delete(d.current())
        assertEquals(emptyList<Note>(), d.dao.notes(sara) + d.dao.notes(d.p)); assertEquals(2, d.dao.viewers().size)
    }

    // ---- Between devices

    @Test fun theSameNameIsTheSamePerson() = runBlocking {
        val tv = Device("tv"); tv.people("Marc", "Sara"); val phone = Device("phone"); phone.people("sara")
        tv.like(tv.of("Marc"), "1"); tv.like(tv.of("Sara"), "2"); phone.like(phone.p, "3")
        assertEquals(Synced.DONE, meet(phone, tv))
        assertEquals(setOf("2", "3"), phone.likes(phone.p)); assertEquals(setOf("2", "3"), tv.likes(tv.of("Sara"))); assertEquals(setOf("1"), tv.likes(tv.of("Marc")))
        later(); phone.watch(phone.p, "3", 30); meet(tv, phone)
        assertEquals(30 * 60_000L, tv.dao.progress(tv.of("Sara"), Kind.MOVIE, "3")?.positionMs); assertNull(tv.dao.progress(tv.of("Marc"), Kind.MOVIE, "3"))
    }

    @Test fun strangersAreNotMixed() = runBlocking {
        val tv = Device("tv"); tv.people("Marc", "Sara"); val phone = Device("phone"); phone.people("Pere")
        tv.like(tv.p, "1"); phone.like(phone.p, "3")
        assertEquals(Synced.NOTHING, meet(phone, tv)); assertEquals(Synced.NOTHING, meet(tv, phone))
        assertEquals(setOf("1"), tv.likes(tv.p)); assertEquals(setOf("3"), phone.likes(phone.p))
    }

    @Test fun aDeviceWithoutViewersGoesWithTheFirst() = runBlocking {
        val tv = Device("tv"); tv.people("Marc", "Sara"); val phone = Device("phone")
        tv.like(tv.of("Marc"), "1"); tv.like(tv.of("Sara"), "2"); phone.like(phone.p, "3"); tv.repo.useViewer(tv.viewer("Sara"))
        assertEquals(Synced.DONE, meet(phone, tv))
        assertEquals(setOf("1", "3"), phone.likes(phone.p)); assertEquals(setOf("1", "3"), tv.likes(tv.of("Marc"))); assertEquals(setOf("2"), tv.likes(tv.of("Sara")))
    }

    @Test fun hiddenChannelsGoAlongWithAnyViewerAndSettle() = runBlocking {
        val tv = Device("tv"); tv.people("Marc", "Sara"); val phone = Device("phone"); phone.people("Sara")
        tv.repo.hideChannel(tv.p, "9", true); meet(phone, tv)
        assertEquals(listOf("9"), phone.dao.hiddenRows(phone.p).map { it.key })
        later(); phone.repo.hideChannel(phone.p, "9", false); meet(phone, tv)
        assertEquals(emptyList<HiddenChannel>(), tv.dao.hiddenRows(tv.p)); assertEquals(emptyList<HiddenChannel>(), tv.dao.hiddenRows(tv.of("Sara")))
        assertEquals("both hold the same", digest(phone.dao.notes(phone.p)), digest(tv.dao.notes(tv.of("Sara"))))
    }

    private class OldBook(val names: Set<String>, val notes: List<old292.Note>) : old292.Book {
        val got = ArrayList<old292.Note>()
        override suspend fun profiles(peer: String) = names
        override suspend fun read(profile: String, peer: String) = notes
        override suspend fun merge(profile: String, notes: List<old292.Note>, peer: String) { got += notes }
    }

    @Test fun anOlderVersionGoesWithTheFirstViewerAlone() = runBlocking {
        // What a device without viewers calls its profile is what every older version calls it.
        val name = Device("plain").repo.book.profiles("x"); assertEquals(1, name.size)
        for (fromOld in listOf(true, false)) {
            val tv = Device("tv$fromOld"); tv.people("Marc", "Sara"); tv.like(tv.of("Marc"), "1"); tv.like(tv.of("Sara"), "2"); tv.repo.useViewer(tv.viewer("Sara"))
            val old = OldBook(name, listOf(old292.Note("fav", "MOVIE|3", 5)))
            val s = ServerSocket(0, 1, InetAddress.getLoopbackAddress()); val x = Socket(s.inetAddress, s.localPort); val y = s.accept(); s.close()
            x.soTimeout = 4000; y.soTimeout = 4000
            val here = Paired("old", KEY, "Old", sync = true); val there = old292.Paired(tv.id, KEY, tv.id, true); val o = old292.Link.Me("old", "Old")
            coroutineScope {
                if (fromOld) {
                    val r = async(Dispatchers.IO) { Link.receive(y, tv.me, { here }, null, {}, tv.repo.book) { _, _ -> Answer.MISSING } }
                    assertEquals(old292.Synced.DONE, old292.Link.sync(x, o, there, old)); r.await()
                } else {
                    val r = async(Dispatchers.IO) { old292.Link.receive(y, o, { there }, null, {}, old) { _, _ -> old292.Answer.MISSING } }
                    assertEquals(Synced.DONE, Link.sync(x, tv.me, here, tv.repo.book)); r.await()
                }
            }
            assertEquals(setOf("1", "3"), tv.likes(tv.of("Marc"))); assertEquals(setOf("2"), tv.likes(tv.of("Sara")))
            assertEquals(listOf("MOVIE|1"), old.got.map { it.key })
        }
    }

    // ---- Who is who

    private fun nearby(d: Device) = Nearby(object : android.content.ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        override fun getSharedPreferences(n: String, mode: Int) = super.getSharedPreferences("${d.id}-$n", mode)
    }, PlainSecrets()).also { n -> n.people = { d.repo.people }; n.syncing = true; d.repo.links = { peer -> n.trusted.find { it.id == peer }?.who } }

    /** Two devices that were just paired, over a real connection. */
    private suspend fun paired(tv: Device, phone: Device, then: suspend (Nearby, Nearby, Tv) -> Unit) = coroutineScope {
        val a = nearby(tv); val b = nearby(phone); a.pairing = true
        val serving = launch { a.serve(book = { tv.repo.book }) { _, _ -> Answer.MISSING } }
        val yes = launch(Dispatchers.Default) { while (true) { a.asking?.answer?.complete(true); b.asking?.answer?.complete(true); delay(20) } }
        try {
            var port = 0; withTimeout(5000) { while (port == 0) { port = Nearby::class.java.getDeclaredField("port").apply { isAccessible = true }.getInt(a); delay(20) } }
            val at = Tv(Nearby::class.java.getDeclaredMethod("getMe").apply { isAccessible = true }.invoke(a).let { (it as Link.Me).id }, "TV", InetAddress.getLoopbackAddress(), port, tells = true)
            assertTrue(b.pair(at)); withTimeout(5000) { while (a.trusted.isEmpty()) delay(20) }
            then(a, b, at)
        } finally { yes.cancel(); serving.cancel() }
    }

    @Test fun nothingIsSyncedBeforeItIsDecidedWhoIsWho() = runBlocking {
        val tv = Device("tv1"); tv.repo.addViewer("Sara"); val phone = Device("ph1")
        tv.like(tv.p, "1"); tv.like(tv.of("Sara"), "2"); phone.like(phone.p, "3")
        paired(tv, phone) { a, b, at ->
            assertEquals(Synced.NOTHING, b.sync(at, phone.repo.book)); assertEquals(setOf("3"), phone.likes(phone.p)); assertEquals(setOf("1"), tv.likes(tv.p))
            val there = b.seats(at)!!; assertEquals(listOf("", "Sara"), there.map { it.name })
            // The one on the phone is Sara, though it has no name there.
            assertTrue(b.decide(at, mapOf(0L to there[1].id), emptyMap(), emptyList()))
            assertEquals(Synced.DONE, b.sync(at, phone.repo.book))
            assertEquals(setOf("2", "3"), phone.likes(phone.p)); assertEquals(setOf("2", "3"), tv.likes(tv.of("Sara"))); assertEquals("the main one is left alone", setOf("1"), tv.likes(tv.p))
            assertEquals(b.trusted.single().who!!.values.toList(), a.trusted.single().who!!.values.toList())
            // Renaming changes nothing between the two.
            tv.repo.renameViewer(1, "Sara Maria"); later(); phone.like(phone.p, "4"); b.sync(at, phone.repo.book); assertEquals(setOf("2", "3", "4"), tv.likes(own(tv.p, 1)))
        }
    }

    @Test fun viewersCanBeAddedOnEitherSide() = runBlocking {
        val tv = Device("tv2"); tv.repo.addViewer("Sara"); val phone = Device("ph2"); phone.people("Marc", "Pere")
        tv.like(tv.of("Sara"), "2"); phone.like(phone.p, "3"); phone.like(phone.of("Pere"), "4")
        paired(tv, phone) { _, b, at ->
            val sara = b.seats(at)!!.single { it.name == "Sara" }
            // Marc is added on the TV, Sara on the phone, and Pere stays on the phone alone.
            assertTrue(b.decide(at, emptyMap(), mapOf(0L to "Marc"), listOf(sara))); b.sync(at, phone.repo.book)
            assertEquals(listOf("", "Sara", "Marc"), tv.repo.viewers.first().map { it.name }); assertEquals(listOf("Marc", "Pere", "Sara"), phone.repo.viewers.first().map { it.name })
            assertEquals(setOf("3"), tv.likes(tv.of("Marc"))); assertEquals(setOf("2"), phone.likes(phone.of("Sara"))); assertEquals(emptySet<String>(), tv.likes(tv.p))
            // Saying the same again, as after a lost answer, adds nobody twice.
            assertTrue(b.decide(at, emptyMap(), mapOf(0L to "Marc"), listOf(sara))); assertEquals(3, tv.repo.viewers.first().size); assertEquals(3, phone.repo.viewers.first().size)
        }
    }

    @Test fun whoeverGetsTheNumberOfADeletedViewerIsSomebodyElse() = runBlocking {
        val tv = Device("tv3"); tv.repo.addViewer("Sara"); val phone = Device("ph3"); phone.repo.addViewer("Sara")
        paired(tv, phone) { _, b, at ->
            assertTrue(b.decide(at, mapOf(0L to 0L, 1L to 1L), emptyMap(), emptyList())); tv.like(tv.of("Sara"), "2"); b.sync(at, phone.repo.book); assertEquals(setOf("2"), phone.likes(phone.of("Sara")))
            b.unlink(1); phone.repo.deleteViewer(1); phone.repo.addViewer("Pere"); assertEquals(1L, phone.viewer("Pere"))
            b.sync(at, phone.repo.book); assertEquals(emptySet<String>(), phone.likes(phone.of("Pere"))); assertEquals("nor is anything deleted there", setOf("2"), tv.likes(tv.of("Sara")))
        }
    }

    @Test fun oneOnEachNeedsNoAnswer() = runBlocking {
        val tv = Device("tv4"); val phone = Device("ph4"); tv.like(tv.p, "1"); phone.like(phone.p, "3")
        paired(tv, phone) { _, b, at -> b.simple(at); assertEquals(Synced.DONE, b.sync(at, phone.repo.book)); assertEquals(setOf("1", "3"), tv.likes(tv.p)); assertEquals(setOf("1", "3"), phone.likes(phone.p)) }
    }

    @Test fun whatIsOfferedFirst() {
        val here = listOf(Viewer(0, ""), Viewer(1, "sara")); val there = listOf(Seat(0, "Marc"), Seat(4, "Sara"))
        val guess = { h: List<Viewer>, t: List<Seat>, l: Map<Long, String> -> xyz.marclopez.stream.ui.guess(h, t, l) }
        assertEquals(mapOf(1L to "4", 0L to "0"), guess(here, there, emptyMap()))
        assertEquals("two names are two people", emptyMap<Long, String>(), guess(listOf(Viewer(0, "Pere")), there, emptyMap()))
        assertEquals("what was decided stays", mapOf(0L to "4"), guess(here, listOf(Seat(0, "Marc"), Seat(4, "Sara", "ab")), mapOf(0L to "ab")))
    }

    @Test fun everybodyComesAlongTheFirstTime() {
        val all = { h: List<Viewer>, t: List<Seat>, l: Map<Long, String> -> xyz.marclopez.stream.ui.everybody(h, t, l) }; val new = xyz.marclopez.stream.ui.NEW
        assertEquals("the two main ones are one", mapOf(0L to "0", 1L to new), all(listOf(Viewer(0, ""), Viewer(1, "Sara")), listOf(Seat(0, "")), emptyMap()))
        assertEquals("but nobody locked", mapOf(0L to "0"), all(listOf(Viewer(0, ""), Viewer(1, "Sara", locked = true)), listOf(Seat(0, "")), emptyMap()))
        assertEquals("nor after it was decided", mapOf(0L to "0"), all(listOf(Viewer(0, ""), Viewer(1, "Sara")), listOf(Seat(0, "", "ab")), mapOf(0L to "ab")))
        assertEquals("nor where there is no room", emptyMap<Long, String>(), all(listOf(Viewer(0, "Sara")), List(8) { Seat(it.toLong(), "v$it") }, emptyMap()))
    }

    // ---- To another device

    private suspend fun move(a: Device, b: Device) = b.moving.unpack(ByteArrayInputStream(ByteArrayOutputStream().also { a.moving.pack(it) }.toByteArray()))

    @Test fun everybodyMovesToANewDevice() = runBlocking {
        val a = Device("a"); a.people("Marc", "Sara"); a.like(a.of("Marc"), "1"); a.like(a.of("Sara"), "2"); a.repo.sawChannel(a.of("Sara"), "7"); later(); a.repo.useViewer(a.viewer("Sara"))
        val b = Device("b", withProfile = false); repeat(2) {
            assertNotNull(move(a, b))
            assertEquals(listOf("Marc", "Sara"), b.dao.viewers().map { it.name })
            assertEquals(setOf("1"), b.likes(b.of("Marc"))); assertEquals(setOf("2"), b.likes(b.of("Sara"))); assertEquals(1, b.dao.watchedRows(b.of("Sara")).single().times)
            assertEquals("Sara goes on", b.of("Sara"), b.current().own)
        }
    }

    @Test fun namesFindEachOtherWhenTheyMove() = runBlocking {
        val a = Device("a"); a.people("Marc", "Sara"); a.like(a.of("Marc"), "1"); a.like(a.of("Sara"), "2")
        val b = Device("b"); b.people("Sara", "Pere"); b.like(b.of("Sara"), "3"); b.like(b.of("Pere"), "4")
        move(a, b)
        assertEquals(setOf("2", "3"), b.likes(b.of("Sara"))); assertEquals(setOf("4"), b.likes(b.of("Pere"))); assertEquals(setOf("1"), b.likes(b.of("Marc")))
        assertEquals(b.of("Sara"), b.current().own)
    }

    @Test fun aFileWithoutViewersGoesToWhoeverWatches() = runBlocking {
        val a = Device("a"); a.like(a.p, "1")
        val b = Device("b"); b.people("Marc", "Sara"); later(); b.repo.useViewer(b.viewer("Sara"))
        move(a, b)
        assertEquals(setOf("1"), b.likes(b.of("Sara"))); assertEquals(emptySet<String>(), b.likes(b.of("Marc")))
    }

    @Test fun aDeletedFirstViewerStaysAway() = runBlocking {
        val a = Device("a"); a.people("Marc", "Sara"); a.like(a.of("Sara"), "2"); a.repo.hideChannel(a.p, "9", true); a.dao.dropViewer(0)
        val b = Device("b", withProfile = false); move(a, b)
        assertEquals(listOf("Sara"), b.dao.viewers().map { it.name }); assertEquals(setOf("2"), b.likes(b.of("Sara")))
        assertEquals(listOf("9"), b.dao.hiddenRows(b.dao.profileIds().single()).map { it.key })
    }

    // ---- From the version before

    @Test fun nothingIsLostWhenUpdating() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>(); val name = "old12.db"
        val schema = Json.parseToJsonElement(File("schemas/xyz.marclopez.stream.catalog.Db/12.json").readText()).jsonObject["database"]!!.jsonObject
        fun JsonObject.sql(table: String) = this["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)
        val old = FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(12) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                for (e in schema["entities"]!!.jsonArray.map { it.jsonObject }) {
                    val table = e["tableName"]!!.jsonPrimitive.content
                    db.execSQL(e.sql(table)); e["indices"]?.jsonArray?.forEach { db.execSQL(it.jsonObject.sql(table)) }
                    e["contentSyncTriggers"]?.jsonArray?.forEach { db.execSQL(it.jsonPrimitive.content) }
                }
                schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }).build())
        old.writableDatabase.execSQL("INSERT INTO Favourite (profileId, kind, `key`, addedAt) VALUES (1, 'MOVIE', '5', 9)"); old.close()
        val d = Db.open(context, PlainSecrets(), name).also { open += it }.dao()
        assertEquals(emptyList<Viewer>(), d.viewers()); assertEquals(0L, d.viewer()); assertEquals(listOf("5"), d.favouriteRows(own(1, d.viewer())).map { it.key })
        assertEquals(1L, d.admit("Sara", 1)); assertEquals(listOf("5"), d.favouriteRows(own(1, 0)).map { it.key })
    }

    @Test fun aMainViewerWithoutANameMovesToo() = runBlocking {
        val a = Device("a"); a.like(a.p, "1"); a.repo.addViewer("Sara"); a.like(a.of("Sara"), "2")
        val b = Device("b", withProfile = false); move(a, b)
        assertEquals(listOf("", "Sara"), b.dao.viewers().map { it.name }); assertEquals(setOf("1"), b.likes(b.dao.profileIds().single())); assertEquals(setOf("2"), b.likes(b.of("Sara")))
        // Where the main one has a name, it is nobody else's.
        val c = Device("c"); c.people("Sara"); c.like(c.p, "3"); move(a, c)
        assertEquals(setOf("2", "3"), c.likes(c.of("Sara"))); assertEquals(setOf("1"), c.likes(c.of("Main viewer")))
    }

    // ---- Behind the PIN

    @Test fun aLockIsKeptThroughRenamingAndGoesWithTheViewer() = runBlocking {
        val d = Device("a"); d.dao.lockViewer(0, true)
        assertTrue("also before anybody has a name", d.repo.viewers.first().single().locked)
        d.repo.renameViewer(0, "Marc"); d.repo.addViewer("Sara"); assertEquals(listOf(true, false), d.repo.viewers.first().map { it.locked })
        d.dao.lockViewer(1, true); d.dao.lockViewer(0, false); assertEquals(listOf(false, true), d.repo.viewers.first().map { it.locked })
        d.repo.deleteViewer(1); d.repo.addViewer("Pere"); assertEquals("the same number, but somebody else", listOf(false, false), d.repo.viewers.first().map { it.locked })
    }

    @Test fun lettingAnotherDeviceInTakesThePinOnceSomebodyIsLocked() = runBlocking {
        val d = Device("a"); d.repo.addViewer("Sara"); val locks = Locks(d.dao, PlainSecrets()) { 1_000_000L }
        suspend fun asks() = d.dao.asks(xyz.marclopez.stream.ui.Route.Sync, d.p)
        d.dao.lockViewer(1, true); assertFalse("a lock without a PIN holds nothing", asks())
        locks.set("1234"); assertFalse(asks()); locks.shut(); assertTrue(asks())
        d.dao.lockViewer(1, false); assertFalse(asks())
    }

    @Test fun aLockMovesToAnotherDevice() = runBlocking {
        val a = Device("a"); a.repo.addViewer("Sara"); a.dao.lockViewer(1, true); Locks(a.dao, PlainSecrets()) { 1_000_000L }.set("1234")
        val b = Device("b", withProfile = false); move(a, b)
        assertEquals(listOf(false, true), b.dao.viewers().map { it.locked }); assertTrue(b.dao.gate()!!.shut)
        // The other way nothing is opened.
        a.dao.lockViewer(1, false); move(a, b); assertEquals(listOf(false, true), b.dao.viewers().map { it.locked })
    }

    @Test fun viewersOfThePublishedVersionStay() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>(); val name = "old13.db"
        val schema = kotlinx.serialization.json.Json.parseToJsonElement(java.io.File("schemas/xyz.marclopez.stream.catalog.Db/13.json").readText()).jsonObject["database"]!!.jsonObject
        val old = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(13) {
            override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                for (e in schema["entities"]!!.jsonArray.map { it.jsonObject }) {
                    val table = e["tableName"]!!.jsonPrimitive.content
                    db.execSQL(e["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                    e["indices"]?.jsonArray?.forEach { db.execSQL(it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
                    e["contentSyncTriggers"]?.jsonArray?.forEach { db.execSQL(it.jsonPrimitive.content) }
                }
                schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            }
            override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }).build())
        old.writableDatabase.execSQL("INSERT INTO Viewer VALUES (0, 'Marc', 5), (1, 'Sara', 9)"); old.close()
        val d = Db.open(context, PlainSecrets(), name)
        assertEquals(listOf(Viewer(0, "Marc", 5), Viewer(1, "Sara", 9)), d.dao().viewers()); assertEquals(emptyList<Allowed>(), d.dao().allowedRows(1)); assertEquals(1L, d.dao().viewer()); d.close()
    }

    // ---- For kids

    /** Two film categories and two of channels, and Sara, a child who can see one of each. */
    private suspend fun nursery(d: Device): Long {
        catalogue(d); d.people("Marc", "Sara")
        d.dao.insertCategories(listOf(Category(d.p, Kind.MOVIE, "k", "Cartoons", 1), Category(d.p, Kind.LIVE, "t", "Kids TV", 1)))
        fun item(kind: Kind, key: String, c: String) = Item(profileId = d.p, kind = kind, key = key, title = "T$key", rawTitle = "T$key", searchText = "t$key", categoryId = c, position = key.toInt(), epgId = "e$key", year = 2020)
        d.dao.insertItems(listOf(item(Kind.MOVIE, "21", "k"), item(Kind.MOVIE, "22", "k"), item(Kind.LIVE, "27", "t")))
        val sara = d.viewer("Sara"); d.dao.setKids(sara, true)
        d.dao.allow(Allowed(sara, d.p, Kind.MOVIE, "k")); d.dao.allow(Allowed(sara, d.p, Kind.LIVE, "t"))
        return sara
    }

    @Test fun aChildSeesOnlyWhatWasChosen() = runBlocking {
        val d = Device("a"); val sara = nursery(d); val o = own(d.p, sara)
        // From before it was for a child, or from another device.
        d.like(o, "1", "21"); d.watch(o, "1", 40); d.watch(o, "21", 40); d.repo.sawChannel(o, "7"); d.repo.sawChannel(o, "27")
        d.repo.listNamed(o, "Mine")!!.let { d.repo.toggleListed(it, Kind.MOVIE, "1"); d.repo.toggleListed(it, Kind.MOVIE, "22") }
        repeat(3) { d.repo.sawChannel(o, "7"); d.repo.sawChannel(o, "27"); now += 3_600_000 }
        d.dao.insertProgrammes(listOf("seven", "e27").map { Programme(d.p, it, now - 1000, now + 3_600_000, "Match", null) })
        suspend fun films() = d.dao.everything(d.p, Kind.MOVIE).map { it.key }.toSet()
        assertEquals("the main one is watching", setOf("1", "2", "21", "22"), films()); assertFalse(d.dao.isAway(d.p, Kind.MOVIE, "1"))
        d.repo.useViewer(sara)
        assertEquals(setOf("21", "22"), films()); assertEquals(setOf("21", "22"), d.dao.recent(d.p, Kind.MOVIE, 9).map { it.key }.toSet())
        assertEquals(listOf("k"), d.dao.ownCategories(d.p, Kind.MOVIE).first().map { it.remoteId }); assertEquals(listOf("t"), d.dao.ownCategories(d.p, Kind.LIVE).first().map { it.remoteId })
        assertEquals(emptyList<Item>(), d.dao.row(d.p, Kind.MOVIE, "c", 9)); assertEquals(emptyList<Item>(), d.dao.channels(d.p, "l")); assertEquals(listOf("27"), d.dao.channels(d.p, "t").map { it.key })
        assertEquals(setOf("21", "22"), d.dao.search(d.p, Kind.MOVIE, "t*", "t", 9).map { it.key }.toSet())
        assertEquals(listOf("21"), d.dao.favourites(o, Kind.MOVIE).first().map { it.key }); assertEquals(listOf("22"), d.dao.listed(o).first().map { it.item.key })
        assertEquals(listOf("21"), d.dao.continuing(o).first().map { it.key }); assertEquals(listOf("27"), d.dao.recentChannels(o).first().map { it.key }); assertEquals(listOf("27"), d.dao.mostWatched(o).first().map { it.key })
        assertEquals(listOf("27"), d.dao.channelsOnAir(d.p, Kind.LIVE, now).map { it.key }); assertEquals(listOf("27"), d.dao.channelsOf(d.p, Kind.LIVE, listOf("seven", "e27")).map { it.key })
        assertTrue(d.repo.corners(d.current()).all { it.category.remoteId == "k" })
        assertTrue(d.dao.isAway(d.p, Kind.MOVIE, "1")); assertFalse(d.dao.isAway(d.p, Kind.MOVIE, "21")); assertTrue(d.dao.isAway(d.p, Kind.MOVIE, "gone"))
        assertTrue(d.dao.isCategoryAway(d.p, Kind.MOVIE, "c")); assertFalse(d.dao.isCategoryAway(d.p, Kind.MOVIE, "k"))
        // Nothing is fetched or forgotten for the others because a child is watching.
        assertTrue(d.dao.allGuide(d.p, Kind.LIVE).containsAll(listOf("seven", "e27")))
        d.repo.useViewer(0); assertEquals(setOf("1", "2", "21", "22"), films())
    }

    @Test fun whatIsNewOrLockedIsNotForAChild() = runBlocking {
        val d = Device("a"); val sara = nursery(d); d.repo.useViewer(sara)
        suspend fun films() = d.dao.everything(d.p, Kind.MOVIE).map { it.key }.toSet()
        d.dao.insertCategories(listOf(Category(d.p, Kind.MOVIE, "n", "New", 2)))
        d.dao.insertItems(listOf(Item(profileId = d.p, kind = Kind.MOVIE, key = "31", title = "N", rawTitle = "N", searchText = "n", categoryId = "n", position = 31)))
        assertEquals(setOf("21", "22"), films())
        val locks = Locks(d.dao, PlainSecrets()) { 1_000_000L }; locks.set("1234"); d.dao.lockTitle(d.dao.item(d.p, Kind.MOVIE, "22")!!, true)
        assertEquals("not even with the PIN entered", setOf("21"), films()); locks.shut(); assertEquals(setOf("21"), films())
        d.dao.disallow(Allowed(sara, d.p, Kind.MOVIE, "k")); assertEquals(emptySet<String>(), films())
        // Choosing takes the PIN, and so does letting another device in.
        assertTrue(d.dao.asks(xyz.marclopez.stream.ui.Route.See(d.dao.viewers()[1]), d.p)); assertTrue(d.dao.asks(xyz.marclopez.stream.ui.Route.Sync, d.p))
        d.dao.setKids(sara, false); assertEquals(setOf("1", "2", "21", "31"), films())
    }

    @Test fun nothingChosenStaysBehind() = runBlocking {
        val d = Device("a"); val sara = nursery(d)
        d.repo.deleteViewer(sara); assertEquals(emptyList<Allowed>(), d.dao.allowedRows(d.p))
        d.repo.addViewer("Pere"); assertEquals(sara, d.viewer("Pere")); assertFalse(d.dao.viewers()[1].kids)
        d.dao.allow(Allowed(sara, d.p, Kind.MOVIE, "k")); d.dao.deleteProfile(d.p); assertEquals(emptyList<Allowed>(), d.dao.allowedRows(d.p))
    }

    @Test fun aChildMovesWithWhatWasChosen() = runBlocking {
        val a = Device("a"); nursery(a); val b = Device("b", withProfile = false); move(a, b)
        assertEquals(listOf(false, true), b.dao.viewers().map { it.kids })
        val p = b.dao.profileIds().single(); val sara = b.viewer("Sara")
        assertEquals(setOf(Allowed(sara, p, Kind.MOVIE, "k"), Allowed(sara, p, Kind.LIVE, "t")), b.dao.allowedRows(p).toSet())
        // What was chosen there meanwhile stays.
        b.dao.disallow(Allowed(sara, p, Kind.LIVE, "t")); move(a, b); assertEquals(listOf(Allowed(sara, p, Kind.MOVIE, "k")), b.dao.allowedRows(p))
    }

    @Test fun aChildAddedByAnotherDeviceSeesNothingYet() = runBlocking {
        val tv = Device("tv5"); val phone = Device("ph5"); catalogue(phone); nursery(tv)
        paired(tv, phone) { _, b, at ->
            val sara = b.seats(at)!!.single { it.name == "Sara" }; assertTrue(sara.kids)
            assertTrue(b.decide(at, mapOf(0L to 0L), emptyMap(), listOf(sara)))
            val here = phone.dao.viewers().single { it.name == "Sara" }; assertTrue(here.kids)
            phone.repo.useViewer(here.id); assertEquals(emptyList<Item>(), phone.dao.everything(phone.p, Kind.MOVIE))
        }
    }

    @Test fun categoriesForChildrenComeFirst() {
        for (n in listOf("ES | Infantil", "Kids", "Dibujos animados", "DE: Kinder", "Animation", "Family")) assertTrue(n, forKids(n))
        for (n in listOf("Action", "Deportes", "News", "Drama")) assertFalse(n, forKids(n))
    }

    // ---- Who has which profile

    private suspend fun Device.another(name: String) = dao.addProfile(Profile(name = name, login = Login.XTREAM, base = "http://$name.example:8080", secret = PlainSecrets().seal(Credentials("ann", "pw")), lastUsed = 1).row(PlainSecrets()))
    private suspend fun Device.has() = repo.profiles().first().map { it.id }.toSet()

    @Test fun aProfileGoesToWhoeverItIsFor() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara", "Pere"); val q = d.another("q"); val sara = d.viewer("Sara")
        d.like(own(q, 0), "5"); d.like(own(q, sara), "6")
        for (v in listOf(0L, sara)) { d.repo.useViewer(v); assertEquals("for all until said otherwise", setOf(d.p, q), d.has()) }
        assertNull(d.repo.give(q, setOf(sara)))
        assertEquals(setOf(d.p, q), d.has()); d.repo.useViewer(0); assertEquals(setOf(d.p), d.has()); assertEquals(setOf(d.p, q), d.repo.everyProfile().first().map { it.id }.toSet())
        // The one in use is taken away while it is in use.
        d.repo.give(q, setOf(0)); d.dao.touch(q, now); assertEquals(q, d.current().id); d.repo.give(q, setOf(sara)); assertEquals(d.p, d.current().id)
        assertEquals("nothing of anybody is lost", setOf("5"), d.likes(own(q, 0)))
        // Somebody who comes later does not have what is not for all.
        d.repo.addViewer("Anna"); d.repo.useViewer(d.viewer("Anna")); assertEquals(setOf(d.p), d.has())
        assertNull(d.repo.give(q, d.dao.viewers().map { it.id }.toSet())); assertEquals(emptyList<Given>(), d.dao.given()); assertEquals(setOf(d.p, q), d.has())
    }

    @Test fun nobodyIsLeftWithoutAProfile() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara"); val sara = d.viewer("Sara")
        assertEquals("Sara", d.repo.give(d.p, setOf(0))?.name); assertEquals("Marc", d.repo.give(d.p, setOf(sara))?.name); assertEquals(emptyList<Given>(), d.dao.given())
        val q = d.another("q"); assertNull(d.repo.give(d.p, setOf(0))); assertEquals("Sara", d.repo.give(q, setOf(0))?.name); assertNull(d.repo.give(q, setOf(sara)))
        assertNotNull("nobody is not everybody", d.repo.give(q, emptySet())); assertEquals(listOf(sara), d.dao.given().filter { it.profileId == q }.map { it.viewer })
        // Everything is for somebody: a new one gets what is in use.
        d.repo.useViewer(0); d.repo.addViewer("Pere"); d.repo.useViewer(d.viewer("Pere")); assertEquals(setOf(d.p), d.has())
        // The only one Sara had is deleted.
        d.dao.deleteProfile(q); d.repo.useViewer(sara); assertEquals(setOf(d.p), d.has())
    }

    @Test fun whatWasForSomebodyDeletedDoesNotShowUpForAll() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara", "Pere"); val q = d.another("q"); d.repo.give(q, setOf(d.viewer("Sara")))
        d.repo.deleteViewer(d.viewer("Sara"))
        d.repo.useViewer(0); assertEquals(setOf(d.p, q), d.has()); d.repo.useViewer(d.viewer("Pere")); assertEquals(setOf(d.p), d.has())
    }

    @Test fun whoHasAProfileMovesAlong() = runBlocking {
        val a = Device("a"); a.people("Marc", "Sara"); val q = a.another("q"); a.repo.give(q, setOf(a.viewer("Sara")))
        val b = Device("b", withProfile = false); move(a, b)
        b.repo.useViewer(0); assertEquals(1, b.has().size); b.repo.useViewer(b.viewer("Sara")); assertEquals(2, b.has().size)
        // What was decided there since then stays.
        val there = b.dao.given().single().profileId; b.repo.give(there, setOf(0, b.viewer("Sara"))); move(a, b); assertEquals(emptyList<Given>(), b.dao.given())
    }

    // ---- What anybody can see

    private suspend fun Device.films() = dao.everything(p, Kind.MOVIE).map { it.key }.toSet()
    private suspend fun Device.seen(name: String, kind: Kind, on: Boolean, vararg ids: String) = dao.show(dao.viewers().single { it.name == name }, p, kind, ids.toList(), on)

    @Test fun anybodyCanSeeLess() = runBlocking {
        val d = Device("a"); nursery(d); d.repo.addViewer("Pere"); val pere = d.viewer("Pere"); val o = own(d.p, pere)
        d.like(o, "1", "21"); d.watch(o, "1", 40); d.watch(o, "21", 40); d.repo.sawChannel(o, "7"); d.repo.sawChannel(o, "27")
        d.seen("Pere", Kind.MOVIE, false, "c"); d.seen("Pere", Kind.LIVE, false, "l")
        d.repo.useViewer(0); assertEquals("only for Pere", setOf("1", "2", "21", "22"), d.films()); assertFalse(d.current().limited)
        d.repo.useViewer(pere); assertEquals(setOf("21", "22"), d.films()); assertTrue(d.current().limited)
        assertEquals(listOf("k"), d.dao.ownCategories(d.p, Kind.MOVIE).first().map { it.remoteId }); assertEquals(listOf("27"), d.dao.channels(d.p, "t").map { it.key }); assertEquals(emptyList<Item>(), d.dao.channels(d.p, "l"))
        assertEquals(setOf("21", "22"), d.dao.search(d.p, Kind.MOVIE, "t*", "t", 9).map { it.key }.toSet())
        assertEquals(listOf("21"), d.dao.favourites(o, Kind.MOVIE).first().map { it.key }); assertEquals(listOf("21"), d.dao.continuing(o).first().map { it.key }); assertEquals(listOf("27"), d.dao.recentChannels(o).first().map { it.key })
        assertTrue(d.dao.isAway(d.p, Kind.MOVIE, "1")); assertFalse(d.dao.isAway(d.p, Kind.MOVIE, "21")); assertTrue(d.dao.isCategoryAway(d.p, Kind.MOVIE, "c")); assertFalse(d.dao.isCategoryAway(d.p, Kind.MOVIE, "k"))
        assertFalse("what is gone is not kept from anybody", d.dao.isAway(d.p, Kind.MOVIE, "gone"))
        // What is new comes along, and nothing was lost.
        d.dao.insertCategories(listOf(Category(d.p, Kind.MOVIE, "n", "New", 2)))
        d.dao.insertItems(listOf(Item(profileId = d.p, kind = Kind.MOVIE, key = "31", title = "N", rawTitle = "N", searchText = "n", categoryId = "n", position = 31)))
        assertEquals(setOf("21", "22", "31"), d.films())
        d.seen("Pere", Kind.MOVIE, true, "c"); assertEquals(setOf("1", "2", "21", "22", "31"), d.films()); assertEquals(setOf("1", "21"), d.likes(o))
    }

    @Test fun theMainViewerCanSeeLessAlsoWithoutAName() = runBlocking {
        val d = Device("a"); catalogue(d)
        d.dao.show(d.repo.viewers.first().single(), d.p, Kind.MOVIE, listOf("c"), false); d.repo.addViewer("Sara"); d.repo.useViewer(0)
        assertEquals(emptySet<String>(), d.films()); d.repo.useViewer(d.viewer("Sara")); assertEquals(setOf("1", "2"), d.films())
    }

    @Test fun aSectionWithNothingLeftGoes() = runBlocking {
        val d = Device("a"); nursery(d); d.repo.addViewer("Pere"); d.repo.useViewer(d.viewer("Pere"))
        assertEquals(emptySet<Kind>(), d.current().empty)
        d.seen("Pere", Kind.LIVE, false, "l"); assertEquals(emptySet<Kind>(), d.current().empty)
        d.seen("Pere", Kind.LIVE, false, "t"); assertEquals(setOf(Kind.LIVE), d.current().empty)
        d.repo.useViewer(0); assertEquals(emptySet<Kind>(), d.current().empty)
    }

    @Test fun becomingAChildAndBackForgetsNothing() = runBlocking {
        val d = Device("a"); val sara = nursery(d); d.repo.useViewer(sara); assertEquals(setOf("21", "22"), d.films())
        d.dao.setKids(sara, false); d.seen("Sara", Kind.MOVIE, false, "k"); assertEquals(setOf("1", "2"), d.films())
        d.dao.setKids(sara, true); assertEquals("a child goes by what was chosen for them", setOf("21", "22"), d.films()); assertFalse(d.dao.isAway(d.p, Kind.MOVIE, "21")); assertFalse(d.dao.isCategoryAway(d.p, Kind.MOVIE, "k"))
        d.dao.setKids(sara, false); assertEquals(setOf("1", "2"), d.films())
    }

    @Test fun everyoneKeepsTheProfileTheyWereIn() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara"); val sara = d.viewer("Sara"); val q = d.another("q")
        d.repo.useViewer(0); d.dao.touch(d.p, now); later(); d.repo.useViewer(sara); d.dao.touch(q, now); assertEquals(q, d.current().id); assertEquals(q, d.dao.profilesByUse().first())
        d.repo.useViewer(0); assertEquals(d.p, d.current().id); assertEquals(d.p, d.dao.profilesByUse().first())
        // The clock went back, and the press still counts.
        now -= 3_600_000; d.dao.touch(q, now); assertEquals(q, d.current().id); d.dao.touch(d.p, now); assertEquals(d.p, d.current().id)
        d.repo.useViewer(sara); assertEquals(q, d.current().id)
        d.repo.addViewer("Pere"); d.repo.useViewer(d.viewer("Pere")); assertEquals("where whoever added them was", q, d.current().id)
    }

    @Test fun nothingSwitchedOffStaysBehind() = runBlocking {
        val d = Device("a"); nursery(d); d.repo.addViewer("Pere"); val pere = d.viewer("Pere"); d.seen("Pere", Kind.MOVIE, false, "c")
        d.repo.deleteViewer(pere); assertEquals(emptyList<Denied>(), d.dao.deniedRows(d.p)); assertTrue(d.dao.usedFlow().first().none { it.viewer == pere })
        d.repo.addViewer("Anna"); assertEquals(pere, d.viewer("Anna")); d.repo.useViewer(pere); assertEquals(setOf("1", "2", "21", "22"), d.films())
        d.seen("Anna", Kind.MOVIE, false, "c"); d.dao.deleteProfile(d.p); assertEquals(emptyList<Denied>(), d.dao.deniedRows(d.p)); assertEquals(emptyList<Used>(), d.dao.usedFlow().first())
    }

    @Test fun whatIsSwitchedOffMovesAlong() = runBlocking {
        val a = Device("a"); nursery(a); a.repo.addViewer("Pere"); a.seen("Pere", Kind.MOVIE, false, "c")
        val b = Device("b", withProfile = false); move(a, b); val p = b.dao.profileIds().single(); val pere = b.viewer("Pere")
        assertEquals(listOf(Denied(pere, p, Kind.MOVIE, "c")), b.dao.deniedRows(p))
        // What was decided there since then stays.
        b.dao.show(b.dao.viewers().single { it.id == pere }, p, Kind.MOVIE, listOf("k"), false); a.seen("Pere", Kind.LIVE, false, "l"); move(a, b)
        assertEquals(setOf("c", "k"), b.dao.deniedRows(p).map { it.category }.toSet())
    }

    @Test fun manyCategoriesAtOnce() = runBlocking {
        val d = Device("a"); catalogue(d); d.people("Marc", "Sara"); val ids = (1..2500).map { "x$it" }.toTypedArray()
        d.seen("Sara", Kind.MOVIE, false, *ids); assertEquals(2500, d.dao.deniedRows(d.p).size); d.seen("Sara", Kind.MOVIE, true, *ids); assertEquals(0, d.dao.deniedRows(d.p).size)
        d.dao.setKids(d.viewer("Sara"), true); d.seen("Sara", Kind.MOVIE, true, *ids); assertEquals(2500, d.dao.allowedRows(d.p).size); d.seen("Sara", Kind.MOVIE, false, *ids); assertEquals(0, d.dao.allowedRows(d.p).size)
    }

    @Test fun updatingKeepsWhoSeesWhatAndWhereEveryoneWas() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>(); val name = "old15.db"
        val schema = kotlinx.serialization.json.Json.parseToJsonElement(java.io.File("schemas/xyz.marclopez.stream.catalog.Db/15.json").readText()).jsonObject["database"]!!.jsonObject
        val old = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(15) {
            override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                for (e in schema["entities"]!!.jsonArray.map { it.jsonObject }) {
                    val table = e["tableName"]!!.jsonPrimitive.content
                    db.execSQL(e["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                    e["indices"]?.jsonArray?.forEach { db.execSQL(it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
                    e["contentSyncTriggers"]?.jsonArray?.forEach { db.execSQL(it.jsonPrimitive.content) }
                }
                schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            }
            override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }).build())
        with(old.writableDatabase) {
            for ((id, at) in listOf(1 to 5, 2 to 9)) execSQL("INSERT INTO Profile(id,login,sealed,lastUsed,moviesAt,seriesAt,liveAt,guideAt) VALUES ($id,'FREE','x',$at,0,0,0,0)")
            execSQL("INSERT INTO Viewer(id,name,lastUsed,locked,kids) VALUES (0,'Marc',5,1,0), (1,'Sara',9,0,1)"); execSQL("INSERT INTO Allowed VALUES (1,2,'LIVE','t')"); execSQL("INSERT INTO Given VALUES (1,0)")
        }
        old.close()
        val db = Db.open(context, PlainSecrets(), name); val dao = db.dao()
        assertEquals(listOf(Viewer(0, "Marc", 5, locked = true), Viewer(1, "Sara", 9, kids = true)), dao.viewers()); assertEquals(listOf(Allowed(1, 2, Kind.LIVE, "t")), dao.allowedRows(2)); assertEquals(listOf(Given(1, 0)), dao.given())
        assertEquals(emptyList<Denied>(), dao.deniedRows(2)); assertEquals(listOf(2L, 1L), dao.profilesByUse())
        dao.touch(1, 1); assertEquals(listOf(1L, 2L), dao.profilesByUse()); dao.useViewer(0, 99); assertEquals(listOf(2L, 1L), dao.profilesByUse()); db.close()
    }

    @Test fun ownFilesAddedBySomebodyAreThere() = runBlocking {
        val d = Device("a"); d.people("Marc", "Sara"); val sara = d.viewer("Sara")
        suspend fun add() = d.repo.addPlace(xyz.marclopez.stream.files.PlaceType.FOLDER, xyz.marclopez.stream.files.Place("x"), "My files")
        add(); val f = d.repo.everyProfile().first().single { it.login == Login.FILES }.id; assertNull(d.repo.give(f, setOf(0)))
        d.repo.useViewer(sara); assertFalse(f in d.has()); add(); assertTrue(f in d.has()); assertEquals("still one", 2, d.repo.everyProfile().first().size)
    }

    @Test fun aDeviceOpensWithWhoeverWasChosenForIt() = runBlocking {
        fun opens(wanted: Long?, all: List<Viewer>) = xyz.marclopez.stream.ui.opensAs(wanted, all)
        val d = Device("opens"); d.people("Marc", "Sara"); val all = d.dao.viewers(); val sara = d.viewer("Sara")
        assertNull("asks until told", d.prefs.openAs); assertNull(opens(null, all))
        d.prefs.openAs = sara; assertEquals(sara, opens(d.prefs.openAs, all)); assertEquals("kept", sara, Device("opens").prefs.openAs)
        d.prefs.openAs = 0; assertEquals("the main one counts too", 0L, opens(d.prefs.openAs, all))
        assertNull("somebody deleted", opens(7, all)); assertNull("nobody to choose between", opens(0, all.take(1)))
        d.prefs.openAs = null; assertNull(Device("opens").prefs.openAs)
    }
}
