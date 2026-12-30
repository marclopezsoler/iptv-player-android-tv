package xyz.marclopez.stream.files

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Asks a computer which folders it shares: the one question of Windows' remote procedures (MS-SRVS, NetrShareEnum) this app needs. */
object ShareList {
    private const val MOST = 500
    private const val LONGEST = 1 shl 20

    private fun packet(type: Int, call: Int, body: ByteArray) = ByteBuffer.allocate(16 + body.size).order(ByteOrder.LITTLE_ENDIAN)
        .put(5).put(0).put(type.toByte()).put(3).putInt(0x10).putShort((16 + body.size).toShort()).putShort(0).putInt(call).put(body).array()

    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Which service, and that numbers are written the usual way. */
    internal val bind = packet(11, 1, ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN).putShort(4280).putShort(4280).putInt(0)
        .put(1).put(ByteArray(3)).putShort(0).put(1).put(0)
        .put(bytes("c84f324b7016d30112785a47bf6ee188")).putInt(3)
        .put(bytes("045d888aeb1cc9119fe808002b104860")).putInt(2).array())

    internal val question: ByteArray = run {
        val b = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0)                       // the server itself
        b.putInt(1).putInt(1).putInt(0x20000).putInt(0).putInt(0) // names and kinds, none known yet
        b.putInt(-1).putInt(0)            // as many as there are, from the first
        val stub = b.array().copyOf(b.position())
        packet(0, 2, ByteBuffer.allocate(8 + stub.size).order(ByteOrder.LITTLE_ENDIAN).putInt(stub.size).putShort(0).putShort(15).put(stub).array())
    }

    /** [send] writes one message and returns how to read what comes back. */
    fun ask(send: (ByteArray) -> ((ByteArray) -> Int)): List<String> {
        answer(send(bind), 12)
        return read(answer(send(question), 2))
    }

    /** One answer, which may come in several packets, and each of those in several pieces. */
    private fun answer(read: (ByteArray) -> Int, type: Int): ByteArray {
        val all = ByteArrayOutputStream(); var have = ByteArray(0); val part = ByteArray(8192)
        fun more(n: Int) { while (have.size < n) { val r = read(part); if (r <= 0) throw IOException("no answer"); have += part.copyOf(r); if (have.size > LONGEST) throw IOException("too long") } }
        while (true) {
            more(16)
            val h = ByteBuffer.wrap(have).order(ByteOrder.LITTLE_ENDIAN)
            val size = h.getShort(8).toInt() and 0xffff
            if (have[0].toInt() != 5 || have[2].toInt() != type || size < 24) throw IOException("not understood")
            more(size)
            all.write(have, 24, size - 24)
            if (all.size() > LONGEST) throw IOException("too long")
            val last = have[3].toInt() and 2 != 0
            have = have.copyOfRange(size, have.size)
            if (last) return all.toByteArray()
        }
    }

    internal fun read(stub: ByteArray): List<String> = try {
        val b = ByteBuffer.wrap(stub).order(ByteOrder.LITTLE_ENDIAN)
        b.position(12)
        val n = b.int; val there = b.int
        if (there == 0 || n == 0) emptyList() else {
            if (n !in 1..MOST || b.int != n) throw IOException("not understood")
            val kinds = List(n) { b.int; val kind = b.int; b.int; kind }
            fun text(): String {
                b.int; b.int
                val length = b.int
                if (length !in 0..2048) throw IOException("not understood")
                val s = CharArray(length) { b.char }.concatToString().trimEnd('\u0000')
                b.position((b.position() + 3) / 4 * 4)
                return s
            }
            // Printers and the like are listed too.
            kinds.map { kind -> val name = text(); text(); name.takeIf { kind and 0xffffff == 0 && kind >= 0 && plainName(name) } }.filterNotNull()
        }
    } catch (_: BufferUnderflowException) { throw IOException("too short") } catch (_: IllegalArgumentException) { throw IOException("too short") }
}
