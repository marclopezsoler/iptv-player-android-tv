package xyz.marclopez.stream.source

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** Stops a server that sends without end, or one endless line, before it can fill the memory. */
class Guarded(s: InputStream, private val most: Long, private val longest: Int = 8 shl 20) : FilterInputStream(s) {
    private var total = 0L
    private var run = 0L

    override fun read(): Int {
        val b = ByteArray(1)
        return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n <= 0) return n
        total += n
        run = if ((off until off + n).any { b[it] == LINE || b[it] == TAG || b[it] == OBJECT }) 0 else run + n
        if (total > most || run > longest) throw IOException("too much data")
        return n
    }

    override fun skip(n: Long): Long = throw IOException("not supported")
    override fun markSupported() = false

    companion object {
        private const val LINE = '\n'.code.toByte()
        private const val TAG = '<'.code.toByte()
        private const val OBJECT = '}'.code.toByte()
        const val LIST = 600L shl 20
        const val PAGE = 32L shl 20
    }
}

/** Playlists may only point to the network, never to files or other apps on this device. */
fun playable(url: String): Boolean = url.substringBefore("://", "").lowercase() in setOf("http", "https", "udp")
