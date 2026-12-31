package xyz.marclopez.stream

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.ui.*

/** The ball only speaks of what the profile has. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class HelperTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: Db
    private val dao get() = db.dao()

    @Before fun setUp() { db = Room.inMemoryDatabaseBuilder(context, Db::class.java).allowMainThreadQueries().build() }
    @After fun tearDown() = db.close()

    private fun has(channels: Boolean = false, films: Boolean = false, series: Boolean = false, guide: Boolean = false, past: Boolean = false, login: Login = Login.XTREAM) = Has(channels, films, series, guide, past, login)
    private val everything = has(true, true, true, true, true)
    private fun ids(h: Has, touch: Boolean = false) = helps(h, touch).map { it.id }

    @Test fun onlyFilmsMeansNothingAboutChannels() {
        for (touch in listOf(false, true)) {
            val l = ids(has(films = true), touch)
            assertEquals(emptyList<String>(), l.filter { it in setOf("zap", "chlist", "last", "station", "pauselive", "now", "remind", "catchup", "match", "calendar", "hide", "startlast", "next") })
            assertTrue("similar" in l); assertTrue("send" in l)
        }
    }

    @Test fun onlyFilmsStillHasATour() {
        assertEquals(listOf("menu", "holdcard", "look", "send"), tour(has(films = true), false).map { it.id })
        assertEquals(listOf("menu", "slide", "look", "send"), tour(has(films = true), true).map { it.id })
    }

    @Test fun channelsWithoutAGuideHaveNoReminders() {
        val l = ids(has(channels = true))
        assertTrue("zap" in l); assertEquals(emptyList<String>(), l.filter { it in setOf("now", "remind", "match", "calendar") })
    }

    @Test fun seriesBringTheNextEpisode() { assertTrue("next" in ids(has(series = true))); assertFalse("next" in ids(has(films = true))) }

    @Test fun aPlaylistCannotBeSynced() {
        for (l in listOf(Login.LINK, Login.FILE)) assertFalse("sync" in ids(has(channels = true, login = l)))
        assertTrue("sync" in ids(has(channels = true)))
    }

    @Test fun thereAre45AcrossBothDevices() {
        val l = listOf(everything, has(films = true, login = Login.FILES)).flatMap { ids(it, false) + ids(it, true) }.distinct()
        assertEquals(45, l.size); assertEquals(HELPS.map { it.id }.toSet(), l.toSet())
    }

    @Test fun everyHelpHasAStepForTheDeviceItIsShownOn() {
        for (touch in listOf(false, true)) for (h in helps(everything, touch)) assertNotNull(h.id, if (touch) h.phone else h.tv)
    }

    // What the catalogue on the device says

    private fun item(key: String, kind: Kind, category: String = "1", archive: Int = 0) =
        Item(profileId = 1, kind = kind, key = key, title = key, rawTitle = key, searchText = key, categoryId = category, position = 0, epgId = "guide-$key", archiveDays = archive)
    private val profile = Profile(1, "Home", Login.XTREAM, "https://example.com", "")
    private fun programme(channel: String, stop: Long) = Programme(1, channel, stop - 100, stop, "News", null)

    @Test fun hasOnlyWhatIsThere() = runBlocking {
        dao.insertCategories(listOf(Category(1, Kind.MOVIE, "1", "Action", 0)))
        dao.insertItems(listOf(item("a", Kind.MOVIE)))
        assertEquals(has(films = true), dao.has(profile, 1000))
    }

    @Test fun aGuideNeedsSomethingStillToCome() = runBlocking {
        dao.insertCategories(listOf(Category(1, Kind.LIVE, "1", "News", 0)))
        dao.insertItems(listOf(item("c", Kind.LIVE)))
        dao.insertProgrammes(listOf(programme("guide-c", 900), programme("guide-other", 5000)))
        assertEquals(has(channels = true), dao.has(profile, 1000))
        dao.insertProgrammes(listOf(programme("guide-c", 2000)))
        assertEquals(has(channels = true, guide = true), dao.has(profile, 1000))
    }

    @Test fun pastProgrammesNeedAChannelThatKeepsThem() = runBlocking {
        dao.insertCategories(listOf(Category(1, Kind.LIVE, "1", "News", 0)))
        dao.insertItems(listOf(item("c", Kind.LIVE, archive = 3)))
        assertEquals(has(channels = true, past = true), dao.has(profile, 1000))
    }

    @Test fun whatIsBehindThePinDoesNotCount() = runBlocking {
        dao.insertCategories(listOf(Category(1, Kind.LIVE, "1", "News", 0)))
        dao.insertItems(listOf(item("c", Kind.LIVE, archive = 3))); dao.insertProgrammes(listOf(programme("guide-c", 2000)))
        dao.lock(Lock(1, Kind.LIVE, true, "1", true))
        val l = Locks(dao, PlainSecrets()) { 1_000_000L }; l.set("1234"); l.shut()
        assertEquals(has(), dao.has(profile, 1000))
        l.open("1234"); assertEquals(has(channels = true, guide = true, past = true), dao.has(profile, 1000))
    }

    @Test fun hiddenCategoriesDoNotCount() = runBlocking {
        dao.insertCategories(listOf(Category(1, Kind.LIVE, "1", "News", 0, hidden = true)))
        dao.insertItems(listOf(item("c", Kind.LIVE)))
        assertEquals(has(), dao.has(profile, 1000))
    }
}
