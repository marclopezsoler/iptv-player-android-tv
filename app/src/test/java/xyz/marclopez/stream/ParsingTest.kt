package xyz.marclopez.stream

import xyz.marclopez.stream.ui.digit
import xyz.marclopez.stream.ui.typing
import xyz.marclopez.stream.catalog.CleanTitle
import xyz.marclopez.stream.catalog.TitleCleaner
import xyz.marclopez.stream.source.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ParsingTest {
    @Test fun adultCategoriesAreRecognisedInEveryLanguage() {
        for (name in listOf("Adults", "XXX", "Adultos +18", "FR | Adultes", "Film per adulti", "Für Erwachsene", "Helduentzat", "Helduak"))
            assertTrue(name, xyz.marclopez.stream.catalog.TitleCleaner.isAdultCategory(name))
        for (name in listOf("Adulting 101", "Drama", "Noticias", "Kinder")) assertFalse(name, xyz.marclopez.stream.catalog.TitleCleaner.isAdultCategory(name))
    }

    @Test fun episodeNamesLoseTheSeriesName() {
        for ((raw, want) in listOf("Timadores (2026) 1080p S01E01" to "", "Show S01E02 - The Bridge" to "The Bridge", "Show 1x03 Pilot 720p" to "Pilot", "The Bridge" to "The Bridge", "" to ""))
            assertEquals(want, xyz.marclopez.stream.catalog.TitleCleaner.episode(raw))
    }

    @Test fun categoryDecorationIsRemoved() {
        for ((raw, want) in listOf("== NOTICIAS" to "NOTICIAS", "## Cine ##" to "Cine", "|ES| Deportes" to "ES| Deportes", "+18" to "+18", "===" to "===", "A3Player" to "A3Player"))
            assertEquals(want, xyz.marclopez.stream.catalog.TitleCleaner.category(raw))
    }

    @Test fun titles() {
        val cases = mapOf(
            "Sed de venganza (2010)_1080p_x264" to CleanTitle("Sed de venganza", 2010, "1080p"),
            "Kickboxer: Venganza (2016)_720p x264" to CleanTitle("Kickboxer: Venganza", 2016, "720p"),
            "Revenge (Venganza) -1990_1080p_x264" to CleanTitle("Revenge (Venganza)", 1990, "1080p"),
            "V3nganza (Venganza 3) - 2014" to CleanTitle("V3nganza (Venganza 3)", 2014, null),
            "Venganza - 2008_1080p_x264" to CleanTitle("Venganza", 2008, "1080p"),
            "Lali: La que le gana al tiempo (2025) 1080p" to CleanTitle("Lali: La que le gana al tiempo", 2025, "1080p"),
            "1917" to CleanTitle("1917", null, null),
            "2012 (2009) 4K" to CleanTitle("2012", 2009, "4K"),
            "1917 (2019)" to CleanTitle("1917", 2019, null),
            "Blade Runner 2049" to CleanTitle("Blade Runner 2049", null, null),
            "¿Qué he hecho yo?" to CleanTitle("¿Qué he hecho yo?", null, null),
            "1080p" to CleanTitle("1080p", null, "1080p"),
            "" to CleanTitle("?", null, null),
        )
        for ((raw, want) in cases) assertEquals(raw, want, TitleCleaner.clean(raw))
    }

    @Test fun normalise() = assertEquals("conexion estambul l hospitalet", TitleCleaner.normalise("Conexión: Estambul  L'Hospitalet"))

    @Test fun adultCategories() {
        for (s in listOf("XXX", "Adultos", "FOR ADULTS", "+18", "ES | 18+", "Erótico")) assertTrue(s, TitleCleaner.isAdultCategory(s))
        for (s in listOf("Deportes", "Cine 2018", "Adulterio", "24/7")) assertFalse(s, TitleCleaner.isAdultCategory(s))
    }

    @Test fun serverUrls() {
        assertEquals("http://tv.example:8080", ServerUrl.parse(" tv.example:8080/ ")!!.base)
        assertEquals("https://tv.example", ServerUrl.parse("https://tv.example")!!.base)
        val pasted = ServerUrl.parse("http://tv.example:80/get.php?username=ann&password=a%26b&type=m3u_plus")!!
        assertEquals(ServerUrl("http://tv.example", "ann", "a&b"), pasted)
        assertEquals("http://tv.example/sub", ServerUrl.parse("tv.example/sub/player_api.php")!!.base)
        assertNull(ServerUrl.parse("not a url"))
        assertNull(ServerUrl.parse(""))
        assertTrue(ServerUrl.looksLikeXtream("http://h/get.php?username=a&password=b"))
        assertFalse(ServerUrl.looksLikeXtream("http://h/list.m3u"))
    }

    @Test fun playlistCredentialsAreHidden() {
        val t = UrlTemplate("ann", "p w")
        val hidden = t.hide("http://h:80/movie/ann/p%20w/12.mkv")
        assertFalse(hidden.contains("ann"))
        assertEquals("http://h:80/movie/ann/p%20w/12.mkv", t.fill(hidden))
        assertEquals("movie/~user~/~pass~/12.mkv", UrlTemplate.keyOf(hidden))
        assertEquals("u" to "p", UrlTemplate.detect("http://h/u/p/44"))
        assertEquals("u" to "p", UrlTemplate.detect("http://h/live/u/p/44.ts"))
        assertNull(UrlTemplate.detect("http://h/channel/index.m3u8"))
    }

    @Test fun playlist() = runBlocking {
        val text = """
            #EXTM3U url-tvg="http://g/epg.xml"
            #EXTINF:-1 tvg-id="tv3.cat" tvg-logo="http://i/3.png" group-title="Cat, Nacional",TV3 HD
            http://h/live/u/p/1.ts
            #EXTVLCOPT:x=y
            #EXTINF:-1 group-title="Series",Plats Bruts S02E05 El pis
            http://h/x/5.mkv
            #EXTINF:-1,Sed de venganza (2010)
            http://h/x/6.mp4
        """.trimIndent()
        val got = mutableListOf<M3uEntry>()
        assertEquals("http://g/epg.xml", M3uParser.parse(text.lines().iterator()) { got += it })
        assertEquals(listOf("TV3 HD", "Plats Bruts S02E05 El pis", "Sed de venganza (2010)"), got.map { it.title })
        assertEquals("Cat, Nacional", got[0].group)
        assertEquals(listOf(Kind.LIVE, Kind.SERIES, Kind.MOVIE), got.map { M3uParser.kindOf(it.url, it.title) })
        assertEquals(M3uParser.EpisodeRef("Plats Bruts", 2, 5, "El pis"), M3uParser.episodeOf(got[1].title))
        assertEquals(3, M3uParser.episodeOf("Lost 1x03")!!.number)
    }

    @Test fun playlistsNumberTheirChannels() = runBlocking {
        val got = mutableListOf<M3uEntry>()
        M3uParser.parse(listOf("#EXTM3U", "#EXTINF:-1 tvg-chno=\"42\",A", "http://h/1.ts", "#EXTINF:-1 channel-number=\"7\",B", "http://h/2.ts", "#EXTINF:-1 tvg-chno=\"5.1\",C", "http://h/3.ts", "#EXTINF:-1,D", "http://h/4.ts").iterator()) { got += it }
        assertEquals(listOf(42, 7, null, null), got.map { it.number })
    }

    @Test fun digitsOfTheRemote() {
        assertEquals(listOf(0, 9, 0, 9, null), listOf(7, 16, 144, 153, 23).map(::digit))
        assertEquals("108", listOf(1, 0, 8).fold("", ::typing)); assertEquals("a sixth begins anew", "6", typing("12345", 6))
    }

    @Test fun htmlIsNotAPlaylist() {
        val e = assertThrows(SourceException::class.java) {
            runBlocking { M3uParser.parse(listOf("<html>", "http://x").iterator()) {} }
        }
        assertEquals(Problem.BAD_DATA, e.problem)
    }
}

class RefreshRateTest {
    @Test fun skippedFramesDoNotLowerTheRate() {
        fun times(fps: Double, skip: Set<Int>) = (0..60).filter { it !in skip }.map { Math.round(it * 1000 / fps) * 1000 }
        assertEquals(50f, xyz.marclopez.stream.player.measuredRate(times(50.0, setOf(2, 3, 9, 20))), .05f)
        assertEquals(23.976f, xyz.marclopez.stream.player.measuredRate(times(24000 / 1001.0, setOf(1, 5))), .03f)
        assertEquals(0f, xyz.marclopez.stream.player.measuredRate(emptyList()), 0f)
    }

    private val tv = listOf(59.94006f, 60.000004f, 50f, 29.97003f, 30.000002f, 23.976025f, 24.000002f)
    @Test fun picksWholeMultiples() {
        assertEquals(50f, xyz.marclopez.stream.player.bestRate(tv, 25f))
        assertEquals(50f, xyz.marclopez.stream.player.bestRate(tv, 50f))
        assertEquals(23.976025f, xyz.marclopez.stream.player.bestRate(tv, 23.976f))
        assertEquals(24.000002f, xyz.marclopez.stream.player.bestRate(tv, 24f))
        assertEquals(59.94006f, xyz.marclopez.stream.player.bestRate(tv, 29.97f))
        assertNull(xyz.marclopez.stream.player.bestRate(tv, 17f))
    }
}
