package xyz.marclopez.stream

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.files.Kept
import xyz.marclopez.stream.files.KeptState
import xyz.marclopez.stream.share.*
import xyz.marclopez.stream.source.Credentials
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.ui.sortedBy
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files

/** Recordings asked of another device. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PlansTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val key = "ab".repeat(32)
    private lateinit var db: Db
    private lateinit var repo: Repository
    private lateinit var desk: TapeDesk
    private var p = 0L
    private val asked = ArrayList<String>()
    private val dropped = ArrayList<Long>()
    private val told = ArrayList<String>()
    private var room = true
    private val identity = "xtream|tv.example|ann"
    private val them = Paired("bb", key, "TV", sync = true)
    private val name get() = Link.sourceName(them, identity)

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Db::class.java).allowMainThreadQueries().build()
        repo = Repository(db.dao(), OkHttpClient(), PlainSecrets(), Files.createTempDirectory("p").toFile()) { now }
        p = db.dao().addProfile(Profile(name = "x", login = Login.XTREAM, base = "http://tv.example:8080", secret = PlainSecrets().seal(Credentials("ann", "pw"))).row(PlainSecrets()))
        db.dao().insertCategories(listOf(Category(profileId = p, kind = Kind.LIVE, remoteId = "1", name = "All", position = 0)))
        db.dao().insertItems(listOf(channel("1", "News"), channel("2", "Night", adult = true)))
        desk = TapeDesk(repo, PlainSecrets(), { c, t, a, b -> if (room) { asked += "${c.key} $t"; db.dao().keep(row(c.key, t, a, b)) }; room }, { dropped += it.id; db.dao().dropKept(it.id) }, { a, l -> told += l.map { x -> a.name + " " + x.title } }) { now }
    }
    @After fun close() = db.close()

    private fun channel(k: String, t: String, adult: Boolean = false) = Item(profileId = p, kind = Kind.LIVE, key = k, title = t, rawTitle = t, searchText = t.lowercase(), categoryId = "1", position = 0, adult = adult)
    private fun row(k: String, t: String, a: Long, b: Long, state: KeptState = KeptState.WAITING) = Kept(source = p, kind = Kind.LIVE, key = k, title = t, detail = "News", root = "", path = "", state = state, start = a, stop = b, addedAt = now)
    private fun wish(key: String = "1", channel: String = "News", start: Long = now + hour, stop: Long = now + 2 * hour) = Wish(name, key, channel, "Evening", start, stop)

    private suspend fun ask(b: Booking, sync: Boolean = true, tapes: Tapes? = desk): Booked? = coroutineScope {
        val s = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val here = Socket(s.inetAddress, s.localPort); val there = s.accept(); s.close()
        here.soTimeout = 4000; there.soTimeout = 4000
        val other = async(Dispatchers.IO) { runCatching { Link.within(there, 8000) { Link.receive(there, Link.Me("bb", "TV"), { id -> Paired("aa", key, "Phone", sync = sync).takeIf { it.id == id } }, null, {}, tapes = tapes) { _, _ -> Answer.MISSING } } } }
        val r = runCatching { Link.within(here, 8000) { Link.book(here, Link.Me("aa", "Phone"), them, b) } }.getOrNull()
        other.await(); r
    }

    @Test fun anotherDeviceAddsSeesAndTakesBack() = runBlocking {
        val r = ask(Booking(setOf(name), add = wish()))!!
        assertEquals("DONE", r.how); assertEquals(listOf("1 Evening"), asked); assertEquals(setOf(name), r.sources)
        val x = r.plans.single(); assertEquals(name, x.source); assertEquals("Evening", x.title); assertFalse(x.running)
        // Asked twice, recorded once.
        assertEquals(1, ask(Booking(setOf(name), add = wish()))!!.plans.size); assertEquals(1, asked.size)
        assertTrue(ask(Booking(setOf(name), drop = x.id))!!.plans.isEmpty()); assertEquals(listOf(x.id), dropped)
    }

    @Test fun aChannelIsFoundByItsNameWhenItsNumberChanged() = runBlocking {
        assertEquals("DONE", ask(Booking(setOf(name), add = wish(key = "77")))!!.how); assertEquals(listOf("1 Evening"), asked)
        assertEquals("UNKNOWN", ask(Booking(setOf(name), add = wish(channel = "Other")))!!.how)
    }

    @Test fun nothingLockedNothingEndlessAndNothingPast() = runBlocking {
        for (w in listOf(wish("2", "Night"), wish(stop = now + 20 * hour), wish(start = now - 2 * hour, stop = now - hour), wish(start = now + 40 * 24 * hour, stop = now + 40 * 24 * hour + hour)))
            assertEquals("UNKNOWN", ask(Booking(setOf(name), add = w))!!.how)
        room = false; assertEquals("NOWHERE", ask(Booking(setOf(name), add = wish()))!!.how)
        assertTrue(asked.isEmpty())
    }

    @Test fun withoutSyncThereIsNoAnswer() = runBlocking {
        assertNull(ask(Booking(setOf(name), add = wish()), sync = false)); assertNull(ask(Booking(setOf(name), add = wish()), tapes = null)); assertTrue(asked.isEmpty())
    }

    @Test fun sourcesOnlyOneHasAreNotSpokenOf() = runBlocking {
        val id = db.dao().keep(row("1", "Mine", now + hour, now + 2 * hour))
        val r = ask(Booking(setOf("else"), add = wish().copy(source = "else"), drop = id))!!
        assertEquals("UNKNOWN", r.how); assertTrue(r.sources.isEmpty()); assertTrue(r.plans.isEmpty()); assertTrue(dropped.isEmpty())
    }

    @Test fun theOneThatAsksTellsItsOwn() = runBlocking {
        fun plan(source: String, title: String) = Plan(3, source, "1", "News", title, now + hour, now + 2 * hour)
        ask(Booking(setOf(name, "else"), mine = listOf(plan(name, "Theirs"), plan("else", "Not ours")))); assertEquals(listOf("Phone Theirs"), told)
    }

    @Test fun oneListInTheOrderTheyBegin() {
        val here = listOf(row("1", "Later", now + 3 * hour, now + 4 * hour).copy(id = 1), row("1", "Done", now - hour, now, KeptState.DONE).copy(id = 2))
        fun far(t: String, a: Long, b: Long) = Planned(9, p, "1", "News", t, a, b, false, "bb", "TV")
        val l = planned(here, mapOf("bb" to listOf(far("Soon", now + hour, now + 2 * hour), far("Past", now - 2 * hour, now - hour))), now)
        assertEquals(listOf("Soon", "Later"), l.map { it.title }); assertEquals("Soon", l.on(p, "1")!!.title); assertNull(l.on(p, "2"))
    }

    @Test fun whatItIsSortedByIsShown() {
        val i = channel("1", "Hero").copy(year = 1999, rating = 7.5, added = 1_700_000_000)
        assertNull(sortedBy(i, Sort.TITLE, i.added)); assertEquals("1999", sortedBy(i, Sort.YEAR, i.added)); assertTrue(sortedBy(i, Sort.RATING, i.added)!!.contains("7"))
        assertTrue(sortedBy(i, Sort.ADDED, i.added)!!.contains("2023")); assertEquals(sortedBy(i, Sort.ADDED, i.added), sortedBy(i, Sort.ADDED, i.added * 1000)); assertNull(sortedBy(i, Sort.ADDED, 0))
    }
}
