package xyz.marclopez.stream

import android.content.Context
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.share.Homes
import java.net.InetAddress

/** What Stream does without being asked must not tell others more than it has to. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class QuietTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun somebodyNewIsAskedBeforePicturesComeFromElsewhere() {
        val p = Prefs(context)
        assertFalse(p.outsideArt); assertTrue(p.askArt)
        // The database exists by the next start. That does not make them an old hand.
        context.getDatabasePath("stream.db").apply { parentFile!!.mkdirs(); writeText("") }
        assertFalse(Prefs(context).outsideArt); assertTrue(Prefs(context).askArt)
        p.outsideArt = true
        assertTrue(Prefs(context).outsideArt); assertFalse(Prefs(context).askArt)
    }

    @Test fun whoeverHadStreamBeforeKeepsTheirPictures() {
        context.getDatabasePath("stream.db").apply { parentFile!!.mkdirs(); writeText("") }
        assertTrue(Prefs(context).outsideArt); assertFalse(Prefs(context).askArt)
    }

    @Test fun whoeverTurnedThemOffIsNotAsked() {
        context.getDatabasePath("stream.db").apply { parentFile!!.mkdirs(); writeText("") }
        context.getSharedPreferences("settings", 0).edit().putBoolean("outsideArt", false).commit()
        assertFalse(Prefs(context).outsideArt); assertFalse(Prefs(context).askArt)
    }

    @Test fun aPhoneIsQuietWhereItHasNotSynced() {
        var now = setOf("home"); val store = context.getSharedPreferences("nearby", 0)
        fun homes(roams: Boolean = true) = Homes(store, PlainSecrets(), { roams }) { now }
        val h = homes()
        assertTrue("nothing to compare with yet, as before this version", h.here())
        h.learn()
        assertTrue(h.here())
        now = setOf("cafe"); assertFalse(h.here()); assertFalse("after a restart too", homes().here())
        assertTrue("a TV stays where it is", homes(roams = false).here())
        now = emptySet(); assertFalse(h.here()); h.learn()
        now = setOf("second home"); h.learn(); assertTrue(h.here())
        now = setOf("home"); assertTrue("both count", homes().here())
        repeat(20) { now = setOf("n$it"); h.learn() }
        now = setOf("home"); assertFalse("the oldest go", h.here())
        h.forget(); assertTrue(homes().here())
    }

    @Test fun movingIsNoticed() = runBlocking {
        var now = setOf("home"); val moves = MutableSharedFlow<Unit>(replay = 1)
        val h = Homes(context.getSharedPreferences("nearby", 0), PlainSecrets(), { true }) { now }
        h.learn()
        val seen = ArrayList<Boolean>()
        val job = launch { h.watch(moves).collect { seen += it } }
        suspend fun until(n: Int) = withTimeoutOrNull(3000) { while (seen.size < n) { Snapshot.sendApplyNotifications(); yield() } }
        moves.emit(Unit); until(1)
        now = setOf("cafe"); moves.emit(Unit); until(2)
        h.learn(); until(3)
        assertEquals(listOf(true, false, true), seen); job.cancel()
    }

    @Test fun aNetworkIsKnownByItsRangeRouterAndDomain() {
        fun m(a: String, n: Int, r: String = "192.168.1.1", d: String = "") = Homes.mark(InetAddress.getByName(a), n, r, d)
        assertEquals("the address of the phone may change", m("192.168.1.20", 24), m("192.168.1.77", 24))
        assertEquals("10.1.16.0/20 192.168.1.1", m("10.1.31.9", 20))
        assertNotEquals(m("192.168.1.20", 24), m("192.168.2.20", 24)); assertNotEquals(m("192.168.1.20", 24), m("192.168.1.20", 24, "192.168.1.254")); assertNotEquals(m("192.168.1.20", 24), m("192.168.1.20", 24, d = "fritz.box"))
    }
}
