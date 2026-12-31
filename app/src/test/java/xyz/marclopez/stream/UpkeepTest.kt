package xyz.marclopez.stream

import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class UpkeepTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val day = 24 * 3_600_000L
    private val new = Newer("3.0", 0)

    @Test fun itIsOffUntilTurnedOn() {
        assertFalse(Prefs(context).autoUpdate)
        Prefs(context).autoUpdate = true; assertTrue(Prefs(context).autoUpdate)
    }

    @Test fun whatWasFoundIsKeptAndForgottenWhenTurnedOff() {
        val p = Prefs(context); p.autoUpdate = true; p.newer = new.copy(tell = true)
        assertEquals(new.copy(tell = true), Prefs(context).newer)
        p.autoUpdate = false; assertNull(Prefs(context).newer)
    }

    @Test fun itInstallsOnlyWhileNobodyUsesIt() {
        assertEquals(Plan.INSTALL, plan(new, 0, silent = true, busy = false))
        assertEquals(Plan.WAIT, plan(new, 0, silent = true, busy = true))
    }

    @Test fun whereAndroidAlwaysAsksItIsToldOnce() {
        for (busy in listOf(true, false)) {
            assertEquals(Plan.TELL, plan(new, 0, silent = false, busy = busy))
            assertEquals(Plan.NOTHING, plan(new.copy(tell = true, told = true), 9 * day, silent = false, busy = busy))
        }
    }

    @Test fun whatAndroidRefusedIsNotTriedAgain() {
        assertEquals(Plan.TELL, plan(new.copy(refused = true), 0, silent = true, busy = false))
        assertEquals(Plan.NOTHING, plan(new.copy(refused = true, tell = true, told = true), 9 * day, silent = true, busy = false))
    }

    @Test fun afterThreeDaysWithoutAChanceItIsTold() {
        assertEquals(Plan.WAIT, plan(new, 3 * day - 1, silent = true, busy = true))
        assertEquals(Plan.TELL, plan(new, 3 * day, silent = true, busy = true))
        assertEquals("told, and still waiting for its chance", Plan.WAIT, plan(new.copy(tell = true, told = true), 4 * day, silent = true, busy = true))
        assertEquals(Plan.INSTALL, plan(new.copy(tell = true, told = true), 4 * day, silent = true, busy = false))
    }

    private fun updates(answer: (String) -> Pair<Int, String>) = Updates(context, OkHttpClient.Builder().addInterceptor { c ->
        val (code, text) = answer(c.request().url.toString())
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").apply { if (code == 302) header("Location", text) }.body((if (code == 302) "" else text).toResponseBody()).build()
    }.build())
    private val page = "https://github.com/marclopezsoler/iptv-player-android-tv/releases"

    @Test fun lookingAsksOnlyForTheVersion() = runBlocking {
        val asked = mutableListOf<String>()
        val u = updates { asked += it; 302 to "$page/tag/v99.0" }
        assertEquals("99.0", u.look()); assertEquals(listOf("$page/latest"), asked)
    }

    @Test fun gitHubIsAskedOnceADay() {
        assertTrue(due(0, 9 * day)); assertFalse(due(9 * day, 9 * day + day / 2)); assertTrue(due(9 * day, 10 * day))
        assertTrue("the clock was set back", due(9 * day, 2 * day))
    }

    @Test fun aSecondDownloadDoesNotStartBesideTheFirst() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>(); var asked = 0
        val u = updates { asked++; runBlocking { gate.await() }; 404 to "" }
        val f = Updates.State.Found("99.0", emptyList())
        val first = launch(kotlinx.coroutines.Dispatchers.IO) { u.fetch(f) }
        kotlinx.coroutines.withTimeout(5000) { while (asked == 0) kotlinx.coroutines.delay(10) }
        val second = launch(kotlinx.coroutines.Dispatchers.IO) { u.fetch(f) }
        kotlinx.coroutines.delay(300); gate.complete(Unit); first.join(); second.join()
        assertEquals(1, asked)
    }

    @Test fun lookingInVainShowsNothing() = runBlocking {
        for (u in listOf(updates { throw IOException("no network") }, updates { 302 to "https://evil.example/tag/v99.0" }, updates { 302 to "$page/tag/v0.0" })) {
            assertNull(u.look()); assertEquals(Updates.State.Idle, u.state)
        }
    }

    @Test fun theDailyLookIsOnlyPlannedWhileItIsOn() {
        val jobs = context.getSystemService(JobScheduler::class.java)
        Upkeep.settle(context, true); val j = jobs.allPendingJobs.single()
        assertEquals(day, j.intervalMillis); assertTrue(j.isPersisted); assertNotNull(j.requiredNetwork)
        Upkeep.settle(context, true); assertEquals(1, jobs.allPendingJobs.size)
        Upkeep.settle(context, false); assertTrue(jobs.allPendingJobs.isEmpty())
    }
}
