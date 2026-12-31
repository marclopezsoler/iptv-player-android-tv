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
        suspend fun people(vararg names: String) = names.forEach { assertTrue(it, repo.addViewer(it)) }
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

    @Test fun theFirstNameTakesOverWhatIsThere() = runBlocking {
        val d = Device("a"); d.like(d.p, "1"); d.watch(d.p, "2", 40)
        assertEquals(d.p, d.current().own)
        d.people("Marc", "Sara")
        assertEquals("Marc goes on watching", d.p, d.current().own); assertEquals(d.p, d.of("Marc"))
        assertEquals(setOf("1"), d.likes(d.of("Marc"))); assertEquals(emptySet<String>(), d.likes(d.of("Sara")))
        d.repo.useViewer(d.viewer("Sara"))
        assertEquals(d.of("Sara"), d.current().own); assertEquals(d.p, d.current().id)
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
        for (n in 3..MOST_VIEWERS) d.people("V$n")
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
        d.watch(sara, "1", 50); d.people("Pere"); assertEquals(sara, d.of("Pere")); assertEquals(emptyList<Progress>(), d.dao.progressRows(sara))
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
        val a = Device("a"); a.people("Marc", "Sara"); a.like(a.of("Sara"), "2"); a.repo.hideChannel(a.p, "9", true); a.repo.deleteViewer(a.viewer("Marc"))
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
        assertEquals(0L, d.admit("Marc", 1)); assertEquals(listOf("5"), d.favouriteRows(own(1, 0)).map { it.key })
    }
}
