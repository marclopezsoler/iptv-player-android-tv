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
    private val everything = has(true, true, true, true, true).copy(several = true)
    private fun ids(h: Has, touch: Boolean = false) = helps(h, touch).map { it.id }

    @Test fun onlyFilmsMeansNothingAboutChannels() {
        for (touch in listOf(false, true)) {
            val l = ids(has(films = true), touch)
            assertEquals(emptyList<String>(), l.filter { it in setOf("record", "radio", "backup", "zap", "chlist", "last", "station", "pauselive", "now", "remind", "catchup", "match", "calendar", "hide", "startlast", "next") })
            assertTrue("similar" in l); assertTrue("send" in l)
        }
    }

    @Test fun onlyFilmsStillHasATour() {
        assertEquals(listOf("menu", "holdcard", "look", "viewers", "send"), tour(has(films = true), false).map { it.id })
        assertEquals(listOf("menu", "slide", "save", "look", "viewers", "send"), tour(has(films = true), true).map { it.id })
    }

    @Test fun channelsWithoutAGuideHaveNoReminders() {
        val l = ids(has(channels = true))
        assertTrue("zap" in l); assertEquals(emptyList<String>(), l.filter { it in setOf("now", "remind", "match", "calendar") })
    }

    @Test fun aNumberLeadsToItsChannel() = runBlocking {
        assertFalse(dao.numbered(1))
        dao.insertItems(listOf(item("a", Kind.LIVE).copy(number = 42), item("b", Kind.LIVE).copy(number = 7, position = 2), item("c", Kind.LIVE).copy(number = 7, position = 1), item("d", Kind.LIVE)))
        assertTrue(dao.numbered(1))
        assertEquals(listOf("a"), dao.channelsCalled(1, 42).map { it.key }); assertEquals("given twice", listOf("c", "b"), dao.channelsCalled(1, 7).map { it.key })
        assertEquals(emptyList<Item>(), dao.channelsCalled(1, 99)); assertEquals("another source", emptyList<Item>(), dao.channelsCalled(2, 42))
        dao.hideChannel(HiddenChannel(1, "a")); assertEquals("hidden ones stay hidden", emptyList<Item>(), dao.channelsCalled(1, 42))
    }

    @Test fun seriesBringTheNextEpisode() { assertTrue("next" in ids(has(series = true))); assertFalse("next" in ids(has(films = true))) }

    @Test fun aPlaylistCannotBeSynced() {
        for (l in listOf(Login.LINK, Login.FILE)) assertFalse("sync" in ids(has(channels = true, login = l)))
        assertTrue("sync" in ids(has(channels = true)))
    }

    @Test fun thereAre59AcrossBothDevices() {
        val l = listOf(everything, has(films = true, login = Login.FILES)).flatMap { ids(it, false) + ids(it, true) }.distinct()
        assertEquals(60, l.size); assertEquals(HELPS.map { it.id }.toSet(), l.toSet())
    }

    @Test fun whatNeedsSeveralViewersWaitsForThem() {
        val several = setOf("openas", "whose", "who"); val alone = ids(everything.copy(several = false))
        assertEquals(emptyList<String>(), alone.filter { it in several }); assertTrue("they are how one begins", alone.containsAll(listOf("viewers", "kids", "viewerlock")))
        assertTrue(ids(everything).containsAll(several)); assertFalse("a playlist is not synced", "who" in ids(everything.copy(login = Login.LINK)))
    }

    @Test fun aChildIsNotSentToSettings() {
        for (touch in listOf(false, true)) {
            val l = helps(everything.copy(kid = true), touch)
            assertTrue(l.none { (if (touch) it.phone else it.tv)!!.at == Spot.SETTINGS || it.id == "hide" || it.topic == "viewers" }); assertTrue(l.any { it.id == "zap" })
            assertTrue(tour(everything.copy(kid = true), touch).none { it.id == "viewers" })
        }
    }

    @Test fun itKnowsWhoIsWatching() = runBlocking {
        assertFalse(dao.has(profile, 1000).several)
        dao.saveViewer(Viewer(0, "")); assertFalse(dao.has(profile, 1000).several)
        dao.saveViewer(Viewer(5, "Sara", kids = true)); assertTrue(dao.has(profile, 1000).several)
        val child = profile.copy(viewer = 5); assertFalse("the PIN was entered", dao.has(child, 1000).kid)
        dao.saveGate(Gate(pin = "x", shut = true)); assertTrue(dao.has(child, 1000).kid); assertFalse(dao.has(profile, 1000).kid)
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

    @Test fun aStepWithoutItsButtonIsToldOnItsOwn() {
        val h = helper(); h.tour(everything); val first = (h.now as Shown.Walk).help
        clock += LOST - 100; h.lost(); assertEquals("still looking", first, (h.now as Shown.Walk).help); assertFalse(h.ready)
        clock += 200; h.lost(); assertEquals("nothing is left out", 0, (h.now as Shown.Walk).at); assertTrue(h.ready); assertTrue(h.plain)
    }

    @Test fun aButtonThatIsThereStays() {
        val h = helper(); h.tour(everything)
        assertTrue(h.wants(h.step!!.key!!, false)); h.report(h.step!!.key!!, spot)
        clock += 5000; h.lost(); assertEquals(0, (h.now as Shown.Walk).at); assertEquals(spot, h.spot); assertTrue(h.ready)
        h.next(); assertNull("the next one is somewhere else", h.spot)
    }

    @Test fun whatWasAskedForIsToldEvenWithoutItsButton() {
        val h = helper(); h.menu(everything); h.show(HELPS.first { it.id == "sync" })
        clock += LOST + 100; h.lost()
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

    // Your turn

    private val up = android.view.KeyEvent.KEYCODE_DPAD_UP
    private fun asked(id: String, touch: Boolean = false) = helper(touch = touch).apply { menu(everything); show(HELPS.first { it.id == id }); clock += 1000 }
    private val Helper.at get() = (now as Shown.Walk).help.id

    @Test fun theRightKeyEndsTheStep() {
        val h = asked("zap"); assertTrue(h.waiting)
        assertFalse("the player gets it", h.key(press(up), false)); assertFalse(h.done)
        h.did(Try.UP_DOWN); assertTrue(h.done); assertFalse(h.waiting)
        h.next(); assertFalse("the next one starts afresh", h.done)
    }

    @Test fun anotherKeyDoesNot() {
        val h = asked("zap"); h.did(Try.LEFT); assertFalse(h.done)
        assertTrue("not for the player", h.key(press(android.view.KeyEvent.KEYCODE_DPAD_LEFT), false)); assertEquals("zap", h.at)
        val still = asked("sync"); still.did(Try.HOLD); assertFalse("nothing was asked", still.done)
    }

    @Test fun aShortOkIsNextWhereHoldingItIsAskedFor() {
        val h = asked("station"); h.report("a", spot); val next = h.helps("live").let { l -> l[l.indexOfFirst { it.id == "station" } + 1].id }
        assertFalse("it may become a long one", h.key(press(ok), false))
        assertTrue(h.key(press(ok, android.view.KeyEvent.ACTION_UP), false)); assertEquals(next, h.at)
    }

    @Test fun aLongOkIsNotNextAsWell() {
        val h = asked("station"); h.report("a", spot); h.key(press(ok), false); h.did(Try.HOLD)
        assertFalse("the card below lets go", h.key(press(ok, android.view.KeyEvent.ACTION_UP), false)); assertEquals("station", h.at)
        assertTrue("nothing is opened by accident meanwhile", h.key(press(ok), false))
    }

    @Test fun theCardStaysWhenItsButtonScrollsAway() {
        val h = asked("station"); h.report("a", spot); h.gone("a")
        assertNull(h.spot); assertTrue(h.ready)
    }

    @Test fun aPlayerMayTakeLongerToShowItsButtons() {
        val h = asked("multi"); clock += 2000; h.lost(); assertFalse(h.ready)
        clock += 6000; h.lost(); assertTrue(h.ready)
    }

    @Test fun whatCannotBeShownIsStillTold() {
        val t = helper(); t.tour(everything); val first = t.at; t.fail(); assertEquals("nothing is left out", first, t.at); assertTrue(t.plain)
        val h = asked("multi"); h.fail(); assertEquals("multi", h.at); assertTrue(h.ready)
    }

    @Test fun theSamePlayerGoesOnForTheNextStep() {
        val c = Route.Channel(item("c", Kind.LIVE), emptyList())
        val h = asked("zap"); h.visit(c); val player = nav.top
        h.next(); assertEquals("chlist", h.at); h.visit(c); assertSame(player, nav.top)
        h.close(); assertEquals(listOf<Route>(Route.Main), nav.stack.map { it.route })
    }

    @Test fun aSectionOpensOnTopAndGoesAwayAgain() {
        val h = asked("station"); h.visit(Route.Main, Tab.LIVE, Tab.HOME)
        assertEquals(2, nav.stack.size); assertEquals(Tab.LIVE, nav.top.memory.values["tab"])
        h.close(); assertEquals(1, nav.stack.size)
        val m = helper(); m.tour(everything); m.visit(Route.Main, Tab.HOME, Tab.HOME); assertEquals("already there", 1, nav.stack.size)
    }

    // What it opens

    private suspend fun fill() {
        dao.insertCategories(listOf(Category(1, Kind.MOVIE, "1", "Action", 0), Category(1, Kind.LIVE, "1", "News", 0)))
        dao.insertItems(listOf(item("a", Kind.MOVIE), item("b", Kind.MOVIE), item("c", Kind.LIVE), item("d", Kind.LIVE, archive = 3)))
    }
    private suspend fun place(at: Spot, id: String = "fav") = dao.routeTo(at, HELPS.first { it.id == id }, profile, 1000)

    @Test fun routePrefersWhatWasSeenLast() = runBlocking {
        fill(); assertEquals("a", (place(Spot.TITLE) as Route.Details).item.key)
        dao.saveProgress(Progress(1, Kind.MOVIE, "b", "b", 5000, 90_000, false, 10))
        assertEquals("b", (place(Spot.TITLE) as Route.Details).item.key)
        val film = place(Spot.PLAY_FILM) as Route.Film; assertEquals("b", film.item.key); assertEquals(5000L, film.startMs)
        dao.saveProgress(Progress(1, Kind.LIVE, "d", "d", 0, 0, false, 10))
        assertEquals("d", (place(Spot.PLAY_LIVE) as Route.Channel).channel.key)
    }

    @Test fun routeNeverOpensWhatIsLocked() = runBlocking {
        fill(); dao.saveProgress(Progress(1, Kind.MOVIE, "b", "b", 5000, 90_000, false, 10))
        dao.saveGate(Gate(pin = "x", shut = true)); dao.lock(Lock(1, Kind.MOVIE, false, "b", true))
        assertEquals("a", (place(Spot.TITLE) as Route.Details).item.key)
        dao.lock(Lock(1, Kind.MOVIE, false, "a", true))
        assertFalse(place(Spot.PLAY_FILM) is Route.Film)
    }

    @Test fun pastProgrammesOpenAChannelThatKeepsThem() = runBlocking { fill(); assertEquals("d", (place(Spot.STATION, "catchup") as Route.Station).channel.key) }

    @Test fun withoutTitlesAChannelStandsIn() = runBlocking {
        dao.insertCategories(listOf(Category(1, Kind.LIVE, "1", "News", 0))); dao.insertItems(listOf(item("c", Kind.LIVE)))
        assertTrue(place(Spot.TITLE) is Route.Station); assertTrue(place(Spot.PLAY_FILM, "tracks") is Route.Channel)
    }

    @Test fun withNothingToOpenThereIsNoRoute() = runBlocking { assertNull(place(Spot.PLAY_LIVE)); assertNull(place(Spot.TITLE)) }

    // Hints

    private var day = 100L
    private fun habits(p: Prefs = prefs()) = Habits(p) { day }

    @Test fun theThirdLongWayBringsTheHint() {
        val h = habits(); assertNull(h.long("last")); assertNull(h.long("last")); assertEquals("last", h.long("last")?.id)
        assertNull(habits().long("zap")); assertNull(habits().long("zap")); day++
        assertEquals("counted on, also after a restart", "zap", habits().long("zap")?.id)
    }

    @Test fun eachHintComesOnce() {
        val h = habits(); repeat(3) { h.long("last") }
        day++; repeat(6) { assertNull(h.long("last")) }
    }

    @Test fun oneHintADay() {
        val h = habits(); repeat(3) { h.long("last") }
        repeat(4) { assertNull(h.long("zap")) }
        day++; assertEquals("it is not forgotten", "zap", h.long("zap")?.id)
    }

    @Test fun noHintsWhenTurnedOff() {
        val h = habits(prefs().apply { hints = false }); repeat(6) { assertNull(h.long("last")) }
        prefs().hints = true
    }

    @Test fun whoKnowsTheShortWayIsLeftAlone() {
        val h = habits(); h.long("last"); h.short("last"); repeat(6) { assertNull(h.long("last")) }
    }

    @Test fun aHintLeadsToItsHelpOnlyIfTheProfileHasIt() {
        val h = helper(); val last = HELPS.first { it.id == "last" }
        h.tell(last, has(films = true)); assertNull(h.now)
        h.tell(last, everything); assertEquals(Shown.Tip(last), h.now); assertTrue("it says nothing about the tour", h.inMenu)
        h.press(0); assertEquals("last", h.at)
        h.close(); h.tell(last, everything); h.press(1); assertNull(h.now); assertTrue(h.inMenu)
    }

    @Test fun theLongWayToAChannel() {
        val l = listOf("a", "b", "c", "d").map { item(it, Kind.LIVE) }; fun r(n: Int) = Route.Channel(l[n], l)
        assertNull(longWay(r(0), null, null)); assertEquals("zap", longWay(r(1), r(0), null))
        assertEquals("last", longWay(r(0), r(3), r(0))); assertNull(longWay(r(3), r(0), r(1))); assertNull("the same again", longWay(r(0), r(0), r(1)))
    }

    @Test fun theTextNamesOnlyWhatIsThere() {
        fun words(id: String, h: Has, synced: Boolean = false, touch: Boolean = false) = helper(touch = touch).apply { this.synced = { synced }; menu(h); show(HELPS.first { it.id == id }) }.words
        assertEquals(R.string.h_pin_films, words("pin", has(films = true))); assertEquals(R.string.h_pin_tv, words("pin", everything))
        assertEquals(R.string.h_remind_tv_alone, words("remind", everything)); assertEquals(R.string.h_remind_tv, words("remind", everything, synced = true))
        assertEquals(R.string.h_remind_ph, words("remind", everything, touch = true))
    }

    // What else happens meanwhile

    private fun walking(id: String) = helper().apply { menu(everything); show(HELPS.first { it.id == id }) }

    @Test fun whatOpensOnTopOfItStays() {
        nav.reset(Route.Main); val h = walking("sync"); h.visit(Route.Settings); h.moved(); assertNotNull(h.now)
        val film = Route.Film(item("f", Kind.MOVIE), 0); nav.push(film); h.moved()
        assertNull("it steps aside", h.now); assertEquals("and takes nothing back", film, nav.top.route); assertTrue("nobody said no", h.inMenu)
    }

    @Test fun aTryIsNotSomethingElse() {
        nav.reset(Route.Main); val h = walking("holdcard"); h.visit(Route.Main); nav.push(Route.Details(item("f", Kind.MOVIE))); h.moved(); assertNotNull(h.now)
        nav.push(Route.Film(item("f", Kind.MOVIE), 0)); h.moved(); assertNull(h.now)
    }

    @Test fun aGreetingDoesNotStayOverAFilm() {
        val p = prefs().apply { tips = "due" }; nav.reset(Route.Main); val h = helper(p); h.know(everything); h.greet(); h.moved(); assertEquals(Shown.Greet, h.now)
        nav.push(Route.Film(item("f", Kind.MOVIE), 0)); h.moved(); assertNull(h.now); assertTrue("it is still to come", h.greets)
    }

    @Test fun itsOwnWayBackIsNotSomethingElse() {
        nav.reset(Route.Main); val h = helper(); h.tour(everything); h.visit(Route.Settings); h.moved(); h.close(); h.moved(); assertEquals(Shown.Bye, h.now); assertEquals(Route.Main, nav.top.route)
    }

    @Test fun backInATopicLeadsToTheTopics() {
        nav.reset(Route.Main); val h = helper(); h.menu(everything); h.topic("live"); h.out(); assertEquals(Shown.Menu, h.now); h.out(); assertNull(h.now)
    }

    @Test fun nothingAboutAVoiceTheDeviceCannotHear() {
        val h = helper(); h.menu(everything); assertTrue(h.helps("find").any { it.id == "voice" }); h.without = setOf("voice"); assertFalse(h.helps("find").any { it.id == "voice" })
    }

    @Test fun theMenuIsNotBelowInEveryLayout() {
        val h = walking("menu"); assertEquals(R.string.h_menu_tv, h.words); h.below = { false }; assertEquals(R.string.h_menu_tv_any, h.words)
    }

    @Test fun itNeverPicksSomethingForAdults() = runBlocking {
        dao.insertCategories(listOf(Category(1, Kind.MOVIE, "x", "X", 0, adult = true), Category(1, Kind.MOVIE, "1", "All", 1)))
        dao.insertItems(listOf(item("x", Kind.MOVIE, "x"), item("ok", Kind.MOVIE)))
        assertEquals("ok", dao.firstOf(1, Kind.MOVIE)?.key); dao.saveProgress(Progress(1, Kind.MOVIE, "x", "x", 5000, 90_000, false, 10)); assertNull(dao.seenLast(1, Kind.MOVIE))
    }

    // The cross

    @Test fun theListsHaveACrossAboveTheFirstRow() {
        nav.reset(Route.Main); val h = helper(); h.menu(everything); clock += 1000
        h.key(press(android.view.KeyEvent.KEYCODE_DPAD_UP), false); h.key(press(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.ACTION_UP), false); assertEquals(CROSS, h.chosen)
        h.key(press(android.view.KeyEvent.KEYCODE_DPAD_UP), false); h.key(press(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.ACTION_UP), false); assertEquals("nothing above it", CROSS, h.chosen)
        h.key(press(android.view.KeyEvent.KEYCODE_DPAD_DOWN), false); h.key(press(android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.ACTION_UP), false); assertEquals(0, h.chosen)
        h.key(press(android.view.KeyEvent.KEYCODE_DPAD_UP), false); h.key(press(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.ACTION_UP), false); h.key(press(android.view.KeyEvent.KEYCODE_DPAD_CENTER), false)
        assertNull(h.now); assertTrue("closing a list is not a no", h.inMenu)
    }

    @Test fun theCrossClosesATopicAltogether() {
        nav.reset(Route.Main); val h = helper(); h.menu(everything); h.topic("live"); assertTrue(h.cross); h.press(CROSS); assertNull(h.now)
    }

    @Test fun onAPhoneEveryCardHasOneExceptTheGoodbye() {
        nav.reset(Route.Main); val h = helper(touch = true); h.tour(everything); assertTrue(h.cross); h.press(CROSS); assertEquals(Shown.Bye, h.now); assertFalse(h.cross)
        val tv = helper(); tv.tour(everything); assertFalse("it has a button to close", tv.cross)
    }

    // What cannot be shown is told all the same

    private fun Helper.goTo(id: String) { while ((now as Shown.Walk).help.id != id) next() }
    private val live = Route.Channel(item("c", Kind.LIVE), emptyList())

    @Test fun aPlayerThatFailsLeavesOutNoStep() {
        nav.reset(Route.Main); val h = helper(); h.tour(everything); h.goTo("zap"); h.visit(live); h.moved(); assertTrue(h.waiting)
        h.failed(h.place); h.moved()
        assertEquals("zap", h.at); assertTrue(h.plain); assertTrue(h.ready); assertFalse("there is nothing to try it on", h.waiting)
        assertEquals("the failed player is gone", Route.Main, nav.top.route)
        h.next(); assertEquals("record", h.at); assertTrue("it is not tried again", h.plain)
        h.goTo("station"); assertFalse("another screen may well work", h.plain)
    }

    @Test fun aPlayerOnItsWayOutFailsNothing() {
        nav.reset(Route.Main); val h = helper(); h.tour(everything); h.goTo("zap"); h.visit(live); val old = h.place
        h.goTo("look"); h.visit(Route.Settings); h.failed(old); assertFalse(h.plain); assertEquals(Route.Settings, nav.top.route)
    }

    @Test fun aScreenThatClosesItselfDoesNotEndTheHelp() {
        nav.reset(Route.Main); val h = helper(); h.menu(everything); h.show(HELPS.first { it.id == "multi" }); h.visit(live); h.moved()
        nav.pop(); h.moved(); assertEquals("multi", h.at); assertTrue(h.plain)
        h.next(); assertEquals("multibig", h.at); assertFalse("closing is not failing", h.plain)
    }

    @Test fun aNewTourTriesEverythingAgain() {
        nav.reset(Route.Main); val h = helper(); h.tour(everything); h.goTo("zap"); h.visit(live); h.failed(h.place); h.close(); h.close()
        h.tour(everything); h.goTo("zap"); assertFalse(h.plain)
    }

    // Back to the step before

    @Test fun eachStepLeadsBackToTheOneBefore() {
        val h = helper(); h.tour(everything); assertEquals(listOf("next", "close"), h.buttons)
        h.next(); assertEquals(listOf("next", "prev", "close"), h.buttons); assertEquals(0, h.chosen)
        h.next(); h.press(1); assertEquals(1, (h.now as Shown.Walk).at); assertEquals("once more goes on back", 1, h.chosen)
        h.press(1); assertEquals(0, (h.now as Shown.Walk).at); assertEquals(0, h.chosen)
        h.next(); h.press(2); assertEquals(Shown.Bye, h.now)
    }

    @Test fun aRemoteReachesEveryButton() {
        val h = helper(); h.menu(everything); h.show(HELPS.first { it.id == "sync" }); assertEquals(3, h.buttons.size)
        fun go(k: Int) { h.key(press(k), false); h.key(press(k, android.view.KeyEvent.ACTION_UP), false) }
        val right = android.view.KeyEvent.KEYCODE_DPAD_RIGHT; val left = android.view.KeyEvent.KEYCODE_DPAD_LEFT
        go(right); assertEquals(1, h.chosen); go(right); assertEquals(2, h.chosen); go(right); assertEquals(2, h.chosen); go(left); assertEquals(1, h.chosen)
        go(android.view.KeyEvent.KEYCODE_DPAD_UP); assertEquals(0, h.chosen); go(android.view.KeyEvent.KEYCODE_DPAD_DOWN); assertEquals(1, h.chosen)
    }
}
