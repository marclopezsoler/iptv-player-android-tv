package xyz.marclopez.stream.files

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer

private suspend fun <T> asking(block: () -> T): T = runInterruptible(Dispatchers.IO) {
    // The folder was removed, the drive pulled out, or the permission withdrawn.
    try { block() } catch (e: Exception) { throw if (e is SourceException || e is InterruptedException) e else SourceException(Problem.UNAVAILABLE) }
}

private class DeviceFile(private val from: ParcelFileDescriptor) : Reader {
    private val file = FileInputStream(from.fileDescriptor).channel
    override val size = from.statSize.takeIf { it >= 0 } ?: throw SourceException(Problem.UNSUPPORTED)
    override fun read(at: Long, into: ByteArray, off: Int, len: Int): Int = file.read(ByteBuffer.wrap(into, off, len), at)
    override fun close() { runCatching { from.close() } }
}
private fun ContentResolver.file(u: Uri): Reader = DeviceFile(openFileDescriptor(u, "r") ?: throw SourceException(Problem.UNAVAILABLE))

/** A folder the viewer picked in Android's own window, on the device or a drive in it. */
class FolderStore(private val resolver: ContentResolver, private val tree: Uri) : Store {
    private val ids = HashMap<String, String>()
    private fun children(path: String): List<Pair<String, Entry>> {
        val under = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id(path))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        return (resolver.query(under, columns, null, null, null) ?: throw SourceException(Problem.UNAVAILABLE)).use { c ->
            buildList { while (c.moveToNext()) { val name = c.getString(1) ?: continue; if (plainName(name)) add(c.getString(0) to Entry(name, c.getString(2) == Document.MIME_TYPE_DIR, c.getLong(3), c.getLong(4))) } }
        }.onEach { (id, e) -> ids[if (path.isEmpty()) e.name else "$path/${e.name}"] = id }
    }
    @Synchronized private fun id(path: String): String {
        if (path.isEmpty()) return DocumentsContract.getTreeDocumentId(tree)
        ids[path]?.let { return it }
        children(path.substringBeforeLast('/', ""))
        return ids[path] ?: throw SourceException(Problem.UNAVAILABLE)
    }
    override suspend fun list(path: String) = asking { synchronized(this) { children(safe(path).joinToString("/")).map { it.second } } }
    override suspend fun open(path: String) = asking { resolver.file(DocumentsContract.buildDocumentUriUsingTree(tree, id(safe(path).joinToString("/")))) }
    override fun close() = Unit
}

/** One film the viewer picked. */
class FilmStore(private val resolver: ContentResolver, private val film: Uri, private val name: String) : Store {
    override suspend fun list(path: String) = asking { resolver.file(film).use { listOf(Entry(name, false, it.size, 0)) } }
    override suspend fun open(path: String): Reader = asking { if (path != name) throw SourceException(Problem.UNAVAILABLE); resolver.file(film) }
    override fun close() = Unit
}

/** The videos Android itself has found on one drive, for TVs without a window to pick a folder in. */
class VideoStore(private val context: Context, private val volume: String) : Store {
    private class Video(val id: Long, val entry: Entry)
    private val table: Uri = MediaStore.Video.Media.getContentUri(volume)
    private val all by lazy {
        val where = if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.RELATIVE_PATH else @Suppress("DEPRECATION") MediaStore.MediaColumns.DATA
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, where, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        (context.contentResolver.query(table, columns, null, null, null) ?: throw SourceException(Problem.UNAVAILABLE)).use { c ->
            buildMap { while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                val folder = c.getString(2).orEmpty().let { if (Build.VERSION.SDK_INT >= 29) it else it.substringBeforeLast('/').replace(Regex("^/storage/(emulated/\\d+|[^/]+)"), "") }.split('/').filter { it.isNotEmpty() }
                if ((folder + name).all(::plainName)) put((folder + name).joinToString("/"), Video(c.getLong(0), Entry(name, false, c.getLong(3), c.getLong(4) * 1000)))
            } }
        }
    }
    override suspend fun list(path: String) = asking {
        if (volume !in volumes(context).map { it.first }) throw SourceException(Problem.UNAVAILABLE)
        val under = if (path.isEmpty()) "" else "$path/"
        all.filterKeys { it.startsWith(under) }.entries.groupBy { it.key.removePrefix(under).substringBefore('/') }.map { (name, l) ->
            l.singleOrNull { it.key == under + name }?.value?.entry ?: Entry(name, true, 0, 0)
        }
    }
    override suspend fun open(path: String) = asking { context.contentResolver.file(Uri.withAppendedPath(table, "" + (all[path] ?: throw SourceException(Problem.UNAVAILABLE)).id)) }
    override fun close() = Unit

    companion object {
        /** Drives there are now, with a name for each; the device's own comes without. */
        fun volumes(context: Context): List<Pair<String, String?>> {
            if (Build.VERSION.SDK_INT < 29) return listOf("external" to null)
            val drives = (context.getSystemService(Context.STORAGE_SERVICE) as StorageManager).storageVolumes
            return MediaStore.getExternalVolumeNames(context).sortedByDescending { it == MediaStore.VOLUME_EXTERNAL_PRIMARY }.map { v ->
                v to if (v == MediaStore.VOLUME_EXTERNAL_PRIMARY) null else drives.find { it.uuid?.lowercase() == v }?.getDescription(context) ?: v
            }
        }
    }
}

const val MEDIA = "media:"
fun deviceStore(context: Context, type: PlaceType, p: Place): Store = when {
    type == PlaceType.FILM -> FilmStore(context.contentResolver, Uri.parse(p.uri), p.path)
    p.uri.startsWith(MEDIA) -> VideoStore(context, p.uri.removePrefix(MEDIA))
    else -> FolderStore(context.contentResolver, Uri.parse(p.uri))
}

/** Many TVs only have a stand-in there, which says that it cannot be done. */
fun canPick(context: Context, action: String): Boolean {
    val i = Intent(action).apply { if (action == Intent.ACTION_OPEN_DOCUMENT) { addCategory(Intent.CATEGORY_OPENABLE); type = "video/*" } }
    val who = context.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName ?: return false
    return !who.endsWith("frameworkpackagestubs")
}

fun displayName(resolver: ContentResolver, u: Uri): String? = runCatching {
    resolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: u.lastPathSegment?.substringAfterLast('/')

/** Whether a file another app opens is a film, and not a playlist. The name counts more than what the other app calls it. */
fun isFilm(type: String?, name: String?): Boolean {
    val ext = name?.let(Shelver::extension)
    return ext !in setOf("m3u", "m3u8") && (ext in Shelver.video || (type != null && type.startsWith("video/") && "mpegurl" !in type))
}
