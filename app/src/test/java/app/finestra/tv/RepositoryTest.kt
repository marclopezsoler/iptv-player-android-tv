package app.finestra.tv

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.finestra.tv.catalog.*
import app.finestra.tv.source.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

class PlainSecrets : Secrets {
    override fun seal(c: Credentials) = Json.encodeToString(Credentials.serializer(), c)
    override fun open(s: String) = Json.decodeFromString(Credentials.serializer(), s)
}

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class RepositoryTest {
    private lateinit var db: Db
    private lateinit var repo: Repository
    private val server = MockWebServer()
    private val answers = HashMap<String, () -> MockResponse>()
    private val asked = mutableListOf<okhttp3.HttpUrl>()
    private var now = 1_800_000_000_000L

    private fun answer(action: String, body: String) { answers[action] = { MockResponse().setBody(body) } }

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                synchronized(asked) { asked += url }
                val key = if (url.encodedPath.endsWith("player_api.php")) url.queryParameter("action") ?: "login" else url.encodedPath
                return answers[key]?.invoke() ?: MockResponse().setBody("[]")
            }
        }
        server.start()
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Db::class.java).allowMainThreadQueries().build()
        repo = Repository(db.dao(), OkHttpClient(), PlainSecrets(), Files.createTempDirectory("f").toFile()) { now }
        answer("login", """{"user_info":{"auth":1,"status":"Active","exp_date":"1900000000","max_connections":"1"},"server_info":{"timezone":"Europe/Madrid"}}""")
        answer("get_vod_categories", """[{"category_id":"1","category_name":"Acción"},{"category_id":2,"category_name":"XXX"}]""")
        answer("get_vod_streams", """[
            {"stream_id":10,"name":"Sed de venganza (2010)_1080p_x264","category_id":"1","added":"100","rating":"6.1","container_extension":"mkv"},
            {"stream_id":"11","name":"Venganza: Conexión Estambul (2012)","category_id":1,"added":200,"rating":null,"unknown":{"a":[1]}},
            {"stream_id":12,"name":"Venganza prohibida","category_id":"2","added":"300"},
            {"stream_id":13,"name":"Marcada venganza","category_id":"1","added":"400","is_adult":"1"}]""")
    }
    @After fun tearDown() { db.close(); server.shutdown() }

    private suspend fun xtream(user: String = "ann", pass: String = "pw") =
        repo.addXtream("Casa", server.url("/").toString(), user, pass).also { repo.refresh(it.id) }

    @Test fun homeScreenListsWhatWasWatchedButNothingAdult() = runBlocking {
        answer("get_live_categories", """[{"category_id":"5","category_name":"News"},{"category_id":"6","category_name":"XXX"}]""")
        answer("get_live_streams", """[{"stream_id":50,"name":"News 24","category_id":"5"},{"stream_id":60,"name":"Late","category_id":"6"}]""")
        val p = xtream()
        for (film in listOf("10", "12", "13")) { now += 1000; repo.saveProgress(p.id, Kind.MOVIE, film, film, 500, 1000) }
        for (channel in listOf("50", "60")) { now += 1000; repo.sawChannel(p.id, channel) }
        suspend fun shelf() = repo.shelf(repo.dao.continuing(p.id).first(), repo.dao.recentChannels(p.id).first()).map { it.kind to it.key }
        assertEquals(listOf(Kind.MOVIE to "10", Kind.LIVE to "50"), shelf())
        assertTrue("channels stay out of the app's own film row", repo.dao.continuing(p.id).first().none { it.kind == Kind.LIVE })
        repo.dao.hide(p.id, Kind.LIVE, "5", true)
        assertEquals(listOf(Kind.MOVIE to "10"), shelf())
    }

    @Test fun homeScreenCardSurvivesBeingSavedAsText() {
        val link = ShelfLink(3, Kind.SERIES, "a b/ç;=&")
        val text = link.intent(ApplicationProvider.getApplicationContext()).toUri(android.content.Intent.URI_INTENT_SCHEME)
        assertEquals(link, ShelfLink.from(android.content.Intent.parseUri(text, android.content.Intent.URI_INTENT_SCHEME)))
    }

    @Test fun loginProblems() = runBlocking {
        fun problem(body: String): Problem {
            answer("login", body)
            return assertThrows(SourceException::class.java) { runBlocking { xtream() } }.problem
        }
        assertEquals(Problem.REJECTED, problem("""{"user_info":{"auth":0}}"""))
        assertEquals(Problem.EXPIRED, problem("""{"user_info":{"auth":1,"status":"Expired"}}"""))
        assertEquals(Problem.BAD_DATA, problem("<html>"))
        answers["login"] = { MockResponse().setResponseCode(403) }
        assertEquals(Problem.REJECTED, assertThrows(SourceException::class.java) { runBlocking { xtream() } }.problem)
    }

    @Test fun oddPasswordsAreEncoded() = runBlocking {
        val p = xtream("a b", "p&w/#1")
        assertEquals("p&w/#1", asked.first().queryParameter("password"))
        val item = db.dao().item(p.id, Kind.MOVIE, "10")!!
        assertTrue(repo.playMovie(p, item).urls.single().first.endsWith("/movie/a%20b/p%26w%2F%231/10.mkv"))
    }

    @Test fun catalogueHidesAdultAndCleansTitles() = runBlocking {
        val p = xtream()
        val recent = db.dao().recent(p.id, Kind.MOVIE, 10)
        assertEquals(listOf("Venganza: Conexión Estambul", "Sed de venganza"), recent.map { it.title })
        assertEquals("1080p", recent[1].quality)
        assertEquals(listOf("10", "11"), repo.page(p.id, Kind.MOVIE, null, Sort.TITLE, 0, 10).map { it.key })
        db.dao().hide(p.id, Kind.MOVIE, "2", false)
        assertEquals("12", db.dao().recent(p.id, Kind.MOVIE, 1).single().key)
    }

    @Test fun search() = runBlocking {
        val p = xtream()
        assertEquals(listOf("11", "10"), repo.search(p.id, "VENG").movies.map { it.key })
        assertEquals(listOf("11"), repo.search(p.id, "conexion est").movies.map { it.key })
        assertTrue(repo.search(p.id, "\" OR *").isEmpty)
        assertTrue(repo.search(p.id, "enganza").isEmpty)
    }

    @Test fun brokenRefreshKeepsOldCatalogue() = runBlocking {
        val p = xtream()
        val full = """[{"stream_id":99,"name":"Nova","category_id":"1"},{"stream_id":98,"name":"Altra","category_id":"1"}]"""
        answer("get_vod_streams", full.dropLast(20))
        repo.refresh(p.id, force = true)
        assertNotNull(repo.refresh.value.problems[Kind.MOVIE])
        assertNotNull(db.dao().item(p.id, Kind.MOVIE, "10")); assertNull(db.dao().item(p.id, Kind.MOVIE, "99"))
        answer("get_vod_streams", "{}")
        repo.refresh(p.id, force = true)
        assertEquals(Problem.EMPTY, repo.refresh.value.problems[Kind.MOVIE])
        answers["get_vod_streams"] = { MockResponse().setBody(full).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) }
        repo.refresh(p.id, force = true)
        assertEquals(Problem.UNREACHABLE, repo.refresh.value.problems[Kind.MOVIE])
        assertNotNull(db.dao().item(p.id, Kind.MOVIE, "10"))
        answer("get_vod_streams", full)
        repo.refresh(p.id, force = true)
        assertNull(repo.refresh.value.problems[Kind.MOVIE])
        assertNull(db.dao().item(p.id, Kind.MOVIE, "10")); assertEquals(2, db.dao().count(p.id, Kind.MOVIE))
        assertEquals("99", repo.search(p.id, "nova").movies.single().key)
        assertTrue(repo.search(p.id, "sed").isEmpty)
    }

    @Test fun choicesSurviveRefresh() = runBlocking {
        val p = xtream()
        repo.toggleFavourite(p.id, Kind.MOVIE, "10")
        db.dao().hide(p.id, Kind.MOVIE, "2", false)
        repo.reorder(db.dao().categoriesOnce(p.id, Kind.MOVIE).reversed())
        repo.refresh(p.id, force = true)
        assertEquals(listOf("2", "1"), db.dao().categoriesOnce(p.id, Kind.MOVIE).map { it.remoteId })
        assertTrue(db.dao().categoriesOnce(p.id, Kind.MOVIE).none { it.hidden })
        assertEquals("10", db.dao().favourites(p.id, Kind.MOVIE).first().single().key)
    }

    @Test fun refreshOnlyWhenDue() = runBlocking {
        val p = xtream()
        fun lists() = asked.count { it.queryParameter("action") == "get_vod_streams" }
        repo.refresh(p.id); assertEquals(1, lists())
        now += 13 * 3_600_000L
        repo.refresh(p.id); assertEquals(2, lists())
        assertEquals(1, asked.count { it.queryParameter("action") == "get_live_streams" })
    }

    @Test fun progressRules() = runBlocking {
        val dao = db.dao()
        fun ep(n: Int) = Episode(1, "s", "e$n", 1, n, "", null, null, 100, "mkv", null)
        repo.saveProgress(1, Kind.MOVIE, "m", "m", 1_000, 100_000)
        assertNull(dao.progress(1, Kind.MOVIE, "m"))
        repo.saveProgress(1, Kind.MOVIE, "m", "m", 50_000, 100_000)
        assertEquals(0.5f, dao.continuing(1).first().single().fraction)
        now += 10
        repo.saveProgress(1, Kind.MOVIE, "m", "m", 96_000, 100_000)
        assertTrue(dao.continuing(1).first().isEmpty())
        repo.saveProgress(1, Kind.SERIES, "e1", "s", 99_000, 100_000, ep(1), ep(2))
        assertEquals("e2", dao.continuing(1).first().single().key)
        now += 10
        repo.saveProgress(1, Kind.SERIES, "e2", "s", 99_000, 100_000, ep(2), null)
        assertTrue(dao.continuing(1).first().isEmpty())
    }

    @Test fun oddSeriesShapes() = runBlocking {
        answer("get_series_categories", """[{"category_id":"5","category_name":"Sèries"}]""")
        answer("get_series", """{"0":{"series_id":7,"name":"Plats Bruts","category_id":"5"}}""")
        answer("get_series_info", """{"info":[],"episodes":{"1":[{"id":"70","episode_num":1,"season":1,"title":"A","info":[]}],"2":[{"id":71,"episode_num":"1","season":"2","title":"B","container_extension":"mkv"}]}}""")
        val p = xtream()
        repo.detail(p, db.dao().item(p.id, Kind.SERIES, "7")!!)
        assertEquals(listOf("70", "71"), db.dao().episodes(p.id, "7").map { it.key })
    }

    @Test fun playlistProfile() = runBlocking {
        fun list(host: String, pw: String) = """#EXTM3U url-tvg="${server.url("/epg.xml")}"
            |#EXTINF:-1 tvg-id="TV3.cat" group-title="Cat",TV3
            |http://$host/live/u/$pw/1.ts
            |#EXTINF:-1 group-title="Sèries",Plats Bruts S01E01
            |http://$host/series/u/$pw/5.mkv
            |#EXTINF:-1 group-title="Sèries",Plats Bruts S01E02
            |http://$host/series/u/$pw/6.mkv""".trimMargin()
        answer("/l.m3u", list("a.example", "p1"))
        val p = repo.addLink("L", server.url("/l.m3u").toString(), "")
        repo.refresh(p.id)
        val tv3 = db.dao().channels(p.id, "Cat").single()
        assertFalse(tv3.url!!.contains("p1"))
        val fresh = db.dao().profile(p.id)!!
        assertEquals("http://a.example/live/u/p1/1.ts", repo.playChannel(fresh, tv3).urls.single().first)
        val series = db.dao().recent(p.id, Kind.SERIES, 5).single()
        assertEquals(listOf(1, 2), db.dao().episodes(p.id, series.key).map { it.number })
        repo.toggleFavourite(p.id, Kind.LIVE, tv3.key)

        answer("/epg.xml", """<tv><programme start="20270115080000 +0000" stop="20270115100000 +0000" channel="tv3.CAT"><title>Els Matins</title><desc>x</desc></programme>
            <programme start="20270115080000 +0000" stop="20270115100000 +0000" channel="other"><title>No</title></programme></tv>""")
        repo.refreshGuide(p.id)
        assertEquals("Els Matins", db.dao().programmes(p.id, "tv3.cat", now - 1, now + 1).single().title)
        assertTrue(db.dao().programmes(p.id, "other", 0, Long.MAX_VALUE).isEmpty())
    }

    @Test fun simultaneousGuideRequestsShareOneAnswer() = runBlocking {
        val p = xtream()
        answer("get_short_epg", """{"epg_listings":[{"title":"SG9sYQ==","start_timestamp":"${now / 1000 - 60}","stop_timestamp":"${now / 1000 + 600}"}]}""")
        val c = Item(profileId = p.id, kind = Kind.LIVE, key = "3", title = "", rawTitle = "", searchText = "", categoryId = "", position = 0)
        val got = List(4) { async(kotlinx.coroutines.Dispatchers.Default) { repo.guide(p, c, now, now + 1000) } }.awaitAll()
        assertTrue(got.all { it.single().title == "Hola" })
        assertEquals(1, asked.count { it.queryParameter("action") == "get_short_epg" })
    }

    @Test fun catchUpUsesServerTime() = runBlocking {
        val p = xtream()
        val channel = Item(profileId = p.id, kind = Kind.LIVE, key = "3", title = "TV3", rawTitle = "", searchText = "", categoryId = "", position = 0)
        val url = repo.playCatchUp(p, channel, Programme(p.id, "c", now, now + 3_600_000, "X", null)).urls.single().first
        assertTrue(url, url.endsWith("/timeshift/ann/pw/65/2027-01-15:09-00/3.ts"))
    }

    @Test fun deletingAProfileLeavesNothing() = runBlocking {
        val p = xtream()
        repo.toggleFavourite(p.id, Kind.MOVIE, "10")
        repo.delete(p)
        for (t in listOf("Profile", "Item", "Category", "Favourite")) db.query("SELECT COUNT(*) FROM $t", null).use { it.moveToFirst(); assertEquals(t, 0, it.getInt(0)) }
    }

    // ---- Free channels

    private fun freeRepo() = server.url("/").toString().trimEnd('/').let {
        Repository(db.dao(), OkHttpClient(), PlainSecrets(), Files.createTempDirectory("f").toFile(), FreeSource(it, it, it)) { now }
    }
    private val stations = """[{"name":" Radio Uno ","url_resolved":"http://r/1.mp3","favicon":"","hls":0,"votes":3},{"name":"radio uno","url_resolved":"http://r/2.mp3","favicon":"http://i/x.png","hls":0},
        {"name":"Web","url_resolved":"http://r/live","favicon":null,"hls":1},{"name":"Dos","url_resolved":"http://r/3.aac","favicon":"http://i/2.png","hls":0}]"""

    @Test fun `a free country brings television and radio, without web pages or repeats`() = runBlocking {
        answer("/playlist_france.m3u8", "#EXTM3U\n#EXTINF:-1 group-title=\"France\",Arte Ⓖ\nhttps://a/arte.m3u8\n#EXTINF:-1 group-title=\"France\",Info Ⓨ\nhttps://www.youtube.com/live")
        answer("/json/stations/bycountrycodeexact/FR", stations)
        val r = freeRepo()
        val p = r.addFree("FR", "France")
        r.refresh(p.id)
        assertEquals(listOf("Arte"), db.dao().channels(p.id, "TV").map { it.title })
        assertEquals(listOf("Radio Uno", "Dos"), db.dao().channels(p.id, "Radio").map { it.title })
        assertEquals("http://r/1.mp3", r.playChannel(p, db.dao().channels(p.id, "Radio").first()).urls.first().first)
    }

    @Test fun `spain keeps its regions and skips unfinished addresses`() = runBlocking {
        answer("/lists/tv.m3u8", "#EXTM3U a\n#EXTM3U url-tvg=\"x\"\n#EXTINF:-1 group-title=\"Generalistas\",La 1\nhttps://a/1.m3u8\n#EXTINF:-1 group-title=\"Generalistas\",La 1\nhttps://b/p?lat=[LMT]")
        answer("/lists/radio.m3u8", "#EXTM3U\n#EXTINF:-1 group-title=\"Radio_Cataluña\",RAC1\nhttps://a/rac1.aac")
        val r = freeRepo()
        val p = r.addFree("ES", "España")
        r.refresh(p.id)
        assertEquals(listOf("Generalistas", "Radio · Cataluña"), db.dao().categories(p.id, Kind.LIVE).first().map { it.name })
        assertEquals("https://a/1.m3u8", db.dao().channels(p.id, "Generalistas").single().url)
    }

    @Test fun `one free list failing leaves the other, and never removes channels already there`() = runBlocking {
        answers["/playlist_france.m3u8"] = { MockResponse().setResponseCode(500) }
        answer("/json/stations/bycountrycodeexact/FR", stations)
        val r = freeRepo()
        val p = r.addFree("FR", "France")
        r.refresh(p.id)
        assertEquals(2, db.dao().count(p.id, Kind.LIVE))
        answers["/json/stations/bycountrycodeexact/FR"] = { MockResponse().setResponseCode(500) }
        r.refresh(p.id, force = true)
        assertEquals(2, db.dao().count(p.id, Kind.LIVE))
        assertEquals(Problem.UNAVAILABLE, r.refresh.value.problems[Kind.LIVE])
    }
}
