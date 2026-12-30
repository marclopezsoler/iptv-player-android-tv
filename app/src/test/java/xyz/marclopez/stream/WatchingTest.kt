package xyz.marclopez.stream

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.Genre
import xyz.marclopez.stream.catalog.genreOf
import xyz.marclopez.stream.player.Rewind
import xyz.marclopez.stream.player.rewindBudget
import xyz.marclopez.stream.ui.Hint
import xyz.marclopez.stream.ui.Hints
import xyz.marclopez.stream.ui.LEAD
import xyz.marclopez.stream.ui.LEADS
import xyz.marclopez.stream.ui.NEWS
import xyz.marclopez.stream.ui.Navigator
import xyz.marclopez.stream.ui.Route
import xyz.marclopez.stream.ui.beside
import xyz.marclopez.stream.ui.hintDue
import xyz.marclopez.stream.ui.nextIn
import xyz.marclopez.stream.ui.nextSleep
import xyz.marclopez.stream.ui.place
import java.nio.file.Files

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class WatchingTest {
    private val dir = Files.createTempDirectory("rewind").toFile().resolve("one")
    private var now = 1_000_000L

    /** Never ends and never sends anything: the test itself writes. */
    private class Silent(private val length: Long = C.LENGTH_UNSET.toLong()) : BaseDataSource(true) {
        override fun open(dataSpec: DataSpec) = length
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int { Thread.sleep(60_000); return -1 }
        override fun getUri(): Uri? = null
        override fun close() {}
    }
    private fun rewind(ram: Long, disk: Long) = Rewind(dir, ram, disk, size = 100) { now }.also { assertEquals(0L, it.open({ Silent() }, DataSpec(Uri.EMPTY))) }
    /** A second passes with each hundred bytes, all of which say which hundred it was. */
    private fun Rewind.second(n: Int) { write(ByteArray(100) { n.toByte() }, 100); now += 1000 }
    private fun Rewind.at(p: Long): Pair<Int, Long> { val b = ByteArray(10); val (n, next) = read(p, b, 0, 10); assertEquals(10, n); return b[0].toInt() to next }

    @Test fun ordinaryWatchingWritesNothing() {
        val r = rewind(300, 1000)
        repeat(20) { r.second(it); r.read(it * 100L, ByteArray(100), 0, 100) }
        assertEquals(0, r.stored); assertFalse(dir.exists())
        assertTrue(r.held <= 300)
    }

    @Test fun aPausedChannelMovesToStorageAndIsReadBack() {
        val r = rewind(300, 1000)
        r.second(0); r.read(0, ByteArray(100), 0, 100)
        for (i in 1..9) r.second(i)
        assertTrue(r.stored > 0); assertTrue(r.held <= 300)
        for (i in 1..9) assertEquals(i, r.at(i * 100L).first)
    }

    @Test fun storageStaysWithinItsLimitAndReadingSkipsWhatIsGone() {
        val r = rewind(300, 400)
        repeat(50) { r.second(it) }
        assertTrue("${r.stored}", r.stored <= 400)
        assertTrue(dir.list()!!.size <= 4)
        val (oldest, next) = r.at(0)
        assertEquals(43, oldest); assertEquals(4310L, next)
    }

    @Test fun withoutStorageOnlyMemoryIsUsed() {
        val r = rewind(300, 0)
        repeat(50) { r.second(it) }
        assertEquals(0, r.stored); assertFalse(dir.exists()); assertEquals(47, r.at(0).first)
    }

    @Test fun goingBackFindsTheMoment() {
        val r = rewind(3000, 0)
        repeat(20) { r.second(it) }
        assertEquals(1_010_000L, r.startFrom(1_010_400)); assertEquals(1000L, r.open({ error("no second connection") }, DataSpec(Uri.EMPTY)))
        assertEquals("no earlier than there is", 1_000_000L, r.startFrom(5))
    }

    @Test fun aFileOfKnownLengthIsLeftAlone() {
        val r = Rewind(dir, 300, 300, 100) { now }
        assertNull(r.open({ Silent(5000) }, DataSpec(Uri.EMPTY))); assertTrue(r.direct)
    }

    @Test fun closingRemovesTheFiles() {
        val r = rewind(300, 1000)
        repeat(9) { r.second(it) }
        assertTrue(dir.exists()); r.close()
        repeat(50) { if (dir.exists()) Thread.sleep(20) }
        assertFalse(dir.exists())
    }

    @Test fun storageIsNeverFilled() {
        val mb = 1024L * 1024
        assertEquals(0, rewindBudget(100 * mb)); assertEquals(0, rewindBudget(450 * mb))
        assertEquals(193 * mb, rewindBudget(786 * mb)); assertEquals(256 * mb, rewindBudget(20_000 * mb))
    }

    @Test fun programmesAreSortedByWhatTheyAre() {
        fun g(title: String, channel: String = "La 1", category: String = "Generalistas", desc: String? = null) = genreOf(title, desc, channel, category)
        assertEquals(Genre.FOOTBALL, g("LaLiga: Betis - Girona")); assertEquals(Genre.FOOTBALL, g("Fútbol: Copa del Rey"))
        assertEquals(Genre.FOOTBALL, g("El partido", "Sport 1", "Deportes", "Partido de fútbol de la jornada 12"))
        assertEquals(Genre.SPORT, g("NFL Football: Bears at Packers")); assertEquals(Genre.SPORT, g("Magazine", "Eurosport 1", "Deportes"))
        assertEquals(Genre.NEWS, g("Telediario 1")); assertEquals(Genre.NEWS, g("Telenotícies vespre", "TV3")); assertEquals(Genre.NEWS, g("La tarde", "24 Horas", "Noticias"))
        assertEquals(Genre.FILMS, g("Casablanca", "Canal Cine", "Cine y series")); assertEquals(Genre.KIDS, g("Bluey", "Clan", "Infantil"))
        assertEquals(Genre.OTHER, g("Saber y ganar")); assertEquals("part of a word does not count", Genre.OTHER, g("Transporte público"))
    }

    @Test fun oneBigPictureAndTheOthersSmall() {
        for (n in 1..4) {
            val all = (0 until n).map { place(n, it) }
            for (a in all) { assertTrue(a[0] >= 0 && a[1] >= 0 && a[0] + a[2] <= 1.001 && a[1] + a[3] <= 1.001); assertEquals("keeps its shape", a[2], a[3], .001f) }
            for (a in all.drop(1)) { assertTrue("the first is the big one", all[0][2] > a[2] * 1.9f); assertEquals("in a row", all[1][1], a[1], .001f) }
            // Two lie one over the other; more never do.
            if (n > 2) for (a in all) for (b in all) if (a !== b) assertTrue(a[0] + a[2] <= b[0] + .001 || b[0] + b[2] <= a[0] + .001 || a[1] + a[3] <= b[1] + .001 || b[1] + b[3] <= a[1] + .001)
        }
        for (n in 1..2) assertArrayEquals(floatArrayOf(0f, 0f, 1f, 1f), place(n, 0), 0f)
        assertEquals(.75f, place(3, 0)[2], .001f); assertEquals(2 / 3f, place(4, 0)[2], .001f)
    }

    @Test fun arrowsGoFromPictureToPicture() {
        val left = -1 to 0; val right = 1 to 0; val up = 0 to -1; val down = 0 to 1
        fun go(n: Int, i: Int, d: Pair<Int, Int>) = beside(n, i, d.first, d.second)
        for (d in listOf(left, right, up, down)) assertNull(go(1, 0, d))
        assertEquals(1, go(2, 0, right)); assertEquals(1, go(2, 0, down)); assertNull(go(2, 0, left)); assertNull(go(2, 0, up))
        assertEquals(0, go(2, 1, left)); assertEquals(0, go(2, 1, up)); assertNull(go(2, 1, right)); assertNull(go(2, 1, down))
        for (n in 3..4) {
            assertTrue(go(n, 0, down)!! in 1 until n); assertNull(go(n, 0, left)); assertNull(go(n, 0, right)); assertNull(go(n, 0, up))
            for (i in 1 until n) { assertEquals(0, go(n, i, up)); assertNull(go(n, i, down)) }
            assertNull(go(n, 1, left)); assertEquals(2, go(n, 1, right)); assertEquals(1, go(n, 2, left)); assertNull(go(n, n - 1, right))
        }
    }

    @Test fun theNextEpisodeIsOfferedOnlyAtTheEnd() {
        val length = 22 * 60_000L
        assertNull(nextIn(0, length, 1f)); assertNull(nextIn(length - 31_000, length, 1f)); assertNull(nextIn(0, 0, 1f)); assertNull(nextIn(0, -1, 1f))
        assertEquals(30, nextIn(length - 30_000, length, 1f)); assertEquals(1, nextIn(length - 200, length, 1f)); assertEquals(0, nextIn(length + 50, length, 1f))
        assertEquals(15, nextIn(length - 30_000, length, 2f))
        // Skipping ahead from the offer always leaves the episode watched, which takes more than 95 %.
        for (l in listOf(60_000L, 5 * 60_000L, length, 3 * 3_600_000L)) { val first = (0..l step 100).first { nextIn(it, l, 1f) != null }; assertTrue(first.toDouble() / l > .95) }
    }

    @Test fun theNextEpisodeIsOfferedWhenTheSeriesSaysSo() {
        val length = 22 * 60_000L
        assertNull(nextIn(length - 121_000, length, 1f, 120)); assertEquals(120, nextIn(length - 120_000, length, 1f, 120)); assertEquals(60, nextIn(length - 120_000, length, 2f, 120))
        assertNull(nextIn(length - 11_000, length, 1f, 10)); assertEquals(10, nextIn(length - 10_000, length, 1f, 10))
        // Never in the first half of a very short one.
        assertNull(nextIn(119_000, 240_000, 1f, 300)); assertEquals(120, nextIn(120_000, 240_000, 1f, 300))
        assertTrue(LEAD in LEADS); assertEquals(LEADS.sorted().distinct(), LEADS)
    }

    @Test fun sleepTimerGoesRound() { assertEquals(listOf(15, 30, 45, 60, 90, 120, 0), generateSequence(nextSleep(0)) { nextSleep(it) }.take(7).toList()); assertEquals(30, nextSleep(22)) }

    @Test fun someoneNewGetsTipsAndSomeoneUpdatingGetsTheNews() {
        assertEquals(Hint.TIPS, hintDue("due", ""))
        assertEquals(Hint.NEWS, hintDue("done", ""))
        assertEquals(Hint.NEWS, hintDue("done", "1.0"))
        assertNull(hintDue("done", NEWS))
        assertNull(hintDue("", ""))
    }

    @Test fun aCardIsShownOnceAndOnlyOnTheHomeScreen() {
        val prefs = Prefs(org.robolectric.RuntimeEnvironment.getApplication()).apply { tips = "due" }
        val nav = Navigator().apply { reset(Route.Main) }
        val hints = Hints(prefs, nav)
        assertNull(hints.now)
        hints.show(Hint.TIPS); assertEquals(Hint.TIPS, hints.now)
        nav.push(Route.How); assertNull(hints.now) // something else came on top
        nav.pop(); assertEquals(Hint.TIPS, hints.now)
        hints.second()
        assertEquals(Route.Help, nav.top.route); assertNull(hints.now)
        nav.pop(); assertNull(hints.now)
        assertNull(hintDue(prefs.tips, prefs.news)) // nor the news, to somebody who has just arrived
    }
}
