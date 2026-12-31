package xyz.marclopez.stream

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.ui.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LockTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: Db
    private val dao get() = db.dao()
    private var up = 1_000_000L
    private fun locks(secrets: Secrets = PlainSecrets()) = Locks(dao, secrets) { up }

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, Db::class.java).allowMainThreadQueries().build()
        dao.insertCategories(categories())
        dao.insertItems(listOf(item("a", "1"), item("b", "1", adult = true), item("x", "2"), item("y", "2", adult = true)))
    }
    @After fun tearDown() = db.close()

    private fun categories() = listOf(Category(1, Kind.MOVIE, "1", "Action", 0), Category(1, Kind.MOVIE, "2", "XXX", 1, hidden = true, adult = true))
    private fun item(key: String, category: String, adult: Boolean = false, profile: Long = 1) =
        Item(profileId = profile, kind = Kind.MOVIE, key = key, title = key, rawTitle = key, searchText = key, categoryId = category, position = 0, adult = adult)
    private suspend fun shut() = listOf("a", "b", "x", "y").filter { dao.isShut(1, Kind.MOVIE, it) }

    @Test fun withoutAPinNothingIsShut() = runBlocking {
        dao.lock(Lock(1, Kind.MOVIE, false, "a", true))
        assertEquals(emptyList<String>(), shut())
        assertTrue("but the lock is remembered", dao.isMarked(1, Kind.MOVIE, "a"))
    }

    @Test fun adultTitlesAndCategoriesAreLockedFromTheStart() = runBlocking {
        val l = locks(); l.set("1234"); l.shut()
        assertEquals(listOf("b", "x", "y"), shut())
        assertEquals(listOf("2"), dao.shutCategories(1).first().map { it.remoteId })
        assertEquals(Tried.Right, l.open("1234")); assertEquals(emptyList<String>(), shut())
        l.shut(); assertEquals(listOf("b", "x", "y"), shut())
    }

    @Test fun anAdultCategoryUnlockedOnPurposeOpensWhatIsInIt() = runBlocking {
        val l = locks(); l.set("1234"); l.shut()
        dao.lock(Lock(1, Kind.MOVIE, true, "2", false)); assertEquals(listOf("b"), shut())
        dao.lock(Lock(1, Kind.MOVIE, false, "x", true)); assertEquals("one title of it locked again", listOf("b", "x"), shut())
    }

    @Test fun aLockedCategoryHoldsEvenForATitleUnlockedByItself() = runBlocking {
        val l = locks(); l.set("1234"); l.shut()
        dao.lock(Lock(1, Kind.MOVIE, true, "1", true)); dao.lock(Lock(1, Kind.MOVIE, false, "a", false))
        assertTrue(dao.isShut(1, Kind.MOVIE, "a"))
    }

    @Test fun locksSurviveARefreshAndGoWithTheirProfile() = runBlocking {
        val l = locks(); l.set("1234"); l.shut()
        dao.lock(Lock(1, Kind.MOVIE, true, "1", true))
        dao.insertItems(listOf(item("a", "1", profile = -1))); dao.publish(1, Kind.MOVIE, categories(), false, 5)
        assertTrue(dao.isShut(1, Kind.MOVIE, "a"))
        dao.deleteProfile(1); assertEquals(emptyList<Lock>(), dao.lockRows(1).first())
    }

    @Test fun thePinIsNotStored() = runBlocking {
        val secrets = PlainSecrets(); locks(secrets).set("7391")
        val stored = dao.gate()!!.pin
        assertFalse("7391" in stored); assertFalse(secrets.show(stored).split(':').any { it == "7391" })
        locks(secrets).set("7391"); assertNotEquals("salted", stored, dao.gate()!!.pin)
    }

    @Test fun wrongTriesHaveToWait() = runBlocking {
        val l = locks(); l.set("1234"); l.shut()
        for (left in 4 downTo 1) assertEquals(Tried.Wrong(left), l.open("0000"))
        assertEquals(Tried.Wait(30_000), l.open("0000"))
        up += 10_000; assertEquals("the right one waits too", Tried.Wait(20_000), l.open("1234"))
        up += 20_000; assertEquals(Tried.Wait(60_000), l.open("0000"))
        assertEquals("a restart begins the wait again", Tried.Wait(60_000), locks().also { up += 1 }.let { up -= 1; it.open("1234") })
        repeat(8) { up += 15 * 60_000; l.open("0000") }
        assertEquals("never longer", Tried.Wait(15 * 60_000), l.open("1234"))
        up += 15 * 60_000; assertEquals(Tried.Right, l.open("1234")); l.shut()
        assertEquals("starts over", Tried.Wrong(4), l.open("0000"))
    }

    @Test fun onlySomeoneWithThePinChangesOrRemovesIt() = runBlocking {
        val l = locks(); l.set("1234"); l.shut()
        assertFalse(l.set("9999")); assertFalse(l.remove()); assertEquals(Tried.Right, l.open("1234"))
        assertTrue(l.set("9999")); l.shut()
        assertEquals(Tried.Wrong(4), l.open("1234")); assertEquals(Tried.Right, l.open("9999"))
        dao.lock(Lock(1, Kind.MOVIE, false, "a", true))
        assertTrue(l.remove()); assertNull(l.state.first()); assertEquals(1, dao.lockRows(1).first().size)
        assertFalse("four digits only", l.set("12a4")); assertFalse(l.set("123"))
    }

    @Test fun aLostKeyKeepsItShut() = runBlocking {
        val l = locks(); l.set("1234"); l.shut()
        val other = object : Secrets by PlainSecrets() { override fun show(text: String) = "" }
        assertEquals(Tried.Wrong(4), locks(other).open("1234")); assertTrue(dao.gate()!!.shut)
    }

    @Test fun openingTheAppShutsItAndOldDataComesAlong() = runBlocking {
        val name = "old.db"; context.deleteDatabase(name)
        val schema = Json.parseToJsonElement(File("schemas/xyz.marclopez.stream.catalog.Db/7.json").readText()).jsonObject["database"]!!.jsonObject
        val old = FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(7) {
            override fun onCreate(db: SupportSQLiteDatabase) = schema["entities"]!!.jsonArray.forEach { e ->
                val table = e.jsonObject["tableName"]!!.jsonPrimitive.content
                fun run(o: JsonObject) = db.execSQL(o["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                run(e.jsonObject); e.jsonObject["indices"]?.jsonArray?.forEach { run(it.jsonObject) }
                e.jsonObject["contentSyncTriggers"]?.jsonArray?.forEach { db.execSQL(it.jsonPrimitive.content) }
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }).build())
        old.writableDatabase.execSQL("INSERT INTO HiddenChannel VALUES (1, 'kept')"); old.close()
        fun open() = Db.open(context, PlainSecrets(), name)
        var d = open()
        assertEquals(listOf("kept"), d.dao().hiddenRows(1).map { it.key }); assertNull(d.dao().gate())
        Locks(d.dao(), PlainSecrets()) { up }.set("1234"); assertFalse(d.dao().gate()!!.shut); d.close()
        d = open(); assertTrue("shut before anything is read", d.dao().gate()!!.shut); d.close()
    }

    /** What each list in the app shows, for films and for channels. "ok" is free, the others are locked in one of the three ways. */
    private suspend fun lists(k: Kind): Map<String, Set<String>> {
        val repo = Repository(dao, okhttp3.OkHttpClient(), PlainSecrets(), context.cacheDir) { 100_000L }
        val p = Profile(1, "P", Login.XTREAM, "http://localhost", "")
        val from = dao.item(1, k, "ok")!!.copy(key = "other", title = "Other night")
        val related = repo.related(1, from, Detail(1, k, "other", null, "Some Actor", null, null, 0, null, null, null, null, 0)).toMap()
        fun Collection<Item>.keys() = map { it.key }.toSet()
        return buildMap {
            put("page", repo.page(1, k, null, Sort.TITLE, 0, 50).keys())
            put("year", repo.ofTheYear(1, k, 2020, 50).keys())
            put("everything", dao.everything(1, k).keys())
            put("recent", dao.recent(1, k, 50).keys())
            put("rows", listOf("1", "2", "3").flatMap { dao.row(1, k, it, 50) }.keys())
            put("search", repo.search(1, "night").let { if (k == Kind.LIVE) it.channels else it.movies }.keys())
            put("favourites", dao.favourites(1, k).first().keys())
            put("lists", dao.listed(1).first().map { it.item }.filter { it.kind == k }.keys())
            put("same people", dao.samePeople(1, k, "other", "Some Actor", "-", "-", "-").keys())
            put("related", related.values.flatten().keys())
            if (k == Kind.LIVE) {
                put("channels", listOf("1", "2", "3").flatMap { dao.channels(1, it) }.keys())
                put("recent channels", dao.recentChannels(1).first().map { it.group }.toSet())
                put("most watched", dao.mostWatched(1).first().keys())
                put("on air", repo.onAir(p).map { it.channel.key }.toSet())
                put("search on air", repo.searchGuide(p, "bulletin").map { it.channel.key }.toSet())
            } else put("continuing", dao.continuing(1).first().map { it.group }.toSet())
        }
    }

    private suspend fun fill() {
        db.clearAllTables()
        val list = dao.addList(MyList(profileId = 1, name = "Mine", createdAt = 0))
        for (k in listOf(Kind.MOVIE, Kind.LIVE)) {
            dao.insertCategories(listOf(Category(1, k, "1", "Free", 0), Category(1, k, "2", "XXX", 1, adult = true), Category(1, k, "3", "Horror", 2)))
            for ((key, c) in listOf("ok" to "1", "title" to "1", "adult" to "2", "horror" to "3")) {
                dao.insertItems(listOf(item(key, c).copy(kind = k, title = "Night $key", searchText = "night $key", year = 2020, added = if (key == "ok") 0 else 9, epgId = key)))
                dao.addFavourite(Favourite(1, k, key, 0)); dao.addListed(Listed(list, k, key, 0))
                dao.saveProgress(Progress(1, k, key, key, 10, 100, false, 5)); dao.saveWatched(Watched(1, key, 5, 0))
                dao.saveDetail(Detail(1, k, key, null, "Some Actor", null, null, 0, null, null, null, null, 0))
                dao.insertProgrammes(listOf(Programme(1, key, 0, 200_000, "Bulletin $key", null)))
            }
            dao.lock(Lock(1, k, false, "title", true)); dao.lock(Lock(1, k, true, "3", true))
        }
    }

    @Test fun nothingLockedShowsUpInAnyList() = runBlocking {
        fill()
        for (k in listOf(Kind.MOVIE, Kind.LIVE)) {
            val before = lists(k)
            for ((name, keys) in before) assertTrue("$k $name shows locked ones without a PIN: $keys", "ok" in keys && "title" in keys)
            val l = locks(); l.set("1234"); assertEquals("open", before, lists(k))
            l.shut(); for ((name, keys) in lists(k)) assertEquals("$k $name", setOf("ok"), keys)
            assertEquals(1, dao.recent(1, k, 1).size); assertEquals("ok", dao.row(1, k, "1", 1).single().key)
            l.open("1234"); assertEquals("open again", before, lists(k)); l.remove()
        }
    }

    @Test fun theHomeScreenOfTheTvNeverShowsThem() = runBlocking {
        fill(); val repo = Repository(dao, okhttp3.OkHttpClient(), PlainSecrets(), context.cacheDir)
        suspend fun shelf() = repo.shelf(dao.continuing(1).first(), dao.recentChannels(1).first()).map { it.key }.toSet()
        assertEquals("as before without a PIN", setOf("ok", "title", "horror"), shelf())
        locks().set("1234"); assertEquals("not even while open", setOf("ok"), shelf())
        assertFalse(repo.mayShow(dao.item(1, Kind.MOVIE, "horror")!!)); assertTrue(repo.mayShow(dao.item(1, Kind.MOVIE, "ok")!!))
    }

    @Test fun hiddenChannelsThatAreLockedAreNotNamed() = runBlocking {
        fill(); for (k in listOf("ok", "title", "horror")) dao.hideChannel(HiddenChannel(1, k))
        val l = locks(); l.set("1234"); l.shut()
        assertEquals(listOf("ok"), dao.hiddenChannels(1).first().map { it.key })
    }

    @Test fun everyScreenOfSomethingLockedAsksFirst() = runBlocking {
        fill()
        val film = dao.item(1, Kind.MOVIE, "title")!!; val channel = dao.item(1, Kind.LIVE, "horror")!!; val free = dao.item(1, Kind.LIVE, "ok")!!
        val episode = Episode(1, "title", "e", 1, 1, "One", null, null, 0, null, null)
        val programme = Programme(1, "horror", 0, 1, "x", null)
        val shut = listOf(
            Route.Details(film), Route.Film(film, 0), Route.Show(film, episode, 0), Route.Lists(film), Route.Naming(item = film),
            Route.Channel(channel, listOf(free, channel)), Route.Past(channel, programme), Route.CatchUp(channel), Route.Station(channel), Route.Multi(listOf(free, channel).map { Pick(it) }),
            Route.All(Kind.MOVIE, dao.categoriesOnce(1, Kind.MOVIE).first { it.remoteId == "3" }), Route.Guide("3"), Route.Categories(Kind.LIVE), Route.Locked, dao.resume(film, 0), dao.resume(channel, 0),
        )
        val open = listOf(Route.Main, Route.Settings, Route.Now, Route.Guide(null), Route.Guide("1"), Route.All(Kind.MOVIE, null), Route.Channel(free, listOf(free)), Route.Lists())
        for (r in shut + open) assertFalse("$r without a PIN", dao.asks(r, 1))
        val l = locks(); l.set("1234"); for (r in shut) assertFalse("$r while open", dao.asks(r, 1))
        l.shut(); for (r in shut) assertTrue("$r", dao.asks(r, 1)); for (r in open) assertFalse("$r", dao.asks(r, 1))
    }

    @Test fun theListOfLocksNamesWhatIsLocked() = runBlocking {
        fill(); assertFalse(dao.isLocked(1, Kind.MOVIE, "title").first())
        locks().set("1234")
        assertEquals(listOf("LIVE 2", "LIVE 3", "MOVIE 2", "MOVIE 3"), dao.markedCategories(1).first().map { "${it.kind} ${it.remoteId}" })
        assertEquals(listOf("title", "title"), dao.lockedTitles(1).first().map { it.key }); assertTrue(dao.isLocked(1, Kind.MOVIE, "title").first())
        dao.lock(Lock(1, Kind.LIVE, true, "2", false)); assertFalse(dao.isCategoryMarked(1, Kind.LIVE, "2")); assertTrue(dao.isCategoryMarked(1, Kind.LIVE, "3"))
    }

    @Test fun everyCopyOfATitleIsLockedAndOpenedTogether() = runBlocking {
        fun copy(key: String, name: String, year: Int?) = item(key, "1").copy(searchText = name, year = year)
        dao.insertItems(listOf(copy("s1", "spring", 2019), copy("s2", "spring", 2019), copy("s3", "spring", null), copy("s4", "spring", 1998), copy("s5", "spring breakers", 2019)))
        suspend fun shut() = listOf("s1", "s2", "s3", "s4", "s5").filter { dao.isShut(1, Kind.MOVIE, it) }
        val l = locks(); l.set("1234"); dao.lockTitle(dao.item(1, Kind.MOVIE, "s1")!!, true); l.shut()
        assertEquals("not another film of that name", listOf("s1", "s2", "s3"), shut())
        assertEquals("named once", 1, dao.lockedTitles(1).first().size)
        dao.lockTitle(dao.item(1, Kind.MOVIE, "s2")!!, true); assertEquals("opens the copy that was locked", listOf("s2"), dao.lockedTitles(1).first().map { it.key })
        dao.lockTitle(dao.item(1, Kind.MOVIE, "s1")!!, true); assertEquals("opens the copy that was locked", listOf("s1"), dao.lockedTitles(1).first().map { it.key })
        dao.insertItems(listOf(copy("s1", "spring", 2019).copy(profileId = -1, key = "new"))); dao.publish(1, Kind.MOVIE, categories(), false, 5)
        assertTrue("replaced by the provider", dao.isShut(1, Kind.MOVIE, "new")); assertEquals(listOf("new"), dao.lockedTitles(1).first().map { it.key })
        dao.lockTitle(dao.item(1, Kind.MOVIE, "new")!!, false); assertFalse(dao.isShut(1, Kind.MOVIE, "new")); assertEquals(0, dao.lockedTitles(1).first().size)
    }
}
