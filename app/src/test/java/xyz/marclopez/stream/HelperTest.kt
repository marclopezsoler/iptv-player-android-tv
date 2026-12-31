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

    // When the ball comes, and when it leaves

    private var clock = 10_000L
    private val nav = Navigator().apply { reset(Route.Main) }
    private fun prefs() = Prefs(context)
    private fun helper(p: Prefs = prefs(), touch: Boolean = false) = Helper(p, nav, touch) { clock }
    private fun Helper.through() { while (now is Shown.Walk) next() }
    private fun press(k: Int, action: Int = android.view.KeyEvent.ACTION_DOWN) = androidx.compose.ui.input.key.KeyEvent(android.view.KeyEvent(action, k))
    private val ok = android.view.KeyEvent.KEYCODE_DPAD_CENTER
    private val back = android.view.KeyEvent.KEYCODE_BACK

    @Test fun finishingTheTourSendsTheBallAway() {
        val h = helper(); assertTrue(h.inMenu)
        h.tour(everything); assertEquals(0, (h.now as Shown.Walk).at)
        h.through()
        assertEquals(Shown.Bye, h.now); assertFalse(h.inMenu); assertEquals("gone", prefs().ball)
        h.close(); assertNull(h.now)
    }

    @Test fun sayingNotNowSendsTheBallAway() {
        val h = helper(); h.greet(); h.no()
        assertEquals(Shown.Bye, h.now); assertFalse(h.inMenu)
    }

    @Test fun leavingHalfwaySendsTheBallAway() {
        val h = helper(); h.tour(everything); h.next(); h.close()
        assertEquals(Shown.Bye, h.now); assertFalse(h.inMenu)
    }

    @Test fun readingOneTopicKeepsTheBall() {
        val h = helper(); h.menu(everything); h.topic("live"); h.show(h.helps("live").first()); h.through()
        assertNull(h.now); assertTrue(h.inMenu)
        h.menu(everything); h.close(); assertNull(h.now); assertTrue(h.inMenu)
    }

    @Test fun closingTheAppKeepsTheBall() {
        helper().apply { tour(everything); next() }
        assertTrue(helper().inMenu)
    }

    @Test fun theTourFromSettingsSaysNoGoodbyeTwice() {
        val h = helper(prefs().apply { ball = "gone" }); h.tour(everything); h.through()
        assertNull(h.now); assertFalse(h.inMenu)
    }

    @Test fun anotherProfileClosesItWithoutANo() {
        val h = helper(); h.tour(everything); h.drop()
        assertNull(h.now); assertTrue(h.inMenu)
    }

    @Test fun whoeverHadStreamGetsTheBallWithoutTheGreeting() {
        val old = prefs().apply { tips = "done" }; assertFalse(helper(old).greets); assertTrue(helper(old).inMenu)
        val new = prefs().apply { tips = "due" }; assertTrue(helper(new).greets)
        helper(new).greet(); assertTrue("the app was closed before an answer", helper(new).greets)
        helper(new).apply { greet(); know(everything); press(0) }; assertFalse("only until answered", helper(new).greets)
        assertEquals("nothing is news to somebody new", NEWS, new.news)
    }

    @Test fun aKeyStillHeldDoesNotPressNext() {
        val h = helper(); h.tour(everything)
        clock += 300; assertTrue(h.key(press(ok), false)); assertEquals(0, (h.now as Shown.Walk).at)
        h.key(press(ok, android.view.KeyEvent.ACTION_UP), false)
        clock += 700; h.key(press(ok), false); assertEquals(1, (h.now as Shown.Walk).at)
        h.key(press(ok), false); assertEquals("held down it counts once", 1, (h.now as Shown.Walk).at)
    }

    @Test fun backReturnsToWhereItWas() {
        nav.push(Route.Now); val before = nav.stack.map { it.route }
        val h = helper(); h.tour(everything); nav.push(Route.Settings); nav.push(Route.Sync)
        h.key(press(back), false)
        assertEquals(before, nav.stack.map { it.route })
    }

    @Test fun theMenuHasOnlyTopicsWithSomethingInThem() {
        val h = helper(); h.menu(has(films = true))
        assertFalse("live" in h.rows); assertEquals("tour", h.rows.first()); assertEquals("news", h.rows.last()); assertTrue("find" in h.rows)
    }

    @Test fun theMenuStartsWithWhereYouAre() {
        val h = helper(); h.menu(everything, "find"); assertEquals(listOf("tour", "find"), h.rows.take(2)); assertEquals(1, h.rows.count { it == "find" })
    }

    @Test fun backInATopicLeadsToTheMenu() {
        val h = helper(); h.menu(everything); h.topic("live"); h.key(press(back), false)
        assertEquals(Shown.Menu, h.now)
    }

    // Pointing at things

    private val spot = androidx.compose.ui.geometry.Rect(10f, 10f, 50f, 30f)

    @Test fun aStepWithoutItsButtonIsSkipped() {
        val h = helper(); h.tour(everything); val first = (h.now as Shown.Walk).help
        clock += 1400; h.lost(); assertEquals("still looking", first, (h.now as Shown.Walk).help); assertFalse(h.ready)
        clock += 200; h.lost(); assertEquals(1, (h.now as Shown.Walk).at)
    }

    @Test fun aButtonThatIsThereStays() {
        val h = helper(); h.tour(everything)
        assertTrue(h.wants(h.step!!.key!!, false)); h.report(h.step!!.key!!, spot)
        clock += 5000; h.lost(); assertEquals(0, (h.now as Shown.Walk).at); assertEquals(spot, h.spot); assertTrue(h.ready)
        h.next(); assertNull("the next one is somewhere else", h.spot)
    }

    @Test fun whatWasAskedForIsToldEvenWithoutItsButton() {
        val h = helper(); h.menu(everything); h.show(HELPS.first { it.id == "sync" })
        clock += 1600; h.lost()
        assertEquals("sync", (h.now as Shown.Walk).help.id); assertTrue(h.ready); assertNull(h.spot)
    }

    @Test fun theFirstCardIsTheTopmostThatCanBeHeld() {
        val h = helper(); h.menu(everything); h.show(HELPS.first { it.id == "station" })
        assertFalse(h.wants("a", false)); assertTrue(h.wants("a", true))
        h.report("b", spot.translate(0f, 100f)); h.report("a", spot); h.report("c", spot.translate(80f, 0f))
        assertEquals(spot, h.spot)
        h.gone("a"); assertEquals(spot.translate(80f, 0f), h.spot)
    }

    @Test fun aNameMayStandForSeveral() {
        val h = helper(); h.menu(everything); h.show(HELPS.first { it.id == "cats" })
        assertTrue(h.wants("atMOVIE", false)); assertFalse(h.wants("refresh", false))
    }
}
