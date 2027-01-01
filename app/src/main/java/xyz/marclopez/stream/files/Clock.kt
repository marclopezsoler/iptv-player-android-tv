package xyz.marclopez.stream.files

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

private const val SIZE = 188
private const val SYNC = 0x47.toByte()
private const val SECOND = 90_000L
private const val ROUND = 1L shl 33

/**
 * Keeps the time inside a recorded transport stream going. After a lost connection a provider may begin to count anew,
 * or somewhere else, and a player stops at such a place as if the recording ended there.
 */
class Clock {
    private var shift = 0L
    private var last = -1L
    private var rest = ByteArray(0)
    private var kind = 0 // not known yet, packets, or something else

    /** Goes on behind what an earlier run has written. */
    fun after(file: File) {
        if (file.length() < SIZE * 2) return
        RandomAccessFile(file, "r").use { f ->
            if (f.read() != 0x47) return
            f.seek(maxOf(0, f.length() - (2L shl 20)).let { it - it % SIZE }); val b = ByteArray((f.length() - f.filePointer).toInt()); f.readFully(b)
            for (at in 0..b.size - SIZE step SIZE) if (b[at] == SYNC) times(b, at) { last = it; null }
        }
    }

    /** A new connection: whatever was left of the last packet belongs to nothing. */
    fun join() { rest = ByteArray(0); kind = 0 }

    /** Whole packets only. What is missing of the last one comes with the next call. */
    fun feed(b: ByteArray, n: Int = b.size): ByteArray {
        if (kind == 2) return b.copyOf(n)
        val all = rest + b.copyOf(n); var at = 0
        if (kind == 0) {
            if (all.size < SIZE * 3) { rest = all; return ByteArray(0) }
            at = (0 until SIZE).firstOrNull { all[it] == SYNC && all[it + SIZE] == SYNC } ?: run { kind = 2; rest = ByteArray(0); return all }
            kind = 1
        }
        val out = ByteArrayOutputStream(all.size)
        while (at + SIZE <= all.size) {
            if (all[at] != SYNC) { at++; continue }
            times(all, at, ::moved); out.write(all, at, SIZE); at += SIZE
        }
        rest = all.copyOfRange(at, all.size)
        return out.toByteArray()
    }
    /** What came too short to tell what it is. */
    fun end(): ByteArray = if (kind == 0) rest.also { rest = ByteArray(0) } else ByteArray(0)

    private fun apart(a: Long, b: Long) = Math.floorMod(a - b + ROUND / 2, ROUND) - ROUND / 2
    private fun moved(t: Long): Long {
        // Sound, picture and the stream's own clock are seldom more than a second or two apart.
        if (last >= 0 && Math.abs(apart(t + shift, last)) > 10 * SECOND) shift = last + SECOND * 7 / 10 - t
        last = Math.floorMod(t + shift, ROUND)
        return shift
    }

    /** Finds the times in a packet. [see] gets the leading one and says by how much all of them are moved. */
    private fun times(b: ByteArray, at: Int, see: (Long) -> Long?) {
        fun v(i: Int) = b[at + i].toLong() and 0xff
        if (v(3) and 0xc0 != 0L) return // scrambled
        var body = 4
        if (v(3) and 0x20 != 0L) {
            body = 5 + v(4).toInt()
            if (v(4) >= 7 && v(5) and 0x10 != 0L) {
                val t = (v(6) shl 25) or (v(7) shl 17) or (v(8) shl 9) or (v(9) shl 1) or (v(10) shr 7)
                see(t)?.let { m -> val x = Math.floorMod(t + m, ROUND); b[at + 6] = (x shr 25).toByte(); b[at + 7] = (x shr 17).toByte(); b[at + 8] = (x shr 9).toByte(); b[at + 9] = (x shr 1).toByte(); b[at + 10] = (((x and 1) shl 7) or (v(10) and 0x7f)).toByte() }
            }
        }
        if (v(1) and 0x40 == 0L || v(3) and 0x10 == 0L || body + 14 > SIZE || v(body) != 0L || v(body + 1) != 0L || v(body + 2) != 1L) return
        val id = v(body + 3)
        if (id != 0xbdL && id != 0xfdL && id !in 0xc0..0xef || v(body + 6) and 0xc0 != 0x80L) return
        fun read(i: Int) = ((v(i) shr 1 and 7) shl 30) or (v(i + 1) shl 22) or ((v(i + 2) shr 1) shl 15) or (v(i + 3) shl 7) or (v(i + 4) shr 1)
        fun write(i: Int, t: Long) {
            b[at + i] = ((v(i) and 0xf1) or ((t shr 30 and 7) shl 1)).toByte(); b[at + i + 1] = (t shr 22).toByte(); b[at + i + 2] = (((t shr 15 and 0x7f) shl 1) or 1).toByte()
            b[at + i + 3] = (t shr 7).toByte(); b[at + i + 4] = (((t and 0x7f) shl 1) or 1).toByte()
        }
        val shown = v(body + 7) and 0x80 != 0L; val made = shown && v(body + 7) and 0x40 != 0L && body + 19 <= SIZE
        if (!shown) return
        val p = read(body + 9); val d = if (made) read(body + 14) else p
        val m = see(d) ?: return
        write(body + 9, Math.floorMod(p + m, ROUND)); if (made) write(body + 14, Math.floorMod(d + m, ROUND))
    }
}
