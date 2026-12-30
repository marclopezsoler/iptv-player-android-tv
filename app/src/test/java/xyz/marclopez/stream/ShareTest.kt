package xyz.marclopez.stream

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import xyz.marclopez.stream.share.*
import xyz.marclopez.stream.ui.Arrival
import xyz.marclopez.stream.ui.settle
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class ShareTest {
    private val phone = Link.Me("aa", "Phone"); private val tv = Link.Me("bb", "TV")
    private val what = Handed("MOVIE", "10", "Hero", at = 5000)

    private class Ends(val a: Socket, val b: Socket)
    private fun ends() = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { s -> val a = Socket(s.inetAddress, s.localPort); Ends(a, s.accept()) }.also { it.a.soTimeout = 3000; it.b.soTimeout = 3000 }

    private suspend fun visit(s: Socket, known: Paired?, seen: MutableList<Handed> = mutableListOf(), says: Answer = Answer.PLAYING, pairing: (suspend (String, String) -> Boolean)? = null): Paired? {
        var got: Paired? = null
        try { Link.within(s, 5000) { Link.receive(s, tv, { id -> known?.takeIf { it.id == id } }, pairing, { got = it }) { what, _ -> seen += what; says } } } catch (_: Exception) { }
        return got
    }

    private suspend fun paired(numbers: MutableList<String> = mutableListOf(), phoneSays: Boolean = true, tvSays: Boolean = true): Pair<Paired?, Paired?> = coroutineScope {
        val e = ends()
        val there = async(Dispatchers.IO) { visit(e.b, null) { n, x -> assertEquals("Phone", n); synchronized(numbers) { numbers += x }; tvSays } }
        val here = try { Link.within(e.a, 5000) { Link.pair(e.a, phone, true) { _, x -> synchronized(numbers) { numbers += x }; phoneSays } } } catch (_: Exception) { null }
        here to there.await()
    }

    @Test fun bothShowTheSameNumberAndThenTrustEachOther() = runBlocking {
        val numbers = mutableListOf<String>()
        val (a, b) = paired(numbers)
        assertEquals(1, numbers.toSet().size); assertTrue(numbers[0].matches(Regex("\\d{6}")))
        assertEquals(a!!.key, b!!.key); assertEquals("bb" to "aa", a.id to b.id)
        val e = ends(); val seen = mutableListOf<Handed>()
        val there = async(Dispatchers.IO) { visit(e.b, b, seen) }
        assertEquals(Answer.PLAYING, Link.within(e.a, 5000) { Link.send(e.a, phone, a, what) })
        there.await(); assertEquals(listOf(what), seen)
        assertNotEquals("a new secret every time", a.key, paired().first!!.key)
    }

    @Test fun aNoOnEitherSideTrustsNobody() = runBlocking {
        assertEquals(null to null, paired(phoneSays = false))
        assertEquals(null to null, paired(tvSays = false))
    }

    @Test fun nobodyPairsUnlessTheScreenIsOpen() = runBlocking {
        val e = ends(); val there = async(Dispatchers.IO) { visit(e.b, null) }
        assertNull(runCatching { Link.within(e.a, 3000) { Link.pair(e.a, phone, true) { _, _ -> true } } }.getOrNull())
        assertNull(there.await())
    }

    @Test fun somebodyInBetweenMakesTheNumbersDiffer() = runBlocking {
        repeat(5) {
            val left = ends(); val right = ends(); val numbers = java.util.Collections.synchronizedList(mutableListOf<String>())
            val say: suspend (String, String) -> Boolean = { _, x -> numbers += x; delay(300); false }
            listOf(
                async(Dispatchers.IO) { runCatching { Link.within(left.a, 3000) { Link.pair(left.a, phone, true, say) } } },
                async(Dispatchers.IO) { runCatching { Link.receive(left.b, tv, { null }, { _, _ -> delay(600); true }, {}) { _, _ -> Answer.PLAYING } } }, // pretends to be the TV
                async(Dispatchers.IO) { runCatching { Link.within(right.a, 3000) { Link.pair(right.a, phone, true) { _, _ -> delay(600); true } } } }, // and the phone
                async(Dispatchers.IO) { visit(right.b, null, pairing = say) },
            ).forEach { it.await() }
            assertEquals(2, numbers.size); assertNotEquals(numbers[0], numbers[1])
        }
    }

    /** Passes everything on between the two, noting what the phone says. */
    private fun relay(from: Socket, to: Socket, change: (ByteArray) -> ByteArray = { it }): ByteArrayOutputStream {
        val log = ByteArrayOutputStream()
        fun copy(a: Socket, b: Socket, up: Boolean) = Thread { runCatching { val x = ByteArray(4096); while (true) { val n = a.getInputStream().read(x); if (n < 0) break; var d = x.copyOf(n); if (up) { log.write(d); d = change(d) }; b.getOutputStream().write(d) } } }.apply { isDaemon = true }.start()
        copy(from, to, true); copy(to, from, false)
        return log
    }

    @Test fun aRecordedOrAlteredHandOverDoesNothingAndSaysNothing() = runBlocking {
        val (a, b) = paired(); val seen = mutableListOf<Handed>()
        val l = ends(); val r = ends(); val log = relay(l.b, r.a)
        val there = async(Dispatchers.IO) { visit(r.b, b, seen) }
        assertEquals(Answer.PLAYING, Link.within(l.a, 5000) { Link.send(l.a, phone, a!!, what) }); there.await()
        assertEquals(1, seen.size)
        for (word in listOf("Hero", "MOVIE", a!!.key)) assertFalse(word, String(log.toByteArray(), Charsets.ISO_8859_1).contains(word))
        val again = ends(); val second = async(Dispatchers.IO) { visit(again.b, b, seen) }
        again.a.getOutputStream().write(log.toByteArray()); second.await()
        assertEquals("played once only", 1, seen.size)
        val l2 = ends(); val r2 = ends(); relay(l2.b, r2.a) { d -> if (d.size > 60) d.also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() } else d }
        val third = async(Dispatchers.IO) { visit(r2.b, b, seen) }
        assertNotEquals(Answer.PLAYING, runCatching { Link.within(l2.a, 4000) { Link.send(l2.a, phone, a, what) } }.getOrNull()); third.await()
        assertEquals(1, seen.size)
    }

    @Test fun aTvThatIsPlayingSaysSoAndAnOlderPhoneStillUnderstands() = runBlocking {
        val (a, b) = paired()
        suspend fun ask(how: String, says: Answer): Answer {
            val e = ends(); val there = async(Dispatchers.IO) { visit(e.b, b, says = says) }
            return Link.within(e.a, 5000) { Link.send(e.a, phone, a!!, what.copy(how = how)) }.also { there.await() }
        }
        for (x in listOf(Answer.PLAYING, Answer.MISSING, Answer.SILENT, Answer.BUSY, Answer.FULL)) assertEquals(x, ask(Handed.ASKS, x))
        assertEquals(Answer.DECLINED, ask(Handed.BESIDE, Answer.DECLINED))
        assertEquals("an older phone", Answer.SILENT, ask("", Answer.DECLINED))
        assertEquals("nothing new for an older TV", false, kotlinx.serialization.json.Json.encodeToString(what).contains("how"))
    }

    @Test fun nothingIsThrownOutWithoutAYes() {
        for (wish in Arrival.entries) assertEquals(Arrival.REPLACE, settle(busy = false, room = false, wish))
        assertEquals(Arrival.ASK, settle(busy = true, room = true, Arrival.ASK))
        assertEquals(Arrival.ADD, settle(busy = true, room = true, Arrival.ADD))
        assertEquals("multiview is full", Arrival.ASK, settle(busy = true, room = false, Arrival.ADD))
        assertEquals(Arrival.REPLACE, settle(busy = true, room = false, Arrival.REPLACE))
    }

    @Test fun strangersAndNonsenseAreTurnedAway() = runBlocking {
        val (a, _) = paired(); val seen = mutableListOf<Handed>()
        val e = ends(); val there = async(Dispatchers.IO) { visit(e.b, null, seen) }
        assertEquals(Answer.STRANGER, Link.within(e.a, 3000) { Link.send(e.a, phone, a!!, what) }); there.await()
        // The right name with the wrong secret.
        val f = ends(); val other = async(Dispatchers.IO) { visit(f.b, Paired("aa", "00".repeat(32), "Phone"), seen) }
        assertNotEquals(Answer.PLAYING, runCatching { Link.within(f.a, 3000) { Link.send(f.a, phone, a!!, what) } }.getOrNull()); other.await()
        for (junk in listOf(ByteArray(0), ByteArray(3), ByteArray(70_000) { -1 }, "GET / HTTP/1.1\r\n\r\n".toByteArray())) {
            val g = ends(); val t = async(Dispatchers.IO) { visit(g.b, a, seen) { _, _ -> true } }
            runCatching { g.a.getOutputStream().write(junk) }; g.a.close(); assertNull(t.await())
        }
        assertTrue(seen.isEmpty())
    }

    @Test fun onlyTheSameNetworkMayKnock() {
        for (ok in listOf("192.168.1.20", "10.0.2.16", "172.16.3.4", "169.254.1.1", "fe80::1", "fd00::1")) assertTrue(ok, Link.near(InetAddress.getByName(ok)))
        for (no in listOf("8.8.8.8", "172.32.0.1", "2001:4860:4860::8888")) assertFalse(no, Link.near(InetAddress.getByName(no)))
    }

    @Test fun namesFromOutsideStayOnOneShortLine() {
        assertEquals("Living roomx", Link.clean(" Living\n room\u202Ex "))
        assertEquals(40, Link.clean("a".repeat(500)).length)
    }
}
