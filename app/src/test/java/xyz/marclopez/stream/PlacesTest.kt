package xyz.marclopez.stream

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.*
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.*
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PlacesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: Db
    private lateinit var repo: Repository
    private var now = 1_800_000_000_000L
    /** What is in each place, by its host. */
    private val disks = HashMap<String, List<String>>()
    private var broken: Map<String, Map<String, Problem>> = emptyMap()
    private var during: suspend () -> Unit = {}

    private fun repo(dao: CatalogDao) = Repository(dao, okhttp3.OkHttpClient(), PlainSecrets(), Files.createTempDirectory("f").toFile(), stores = { _, _, p ->
        val inner = MapStore(disks.getValue(p.host), broken = broken[p.host].orEmpty())
        object : Store by inner { override suspend fun list(path: String): List<Entry> { during(); return inner.list(path) } }
    }) { now }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, Db::class.java).allowMainThreadQueries().build()
        repo = repo(db.dao())
        disks["a"] = listOf("Action/Film A (2019).mkv", "Film B.mkv", "Shows/Show 1/Season 1/S01E01.mkv", "Shows/Show 1/Season 1/S01E02.mkv")
        disks["b"] = listOf("Action/Film C.mkv")
    }
    @After fun tearDown() = db.close()

    private suspend fun add(host: String) = repo.addPlace(PlaceType.SMB, Place("Disk $host", host = host, user = "ann", pass = "s3cret-$host"), "My files")
    private suspend fun p() = repo.profiles().first().single { it.login == Login.FILES }
    private suspend fun look() { now += 2 * 3_600_000; repo.refresh(p().id) }
    private suspend fun films() = db.dao().everything(p().id, Kind.MOVIE).map { it.title }.sorted()

    @Test fun severalPlacesAreOneProfile() = runBlocking {
        add("a"); add("b"); look()
        assertEquals(1, repo.profiles().first().size)
        assertEquals(listOf("Film A", "Film B", "Film C"), films())
        assertEquals(listOf("Disk a", "Action"), db.dao().categoriesOnce(p().id, Kind.MOVIE).map { it.name })
        val show = db.dao().everything(p().id, Kind.SERIES).single()
        assertEquals(2, db.dao().episodes(p().id, show.key).size)
        assertEquals(listOf("Film C"), repo.search(p().id, "film c").movies.map { it.title })
        assertEquals(setOf("Action", "Disk a", "Shows"), repo.corners(p()).map { it.category.name }.toSet())
    }

    @Test fun changingAPlaceLeavesItWhereItWas() = runBlocking {
        val a = add("a"); val b = add("b")
        repo.changePlace(a) { it.copy(name = "New") }; repo.sharePlace(a, true, false)
        assertEquals(listOf(a, b), db.dao().places(p().id).map { it.id })
    }

    @Test fun itLooksAgainAfterAnHour() = runBlocking {
        add("a"); look(); disks["a"] = listOf("New.mkv")
        now += 30 * 60_000; repo.refresh(p().id); assertEquals(listOf("Film A", "Film B"), films())
        now += 31 * 60_000; repo.refresh(p().id); assertEquals(listOf("New"), films())
    }

    @Test fun unreachablePlaceKeepsItsFilms() = runBlocking {
        val a = add("a"); add("b"); look()
        disks["b"] = listOf("Film D.mkv"); disks["a"] = listOf("Action/Film A (2019).mkv", "Shows/x.mkv")
        broken = mapOf("a" to mapOf("Shows" to Problem.UNREACHABLE)) // halfway through
        look()
        assertEquals(listOf("Film A", "Film B", "Film D"), films())
        val show = db.dao().everything(p().id, Kind.SERIES).single()
        assertEquals(2, db.dao().episodes(p().id, show.key).size)
        assertEquals(mapOf(a to Problem.UNREACHABLE), repo.trouble.value)
        assertTrue("the other place could be read", repo.refresh.value.problems.isEmpty())
        broken = emptyMap(); look()
        assertEquals(listOf("Film A", "Film D", "x"), films()); assertTrue(repo.trouble.value.isEmpty())
        broken = mapOf("a" to mapOf("" to Problem.UNREACHABLE), "b" to mapOf("" to Problem.UNREACHABLE)); look()
        assertEquals(Problem.UNREACHABLE, repo.refresh.value.problems[Kind.MOVIE]); assertEquals(3, films().size)
    }

    @Test fun lastFilmDeletedLeavesAnEmptyShelf() = runBlocking {
        add("a"); look(); disks["a"] = emptyList(); look()
        assertEquals(emptyList<String>(), films()); assertTrue(repo.refresh.value.problems.isEmpty())
        assertTrue(db.dao().everything(p().id, Kind.SERIES).isEmpty())
    }

    @Test fun progressFavouritesAndLocksSurviveARescan() = runBlocking {
        add("a"); look(); val id = p().id
        val a = db.dao().everything(id, Kind.MOVIE).first { it.title == "Film A" }
        repo.toggleFavourite(id, Kind.MOVIE, a.key); repo.saveProgress(id, Kind.MOVIE, a.key, a.key, 500, 1000)
        db.dao().saveGate(Gate(pin = "x", shut = true)); db.dao().lock(Lock(id, Kind.MOVIE, true, a.categoryId, true, "", null))
        disks["a"] = disks["a"]!! + "Action/Film Z.mkv"; look()
        assertEquals("the category stays locked, with what is new in it", listOf("Film B"), films())
        assertTrue(db.dao().favourites(id, Kind.MOVIE).first().isEmpty())
        db.dao().openGate()
        assertEquals(listOf("Film A"), db.dao().favourites(id, Kind.MOVIE).first().map { it.title })
        assertEquals(500L, db.dao().progress(id, Kind.MOVIE, a.key)!!.positionMs)
    }

    @Test fun removingAPlaceRemovesEverythingAboutIt() = runBlocking {
        val a = add("a"); add("b"); look(); val id = p().id
        for (i in db.dao().everything(id, Kind.MOVIE)) { repo.toggleFavourite(id, Kind.MOVIE, i.key); repo.saveProgress(id, Kind.MOVIE, i.key, i.key, 500, 1000) }
        val show = db.dao().everything(id, Kind.SERIES).single().key; repo.setLead(id, show, 60)
        repo.removePlace(a)
        assertTrue(db.dao().leadRows(id).isEmpty())
        assertEquals(listOf("Film C"), films()); assertTrue(db.dao().everything(id, Kind.SERIES).isEmpty())
        assertEquals(1, db.dao().favouriteRows(id).size); assertEquals(1, db.dao().progressRows(id).size)
        assertTrue(db.dao().changes(id).none { a in it.key })
        assertNull(db.dao().place(a)); assertEquals(1, db.dao().places(id).size)
        assertTrue(db.dao().episodesIn(id, a).isEmpty()); assertEquals(listOf("Action"), db.dao().categoriesOnce(id, Kind.MOVIE).map { it.name })
    }

    @Test fun cancelledScanChangesNothing() = runBlocking {
        add("a"); look(); disks["a"] = listOf("Other.mkv", "x/Other 2.mkv")
        val reached = CompletableDeferred<Unit>()
        during = { reached.complete(Unit); awaitCancellation() }
        val job = launch { look() }
        reached.await(); job.cancelAndJoin(); during = {}
        assertEquals(listOf("Film A", "Film B"), films())
        assertTrue("not busy for ever", repo.refresh.value.busy.isEmpty())
    }

    @Test fun aHiddenPlaceIsNotRead() = runBlocking {
        add("a"); val b = add("b"); db.dao().savePlace(db.dao().place(b)!!.copy(hidden = true)); look()
        assertEquals(listOf("Film A", "Film B"), films())
    }

    @Test fun loginIsSealed() = runBlocking {
        val name = "sealed.db"
        val d = Db.open(context, PlainSecrets(), name)
        val r = repo(d.dao()); val id = r.addPlace(PlaceType.SMB, Place("Disk", host = "a", user = "ann-the-user", pass = "s3cret-word"), "My files")
        val row = d.dao().place(id)!!
        assertEquals("s3cret-word", r.place(row).pass)
        assertFalse(r.place(row).toString().contains("s3cret")); assertFalse(row.toString().contains("s3cret"))
        d.close()
        val dir = context.getDatabasePath(name).parentFile!!
        for (f in dir.listFiles()!!) for (word in listOf("s3cret-word", "ann-the-user")) assertFalse(f.name, String(f.readBytes(), Charsets.ISO_8859_1).contains(word))
    }

    @Test fun migratesFromThePublishedVersion() = runBlocking {
        val name = "old8.db"
        val schema = Json.parseToJsonElement(File("schemas/xyz.marclopez.stream.catalog.Db/8.json").readText()).jsonObject["database"]!!.jsonObject
        val old = FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(8) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                for (e in schema["entities"]!!.jsonArray.map { it.jsonObject }) {
                    val table = e["tableName"]!!.jsonPrimitive.content
                    db.execSQL(e["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                    e["indices"]?.jsonArray?.forEach { db.execSQL(it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
                    e["contentSyncTriggers"]?.jsonArray?.forEach { db.execSQL(it.jsonPrimitive.content) }
                }
                schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }).build())
        old.writableDatabase.execSQL("INSERT INTO HiddenChannel VALUES (1, 'kept')"); old.close()
        val d = Db.open(context, PlainSecrets(), name)
        assertEquals(listOf("kept"), d.dao().hiddenRows(1).map { it.key }); assertTrue(d.dao().places(1).isEmpty()); assertTrue(d.dao().reminderRows(1).isEmpty()); d.close()
    }
}
