package xyz.marclopez.stream

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.*

@RunWith(RobolectricTestRunner::class)
class PictureTest {
    private fun shelve(vararg paths: String) = Shelf().also { s -> runBlocking { Shelver("p1", "My server", s).shelve(MapStore(paths.toList())) } }
    private fun file(address: String?) = android.net.Uri.parse(address).let { assertEquals("stream-still", it.scheme); it.path!!.removePrefix("/") }
    private fun beside(vararg names: String, size: Long = 5000) = names.map { Entry(it, false, size, 0) }

    @Test fun whichPictureWins() {
        fun poster(vararg p: String) = file(shelve(*p).items.single { it.kind == Kind.MOVIE && "Film" in it.rawTitle }.poster)
        assertEquals("A/Film.jpg", poster("A/Film.mkv", "A/Film.jpg", "A/poster.jpg", "A/folder.jpg"))
        assertEquals("A/Film-poster.png", poster("A/Film.mkv", "A/Film-poster.png", "A/poster.jpg"))
        assertEquals("A/Poster.JPG", poster("A/Film.mkv", "A/Poster.JPG", "A/folder.jpg"))
        assertEquals("A/folder.webp", poster("A/Film.mkv", "A/folder.webp", "A/back.jpg"))
        assertEquals("A/Film.mkv", poster("A/Film.mkv", "A/back.jpg"))
        assertEquals("not the picture of one of many", "A/Film.mkv", poster("A/Film.mkv", "A/Other.mkv", "A/folder.jpg"))
        assertEquals("Film.mkv", poster("Film.mkv", "poster.jpg"))
        assertEquals("a/100% Why? #1 Film.mkv", poster("a/100% Why? #1 Film.mkv"))
    }

    @Test fun picturesOfSeries() {
        val s = shelve("Show/poster.jpg", "Show/Season 1/01.mkv", "Show/Season 1/02.mkv", "Show/Season 1/02.jpg", "Mixed/poster.jpg", "Mixed/Other.S01E01.mkv")
        assertEquals(mapOf("Show" to "Show/poster.jpg", "Other" to "Mixed/Other.S01E01.mkv"), s.items.associate { it.rawTitle to file(it.poster) })
        assertEquals(listOf("Show/Season 1/01.mkv", "Show/Season 1/02.jpg"), s.episodes.filter { "Show" in it.key }.map { file(it.image) })
    }

    @Test fun aChangedFileIsANewPicture() { assertNotEquals(Still.address("p1/a.mkv", 1), Still.address("p1/a.mkv", 2)) }

    @Test fun picturesAreFetchedOnceAndFailuresAreRemembered() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("stills").toFile()
        var opened = 0
        val store = object : Store {
            override suspend fun list(path: String) = emptyList<Entry>()
            override suspend fun open(path: String): Reader { opened++; val n = if ("huge" in path) 30L shl 20 else 4L
                return object : Reader { override val size = n; override fun read(at: Long, into: ByteArray, off: Int, len: Int): Int { into.fill(7, off, off + len); return len }; override fun close() = Unit } }
            override fun close() = Unit
        }
        val job = kotlinx.coroutines.SupervisorJob()
        val s = Stills(dir, kotlinx.coroutines.CoroutineScope(job)) { store }
        val good = Still.address("p1/a/poster.jpg", 1); val huge = Still.address("p1/a/huge.jpg", 1)
        repeat(2) { val r = s.fetch(good) as coil3.fetch.SourceFetchResult; assertArrayEquals(byteArrayOf(7, 7, 7, 7), r.source.source().readByteArray()) }
        assertEquals(1, opened)
        repeat(2) { try { s.fetch(huge); fail() } catch (_: java.io.IOException) { } }
        assertEquals(2, opened)
        job.cancel(); dir.deleteRecursively(); Unit
    }

    @Test fun aComputerThatIsOffIsNotAskedForEveryPicture() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("stills").toFile()
        var asked = 0
        val job = kotlinx.coroutines.SupervisorJob()
        val s = Stills(dir, kotlinx.coroutines.CoroutineScope(job)) { asked++; throw SourceException(Problem.UNREACHABLE) }
        repeat(5) { n -> try { s.fetch(Still.address("p1/$n.jpg", 1)); fail() } catch (_: java.io.IOException) { } }
        assertEquals(1, asked)
        s.fresh()
        try { s.fetch(Still.address("p1/0.jpg", 1)); fail() } catch (_: java.io.IOException) { }
        assertEquals("a failure to connect is not remembered as a film without pictures", 2, asked)
        job.cancel(); dir.deleteRecursively(); Unit
    }

    @Test fun subtitlesAndTheirLanguages() {
        val l = Subs.of("Film.2019.mkv", beside("Film.2019.srt", "film.2019.ES.srt", "Film.2019.forced.en.ass", "Film.2019.spa.vtt", "Film.2019.pt-BR.srt", "Film.2019 2.srt", "Film.srt", "Film.2019.txt", "Other.srt", "Film.2019.ger.sdh.srt"))
        assertEquals(setOf(
            Subs.Named("Film.2019.srt", null, "application/x-subrip", null), Subs.Named("film.2019.ES.srt", "es", "application/x-subrip", null),
            Subs.Named("Film.2019.forced.en.ass", "en", "text/x-ssa", "forced"), Subs.Named("Film.2019.spa.vtt", "es", "text/vtt", null),
            Subs.Named("Film.2019.pt-BR.srt", "pt-BR", "application/x-subrip", null), Subs.Named("Film.2019.ger.sdh.srt", "de", "application/x-subrip", "sdh"),
        ), l.toSet())
        assertTrue(Subs.of("a.mkv", beside("a.srt", size = 3L shl 20)).isEmpty())
        assertTrue(Subs.of("a.mkv", beside("a.srt", size = 0)).isEmpty())
    }

    @Test fun oldSubtitlesAreReadable() {
        val s = "¿Qué pasó? Año – “niño”"
        for (c in listOf(Charsets.UTF_8, java.nio.charset.Charset.forName("windows-1252"), Charsets.UTF_16)) assertEquals(s, String(Subs.utf8(s.toByteArray(c))).removePrefix("\uFEFF"))
    }
}
