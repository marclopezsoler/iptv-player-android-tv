package xyz.marclopez.stream

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.*
import java.io.IOException

/** The second half needs the servers of tools/smb: SMB_TEST=1. */
@RunWith(RobolectricTestRunner::class)
class SmbTest {
    @Test fun addressesAsTyped() {
        assertEquals(Typed("nas", "", ""), Typed.parse(" nas "))
        assertEquals(Typed("192.168.1.20", "films", "new/old ones"), Typed.parse("smb://192.168.1.20/films/new/old ones/"))
        assertEquals(Typed("NAS", "Films", ""), Typed.parse("\\\\NAS\\Films"))
        assertEquals(Typed("nas:1445", "", ""), Typed.parse("ann@nas:1445"))
        for (bad in listOf("", "  ", "http://nas/x", "my nas", "nas/x/../y")) assertNull(bad, Typed.parse(bad))
    }

    @Test fun noPathLeadsOut() {
        for (p in listOf("..", "a/../b", "a\\b", "a/./b", "a\u0000")) assertEquals(Problem.UNAVAILABLE, assertThrows(SourceException::class.java) { safe(p) }.problem)
        assertEquals(listOf("a", "b..c"), safe("a/b..c"))
    }

    @Test fun nothingButAShareListIsUnderstood() {
        val r = java.util.Random(1)
        repeat(3000) { val b = ByteArray(r.nextInt(200)).also(r::nextBytes); if (b.size > 24 && it % 2 == 0) { b.fill(0, 12, 24); b[12] = 2; b[16] = 1; b[20] = 2 }; try { ShareList.read(b) } catch (_: IOException) { } }
        assertThrows(IOException::class.java) { ShareList.ask { { -1 } } }
    }

    @Test fun nothingGoesToTheInternet() {
        val e = assertThrows(SourceException::class.java) { runBlocking { SmbStore(Place("x", host = "8.8.8.8", share = "a", user = "u", pass = "p")).list("") } }
        assertEquals(Problem.UNREACHABLE, e.problem)
    }

    // ---- With servers

    private fun servers() = assumeTrue(System.getenv("SMB_TEST") != null)
    private val main = Place("Disk", host = "127.0.0.1:1445", share = "films", user = "reader", pass = "demo-pass-1")
    private fun problem(p: Place, block: suspend SmbStore.() -> Unit = { list("") }): Problem {
        val e = assertThrows(SourceException::class.java) { runBlocking { SmbStore(p).use { it.block() } } }
        val all = generateSequence<Throwable>(e) { it.cause }.joinToString { it.toString() } + p
        for (word in listOf("demo-pass", "wrong-pass", "reader", "127.0.0.1", "films")) assertFalse(all, word in all)
        return e.problem
    }

    @Test fun listsAndReads() = servers().let { runBlocking {
        SmbStore(main).use { s ->
            assertEquals(setOf("Action", "Private", "Show 1", "big.mkv", "Why Ünï #1 100%.mkv"), s.list("").map { it.name }.toSet())
            assertTrue(s.encrypted)
            val f = s.open("big.mkv"); assertEquals(5_000_000L, f.size)
            val b = ByteArray(1000); assertEquals(1000, f.read(4_000_000, b, 0, 1000)); assertTrue(b.withIndex().all { (i, x) -> x == ((4_000_000 + i) % 251).toByte() })
            assertEquals(-1, f.read(5_000_000, b, 0, 10)); f.close()
            s.open("Why Ünï #1 100%.mkv").close()
            assertEquals(1, SmbStore(main.copy(path = "Show 1/Season 1")).use { it.list("") }.size)
        }
        val shelf = Shelf(); SmbStore(main).use { Shelver("p", "Disk", shelf).shelve(it) }
        assertEquals("the closed folder is passed over", setOf("Film A", "Show 1", "big", "Why Ünï #1 100%"), shelf.items.map { xyz.marclopez.stream.catalog.TitleCleaner.clean(it.rawTitle).title }.toSet())
    } }

    @Test fun tellsWhatIsShared() = servers().let { runBlocking {
        assertEquals("without the one that ends in $", listOf("films", "open", "other things"), SmbStore(main).use { it.shares() })
        assertEquals(listOf("films", "open", "other things"), SmbStore(Place("g", host = "127.0.0.1:1447", guest = true)).use { it.shares() })
    } }

    @Test fun olderServersAndGuests() = servers().let { runBlocking {
        SmbStore(main.copy(host = "127.0.0.1:1446")).use { assertEquals(5, it.list("").size); assertFalse(it.encrypted) }
        SmbStore(Place("g", host = "127.0.0.1:1447", share = "open", guest = true)).use { assertEquals(5, it.list("").size) }
        assertEquals("a wrong login is not turned into a guest", Problem.REJECTED, problem(main.copy(host = "127.0.0.1:1447", share = "open", user = "nobody-here")))
    } }

    @Test fun saysWhatIsWrong() {
        servers()
        assertEquals(Problem.REJECTED, problem(main.copy(pass = "wrong-pass")))
        assertEquals(Problem.UNAVAILABLE, problem(main.copy(share = "nothing")))
        assertEquals(Problem.UNAVAILABLE, problem(main) { list("not there") })
        assertEquals(Problem.REJECTED, problem(main) { list("Private") })
        assertEquals("a link out of the folder", true, problem(main) { list("Action/out") } in setOf(Problem.UNAVAILABLE, Problem.REJECTED))
        val t = System.nanoTime(); assertEquals(Problem.UNREACHABLE, problem(main.copy(host = "127.0.0.1:1499"))); assertTrue((System.nanoTime() - t) / 1e9 < 10)
        assertEquals("only the old, unsafe version", Problem.UNSUPPORTED, problem(main.copy(host = "127.0.0.1:1448")))
    }

    @Test fun nothingCanBeChanged() {
        assertTrue(Store::class.java.methods.none { m -> listOf("write", "delete", "rename", "create", "remove").any { it in m.name.lowercase() } })
    }
}
