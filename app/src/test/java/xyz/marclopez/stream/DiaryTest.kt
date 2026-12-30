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
    private val k5 = line(match.told, 5); private val k6 = line(match.told, 6); private val key = listOf(k5); private val no = emptyList<String>()

    @Test fun aPageTellsWhatTheGuideKnows() {
        assertEquals(Page("Efes vs. Barça", now + hour, now + 3 * hour, "Movistar Plus+\n\nEuroliga (J20)", true), page)
        assertEquals("a guess without the guide", now + hour + USUAL, Diary.page(match, null).stop)
        assertEquals("an end before the start is none", now + hour + USUAL, Diary.page(match, now to null).stop)
        assertEquals("no title", "Movistar Plus+" to "", Diary.page(match.copy(title = ""), null).let { it.title to it.text })
    }

    private fun jot(p: Page, id: Long = 9) = Jotted(id, 5, p.print, p.title, p.text)

    @Test fun addedOnceThenLeftAlone() {
        assertEquals(listOf(key, no, no, no), turn(mapOf(k5 to page), emptyMap(), now).all())
        assertEquals(listOf(no, no, no, no), turn(mapOf(k5 to page), mapOf(k5 to jot(page)), now).all())
        assertEquals("nothing is known about its channel", listOf(no, no, no, no), turn(mapOf(k5 to null), emptyMap(), now).all())
        assertEquals("too late", listOf(no, no, no, no), turn(mapOf(k5 to page), emptyMap(), now + hour).all())
        assertEquals("one more calendar", listOf(listOf(k6), no, no, no), turn(mapOf(k5 to page, k6 to page), mapOf(k5 to jot(page)), now).all())
    }

    @Test fun followsTheGuideButNotAGuess() {
        val guess = Diary.page(match, null)
        assertEquals(listOf(no, key, no, no), turn(mapOf(k5 to page), mapOf(k5 to jot(guess)), now).all())
        assertEquals("the guide is gone", listOf(no, no, no, no), turn(mapOf(k5 to guess), mapOf(k5 to jot(page)), now).all())
        assertEquals("somebody else's event", listOf(no, no, no, no), turn(mapOf(k5 to page), mapOf(k5 to jot(guess, 0)), now).all())
    }

    @Test fun takenOutWithTheReminder() {
        val have = mapOf(k5 to jot(page))
        assertEquals(listOf(no, no, key, no), turn(emptyMap(), have, now).all())
        assertEquals("unknown for a moment", listOf(no, no, no, no), turn(mapOf(k5 to null), have, now).all())
        assertEquals("what has begun stays", listOf(no, no, no, key), turn(emptyMap(), have, now + hour).all())
        assertEquals("another calendar", listOf(listOf(k6), no, key, no), turn(mapOf(k6 to page), have, now).all())
        val gone = mapOf(k5 to jot(page).copy(gone = true))
        assertEquals("only once", listOf(no, no, no, no), turn(emptyMap(), gone, now).all())
        assertEquals("wanted again", listOf(key, no, no, no), turn(mapOf(k5 to page), gone, now).all())
    }

    @Test fun knownAgainUnderAnotherNumber() {
        val same = Found(77, page.title, page.stop, page.text)
        assertEquals(77L, again(jot(page), page.start, listOf(Found(3, "Dinner", page.stop, ""), same))?.id)
        assertEquals("a calendar may keep the text its own way", 77L, again(jot(page), page.start, listOf(same.copy(text = "Movistar Plus+<br><br>Euroliga (J20) ")))?.id)
        assertNull("the viewer's own event of that name", again(jot(page), page.start, listOf(same.copy(text = "with friends"))))
        val old = Jotted(9, 5, page.print)
        assertEquals("written by 2.10", 77L, again(old, page.start, listOf(same))?.id)
        assertNull(again(old, page.start, listOf(same.copy(title = "Dinner"))))
    }

    @Test fun toldWhereTheViewerSaid() {
        val all = listOf(5L, 6L)
        assertEquals("set on the TV", setOf(PHONE, "5", "6"), places(null, all))
        assertEquals(setOf("6"), places(setOf("6"), all)); assertEquals(setOf(PHONE), places(setOf(PHONE), all))
        assertEquals("never nowhere", setOf(PHONE), places(setOf("6"), listOf(5)))
    }

    @Test fun aCalendarSaysWhoseItIs() {
        fun of(type: String) = Calendar(1, "x", "y", type).service { "Label".takeIf { type == "org.some" } }
        assertEquals("Google Calendar", of("com.google")); assertEquals("Samsung Calendar", of("com.osp.app.signin")); assertEquals("Outlook", of("com.microsoft.office.outlook.USER_ACCOUNT"))
        assertEquals("Exchange", of("com.google.android.gm.exchange")); assertEquals("Label", of("org.some")); assertEquals("org.other", of("org.other")); assertNull(of("LOCAL"))
    }
}
