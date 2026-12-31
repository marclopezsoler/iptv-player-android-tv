package xyz.marclopez.stream.source

import java.io.InputStream

/** Many guides write "Tom & Jerry" as it is, which no XML reader accepts. This turns such a sign into "&amp;" and leaves everything else alone. */
class Ampersands(private val raw: InputStream) : InputStream() {
    private val buffer = ByteArray(64 * 1024)
    private var at = 0
    private var end = 0
    private var over = false
    /** What is still to be written after a sign. */
    private var rest = 0
    /** Inside CDATA the sign means itself. */
    private var plain = false
    private var wide: Boolean? = null

    /** Makes [n] bytes readable ahead, or as many as there are left. */
    private fun ahead(n: Int) {
        if (end - at >= n || over) return
        buffer.copyInto(buffer, 0, at, end); end -= at; at = 0
        while (end < n) { val r = raw.read(buffer, end, buffer.size - end); if (r < 0) { over = true; return }; end += r }
    }
    private fun next(s: ByteArray): Boolean { ahead(s.size); return end - at >= s.size && s.indices.all { buffer[at + it] == s[it] } }

    private fun entity(): Boolean {
        ahead(LONGEST)
        val semicolon = (at + 1 until minOf(end, at + LONGEST)).firstOrNull { buffer[it] == ';'.code.toByte() } ?: return false
        val name = String(buffer, at + 1, semicolon - at - 1, Charsets.ISO_8859_1)
        return name in KNOWN || NUMBER.matches(name)
    }

    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255 }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        // In UTF-16 every sign takes two bytes; such a guide is passed on as it is.
        val two = wide ?: run { ahead(2); (end - at >= 2 && (buffer[at].toInt() and 255) + (buffer[at + 1].toInt() and 255) == 0xFE + 0xFF).also { wide = it } }
        var n = 0
        while (n < len) {
            if (rest > 0) { b[off + n++] = AMP[AMP.size - rest--]; continue }
            if (at >= end) { if (n > 0) break; ahead(1); if (at >= end) return -1 }
            val c = buffer[at].toInt()
            if (!two) {
                if (plain) { if (c == ']'.code && next(CLOSE)) plain = false }
                else if (c == '<'.code) { if (next(OPEN)) plain = true }
                else if (c == '&'.code && !entity()) rest = AMP.size
            }
            b[off + n++] = buffer[at++]
        }
        return n
    }

    override fun close() = raw.close()

    private companion object {
        const val LONGEST = 12
        val AMP = "amp;".toByteArray()
        val OPEN = "<![CDATA[".toByteArray()
        val CLOSE = "]]>".toByteArray()
        val KNOWN = setOf("amp", "lt", "gt", "quot", "apos")
        val NUMBER = Regex("#(\\d{1,7}|x[0-9a-fA-F]{1,6})")
    }
}
