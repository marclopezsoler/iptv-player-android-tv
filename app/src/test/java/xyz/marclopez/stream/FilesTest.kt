package xyz.marclopez.stream

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.*
import xyz.marclopez.stream.ui.filmTitle

/** Folders made up from a list of paths. */
class MapStore(paths: List<String>, private val size: Long = 700L shl 20, private val broken: Map<String, Problem> = emptyMap()) : Store {
    private val all = paths.toSet()
    var listed = 0
    override suspend fun list(path: String): List<Entry> {
        listed++
        broken[path]?.let { throw SourceException(it) }
        val under = if (path.isEmpty()) "" else "$path/"
        return all.filter { it.startsWith(under) }.map { it.removePrefix(under) }.groupBy { it.substringBefore('/') }
            .map { (name, l) -> Entry(name, l.any { '/' in it }, size, 1000) }
    }
    override suspend fun open(path: String): Reader = throw SourceException(Problem.UNAVAILABLE)
    override fun close() = Unit
}

class Shelf : CatalogSink {
    val categories = LinkedHashMap<Pair<Kind, String>, String>()
    val items = ArrayList<RemoteItem>()
    val episodes = ArrayList<RemoteEpisode>()
    override suspend fun category(c: RemoteCategory) { categories.putIfAbsent(c.kind to c.id, c.name) }
    override suspend fun item(i: RemoteItem) { items += i }
    override suspend fun episode(e: RemoteEpisode) { episodes += e }
    fun categoryOf(i: RemoteItem) = categories[i.kind to i.categoryId]
}

@RunWith(RobolectricTestRunner::class)
class FilesTest {
    private fun shelve(vararg paths: String, place: String = "p1", size: Long = 700L shl 20, broken: Map<String, Problem> = emptyMap()) =
        Shelf().also { s -> runBlocking { Shelver(place, "My server", s).shelve(MapStore(paths.toList(), size, broken)) } }
    private fun title(i: RemoteItem) = xyz.marclopez.stream.catalog.TitleCleaner.clean(i.rawTitle)

    @Test fun folderBecomesCategory() {
        val s = shelve("Action/Film A (2019).mkv", "Film B.mp4", "Action/Old/Film C.avi")
        assertEquals(listOf("Film A" to "Action", "Film B" to "My server", "Film C" to "Action"), s.items.map { title(it).title to s.categoryOf(it) }.sortedBy { it.first })
        assertTrue(s.items.all { it.kind == Kind.MOVIE })
        assertEquals(2019, title(s.items.first { "Film A" in it.rawTitle }).year)
        assertEquals("mkv", s.items.first { "Film A" in it.rawTitle }.ext)
    }

    @Test fun aFolderOfOneFilmIsNotACategory() {
        val s = shelve("Film A (2019)/Film A (2019).mkv", "Film A (2019)/extra.mkv", "Film.B.2020.1080p/film.b.2020.1080p.mkv", "Film C (2021)/abc.mkv", "Action/Film D (2018)/Film D (2018).mkv", "Drama/Film E.mkv")
        assertEquals(mapOf("Film A" to "My server", "extra" to "My server", "film b" to "My server", "abc" to "My server", "Film D" to "Action", "Film E" to "Drama"), s.items.associate { title(it).title to s.categoryOf(it) })
    }

    @Test fun episodesAreGrouped() {
        val s = shelve("Show 1/Season 1/S01E02.mkv", "Show 1/Season 1/03 - Name.mkv", "Show.1.S01E04.1080p.mkv")
        assertEquals(listOf("Show 1"), s.items.map { title(it).title })
        assertEquals(Kind.SERIES, s.items.single().kind)
        assertEquals("My server", s.categoryOf(s.items.single()))
        assertEquals(listOf(1 to 2, 1 to 3, 1 to 4), s.episodes.map { it.season to it.number }.sortedBy { it.second })
        assertEquals(1, s.episodes.map { it.seriesKey }.toSet().size)
        assertEquals(s.items.single().key, s.episodes[0].seriesKey)
        assertEquals("Name", s.episodes.single { it.number == 3 }.title)
    }

    @Test fun showInsideACategory() {
        val s = shelve("Series/Show 1/Temporada 2/Episode 5.mkv", "Series/Show 2/Show 2 1x03.mkv", "Series/Show 1/Specials/Extra.mkv")
        assertEquals(mapOf("Show 1" to "Series", "Show 2" to "Series"), s.items.associate { title(it).title to s.categoryOf(it) })
        assertEquals(setOf(2 to 5, 1 to 3, 0 to 1), s.episodes.map { it.season to it.number }.toSet())
    }

    @Test fun unnumberedEpisodesDoNotCollide() {
        val s = shelve("Show/Season 1/01.mkv", "Show/Season 1/Bonus.mkv", "Show/Season 1/Zebra.mkv")
        assertEquals(listOf(1, 2, 3), s.episodes.map { it.number }.sorted())
    }

    @Test fun unclearIsAFilm() {
        val s = shelve("Holiday.mov")
        assertEquals("Holiday" to Kind.MOVIE, title(s.items.single()).title to s.items.single().kind)
    }

    @Test fun releaseNamesAreCleaned() {
        val i = shelve("Night.Harbour.2019.1080p.BluRay.x264-GROUP.mkv").items.single()
        assertEquals(Triple("Night Harbour", 2019, "1080p"), title(i).let { Triple(it.title, it.year, it.quality) })
    }

    @Test fun strangeNamesSurvive() {
        for (n in listOf("a#b", "100% sure", "Why?", "a|b", "Fête 🎬", "cafe\u0301", "שלום", "a:b", " lead")) {
            val path = "x/$n/$n.mkv"
            assertEquals("p1" to path, FileKey.split(FileKey.make("p1", path)))
            assertEquals(path, FileKey.split(shelve(path).items.single().key)?.second)
        }
        assertNull(FileKey.split(shelve("S/Season 1/1.mkv").items.single().key))
    }

    @Test fun samePathInTwoPlaces() {
        assertNotEquals(shelve("A.mkv").items.single().key, shelve("A.mkv", place = "p2").items.single().key)
        assertNotEquals(shelve("S/Season 1/1.mkv").items.single().key, shelve("S/Season 1/1.mkv", place = "p2").items.single().key)
    }

    @Test fun companionsAreNotFilms() {
        assertEquals(0, shelve("A.srt", "A.jpg", "A.nfo", ".hidden.mkv", ".x/A.mkv", "\$RECYCLE.BIN/A.mkv", "System Volume Information/A.mkv", "@eaDir/A.mkv").items.size)
        assertEquals(0, shelve("sample.mkv", "film-sample.mkv", size = 50L shl 20).items.size)
        assertEquals(1, shelve("sample.mkv").items.size)
    }

    @Test fun limitsHold() {
        fun deep(n: Int) = (1..n).joinToString("") { "f$it/" } + "A.mkv"
        assertEquals(1, shelve(deep(12)).items.size)
        assertEquals(0, shelve(deep(13)).items.size)
        assertEquals(20_000, shelve(*Array(20_050) { "F$it.mkv" }).items.size)
    }

    @Test fun oneClosedFolderDoesNotStopTheRest() {
        assertEquals(1, shelve("Private/A.mkv", "B.mkv", broken = mapOf("Private" to Problem.REJECTED)).items.size)
        for ((path, p) in listOf("" to Problem.REJECTED, "Private" to Problem.UNREACHABLE)) try {
            shelve("Private/A.mkv", "B.mkv", broken = mapOf(path to p)); fail()
        } catch (e: SourceException) { assertEquals(p, e.problem) }
    }

    /** A drive pulled out half way: folders vanish, and then the top one too. That must not look like an empty drive. */
    @Test fun aDrivePulledOutIsAFailure() {
        val gone = object : Store {
            var out = false
            override suspend fun list(path: String): List<Entry> {
                if (out) throw SourceException(Problem.UNAVAILABLE)
                if (path.isNotEmpty()) { out = true; throw SourceException(Problem.UNAVAILABLE) }
                return listOf(Entry("a", true, 0, 0), Entry("b.mkv", false, 700L shl 20, 0))
            }
            override suspend fun open(path: String): Reader = throw SourceException(Problem.UNAVAILABLE)
            override fun close() = Unit
        }
        assertEquals(Problem.UNAVAILABLE, assertThrows(SourceException::class.java) { runBlocking { Shelver("p1", "x", Shelf()).shelve(gone) } }.problem)
    }

    @Test fun filmsAreToldFromPlaylists() {
        assertTrue(isFilm("video/x-matroska", "a.mkv"))
        assertTrue(isFilm("application/octet-stream", "Film (2019).MKV"))
        assertTrue(isFilm("video/mp4", null))
        assertFalse(isFilm("application/octet-stream", "list.m3u"))
        assertFalse(isFilm("video/mpegurl", "list.m3u8"))
        assertFalse(isFilm("video/x-mpegurl", null))
        assertFalse(isFilm("text/plain", "list.txt"))
        assertFalse(isFilm(null, null))
        assertEquals("Film (2019)", filmTitle("Film (2019).mkv"))
        assertEquals("notes.old", filmTitle("notes.old"))
        assertEquals("", filmTitle(null))
    }
}
