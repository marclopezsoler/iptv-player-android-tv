package xyz.marclopez.stream

import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import xyz.marclopez.stream.Updates.State.Found
import xyz.marclopez.stream.Updates.State.Stopped
import xyz.marclopez.stream.Updates.State.Working
import xyz.marclopez.stream.Updates.Step
import xyz.marclopez.stream.Updates.Why
import xyz.marclopez.stream.ui.*
import java.io.IOException

/** What an update tells while it happens. */
@RunWith(RobolectricTestRunner::class)
class StepsTest {
    private val context = ApplicationProvider.getApplicationContext<StreamApp>()
    private val found = Found("99.0", emptyList())
    private var asked = 0
    private fun updates(good: Boolean = true, answer: () -> String = { "x".repeat(1000) }) = Updates(context, OkHttpClient.Builder().addInterceptor { c ->
        asked++
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("x").body(answer().toResponseBody()).build()
    }.build()) { good }
    private val Updates.step get() = (state as? Working)?.step
    private val Updates.why get() = (state as? Stopped)?.why
    private fun left() = context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("update") }

    @Test fun itStopsBeforeAndroidAsks() = runBlocking {
        val u = updates(); u.fetch(found)
        assertEquals(Step.YES, u.step); assertEquals(1, left().size)
        assertTrue("nothing was handed to Android yet", context.packageManager.packageInstaller.mySessions.isEmpty())
        u.drop(); assertSame(found, u.state); assertTrue(left().isEmpty())
    }

    @Test fun itSaysWhyItStopped() = runBlocking {
        val net = updates { throw IOException("no network") }; net.fetch(found); assertEquals(Why.NET, net.why)
        val other = updates(good = false); other.fetch(found); assertEquals(Why.BROKEN, other.why)
        assertTrue(left().isEmpty())
        assertEquals(Why.ROOM, Updates.why(PackageInstaller.STATUS_FAILURE_STORAGE))
        for (s in listOf(PackageInstaller.STATUS_FAILURE_ABORTED, PackageInstaller.STATUS_FAILURE_BLOCKED)) assertEquals(Why.REFUSED, Updates.why(s))
        assertEquals(Why.BROKEN, Updates.why(PackageInstaller.STATUS_FAILURE_INVALID))
    }

    @Test fun cancellingADownloadIsFinal() = runBlocking {
        val gate = CompletableDeferred<Unit>(); val u = updates { runBlocking { gate.await() }; "x" }
        val job = launch(Dispatchers.IO) { u.fetch(found) }
        withTimeout(5000) { while (asked == 0) delay(10) }
        assertEquals(Step.LOAD, u.step)
        u.drop(); assertSame(found, u.state)
        gate.complete(Unit); job.join()
        assertSame("the old download has nothing to say any more", found, u.state); assertTrue(left().isEmpty())
    }

    @Test fun aNoInAndroidKeepsTheDownload() = runBlocking {
        val tried = mutableListOf<String?>(); val u = updates(); u.tried = { tried += it }
        u.fetch(found); u.next()
        assertEquals(Step.ANDROID, u.step); assertEquals(listOf<String?>("99.0"), tried)
        val id = context.packageManager.packageInstaller.mySessions.single().sessionId
        fun android(status: Int) { context.sendBroadcast(Intent("${context.packageName}.INSTALL").setPackage(context.packageName).putExtra(PackageInstaller.EXTRA_SESSION_ID, id).putExtra(PackageInstaller.EXTRA_STATUS, status).putExtra(Intent.EXTRA_INTENT, Intent("android.asks"))); ShadowLooper.idleMainLooper() }
        val opened = { org.robolectric.Shadows.shadowOf(context).nextStartedActivity?.action }
        u.left(); android(PackageInstaller.STATUS_PENDING_USER_ACTION); assertNull("nobody is there to be asked", opened())
        u.back(); assertEquals("android.asks", opened()); assertTrue(u.working)
        // Android's window came and went.
        u.back(); assertEquals("nobody left yet", Step.ANDROID, u.step)
        u.left(); val waiting = launch { u.back() }; delay(900); assertEquals(Step.INSTALL, u.step); waiting.cancel()
        android(PackageInstaller.STATUS_FAILURE_ABORTED)
        assertEquals(Why.REFUSED, u.why); assertNull(tried.last())
        u.next(); assertEquals(Step.YES, u.step); assertEquals("not downloaded again", 1, asked)
        left().forEach { it.delete() }; u.next()
        assertEquals("Android emptied the cache", 2, asked); assertEquals(Step.YES, u.step)
        assertFalse("waiting for the viewer does not hold up the silent way", u.working)
        u.drop()
    }

    @Test fun eachStepOffersWhatMakesSense() {
        assertEquals(listOf(StepAnswer.CANCEL), answers(Working(found, Step.LOAD)))
        assertEquals(listOf(StepAnswer.NEXT, StepAnswer.NOT_NOW), answers(Working(found, Step.YES)))
        for (s in listOf(Step.CHECK, Step.ANDROID, Step.INSTALL)) assertTrue(answers(Working(found, s)).isEmpty())
        assertEquals("Android never answered", listOf(StepAnswer.RETRY, StepAnswer.CLOSE), answers(Working(found, Step.INSTALL, late = true)))
        assertEquals(listOf(StepAnswer.RETRY, StepAnswer.CLOSE), answers(Stopped(found, Why.NET)))
        assertTrue(answers(Updates.State.Idle).isEmpty())
    }

    @Test fun theCardFollowsTheUpdateAndClosesWithIt() = runBlocking {
        val nav = Navigator().apply { reset(Route.Main) }; val u = updates(); val hints = Hints(context.prefs, nav, u, this)
        hints.steps(); assertNull("nothing is being updated", hints.now)
        u.fetch(found); assertEquals(Hint.STEPS, hints.now)
        hints.outside(); assertEquals("a stray touch does not end it", Hint.STEPS, hints.now)
        val news = context.prefs.news
        hints.close(); assertNull(hints.now); assertSame(found, u.state)
        assertEquals("the news were not shown", news, context.prefs.news)
    }

    @Test fun theNewVersionIsConfirmedOnce() {
        assertTrue(renewed("2.15.0", "2.15.0")); assertFalse(renewed("2.15.0", "2.14.0")); assertFalse(renewed("", "2.15.0"))
        val nav = Navigator().apply { reset(Route.Main) }; val hints = Hints(context.prefs, nav)
        context.prefs.updating = "2.15.0"; context.prefs.news = ""
        hints.show(Hint.DONE); assertEquals(Hint.DONE, hints.now); hints.first()
        assertEquals("", context.prefs.updating); assertEquals("its news came with it", NEWS, context.prefs.news); assertNull(hints.now)
    }
}
