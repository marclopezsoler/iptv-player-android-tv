package xyz.marclopez.stream

import android.content.Context
import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.*
import java.nio.file.Files

/** Trouble on the device or at the provider must cost neither the login nor the app. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SturdyTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun db() = Room.inMemoryDatabaseBuilder(context, Db::class.java).allowMainThreadQueries().build()
    private fun server(answer: (RecordedRequest) -> MockResponse) = MockWebServer().apply { dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer(request) } }
    private val login = """{"user_info":{"auth":1,"status":"Active","max_connections":"1"}}"""

    @Test fun aKeyThatCannotBeReadOnceIsNotLost() {
        val kept = context.getSharedPreferences("keys", 0); var broken = false
        val seal = { b: ByteArray -> b.joinToString(",") }; val open = { s: String -> if (broken && s == kept.getString("links", null)) null else s.split(",").map { it.toByte() }.toByteArray() }
        val before = linkVault(kept, seal, open).hide("http://a/secret"); val key = kept.getString("links", null)
        broken = true
        val during = linkVault(kept, seal, open)
        assertEquals("unreadable for now", "", during.show(before)); assertEquals(key, kept.getString("links", null))
        val meanwhile = during.hide("http://b/other")
        assertEquals("the same spare every time", "http://b/other", linkVault(kept, seal, open).show(meanwhile))
        broken = false
        val after = linkVault(kept, seal, open)
        assertEquals("http://a/secret", after.show(before)); assertEquals("http://b/other", after.show(meanwhile))
        assertEquals(2, kept.all.size)
    }

    @Test fun aProfileWhoseLoginCannotBeReadAsksForItAgain() = runBlocking {
        val db = db(); val good = PlainSecrets()
        val id = db.dao().addProfile(Profile(name = "a", login = Login.XTREAM, base = "http://x.example", secret = good.seal(Credentials("u", "p"))).row(good))
        val blind = object : Secrets by good { override fun show(text: String) = ""; override fun open(s: String) = Credentials() }
        val repo = Repository(db.dao(), OkHttpClient(), blind, Files.createTempDirectory("f").toFile())
        repo.refresh(id, true); repo.refreshGuide(id, true); repo.refreshAhead(id)
        assertEquals(setOf(Problem.REJECTED), repo.refresh.value.problems.values.toSet())
        assertEquals("nothing was written over it", "http://x.example", db.dao().profileRow(id)!!.open(good).base)
    }

    @Test fun aFullDeviceKeepsWhatItHad() = runBlocking {
        var many = 5
        val s = server { r -> MockResponse().setBody(when (r.requestUrl!!.queryParameter("action")) {
            null -> login; "get_vod_categories" -> """[{"category_id":"1","category_name":"A"}]"""
            "get_vod_streams" -> (1..many).joinToString(",", "[", "]") { """{"stream_id":$it,"name":"Film number $it with a long name","category_id":"1"}""" }
            else -> "[]" }) }.apply { start() }
        val db = db(); val repo = Repository(db.dao(), OkHttpClient(), PlainSecrets(), Files.createTempDirectory("f").toFile())
        val p = repo.addXtream("a", s.url("/").toString(), "u", "p"); repo.refresh(p.id, true)
        val w = db.openHelper.writableDatabase
        val pages = w.query("PRAGMA page_count").use { it.moveToFirst(); it.getLong(0) }
        w.query("PRAGMA max_page_count=${pages + 20}").use { it.moveToFirst() }
        many = 20_000; repo.refresh(p.id, true)
        assertEquals(Problem.FULL, repo.refresh.value.problems[Kind.MOVIE]); assertTrue(repo.refresh.value.busy.isEmpty())
        assertEquals(5, db.dao().count(p.id, Kind.MOVIE))
        assertTrue(noRoom(RuntimeException(SQLiteFullException()))); assertFalse(noRoom(IllegalStateException()))
        s.shutdown()
    }

    @Test fun anEncryptedLoginIsNeverSentOnInTheOpen() = runBlocking {
        val open = server { MockResponse().setBody(login) }.apply { start() }
        val cert = okhttp3.tls.HeldCertificate.Builder().addSubjectAlternativeName(open.hostName).build()
        val safe = server { r -> MockResponse().setResponseCode(302).setHeader("Location", "http://${open.hostName}:${open.port}${r.path}") }
        safe.useHttps(okhttp3.tls.HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false); safe.start()
        val tls = okhttp3.tls.HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val http = OkHttpClient.Builder().sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build()
        val repo = Repository(db().dao(), http, PlainSecrets(), Files.createTempDirectory("f").toFile())
        val e = runCatching { repo.addXtream("a", "https://${safe.hostName}:${safe.port}", "ann", "pw") }.exceptionOrNull()
        assertEquals(Problem.UNREACHABLE, (e as SourceException).problem); assertEquals(0, open.requestCount)
        // A public address without a login may lead anywhere.
        assertEquals(login, http.fetch(safe.url("/list.m3u").toString()) { it.reader().readText() })
        open.shutdown(); safe.shutdown()
    }

    @Test fun onlyALoginOnItsWayOutOfEncryptionIsHeldBack() {
        fun x(a: String, b: String) = exposes(a.toHttpUrl(), b.toHttpUrl())
        assertTrue(x("https://a/get.php?username=u&password=p", "http://b/get.php?username=u&password=p"))
        assertTrue(x("https://a/get.php?username=u&password=p", "http://b/live/u/p/1.ts"))
        assertFalse(x("https://a/get.php?username=u&password=p", "https://b/get.php?username=u&password=p"))
        assertFalse(x("http://a/get.php?username=u&password=p", "http://b/get.php?username=u&password=p"))
        assertFalse(x("https://a/get.php?username=u&password=p", "http://b/sorry.html"))
        assertFalse(x("https://short.example/x", "http://b/get.php?username=u&password=p"))
    }

    private fun guide(vararg titles: String, head: String = "") = head + "<tv>" + titles.joinToString("") { """<programme channel="a" start="20270115080000 +0000" stop="20270115100000 +0000"><title>$it</title></programme>""" } + "</tv>"
    private fun read(xml: ByteArray) = runBlocking { ArrayList<String>().also { l -> XmltvParser.parse(xml.inputStream(), setOf("a"), 0, Long.MAX_VALUE) { l += it.title } } }

    @Test fun aGuideWithMistakesIsStillRead() {
        val odd = guide("Tom & Jerry", "A &amp; B &#38; C", "Q&A; R&nbsp;S", "A <b>B</b> C", "<![CDATA[X & Y &amp; Z]]>", "R&", "Último")
        assertEquals(listOf("Tom & Jerry", "A & B & C", "Q&A; R&nbsp;S", "A B C", "X & Y &amp; Z", "R&", "Último"), read(odd.toByteArray()))
        assertEquals(listOf("Ñ & Ñ"), read(guide("Ñ & Ñ", head = """<?xml version="1.0" encoding="ISO-8859-1"?>""").toByteArray(Charsets.ISO_8859_1)))
        assertEquals("what came before the break counts", listOf("One"), read((guide("One").removeSuffix("</tv>") + "<x></y>" + guide("Two")).toByteArray()))
        assertThrows(SourceException::class.java) { read("<html><p>Not found</html>".toByteArray()) }
    }

    @Test fun theSignIsFoundWhereverABlockEnds() {
        val text = "a & b &amp; <![CDATA[ & ]]> c&".repeat(9000)
        val want = "a &amp; b &amp; <![CDATA[ & ]]> c&amp;".repeat(9000)
        for (step in listOf(1, 7, 4096, 65_537)) {
            val slow = object : java.io.FilterInputStream(text.byteInputStream()) { override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, step)) }
            assertEquals(want, Ampersands(slow).readBytes().decodeToString())
        }
    }
}
