package xyz.marclopez.stream

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import xyz.marclopez.stream.catalog.Note
import xyz.marclopez.stream.catalog.What
import xyz.marclopez.stream.catalog.digest
import xyz.marclopez.stream.share.*
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/** Nobody has to update. What older versions really ran talks here to what this one runs. */
class OldVersionsTest {
    private class Ends(val a: Socket, val b: Socket)
    private fun ends() = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { s -> val a = Socket(s.inetAddress, s.localPort); Ends(a, s.accept()) }.also { it.a.soTimeout = 4000; it.b.soTimeout = 4000 }
    private suspend fun <T> both(here: suspend () -> T, there: suspend () -> Unit): T = coroutineScope { val t = async(Dispatchers.IO) { there() }; val h = async(Dispatchers.IO) { here() }; h.await().also { t.await() } }

    private val key = "ab".repeat(32)
    private val me = Link.Me("aa", "New")
    private val them = Paired("bb", key, "Old", true)
    private val mine = listOf(Note("fav", "MOVIE|1", 5), Note(What.LEAD, "9", 6, length = 30), Note(What.REMINDER, "1900000000000|c", 7, text = "t", more = "n"), Note("seen", "MOVIE|2", 8, from = 10, length = 100))
    private inner class NewBook : Book {
        val got = ArrayList<Note>()
        override suspend fun profiles(peer: String) = setOf("p")
        override suspend fun read(profile: String, peer: String) = mine
        override suspend fun merge(profile: String, notes: List<Note>, peer: String) { got += notes }
    }

    private class Book25(val notes: List<old25.Note>) : old25.Book {
        val got = ArrayList<old25.Note>()
        override suspend fun profiles() = setOf("p")
        override suspend fun read(profile: String) = notes
        override suspend fun merge(profile: String, notes: List<old25.Note>) { got += notes }
    }

    @Test fun versionTwo5StillWorksWithThisOne() = runBlocking {
        val o = old25.Paired("aa", key, "New", true); val old = old25.Link.Me("bb", "Old")
        run {
            val e = ends(); val numbers = Collections.synchronizedList(ArrayList<String>()); var there: old25.Paired? = null
            val here = both({ Link.pair(e.a, me, true) { _, n -> numbers += n; true } }) { old25.Link.receive(e.b, old, { null }, { _, n -> numbers += n; true }, { there = it }) { _ -> true } }
            assertEquals(there!!.key, here!!.key); assertEquals(1, numbers.toSet().size)
        }
        run {
            val e = ends(); val seen = ArrayList<String>()
            assertEquals(Answer.PLAYING, both({ Link.send(e.a, me, them, Handed("MOVIE", "10", "Hero", at = 5)) }) { old25.Link.receive(e.b, old, { o }, null, { }) { h -> seen += h.title; true } })
            assertEquals(listOf("Hero"), seen)
        }
        run {
            val e = ends(); val seen = ArrayList<String>()
            assertEquals(old25.Answer.PLAYING, both({ old25.Link.send(e.a, old, o, old25.Handed("MOVIE", "10", "Hero")) }) { Link.receive(e.b, me, { them }, null, { }) { h, _ -> seen += h.title; Answer.PLAYING } })
            assertEquals(listOf("Hero"), seen)
        }
        for (fromHere in listOf(true, false)) {
            val e = ends(); val x = NewBook(); val y = Book25(listOf(old25.Note("fav", "MOVIE|7", 5), old25.Note("in", "3|MOVIE|1", 6, text = "x")))
            if (fromHere) assertEquals(Synced.DONE, both({ Link.sync(e.a, me, them, x) }) { old25.Link.receive(e.b, old, { o }, null, { }, y) { _ -> true } })
            else assertEquals(old25.Synced.DONE, both({ old25.Link.sync(e.a, old, o, y) }) { Link.receive(e.b, me, { them }, null, { }, x) { _, _ -> Answer.PLAYING } })
            assertEquals(listOf("MOVIE|7", "3|MOVIE|1"), x.got.map { it.key }); assertEquals(mine.map { it.key }, y.got.map { it.key })
        }
        // Equal notes count as equal in both, or everything would be sent again every time.
        assertEquals(old25.digest(listOf(old25.Note("fav", "MOVIE|1", 5, text = "a"))), digest(listOf(Note("fav", "MOVIE|1", 5, text = "a"))))
    }

    private class Book27(val notes: List<old27.Note>) : old27.Book {
        val got = ArrayList<old27.Note>()
        override suspend fun profiles(peer: String) = setOf("p")
        override suspend fun read(profile: String, peer: String) = notes
        override suspend fun merge(profile: String, notes: List<old27.Note>, peer: String) { got += notes }
    }

    @Test fun versionTwo7StillWorksWithThisOne() = runBlocking {
        val o = old27.Paired("aa", key, "New", true); val old = old27.Link.Me("bb", "Old")
        run {
            val e = ends(); val numbers = Collections.synchronizedList(ArrayList<String>()); var there: old27.Paired? = null
            val here = both({ Link.pair(e.a, me, true) { _, n -> numbers += n; true } }) { old27.Link.receive(e.b, old, { null }, { _, n -> numbers += n; true }, { there = it }) { _ -> true } }
            assertEquals(there!!.key, here!!.key); assertEquals(1, numbers.toSet().size)
        }
        run {
            val e = ends(); val seen = ArrayList<String>()
            assertEquals(Answer.PLAYING, both({ Link.send(e.a, me, them, Handed("MOVIE", "10", "Hero", at = 5)) }) { old27.Link.receive(e.b, old, { o }, null, { }) { h -> seen += h.title; true } })
            assertEquals(listOf("Hero"), seen)
        }
        run {
            val e = ends(); val seen = ArrayList<String>()
            assertEquals(old27.Answer.PLAYING, both({ old27.Link.send(e.a, old, o, old27.Handed("MOVIE", "10", "Hero")) }) { Link.receive(e.b, me, { them }, null, { }) { h, _ -> seen += h.title; Answer.PLAYING } })
            assertEquals(listOf("Hero"), seen)
        }
        for (fromHere in listOf(true, false)) {
            val e = ends(); val x = NewBook(); val y = Book27(listOf(old27.Note("fav", "MOVIE|7", 5), old27.Note("in", "3|MOVIE|1", 6, text = "x")))
            if (fromHere) assertEquals(Synced.DONE, both({ Link.sync(e.a, me, them, x) }) { old27.Link.receive(e.b, old, { o }, null, { }, y) { _ -> true } })
            else assertEquals(old27.Synced.DONE, both({ old27.Link.sync(e.a, old, o, y) }) { Link.receive(e.b, me, { them }, null, { }, x) { _, _ -> Answer.PLAYING } })
            assertEquals(listOf("MOVIE|7", "3|MOVIE|1"), x.got.map { it.key }); assertEquals(mine.map { it.key }, y.got.map { it.key })
        }
        // Equal notes count as equal in both, or everything would be sent again every time.
        assertEquals(old27.digest(listOf(old27.Note("fav", "MOVIE|1", 5, text = "a"))), digest(listOf(Note("fav", "MOVIE|1", 5, text = "a"))))
    }

    private class Book292(val notes: List<old292.Note>) : old292.Book {
        val got = ArrayList<old292.Note>()
        override suspend fun profiles(peer: String) = setOf("p")
        override suspend fun read(profile: String, peer: String) = notes
        override suspend fun merge(profile: String, notes: List<old292.Note>, peer: String) { got += notes }
    }

    @Test fun versionTwo92StillWorksWithThisOne() = runBlocking {
        val o = old292.Paired("aa", key, "New", true); val old = old292.Link.Me("bb", "Old")
        run {
            val e = ends(); val numbers = Collections.synchronizedList(ArrayList<String>()); var there: old292.Paired? = null
            val here = both({ Link.pair(e.a, me, true) { _, n -> numbers += n; true } }) { old292.Link.receive(e.b, old, { null }, { _, n -> numbers += n; true }, { there = it }) { _, _ -> old292.Answer.PLAYING } }
            assertEquals(there!!.key, here!!.key); assertEquals(1, numbers.toSet().size)
        }
        run {
            val e = ends(); val seen = ArrayList<String>()
            assertEquals(Answer.PLAYING, both({ Link.send(e.a, me, them, Handed("MOVIE", "10", "Hero", at = 5)) }) { old292.Link.receive(e.b, old, { o }, null, { }) { h, _ -> seen += h.title; old292.Answer.PLAYING } })
            assertEquals(listOf("Hero"), seen)
        }
        run {
            val e = ends(); val seen = ArrayList<String>()
            assertEquals(old292.Answer.PLAYING, both({ old292.Link.send(e.a, old, o, old292.Handed("MOVIE", "10", "Hero")) }) { Link.receive(e.b, me, { them }, null, { }) { h, _ -> seen += h.title; Answer.PLAYING } })
            assertEquals(listOf("Hero"), seen)
        }
        for (fromHere in listOf(true, false)) {
            val e = ends(); val x = NewBook(); val y = Book292(listOf(old292.Note("fav", "MOVIE|7", 5), old292.Note("in", "3|MOVIE|1", 6, text = "x")))
            if (fromHere) assertEquals(Synced.DONE, both({ Link.sync(e.a, me, them, x) }) { old292.Link.receive(e.b, old, { o }, null, { }, y) { _, _ -> old292.Answer.PLAYING } })
            else assertEquals(old292.Synced.DONE, both({ old292.Link.sync(e.a, old, o, y) }) { Link.receive(e.b, me, { them }, null, { }, x) { _, _ -> Answer.PLAYING } })
            assertEquals(listOf("MOVIE|7", "3|MOVIE|1"), x.got.map { it.key }); assertEquals(mine.map { it.key }, y.got.map { it.key })
        }
        // Equal notes count as equal in both, or everything would be sent again every time.
        assertEquals(old292.digest(listOf(old292.Note("fav", "MOVIE|1", 5, text = "a"))), digest(listOf(Note("fav", "MOVIE|1", 5, text = "a"))))
    }

    @Test fun whatANewerVersionAddsIsPassedOver() {
        assertEquals(Handed("LIVE", "1", "a"), Words.decodeFromString(Handed.serializer(), """{"kind":"LIVE","key":"1","title":"a","later":{"x":[1]}}"""))
        assertEquals(3, Words.decodeFromString(Offer.serializer(), """{"port":3,"places":[{"id":"a","name":"b","later":1}],"later":true}""").port)
    }
}
