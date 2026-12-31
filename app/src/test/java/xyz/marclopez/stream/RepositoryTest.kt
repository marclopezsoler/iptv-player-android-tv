package xyz.marclopez.stream

import xyz.marclopez.stream.ui.Tab
import xyz.marclopez.stream.ui.tabs
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.*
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
    private val links = LinkVault(ByteArray(LinkVault.SIZE) { it.toByte() })
    override fun hide(text: String) = links.hide(text)
    override fun show(text: String) = links.show(text)
    override fun id(text: String) = links.id(text)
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

    @Test fun askingForOneMoreChannelRespectsTheAccount() = runBlocking {
        fun account(used: Int, most: String) = answer("login", """{"user_info":{"auth":1,"status":"Active","max_connections":$most,"active_cons":"$used"}}""")
        val p = xtream()
        account(0, "\"2\""); assertNull(repo.room(p, 0, 1)); account(1, "2"); assertNull(repo.room(p, 1, 1))
        assertEquals(Refusal.Limit(2), repo.room(p, 2, 1))
        account(2, "2"); assertEquals("another device is using one", Refusal.Busy, repo.room(p, 1, 1))
        account(9, "0"); assertNull("no limit given", repo.room(p, 3, 1))
        val calls = asked.size
        assertNull(repo.room(p.copy(login = Login.FREE), 3, 1)); assertEquals("free channels ask nobody", calls, asked.size)
    }

    @Test fun nowOnTvListsEachProgrammeOnce() = runBlocking {
        answer("get_live_categories", """[{"category_id":"5","category_name":"Deportes"},{"category_id":"6","category_name":"XXX"},{"category_id":"7","category_name":"General"}]""")
        answer("get_live_streams", """[{"stream_id":50,"name":"Sport HD","category_id":"5","epg_channel_id":"Sport.es"},{"stream_id":51,"name":"Sport SD","category_id":"5","epg_channel_id":"Sport.es"},
            {"stream_id":60,"name":"Late","category_id":"6","epg_channel_id":"late.es"},{"stream_id":70,"name":"Uno","category_id":"7","epg_channel_id":"uno.es"},{"stream_id":71,"name":"Dos","category_id":"7"}]""")
        val f = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.ROOT)
        fun x(c: String, title: String, from: Int, to: Int) = """<programme channel="$c" start="${f.format(now + from * 60_000L)}" stop="${f.format(now + to * 60_000L)}"><title>$title</title></programme>"""
        answers["/xmltv.php"] = { MockResponse().setBody("<tv>" + x("sport.es", "LaLiga: A - B", -10, 50) + x("sport.es", "Resumen", 50, 90) + x("late.es", "No", -10, 50) + x("uno.es", "Telediario", -5, 30) + "</tv>") }
        val p = xtream()
        repo.refreshOnAir(p.id)
        assertEquals(listOf("LaLiga: A - B" to Genre.FOOTBALL, "Telediario" to Genre.NEWS), repo.onAir(p).map { it.programme.title to it.genre })
        val calls = asked.size; repo.refreshOnAir(p.id); assertEquals("not again so soon", calls, asked.size)
        now += 55 * 60_000; assertEquals(listOf("Resumen"), repo.onAir(p).map { it.programme.title })
    }

    @Test fun theGuideOfEveryChannelIsSearched() = runBlocking {
        answer("get_live_categories", """[{"category_id":"5","category_name":"Deportes"},{"category_id":"6","category_name":"XXX"}]""")
        answer("get_live_streams", """[{"stream_id":50,"name":"Sport 1080p","category_id":"5","epg_channel_id":"Sport.es"},{"stream_id":51,"name":"Sport 720p","category_id":"5","epg_channel_id":"sport2.es"},
            {"stream_id":52,"name":"Arena","category_id":"5","epg_channel_id":"arena.es"},{"stream_id":60,"name":"Late","category_id":"6","epg_channel_id":"late.es"}]""")
        val f = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.ROOT)
        fun x(c: String, title: String, from: Int, desc: String = "") = """<programme channel="$c" start="${f.format(now + from * 60_000L)}" stop="${f.format(now + (from + 60) * 60_000L)}"><title>$title</title><desc>$desc</desc></programme>"""
        val match = "Básquet: Real Madrid - Barça"
        answers["/xmltv.php"] = { MockResponse().setBody("<tv>" + x("sport.es", match, 1500) + x("sport2.es", match, 1500) + x("arena.es", match, 1500) + x("arena.es", "Noticias", 30, "Barça de básquet") +
            x("arena.es", "Barça - Baskonia", -10, "Partido de básquet") + x("arena.es", "Barça básquet, ayer", -200) + x("arena.es", "Barça básquet, lejos", 80 * 60) + x("late.es", "Barça básquet", 10) + "</tv>") }
        val p = xtream()
        suspend fun found(t: String) = repo.searchGuide(p, t).map { it.channel.key to it.programme.title }
        assertEquals("nothing is known yet", emptyList<Any>(), found("barca"))
        repo.refreshAhead(p.id)
        assertEquals("any order, no accents, by name first, one quality of each channel",
            listOf("52" to "Barça - Baskonia", "50" to match, "52" to match, "52" to "Noticias"), found("BARCA basquet"))
        assertEquals("more words than the database is asked for", listOf("50", "52"), found("real madrid barca bas").map { it.first })
        assertEquals("only the beginning of a word", emptyList<Any>(), found("arca"))
        assertEquals("nothing special about signs", emptyList<Any>(), found("%_%")); assertEquals("too short", emptyList<Any>(), found("ba"))
        val calls = asked.size; repo.refreshAhead(p.id); repo.refreshOnAir(p.id); assertEquals("not again so soon", calls, asked.size)
        now += 26 * 3_600_000L; assertEquals("over", emptyList<Any>(), found("barca"))
        now += 24 * 3_600_000L; repo.refreshAhead(p.id); assertEquals("old ones are dropped", emptyList<Any>(), db.dao().programmes(p.id, "arena.es", 0, now - 25 * 3_600_000L))
    }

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

    @Test fun relatedFilmsByNamePeopleAndCategory() = runBlocking {
        fun info(cast: String, trailer: String) = """{"info":{"cast":"$cast","director":"Marta Roca","youtube_trailer":"$trailer"},"movie_data":{}}"""
        answer("get_vod_categories", """[{"category_id":"1","category_name":"Drama"},{"category_id":"2","category_name":"Sea"},{"category_id":"3","category_name":"XXX"}]""")
        answer("get_vod_streams", """[
            {"stream_id":1,"name":"Night Harbour","category_id":"1","added":"9"},{"stream_id":2,"name":"Night Harbour 2: The Return","category_id":"2","added":"8"},
            {"stream_id":3,"name":"Night Harbour 4K","category_id":"2","added":"7"},{"stream_id":4,"name":"Far Away","category_id":"2","added":"6"},
            {"stream_id":5,"name":"Night Harbour Uncut","category_id":"3","added":"5"},{"stream_id":6,"name":"Lamp","category_id":"1","added":"4"},{"stream_id":7,"name":"Lamp","category_id":"1","added":"3"}]""")
        val p = xtream()
        suspend fun film(k: String) = repo.dao.item(p.id, Kind.MOVIE, k)!!
        answer("get_vod_info", info("Anna Puig, Joan Serra", "https://www.youtube.com/watch?v=aqz-KE-bpKQ")); val d = repo.detail(p, film("1"))
        assertEquals("aqz-KE-bpKQ", d!!.trailer)
        assertEquals("nobody else is known yet", listOf("name", "category"), repo.related(p.id, film("1"), d).map { it.first })
        repo.detail(p, film("4"))
        val r = repo.related(p.id, film("1"), d).toMap()
        assertTrue("2" in r.getValue("name").map { it.key }); assertFalse("adult", r.getValue("name").any { it.key == "5" }); assertFalse("itself", r.values.flatten().any { it.key == "1" })
        assertEquals(listOf("4"), r.getValue("people").map { it.key })
        assertEquals("the same film once", 1, r.getValue("category").count { it.title == "Lamp" })
    }

    @Test fun theClosestTitleComesFirst() {
        fun i(k: Kind, t: String) = Item(profileId = 1, kind = k, key = t, title = t, rawTitle = t, searchText = t.lowercase(), categoryId = "1", position = 0)
        val r = SearchResults(listOf(i(Kind.MOVIE, "Newsies")), listOf(i(Kind.SERIES, "The News")), listOf(i(Kind.LIVE, "News")))
        assertEquals("News", r.best("news")!!.title); assertEquals("Newsies", r.best("newsi")!!.title); assertNull(SearchResults().best("x"))
    }

    @Test fun cornersLeaveOutWhatIsHidden() = runBlocking {
        val p = xtream(); val c = repo.corners(p)
        assertEquals(listOf("Acción"), c.map { it.category.name })
    }

    @Test fun trailersAreOnlyEverNames() {
        val c = { s: String? -> XtreamClient.trailerId(s) }
        assertEquals("aqz-KE-bpKQ", c("aqz-KE-bpKQ")); assertEquals("aqz-KE-bpKQ", c("https://youtu.be/aqz-KE-bpKQ?t=3")); assertEquals("aqz-KE-bpKQ", c("https://www.youtube.com/watch?v=aqz-KE-bpKQ&x=1"))
        for (bad in listOf(null, "", "intent://evil#Intent;end", "https://example.com/", "javascript:alert(1)")) assertNull(c(bad))
    }

    @Test fun lettersIgnoreAccents() { assertEquals("A", xyz.marclopez.stream.ui.letterOf("Åland")); assertEquals("E", xyz.marclopez.stream.ui.letterOf("États-Unis")); assertEquals("N", xyz.marclopez.stream.ui.letterOf("ñu")) }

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

    @Test fun theYearsRowTakesTheClosestYearBefore() = runBlocking {
        val p = xtream()
        assertEquals(listOf("11"), repo.ofTheYear(p.id, Kind.MOVIE, 2026, 30).map { it.key })
        assertEquals(listOf("10"), repo.ofTheYear(p.id, Kind.MOVIE, 2011, 30).map { it.key })
        assertEquals(emptyList<Item>(), repo.ofTheYear(p.id, Kind.MOVIE, 1990, 30))
        answer("get_vod_streams", (1..8).joinToString(",", "[", "]") { """{"stream_id":$it,"name":"Film $it (${if (it < 3) 2026 else 2025})","category_id":"1","added":"$it"}""" })
        repo.refresh(p.id, force = true)
        assertEquals("two films are not a row yet", listOf("8", "7", "6", "5", "4", "3"), repo.ofTheYear(p.id, Kind.MOVIE, 2026, 30).map { it.key })
        assertEquals(8, db.dao().everything(p.id, Kind.MOVIE).size)
        // Searching inside one list stays inside it.
        assertEquals(listOf("7"), repo.page(p.id, Kind.MOVIE, "1", Sort.ADDED, 0, 10, text = "film 7").map { it.key })
        assertEquals(emptyList<Item>(), repo.page(p.id, Kind.MOVIE, "2", Sort.ADDED, 0, 10, text = "film 7"))
        assertEquals(emptyList<Item>(), repo.page(p.id, Kind.MOVIE, null, Sort.ADDED, 0, 10, 2026, "film 7"))
        assertEquals(emptyList<Item>(), repo.page(p.id, Kind.MOVIE, null, Sort.ADDED, 0, 10, text = "\" OR *"))
    }

    @Test fun search() = runBlocking {
        val p = xtream()
        assertEquals(listOf("11", "10"), repo.search(p.id, "VENG").movies.map { it.key })
        assertEquals(listOf("11"), repo.search(p.id, "conexion est").movies.map { it.key })
        assertTrue(repo.search(p.id, "\" OR *").isEmpty)
        assertTrue(repo.search(p.id, "enganza").isEmpty)
    }

    private suspend fun menu() = repo.profiles().first().single().tabs

    @Test fun theMenuLeavesOutWhatTheProviderDoesNotHave() = runBlocking {
        val p = repo.addXtream("Casa", server.url("/").toString(), "ann", "pw")
        assertEquals("nothing is known yet", Tab.entries, menu())
        repo.refresh(p.id)
        assertEquals(listOf(Tab.HOME, Tab.FILMS, Tab.SEARCH, Tab.SETTINGS), menu())
        answer("get_series_categories", """[{"category_id":"5","category_name":"Drama"}]"""); answer("get_series", """[{"series_id":7,"name":"Nova","category_id":"5"}]""")
        now += 1000; repo.refresh(p.id, force = true)
        assertEquals("it has some now", listOf(Tab.HOME, Tab.FILMS, Tab.SERIES, Tab.SEARCH, Tab.SETTINGS), menu())
    }

    @Test fun whatCouldNotBeLoadedStaysInTheMenu() = runBlocking {
        answers["get_series"] = { MockResponse().setResponseCode(500) }; xtream()
        assertNotNull(repo.refresh.value.problems[Kind.SERIES]); assertTrue(Tab.SERIES in menu()); assertFalse(Tab.LIVE in menu())
    }

    @Test fun whatTheViewerHidStaysInTheMenu() = runBlocking {
        val p = xtream(); for (c in listOf("1", "2")) db.dao().hide(p.id, Kind.MOVIE, c, true)
        assertFalse(db.dao().any(p.id, Kind.MOVIE)); assertTrue("or it could not be shown again", Tab.FILMS in menu())
    }

    @Test fun aSourceWithNothingAtAllKeepsItsMenu() = runBlocking {
        answer("get_vod_streams", "[]"); xtream(); assertEquals(Tab.entries, menu())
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
        // Two minutes of credits left of twenty-two: over, once the next one is offered.
        now += 10
        repo.saveProgress(1, Kind.SERIES, "e1", "s", 1_200_000, 1_320_000, ep(1), ep(2), done = true)
        assertTrue(dao.progress(1, Kind.SERIES, "e1")!!.watched); assertEquals("e2", dao.continuing(1).first().single().key)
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
        answer("/l.m3u", list("a.example", "firstpass"))
        val p = repo.addLink("L", server.url("/l.m3u").toString(), "")
        repo.refresh(p.id)
        val tv3 = db.dao().channels(p.id, "Cat").single()
        assertFalse(tv3.url!!.contains("firstpass"))
        val fresh = repo.profile(p.id)!!
        assertEquals("http://a.example/live/u/firstpass/1.ts", repo.playChannel(fresh, tv3).urls.single().first)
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

    // ---- Safety

    private fun everything(): String = buildString {
        for (t in listOf("Item", "Episode", "Favourite", "Progress", "Programme", "Category", "Detail", "Profile")) db.query("SELECT * FROM $t", null).use { c ->
            while (c.moveToNext()) for (i in 0 until c.columnCount) append(c.getString(i)).append('\n')
        }
    }

    @Test fun `tokens in playlist addresses are never stored readable, and still play`() = runBlocking {
        val url = "https://tv.example/play?token=S3cretT0ken&ch=1"
        answer("/t.m3u", "#EXTM3U\n#EXTINF:-1,One\n$url")
        val p = repo.addLink("L", server.url("/t.m3u").toString(), "")
        repo.refresh(p.id)
        val one = db.dao().channels(p.id, "").single()
        repo.toggleFavourite(p.id, Kind.LIVE, one.key); repo.sawChannel(p.id, one.key)
        assertFalse(everything().contains("S3cret"))
        assertFalse(repo.shelf(emptyList(), db.dao().recentChannels(p.id).first()).toString().contains("S3cret"))
        assertEquals(url, repo.playChannel(p, one).urls.single().first)
    }

    @Test fun `an imported file is not kept, and refreshing later keeps its channels`() = runBlocking {
        val folder = Files.createTempDirectory("f").toFile()
        val r = Repository(db.dao(), OkHttpClient(), PlainSecrets(), folder) { now }
        val p = r.addFile("F", "#EXTM3U\n#EXTINF:-1,One\nhttp://h/live/u/pw/1.ts".byteInputStream())
        r.refresh(p.id)
        assertEquals(emptyList<String>(), folder.list()!!.toList())
        r.refresh(p.id, force = true)
        assertEquals(1, db.dao().count(p.id, Kind.LIVE))
    }

    @Test fun `playlists cannot point into the device`() = runBlocking {
        answer("/x.m3u", "#EXTM3U\n#EXTINF:-1,A\nfile:///data/data/xyz.marclopez.stream/databases/stream.db\n#EXTINF:-1,B\ncontent://x/y\n#EXTINF:-1,C\nhttp://ok/1.ts")
        val p = repo.addLink("L", server.url("/x.m3u").toString(), "")
        repo.refresh(p.id)
        assertEquals(listOf("C"), db.dao().channels(p.id, "").map { it.title })
    }

    @Test fun `without a scheme an open server is still reached after trying the encrypted way`() = runBlocking {
        val p = repo.addXtream("X", server.hostName + ":" + server.port, "ann", "pw")
        assertTrue(p.base.startsWith("http://"))
        assertEquals(1, asked.count { it.encodedPath.endsWith("player_api.php") })
    }

    private fun secureServer(cert: okhttp3.tls.HeldCertificate, plays: Boolean = true) = MockWebServer().apply {
        useHttps(okhttp3.tls.HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.path!!.startsWith("/live/")) MockResponse().setResponseCode(if (plays) 200 else 404).setBody("G") else server.dispatcher.dispatch(request)
        }
        start()
    }

    /** Refreshes twice: channels must be known before one can be tried. */
    private suspend fun afterRefreshing(trusted: Boolean, plays: Boolean): Pair<Profile, Int> {
        val cert = okhttp3.tls.HeldCertificate.Builder().addSubjectAlternativeName(server.hostName).build()
        val safe = secureServer(cert, plays)
        try {
            answer("login", """{"user_info":{"auth":1,"status":"Active","max_connections":"1","active_cons":"0"},"server_info":{"https_port":"${safe.port}"}}""")
            answer("get_live_categories", """[{"category_id":"1","category_name":"A"}]""")
            answer("get_live_streams", """[{"stream_id":7,"name":"One","category_id":"1"}]""")
            val tls = okhttp3.tls.HandshakeCertificates.Builder().apply { if (trusted) addTrustedCertificate(cert.certificate) }.build()
            val r = Repository(db.dao(), OkHttpClient.Builder().sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build(), PlainSecrets(), Files.createTempDirectory("f").toFile()) { now }
            val p = r.addXtream("Casa", server.url("/").toString(), "ann", "pw")
            r.refresh(p.id); r.refresh(p.id, force = true)
            return r.profile(p.id)!! to safe.port
        } finally { safe.shutdown() }
    }

    @Test fun `an account moves to the provider's encrypted address once a channel plays there`() = runBlocking {
        val (p, port) = afterRefreshing(trusted = true, plays = true)
        assertEquals("https://${server.hostName}:$port", p.base)
        assertEquals("ann", repo.credentials(p).username)
    }

    @Test fun `it stays where it works when the encrypted address has a bad certificate or plays nothing`() = runBlocking {
        assertTrue(afterRefreshing(trusted = false, plays = true).first.base.startsWith("http://"))
        assertTrue(afterRefreshing(trusted = true, plays = false).first.base.startsWith("http://"))
    }

    @Test fun `nothing about the account is stored readable`() = runBlocking {
        val p = xtream("annlogin", "pwsecret"); repo.rename(p, "Casa Anna")
        val stored = everything()
        for (x in listOf("annlogin", "pwsecret", "Casa", server.hostName + ":", "1900000000", "Madrid")) assertFalse(x, stored.contains(x))
        val back = repo.profiles().first().single()
        assertEquals("Casa Anna", back.name); assertEquals("Europe/Madrid", back.timezone); assertEquals(p.base, back.base)
        assertEquals("pwsecret", repo.credentials(back).password)
    }

    @Test fun `a hidden channel is gone everywhere, survives a refresh and comes back`() = runBlocking {
        answer("get_live_categories", """[{"category_id":"5","category_name":"News"}]""")
        answer("get_live_streams", """[{"stream_id":50,"name":"News 24","category_id":"5"},{"stream_id":51,"name":"Other","category_id":"5"}]""")
        val p = xtream()
        val dao = db.dao(); val c = dao.everything(p.id, Kind.LIVE).first()
        repo.toggleFavourite(p.id, Kind.LIVE, c.key); repo.sawChannel(p.id, c.key)
        suspend fun seen() = listOf(
            dao.everything(p.id, Kind.LIVE).any { it.key == c.key }, dao.channels(p.id, c.categoryId).any { it.key == c.key },
            dao.favourites(p.id, Kind.LIVE).first().any { it.key == c.key }, dao.recentChannels(p.id).first().any { it.key == c.key },
        )
        assertEquals(List(4) { true }, seen())
        dao.hideChannel(xyz.marclopez.stream.catalog.HiddenChannel(p.id, c.key))
        assertEquals(List(4) { false }, seen())
        repo.refresh(p.id, force = true)
        assertEquals(List(4) { false }, seen()); assertEquals(listOf(c.key), dao.hiddenChannels(p.id).first().map { it.key })
        dao.showChannel(p.id, c.key)
        assertEquals(List(4) { true }, seen())
    }

    @Test fun `own lists keep films, series and channels through a refresh and go with their profile`() = runBlocking {
        answer("get_live_categories", """[{"category_id":"5","category_name":"News"}]""")
        answer("get_live_streams", """[{"stream_id":50,"name":"News 24","category_id":"5"},{"stream_id":51,"name":"Other","category_id":"5"}]""")
        val p = xtream(); val dao = db.dao()
        val (a, b) = dao.everything(p.id, Kind.LIVE)
        val id = repo.listNamed(p.id, "  Watch   with kids ")!!
        assertEquals("Watch with kids", dao.lists(p.id).first().single().name)
        assertEquals("the same name is the same list", id, repo.listNamed(p.id, "watch with KIDS"))
        assertNull(repo.listNamed(p.id, "   "))
        repo.toggleListed(id, Kind.LIVE, a.key); repo.toggleListed(id, Kind.LIVE, b.key); repo.toggleListed(id, Kind.LIVE, b.key)
        repo.refresh(p.id, force = true)
        assertEquals(listOf(a.key), dao.listed(p.id).first().filter { it.listId == id }.map { it.item.key })
        assertEquals(listOf(id), dao.listsWith(p.id, Kind.LIVE, a.key).first())
        dao.hideChannel(xyz.marclopez.stream.catalog.HiddenChannel(p.id, a.key))
        assertEquals(0, dao.listed(p.id).first().size)
        dao.showChannel(p.id, a.key)
        dao.renameList(id, "Weekend"); assertEquals("Weekend", dao.lists(p.id).first().single().name)
        dao.deleteProfile(p.id)
        assertEquals(0, dao.lists(p.id).first().size); assertEquals(0, dao.removeListed(id, Kind.LIVE, a.key))
    }

    @Test fun `channels become a habit after three sittings, and clearing the history forgets them`() = runBlocking {
        answer("get_live_categories", """[{"category_id":"5","category_name":"News"},{"category_id":"6","category_name":"XXX"}]""")
        answer("get_live_streams", """[{"stream_id":50,"name":"News 24","category_id":"5"},{"stream_id":51,"name":"Other","category_id":"5"},{"stream_id":52,"name":"Late","category_id":"6"}]""")
        val p = xtream(); val dao = db.dao()
        suspend fun sit(key: String, times: Int) = repeat(times) {
            dao.watched(p.id, key)?.let { w -> dao.saveWatched(w.copy(lastAt = w.lastAt - 31 * 60_000L)) }
            repo.sawChannel(p.id, key)
        }
        repeat(9) { repo.sawChannel(p.id, "51") }
        assertEquals("one sitting counts once", 1, dao.watched(p.id, "51")!!.times)
        sit("51", 2); sit("50", 5); sit("52", 6)
        assertEquals("most watched first, nothing adult", listOf("50", "51"), dao.mostWatched(p.id).first().map { it.key })
        repo.choose(p.id, Kind.LIVE, "50", audio = "en|")
        assertEquals("", repo.choose(p.id, Kind.LIVE, "50", subs = "").subs); assertEquals("en|", dao.chosen(p.id, Kind.LIVE, "50")!!.audio)
        repo.forgetHistory(p.id)
        assertEquals(0, dao.mostWatched(p.id).first().size); assertNull(dao.chosen(p.id, Kind.LIVE, "50")); assertEquals(0, dao.recentChannels(p.id).first().size)
    }

    @Test fun `the same track is found again in the next episode`() {
        val have = listOf("es|", "en|", "en|Commentary", "|#3")
        assertEquals(2, xyz.marclopez.stream.player.sameTrack("en|Commentary", have))
        assertEquals("another name, same language", 1, xyz.marclopez.stream.player.sameTrack("en|Stereo", have))
        assertEquals(3, xyz.marclopez.stream.player.sameTrack("|#3", have))
        assertNull(xyz.marclopez.stream.player.sameTrack("fr|", have)); assertNull(xyz.marclopez.stream.player.sameTrack("|#9", have))
    }

    @Test fun `version 1 data loses its addresses and keeps favourites`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = context.getDatabasePath("stream.db").apply { parentFile!!.mkdirs(); delete() }
        val schema = Json.parseToJsonElement(java.io.File("schemas/xyz.marclopez.stream.catalog.Db/1.json").readText()).let { it as kotlinx.serialization.json.JsonObject }["database"] as kotlinx.serialization.json.JsonObject
        fun kotlinx.serialization.json.JsonElement.str(n: String) = ((this as kotlinx.serialization.json.JsonObject)[n] as kotlinx.serialization.json.JsonPrimitive).content
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { d ->
            for (e in schema["entities"] as kotlinx.serialization.json.JsonArray) {
                d.execSQL(e.str("createSql").replace("\${TABLE_NAME}", e.str("tableName")))
                ((e as kotlinx.serialization.json.JsonObject)["indices"] as? kotlinx.serialization.json.JsonArray)?.forEach { d.execSQL(it.str("createSql").replace("\${TABLE_NAME}", e.str("tableName"))) }
                (e["contentSyncTriggers"] as? kotlinx.serialization.json.JsonArray)?.forEach { d.execSQL((it as kotlinx.serialization.json.JsonPrimitive).content) }
            }
            for (q in schema["setupQueries"] as kotlinx.serialization.json.JsonArray) d.execSQL((q as kotlinx.serialization.json.JsonPrimitive).content)
            d.execSQL("INSERT INTO Profile(id,name,login,base,secret,lastUsed,moviesAt,seriesAt,liveAt,guideAt) VALUES (1,'L','LINK','','x',0,5,5,5,5),(2,'ReadableName','XTREAM','http://readable.example:80','x',0,5,5,5,5)")
            d.execSQL("INSERT INTO Favourite VALUES (1,'LIVE','play?token=abc',1),(1,'SERIES','g|name',1),(2,'LIVE','77',1)")
            d.execSQL("INSERT INTO Progress(profileId,kind,`key`,`group`,positionMs,durationMs,watched,updatedAt,season,number) VALUES (1,'MOVIE','play?token=abc','play?token=abc',9,99,0,1,0,0),(1,'SERIES','ep?token=abc','g|name',9,99,0,1,1,1)")
            d.version = 1
        }
        val secrets = PlainSecrets()
        val moved = Db.open(context, secrets)
        try {
            val dao = moved.dao()
            assertTrue(dao.isFavourite(1, Kind.LIVE, secrets.id("play?token=abc")).first())
            assertTrue(dao.isFavourite(1, Kind.SERIES, "g|name").first())
            assertTrue(dao.isFavourite(2, Kind.LIVE, "77").first())
            assertEquals(9L, dao.progress(1, Kind.MOVIE, secrets.id("play?token=abc"))!!.positionMs)
            assertEquals("g|name", dao.progress(1, Kind.SERIES, secrets.id("ep?token=abc"))!!.group)
            val two = dao.profileRow(2)!!.open(secrets)
            assertEquals("ReadableName", two.name); assertEquals("http://readable.example:80", two.base); assertEquals("x", two.secret)
            assertEquals(0L, dao.profileRow(1)!!.liveAt); assertEquals(5L, dao.profileRow(2)!!.liveAt)
            moved.close()
            // Not in a leftover corner of the files either.
            for (f in file.parentFile!!.listFiles()!!.filter { it.name.startsWith(file.name) }) assertFalse(f.name, String(f.readBytes(), Charsets.ISO_8859_1).lowercase().contains("readable"))
        } finally { moved.close(); file.delete() }
    }
}
