package xyz.marclopez.stream

import org.junit.Assert.*
import org.junit.Test
import xyz.marclopez.stream.catalog.Reminder

class DiaryTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L
    private val match = Reminder(1, "7", "Movistar Plus+", "Efes vs. Barça", now + hour)
    private val page = Diary.page(match, now + 3 * hour to "Euroliga (J20)")
    private fun Turn.all() = listOf(add, change, drop, forget)
    private val key = listOf(match.told); private val no = emptyList<String>()

    @Test fun aPageTellsWhatTheGuideKnows() {
        assertEquals(Page("Efes vs. Barça", now + hour, now + 3 * hour, "Movistar Plus+\n\nEuroliga (J20)", true), page)
        assertEquals("a guess without the guide", now + hour + USUAL, Diary.page(match, null).stop)
        assertEquals("an end before the start is none", now + hour + USUAL, Diary.page(match, now to null).stop)
        assertEquals("no title", "Movistar Plus+" to "", Diary.page(match.copy(title = ""), null).let { it.title to it.text })
    }

    @Test fun addedOnceThenLeftAlone() {
        assertEquals(listOf(key, no, no, no), turn(mapOf(match.told to page), emptyMap(), 5, now).all())
        assertEquals(listOf(no, no, no, no), turn(mapOf(match.told to page), mapOf(match.told to Jotted(9, 5, page.print)), 5, now).all())
        assertEquals("nothing is known about its channel", listOf(no, no, no, no), turn(mapOf(match.told to null), emptyMap(), 5, now).all())
        assertEquals("too late", listOf(no, no, no, no), turn(mapOf(match.told to page), emptyMap(), 5, now + hour).all())
    }

    @Test fun followsTheGuideButNotAGuess() {
        val guess = Diary.page(match, null)
        assertEquals(listOf(no, key, no, no), turn(mapOf(match.told to page), mapOf(match.told to Jotted(9, 5, guess.print)), 5, now).all())
        assertEquals("the guide is gone", listOf(no, no, no, no), turn(mapOf(match.told to guess), mapOf(match.told to Jotted(9, 5, page.print)), 5, now).all())
        assertEquals("somebody else's event", listOf(no, no, no, no), turn(mapOf(match.told to page), mapOf(match.told to Jotted(0, 5, guess.print)), 5, now).all())
    }

    @Test fun takenOutWithTheReminder() {
        val have = mapOf(match.told to Jotted(9, 5, page.print))
        assertEquals(listOf(no, no, key, no), turn(emptyMap(), have, 5, now).all())
        assertEquals("turned off", listOf(no, no, key, no), turn(emptyMap(), have, null, now).all())
        assertEquals("unknown for a moment", listOf(no, no, no, no), turn(mapOf(match.told to null), have, 5, now).all())
        assertEquals("what has begun stays", listOf(no, no, no, key), turn(emptyMap(), have, 5, now + hour).all())
        assertEquals("another calendar", listOf(key, no, key, no), turn(mapOf(match.told to page), have, 6, now).all())
    }
}
