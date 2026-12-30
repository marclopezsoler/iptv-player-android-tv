package xyz.marclopez.stream

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BellTest {
    private val min = 60_000L
    private val now = 1_800_000_000_000L
    private fun at(minutes: Int, profile: Long = 1) = Reminder(profile, "7", "La 1", "Match", now + minutes * min)

    @Test fun announcedFromFiveMinutesBeforeToTenAfter() {
        fun isDue(m: Int) = due(listOf(at(m)), 1, emptySet(), now).isNotEmpty()
        assertFalse(isDue(6)); assertTrue(isDue(5)); assertTrue(isDue(0)); assertTrue(isDue(-9)); assertFalse(isDue(-10))
        assertEquals("another profile's stay quiet", emptyList<Reminder>(), due(listOf(at(1, 2)), 1, emptySet(), now))
        assertEquals("once", emptyList<Reminder>(), due(listOf(at(1)), 1, setOf(at(1).told), now))
        assertEquals(listOf(at(1), at(3)), due(listOf(at(3), at(30), at(1)), 1, emptySet(), now))
    }

    @Test fun theAlarmIsForTheNextOne() {
        assertEquals(now + 25 * min, nextBell(listOf(at(90), at(30), at(3), at(20, 2)), 1, emptySet(), now))
        assertNull(nextBell(listOf(at(3)), 1, emptySet(), now)); assertNull(nextBell(listOf(at(30)), 1, setOf(at(30).told), now))
    }

    @Test fun aLinkKeepsTheStart() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        val l = ShelfLink(3, Kind.LIVE, "7", now)
        assertEquals(l, ShelfLink.from(l.intent(c)))
        assertFalse("cards on the home screen stay as they were", ShelfLink(3, Kind.LIVE, "7").intent(c).hasExtra("start"))
    }
}

