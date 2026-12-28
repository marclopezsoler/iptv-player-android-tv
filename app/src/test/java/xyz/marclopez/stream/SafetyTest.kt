package xyz.marclopez.stream

import xyz.marclopez.stream.catalog.LinkVault
import xyz.marclopez.stream.catalog.Vault
import xyz.marclopez.stream.source.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SafetyTest {
    private val vault = Vault(SecretKeySpec(ByteArray(32) { 7 }, "AES"))

    @Test fun sealedTextIsUnreadableAndNeverTheSameTwice() {
        val a = vault.seal("hunter2".toByteArray()); val b = vault.seal("hunter2".toByteArray())
        assertNotEquals(a, b)
        assertFalse(String(java.util.Base64.getDecoder().decode(a), Charsets.ISO_8859_1).contains("hunter2"))
        assertEquals("hunter2", String(vault.open(a)!!))
    }

    @Test fun tamperedOrForeignTextIsRefused() {
        val raw = java.util.Base64.getDecoder().decode(vault.seal("hunter2".toByteArray()))
        for (i in raw.indices) assertNull(vault.open(java.util.Base64.getEncoder().encodeToString(raw.clone().also { it[i] = (it[i] + 1).toByte() })))
        assertNull(Vault(SecretKeySpec(ByteArray(32) { 8 }, "AES")).open(java.util.Base64.getEncoder().encodeToString(raw)))
        for (junk in listOf("", "AA", "not base64!")) assertNull(vault.open(junk))
        assertEquals("", LinkVault(ByteArray(LinkVault.SIZE)).show("v1:AAAA"))
    }

    private class Endless(private val byte: Int) : InputStream() {
        override fun read() = byte
        override fun read(b: ByteArray, off: Int, len: Int): Int { b.fill(byte.toByte(), off, off + len); return len }
    }

    @Test fun endlessAnswersAreCutOff() {
        val buffer = ByteArray(64 * 1024)
        for (byte in listOf('a', '\n')) assertThrows(IOException::class.java) { Guarded(Endless(byte.code), 20L shl 20).use { while (it.read(buffer) >= 0) Unit } }
        assertThrows(IOException::class.java) { Guarded(Endless('a'.code), Long.MAX_VALUE).bufferedReader().readLine() }
        assertEquals("ok", Guarded("ok".byteInputStream(), 2).bufferedReader().readText())
    }

    @Test fun aSmallZipThatUnpacksIntoAHugeGuideIsCutOff() {
        val zip = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { z -> z.write("<tv><programme channel=\"a\"><title>".toByteArray()); repeat(400) { z.write(ByteArray(64 * 1024) { 97 }) } } }.toByteArray()
        assertThrows(IOException::class.java) { runBlocking { XmltvParser.parse(zip.inputStream(), setOf("a"), 0, 1) {} } }
    }

    @Test fun guidesCannotReadFilesOnTheDevice() {
        val secret = File.createTempFile("secret", null).apply { writeText("TOPSECRET"); deleteOnExit() }
        val guide = """<?xml version="1.0"?><!DOCTYPE tv [<!ENTITY x SYSTEM "file://${secret.path}">]><tv><programme channel="a" start="20270115080000 +0000" stop="20270115100000 +0000"><title>T&x;</title></programme></tv>"""
        val seen = mutableListOf<String>()
        try { runBlocking { XmltvParser.parse(guide.byteInputStream(), setOf("a"), 0, Long.MAX_VALUE) { seen += it.title } } } catch (_: SourceException) {}
        assertFalse(seen.any { "TOPSECRET" in it })
    }

    /** The promise in the README. Anything new that the app could contact, or ask Android for, has to be added here on purpose. */
    @Test fun onlyTheFreeListsAreBuiltIn() {
        val found = File("src/main/java").walk().filter { it.extension == "kt" }
            .flatMap { Regex("https?://([a-z0-9-]+(?:\\.[a-z0-9-]+)+)").findAll(it.readText()).map { m -> m.groupValues[1] } }.toSet()
        assertEquals(setOf("www.tdtchannels.com", "raw.githubusercontent.com", "all.api.radio-browser.info"), found)
        assertTrue(File("src/main/java").walk().filter { it.extension == "kt" && "ExoPlayer.Builder(" in it.readText() }.all { "setUsePlatformDiagnostics(false)" in it.readText() })
        val libraries = File("build.gradle.kts").readText()
        for (no in listOf("firebase", "gms", "analytics", "crashlytics", "sentry", "ads", "webkit")) assertFalse(no, Regex("libs\\.[a-z.]*$no").containsMatchIn(libraries))
    }

    @Test fun picturesFromElsewhereCanBeRefused() {
        val own = setOf<String?>("tv.example")
        assertTrue(mayLoad("http://tv.example:8080/a.png", false, own))
        assertFalse(mayLoad("https://pictures.example/a.png", false, own))
        assertFalse(mayLoad("https://tv.example.evil.example/a.png", false, own))
        assertTrue(mayLoad("https://pictures.example/a.png", true, own))
        for (no in listOf("file:///data/x", "content://x/1", "/data/x")) assertFalse(no, mayLoad(no, true, own))
    }

    @Test fun nothingIsSharedWithTheHomeScreenUntilAskedFor() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertFalse(Prefs(context).homeShelf)
        Prefs(context).homeShelf = true
        assertTrue(Prefs(context).homeShelf)
        // Neither an update nor cleared data turns it on.
        context.getSharedPreferences("settings", 0).edit().clear().commit()
        org.robolectric.Shadows.shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).lastUpdateTime = Long.MAX_VALUE
        assertFalse(Prefs(context).homeShelf)
    }

    @Test fun onlyNetworkAddressesPlay() {
        for (ok in listOf("http://a/1", "HTTPS://a/1", "udp://239.0.0.1:1")) assertTrue(ok, playable(ok))
        for (no in listOf("file:///x", "content://x", "android.resource://x/1", "javascript:1", "/data/x", "")) assertFalse(no, playable(no))
    }

    @Test fun everyTranslationCanBeChosen() {
        assertEquals(File("../tools/strings").list()!!.map { it.removeSuffix(".txt") }.toSet(), APP_LANGUAGES.toSet())
        assertEquals(APP_LANGUAGES.size, appLanguages().map { it.second }.toSet().size)
    }

    @Test fun homeScreenPicturesAreTheOnlyFilesHandedOut() {
        val files = java.nio.file.Files.createTempDirectory("files").toFile()
        val good = "0123456789abcdef0123456789abcdef.jpg"
        java.io.File(files, "shelf").mkdirs()
        java.io.File(files, "shelf/$good").writeText("x")
        java.io.File(files, "shelf/frame-$good").writeText("x")
        java.io.File(files, "secret.jpg").writeText("x")
        assertNotNull(xyz.marclopez.stream.catalog.HomeArt.find(files, good))
        for (bad in listOf(null, "", "../secret.jpg", "..%2Fsecret.jpg", "frame-$good", "$good/../../secret.jpg", "f".repeat(32) + ".jpg"))
            assertNull(xyz.marclopez.stream.catalog.HomeArt.find(files, bad))
    }
}
