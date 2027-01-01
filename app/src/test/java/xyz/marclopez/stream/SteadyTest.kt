@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.marclopez.stream.player.Steady

/** How much has to be stored before playback goes on. */
@RunWith(RobolectricTestRunner::class)
class SteadyTest {
    private var live = false
    private val id = PlayerId("test")
    private val film = SinglePeriodTimeline(5_400_000_000, true, false, false, null, MediaItem.fromUri("http://provider.example/film.mkv"))
    private fun control(mb: Int = 48) = Steady(mb * 1024 * 1024) { live }.also { it.onPrepared(id) }
    private fun asked(seconds: Double, froze: Long?, speed: Float) = LoadControl.Parameters(id, film, MediaSource.MediaPeriodId(film.getUidOfPeriod(0)), 0, (seconds * 1_000_000).toLong(), speed, true, froze != null, C.TIME_UNSET, froze ?: C.TIME_UNSET)
    /** As the player does: a freeze begins with nothing stored, and it asks all along whether to go on loading. */
    private fun LoadControl.starts(seconds: Double, froze: Long? = null, speed: Float = 1f): Boolean {
        if (froze != null) shouldContinueLoading(asked(0.0, froze, speed))
        return shouldStartPlayback(asked(seconds, froze, speed))
    }

    @Test fun startingAndSkippingStayQuick() {
        val c = control()
        assertFalse(c.starts(1.0)); assertTrue(c.starts(1.3))
    }

    @Test fun afterAFreezeAFilmWaitsForMore() {
        val c = control()
        assertFalse(c.starts(3.5, froze = 1_000)); assertFalse(c.starts(9.9, froze = 1_000)); assertTrue(c.starts(10.1, froze = 1_000))
    }

    @Test fun everyFurtherFreezeWaitsLongerUpToALimit() {
        val c = control()
        assertTrue(c.starts(10.1, froze = 1_000))
        assertFalse(c.starts(19.0, froze = 60_000)); assertTrue(c.starts(20.1, froze = 60_000))
        assertFalse(c.starts(29.0, froze = 120_000)); assertTrue(c.starts(30.1, froze = 120_000))
        assertTrue(c.starts(30.1, froze = 180_000))
    }

    @Test fun askingAgainDuringOneFreezeIsStillOneFreeze() {
        val c = control()
        repeat(20) { assertFalse(c.starts(5.0, froze = 1_000)) }
        assertTrue(c.starts(10.1, froze = 1_000))
    }

    @Test fun aLongSmoothStretchIsForgiven() {
        val c = control()
        c.starts(5.0, froze = 1_000); c.starts(5.0, froze = 60_000)
        assertTrue(c.starts(10.1, froze = 60_000 + 11 * 60_000))
    }

    @Test fun anotherTitleStartsAfresh() {
        val c = control()
        c.starts(5.0, froze = 1_000); c.starts(5.0, froze = 60_000)
        c.fresh()
        assertTrue(c.starts(10.1, froze = 90_000))
    }

    @Test fun liveChannelsGoOnAsSoonAsBefore() {
        live = true
        val c = control()
        assertFalse(c.starts(2.9, froze = 1_000)); assertTrue(c.starts(3.1, froze = 1_000))
    }

    @Test fun fullMemoryNeverWaitsForWhatDoesNotFit() {
        val c = control(mb = 1)
        assertFalse(c.starts(4.0, froze = 1_000))
        val a = c.getAllocator(id); repeat(16) { a.allocate() }
        assertTrue(c.starts(4.0, froze = 1_000))
    }

    @Test fun fasterPlaybackNeedsMoreOfTheFilm() {
        val c = control()
        assertFalse(c.starts(15.0, froze = 1_000, speed = 2f)); assertTrue(c.starts(20.2, froze = 1_000, speed = 2f))
    }

    /** Ten minutes of a film from a provider that sends [pace] seconds of it per second. Returns how often it froze and for how many seconds in all. */
    private fun watch(c: LoadControl, pace: Double): Pair<Int, Double> {
        var stored = 0.0; var seen = 0.0; var now = 0L; var playing = false; var froze: Long? = null; var freezes = 0; var waited = 0.0
        while (seen < 600) {
            now += 100
            if (stored < 50) stored += pace / 10
            if (playing) {
                stored -= .1; seen += .1
                if (stored <= 0) { stored = 0.0; playing = false; froze = now; freezes++ }
            } else {
                if (froze != null) waited += .1
                playing = c.starts(stored, froze)
            }
        }
        return freezes to waited
    }

    @Test fun aProviderThatIsALittleTooSlowFreezesFarLessOften() {
        val old = DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 50_000, 1_200, 3_000).setTargetBufferBytes(48 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build().also { it.onPrepared(id) }
        val (before, waitedBefore) = watch(old, .8); val (after, waitedAfter) = watch(control(), .8)
        println("freezes: $before before, $after now; waited $waitedBefore s before, $waitedAfter s now")
        assertTrue("$before before, $after now", after * 5 <= before)
        assertTrue("$waitedBefore s before, $waitedAfter s now", waitedAfter < waitedBefore + 40)
    }
}
