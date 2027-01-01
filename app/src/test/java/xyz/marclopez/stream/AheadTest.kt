package xyz.marclopez.stream

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import xyz.marclopez.stream.ui.after
import xyz.marclopez.stream.ui.ahead

@OptIn(ExperimentalCoroutinesApi::class)
class AheadTest {
    @Test fun loadsInOrderAFewAtATimeAndNothingTwice() = runTest {
        val seen = mutableListOf<Int>(); var now = 0; var most = 0
        val list = MutableStateFlow((1..10).toList())
        val job = launch { list.ahead(3) { seen += it; most = maxOf(most, ++now); delay(100); now-- } }
        advanceUntilIdle()
        assertEquals((1..10).toList(), seen); assertEquals(3, most)
        list.value = (5..12).toList(); advanceUntilIdle()
        assertEquals((1..12).toList(), seen)
        job.cancel()
    }

    @Test fun movingOnDropsWhatWasWaiting() = runTest {
        val seen = mutableListOf<Int>()
        val list = MutableStateFlow((1..10).toList())
        val job = launch { list.ahead(2) { seen += it; delay(100) } }
        runCurrent(); list.value = listOf(50, 51); advanceUntilIdle()
        assertEquals(listOf(1, 2, 50, 51), seen)
        job.cancel()
    }

    @Test fun leavingTheScreenStopsIt() = runTest {
        val seen = mutableListOf<Int>()
        val job = launch { MutableStateFlow((1..10).toList()).ahead(2) { seen += it; delay(100) } }
        runCurrent(); job.cancel(); advanceUntilIdle()
        assertEquals(listOf(1, 2), seen)
    }

    @Test fun theNextOnesStayInsideTheList() {
        val l = (0..9).toList()
        assertEquals(listOf(4, 5), l.after(3, 2)); assertEquals(listOf(9), l.after(8, 5))
        assertEquals(emptyList<Int>(), l.after(9, 5)); assertEquals(emptyList<Int>(), l.after(30, 5)); assertEquals(listOf(0, 1), l.after(-1, 2))
    }

    @Test fun smallerPostersOnlyWhereTheyExist() {
        val t = "https://image.tmdb.org/t/p"
        assertEquals("$t/w342/a.jpg", posterFor("$t/original/a.jpg", 236))
        assertEquals("$t/w342/a.jpg", posterFor("$t/w600_and_h900_bestv2/a.jpg", 236))
        assertEquals("never a bigger one", "$t/w185/a.jpg", posterFor("$t/w185/a.jpg", 236))
        assertEquals("$t/original/a.jpg", posterFor("$t/original/a.jpg", 2000))
        for (u in listOf("http://my.server/images/a.jpg", "http://my.server/x?u=https://image.tmdb.org/t/p/original/a.jpg")) assertEquals(u, posterFor(u, 236))
    }

    @Test fun picturesLeaveRoomOnASmallDevice() {
        val mb = 1024L * 1024
        assertEquals(100 * mb, pictureBudget(200 * mb)); assertEquals(200 * mb, pictureBudget(1600 * mb)); assertEquals(400 * mb, pictureBudget(50_000 * mb))
    }
}
