package xyz.marclopez.stream

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException

/** What a folder's own app answers. */
class Cloud : ContentProvider() {
    override fun onCreate() = true
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = MatrixCursor(p).apply {
        asked++
        if (asked > loading) addRow(arrayOf<Any>("1", "Film A.mkv", "video/x-matroska", 5L, 5L))
        else extras = Bundle().apply { if (broken) putString(DocumentsContract.EXTRA_ERROR, "offline") else putBoolean(DocumentsContract.EXTRA_LOADING, true) }
    }
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    companion object { var asked = 0; var loading = 0; var broken = false }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class DeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun folder(loading: Int, broken: Boolean = false): Store {
        Cloud.asked = 0; Cloud.loading = loading; Cloud.broken = broken
        Robolectric.buildContentProvider(Cloud::class.java).create("cloud")
        return FolderStore(context.contentResolver, DocumentsContract.buildTreeDocumentUri("cloud", "root"))
    }
    private suspend fun problem(block: suspend () -> Unit) = try { block(); null } catch (e: SourceException) { e.problem }

    @Test fun aFolderStillLoadingIsNotEmpty(): Unit = runBlocking {
        assertEquals(listOf("Film A.mkv"), folder(0).list("").map { it.name })
        assertEquals("waits a little", listOf("Film A.mkv"), folder(2).list("").map { it.name })
        assertEquals(Problem.UNAVAILABLE, problem { folder(999, broken = true).list("") })
    }

    @Test fun withoutPermissionTheVideosAreNotGone(): Unit = runBlocking {
        val e = runCatching { VideoStore.check(context) }.exceptionOrNull()
        assertEquals(Problem.UNAVAILABLE, (e as? SourceException)?.problem)
    }

    @Test fun oldVersionsNameTheDriveInThePath() {
        assertEquals("external_primary" to "Movies/Trips", VideoStore.onDrive("/storage/emulated/0/Movies/Trips/a.mkv"))
        assertEquals("1a2b-3c4d" to "", VideoStore.onDrive("/storage/1A2B-3C4D/a.mkv"))
        assertNull(VideoStore.onDrive("/data/a.mkv"))
    }

    @Test fun endingAllScansLeavesNone(): Unit = runBlocking {
        val ended = java.util.concurrent.atomic.AtomicInteger(); val begun = java.util.concurrent.atomic.AtomicInteger()
        val scope = CoroutineScope(Dispatchers.Default); val s = Scans(scope)
        fun begin(p: Long, force: Boolean) = s.start(p, force) { begun.incrementAndGet(); try { delay(60_000) } finally { ended.incrementAndGet() } }
        begin(1, false); delay(100); begin(1, false); delay(100); assertEquals("one is enough", 1, begun.get())
        begin(1, true); delay(100); assertEquals("a new one replaces it", 2 to 1, begun.get() to ended.get())
        begin(2, true); delay(100); s.stop(); delay(100)
        assertEquals("nothing goes on", 3 to 3, begun.get() to ended.get())
        scope.cancel()
    }
}
