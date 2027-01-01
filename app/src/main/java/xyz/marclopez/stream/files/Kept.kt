package xyz.marclopez.stream.files

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** The place with what Stream itself saved on this device. As long as all others, and never given to another device. */
const val KEPT_PLACE = "00000000000000000000000000000001"
/** A file still being written. It is no film yet. */
const val PART = ".part"

enum class KeptState { WAITING, RUNNING, DONE, FAILED }

/** A film or an episode saved to watch without the internet, or a recording of a channel. */
@Entity(indices = [Index("source", "kind", "key")])
data class Kept(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** The profile it comes from. */
    val source: Long,
    /** [Kind.LIVE] is a recording. */
    val kind: Kind,
    val key: String,
    /** The series of an episode, or else empty. */
    val series: String = "",
    val title: String,
    /** The episode, or the channel of a recording. */
    val detail: String = "",
    /** The folder on the device or a drive, and the file's path in it. */
    val root: String,
    val path: String,
    val state: KeptState = KeptState.WAITING,
    val problem: Problem? = null,
    /** In bytes; [size] is 0 until known. */
    val done: Long = 0,
    val size: Long = 0,
    /** When a recording begins and ends. */
    val start: Long = 0,
    val stop: Long = 0,
    val addedAt: Long = 0,
) {
    val file get() = File(root, path)
    val part get() = File(root, path + PART)
    val recording get() = kind == Kind.LIVE
}

/** What was saved, on the device and the drives in it, as if it were one folder. */
class KeptStore(private val roots: List<File>) : Store {
    private suspend fun <T> asking(block: () -> T): T = withContext(Dispatchers.IO) { try { block() } catch (_: java.io.IOException) { throw SourceException(Problem.UNAVAILABLE) } }
    override suspend fun list(path: String) = asking {
        val at = safe(path).joinToString("/")
        roots.flatMap { r -> (if (at.isEmpty()) r else File(r, at)).listFiles().orEmpty().toList() }.filter { plainName(it.name) }.distinctBy { it.name }.map { Entry(it.name, it.isDirectory, it.length(), it.lastModified()) }
    }
    override suspend fun open(path: String): Reader = asking {
        val at = safe(path).joinToString("/")
        Plain(roots.map { File(it, at) }.firstOrNull { it.isFile } ?: throw SourceException(Problem.UNAVAILABLE))
    }
    override fun close() = Unit
    private class Plain(f: File) : Reader {
        private val file = RandomAccessFile(f, "r")
        override val size = file.length()
        override fun read(at: Long, into: ByteArray, off: Int, len: Int) = file.channel.read(ByteBuffer.wrap(into, off, len), at)
        override fun close() = file.close()
    }
}

object KeptName {
    /** A name every file system takes, also the one of most USB drives. */
    fun plain(s: String) = s.map { if (it.isISOControl() || it in "\\/:*?\"<>|") ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim(' ', '.').take(90).trim(' ', '.').ifEmpty { "Stream" }
    fun film(folder: String, title: String, year: Int?, ext: String) = "${plain(folder)}/${plain(title)}${year?.let { " ($it)" }.orEmpty()}.$ext"
    fun episode(series: String, season: Int, number: Int, ext: String) = plain(series).let { "$it/$it S%02dE%02d.$ext".format(java.util.Locale.ROOT, season, number) }
    /** The first like [path] that is not [taken]. */
    fun free(path: String, taken: (String) -> Boolean): String {
        if (!taken(path)) return path
        val base = path.substringBeforeLast('.'); val ext = path.substringAfterLast('.')
        return generateSequence(2) { it + 1 }.map { "$base - $it.$ext" }.first { !taken(it) }
    }
}
