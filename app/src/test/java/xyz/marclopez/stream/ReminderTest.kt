package xyz.marclopez.stream

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Credentials
import xyz.marclopez.stream.source.Kind
import java.nio.file.Files

private const val MIN = 60_000L
private const val HOURS = 60 * MIN

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ReminderTest {
    private var now = 1_800_000_000_000L
    private val open = mutableListOf<Db>()
    private val kickoff = now + 5 * HOURS

    private inner class Device {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Db::class.java).allowMainThreadQueries().build().also { open += it }
        val dao = db.dao()
        val repo = Repository(dao, OkHttpClient(), PlainSecrets(), Files.createTempDirectory("r").toFile()) { now }
        val p = runBlocking { dao.addProfile(Profile(name = "x", login = Login.XTREAM, base = "http://tv.example:8080", secret = PlainSecrets().seal(Credentials("ann", "pw"))).row(PlainSecrets())) }
        val match = Reminder(p, "7", "La 1", "Barcelona - Real Madrid", kickoff)
        suspend fun titles() = dao.reminderRows(p).map { it.title }
        suspend fun hears(other: Device) { val name = repo.book.profiles("x").single(); repo.book.merge(name, other.repo.book.read(name, "x"), "x") }
    }
    @After fun close() = open.forEach { it.close() }

    @Test fun aReminderAndItsRemovalReachTheOtherDevice() = runBlocking {
        val tv = Device(); val phone = Device()
        assertTrue(tv.repo.remind(tv.match)); phone.hears(tv)
        assertEquals(listOf(phone.match), phone.dao.reminders().first())
        now += MIN; assertFalse(phone.repo.remind(phone.match)); tv.hears(phone)
        assertEquals(emptyList<String>(), tv.titles())
        phone.hears(tv); assertEquals("it does not come back", emptyList<String>(), phone.titles())
        now += MIN; tv.repo.remind(tv.match); phone.hears(tv); assertEquals("the latest wins", listOf(tv.match.title), phone.titles())
    }

    @Test fun whatHasStartedNeitherGoesNorComes() = runBlocking {
        val tv = Device(); val phone = Device()
        tv.repo.remind(tv.match)
        val name = tv.repo.book.profiles("x").single(); val notes = tv.repo.book.read(name, "x")
        assertEquals(1, notes.size)
        now = kickoff + MIN
        assertEquals(emptyList<Note>(), tv.repo.book.read(name, "x"))
        assertEquals("kept a little for a late alarm", 1, tv.titles().size)
        phone.repo.book.merge(name, notes, "x"); assertEquals(emptyList<String>(), phone.titles())
        now = kickoff + 11 * MIN; tv.repo.book.read(name, "x")
        assertEquals(emptyList<String>(), tv.titles()); assertEquals("nor its mark", emptyList<Change>(), tv.dao.changes(tv.p))
    }

    @Test fun brokenNotesAreLeftOut() = runBlocking {
        val d = Device(); val name = d.repo.book.profiles("x").single()
        fun note(key: String, title: String? = "a") = Note(What.REMINDER, key, now, text = title, more = "b")
        d.repo.book.merge(name, listOf(note("x|7"), note("|"), note("$kickoff"), note("$kickoff|"), note("${now + 400L * 24 * HOURS}|7"), note("${Long.MAX_VALUE}|7")), "x")
        assertEquals(emptyList<String>(), d.titles())
        d.repo.book.merge(name, listOf(note("$kickoff|7", "a\nb" + "c".repeat(5000)), note("$kickoff|8", null)), "x")
        val l = d.dao.reminderRows(d.p).associateBy { it.channel }
        assertTrue(l.getValue("7").title.length <= 200); assertFalse('\n' in l.getValue("7").title)
        assertEquals("", l.getValue("8").title)
    }

    private fun show(title: String, start: Long, minutes: Int) = Programme(1, "la1", start, start + minutes * MIN, title, null)
    private val r = Reminder(1, "7", "La 1", "Match", kickoff)
    @Test fun aMovedProgrammeIsFollowed() {
        assertNull("unchanged", movedTo(r, listOf(show("Match", kickoff, 120)), now))
        assertEquals("later", kickoff + 30 * MIN, movedTo(r, listOf(show("News", kickoff - 10 * MIN, 40), show("Match", kickoff + 30 * MIN, 120)), now))
        assertEquals("earlier", kickoff - 15 * MIN, movedTo(r, listOf(show("Match", kickoff - 15 * MIN, 120)), now))
        assertNull("two of the name", movedTo(r, listOf(show("News", kickoff, 30), show("Match", kickoff + 30 * MIN, 30), show("Match", kickoff + 60 * MIN, 30)), now))
        assertNull("another day's", movedTo(r, listOf(show("News", kickoff, 30), show("Match", kickoff + 4 * HOURS, 30)), now))
        assertNull("this guide ends before", movedTo(r, listOf(show("Match", kickoff - 2 * HOURS, 30)), now))
        assertNull(movedTo(r, emptyList(), now))
    }

    @Test fun aMoveReachesTheOtherDevice() = runBlocking {
        val tv = Device(); val phone = Device()
        tv.dao.insertItems(listOf(Item(profileId = tv.p, kind = Kind.LIVE, key = "7", title = "La 1", rawTitle = "La 1", searchText = "la 1", categoryId = "1", position = 0, epgId = "la1")))
        tv.repo.remind(tv.match); phone.hears(tv); now += MIN
        tv.repo.follow(tv.p, listOf(show("News", kickoff, 30), show(tv.match.title, kickoff + 30 * MIN, 120)))
        assertEquals(listOf(kickoff + 30 * MIN), tv.dao.reminderRows(tv.p).map { it.start })
        phone.hears(tv); assertEquals(listOf(kickoff + 30 * MIN), phone.dao.reminderRows(phone.p).map { it.start })
    }

    @Test fun thoseSetBeforeTheUpdateAreKept() = runBlocking {
        val d = Device()
        d.repo.adopt(listOf(d.match, d.match.copy(start = now - HOURS), d.match.copy(profile = 99)))
        assertEquals(listOf(d.match), d.dao.reminders().first())
        d.dao.deleteProfile(d.p); assertEquals(emptyList<Reminder>(), d.dao.reminders().first())
    }
}
