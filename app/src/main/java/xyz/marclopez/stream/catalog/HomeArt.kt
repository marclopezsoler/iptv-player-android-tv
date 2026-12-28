package xyz.marclopez.stream.catalog

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.ParcelFileDescriptor
import xyz.marclopez.stream.source.Kind
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.UUID

private const val WIDTH = 480
private const val HEIGHT = 270

/**
 * Pictures for the cards on the TV's home screen. They are copied here and handed over as plain files, so that
 * other apps never see the address they came from, which belongs to the provider.
 */
class HomeArt(private val context: Context) {
    private val dir = File(context.filesDir, "shelf")
    private val salt by lazy {
        val store = context.getSharedPreferences("shelf", Context.MODE_PRIVATE)
        store.getString("salt", null) ?: UUID.randomUUID().toString().also { store.edit().putString("salt", it).apply() }
    }

    /** Names cannot be guessed, and change with the picture so that nobody keeps showing an old one. */
    private fun name(vararg parts: Any?) = MessageDigest.getInstance("SHA-256").digest((listOf(salt) + parts).joinToString("|").toByteArray())
        .take(16).joinToString("") { "%02x".format(it) } + ".jpg"

    private fun frame(id: String) = File(dir, "frame-" + name(id))

    /** What was on screen, for things that come without a wide picture. */
    fun keepFrame(id: String, picture: Bitmap) = write(frame(id), picture)

    fun frameOf(id: String): File? = frame(id).takeIf { it.exists() }

    /** Null when there is no picture to be had. Call off the main thread. */
    suspend fun address(e: ShelfEntry): Uri? {
        val seen = frameOf(e.id).takeIf { e.wide == null }
        if (seen == null && e.wide == null && e.poster == null) return null
        val file = File(dir, name(e.id, seen?.lastModified() ?: e.wide ?: e.poster))
        if (!file.exists()) {
            val source = if (seen != null) BitmapFactory.decodeFile(seen.path) else fetch(e.wide) ?: fetch(e.poster)
            val card = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            Canvas(card).place(source ?: return null, logo = seen == null && e.kind == Kind.LIVE)
            write(file, card)
        }
        return Uri.parse("content://${context.packageName}.shelf/${file.name}")
    }

    /** Leaves only what the list still uses. */
    fun tidy(used: Set<String>, ids: Set<String>) {
        val keep = used + ids.map { frame(it).name }
        dir.listFiles()?.forEach { if (it.name !in keep) it.delete() }
    }

    private suspend fun fetch(url: String?): Bitmap? {
        if (url.isNullOrEmpty()) return null
        val request = ImageRequest.Builder(context).data(url).size(WIDTH * 2, HEIGHT * 2).allowHardware(false).build()
        return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    private fun Canvas.place(b: Bitmap, logo: Boolean) {
        drawColor(0xFF1A222C.toInt())
        val fit = if (logo) minOf(WIDTH * .62f / b.width, HEIGHT * .62f / b.height) else maxOf(WIDTH.toFloat() / b.width, HEIGHT.toFloat() / b.height)
        val w = b.width * fit
        val h = b.height * fit
        // Faces sit in the upper part of a poster.
        val top = if (h > HEIGHT) (HEIGHT - h) * .25f else (HEIGHT - h) / 2
        val left = (WIDTH - w) / 2
        drawBitmap(b, null, RectF(left, top, left + w, top + h), smooth)
    }

    private fun write(file: File, out: Bitmap) {
        dir.mkdirs()
        // Written aside first, so that nobody reads half a picture.
        val part = File(dir, "${file.name}.part")
        part.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        part.renameTo(file)
    }

    companion object {
        private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        private val NAME = Regex("[0-9a-f]{32}\\.jpg")
        /** Only finished cards can be asked for: no other name, folder or file. */
        fun find(files: File, name: String?): File? = name?.takeIf(NAME::matches)?.let { File(File(files, "shelf"), it) }?.takeIf { it.isFile }
    }
}

/** Read-only door to the pictures above. */
class ShelfArtProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = HomeArt.find(context!!.filesDir, uri.pathSegments.singleOrNull())
        if (mode != "r" || file == null) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
}
