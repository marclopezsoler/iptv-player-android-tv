package xyz.marclopez.stream.files

import java.io.Closeable

/** One thing in a folder. [changed] is in milliseconds. */
data class Entry(val name: String, val folder: Boolean, val size: Long, val changed: Long)

/** A place with the user's own files. It can only be looked at: nothing here writes, renames or deletes. */
interface Store : Closeable {
    /** Paths use "/" and have none at either end; "" is the top. */
    suspend fun list(path: String): List<Entry>
    suspend fun open(path: String): Reader
}

interface Reader : Closeable {
    val size: Long
    /** Returns how many bytes were read, or -1 at the end. */
    fun read(at: Long, into: ByteArray, off: Int, len: Int): Int
}

/** Names a file in the catalogue by its place and its path there, so that it keeps its progress when the place is read again. */
object FileKey {
    fun make(place: String, path: String) = "$place/$path"
    /** Null for anything that is not a file, such as a series. */
    fun split(key: String): Pair<String, String>? = key.indexOf('/').takeIf { it > 0 }?.let { key.substring(0, it) to key.substring(it + 1) }
}
