package xyz.marclopez.stream.catalog

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The password is not the right one, or something was changed or cut off. Nobody can tell which. */
class CrateException : IOException("cannot be opened")

/**
 * What leaves this device as a whole: AES-256-GCM in pieces, so that it never has to fit in the memory.
 *
 * The file: "STREAM1\n", one byte for how the key is made (1: PBKDF2 with HMAC-SHA256), the rounds (4 bytes), 16 bytes of salt.
 * Then the pieces, each with its length (4 bytes) in front. A piece's nonce is its number (11 bytes) and 1 for the last, 0 for any
 * other: none can be left out, moved or added. All that comes before the pieces is authenticated with each of them.
 * The password goes in as the lower-case hexadecimal form of its UTF-8 bytes (NFC), so that every Android reads it alike.
 */
object Crate {
    const val SHORTEST = 8
    private const val ROUNDS = 600_000
    private const val PIECE = 256 * 1024
    private val MAGIC = "STREAM1\n".toByteArray()

    private fun key(password: String, salt: ByteArray, rounds: Int): SecretKeySpec {
        val plain = Normalizer.normalize(password, Normalizer.Form.NFC).toByteArray().joinToString("") { "%02x".format(it) }
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(plain.toCharArray(), salt, rounds, 256)).encoded, "AES")
    }

    private fun head(rounds: Int, salt: ByteArray) = ByteBuffer.allocate(MAGIC.size + 21).put(MAGIC).put(1).putInt(rounds).put(salt).array()

    fun write(to: OutputStream, password: String, rounds: Int = ROUNDS, fill: (OutputStream) -> Unit) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val head = head(rounds, salt)
        to.write(head)
        write(to, key(password, salt, rounds), head, fill)
    }

    /** With a [key] that is used for nothing else. */
    fun write(to: OutputStream, key: SecretKeySpec, head: ByteArray, fill: (OutputStream) -> Unit) = Out(DataOutputStream(to), key, head).let { fill(it); it.finish() }

    fun read(from: InputStream, password: String): InputStream {
        val i = DataInputStream(from)
        val head = ByteArray(MAGIC.size + 21)
        try { i.readFully(head) } catch (_: EOFException) { throw CrateException() }
        val b = ByteBuffer.wrap(head, MAGIC.size, 21)
        // A file from somebody else must not keep this device busy for hours.
        val how = b.get().toInt(); val rounds = b.getInt()
        if (!head.copyOf(MAGIC.size).contentEquals(MAGIC) || how != 1 || rounds !in 1..5_000_000) throw CrateException()
        return In(i, key(password, ByteArray(16).also { b.get(it) }, rounds), head)
    }
    fun read(from: InputStream, key: SecretKeySpec, head: ByteArray): InputStream = In(DataInputStream(from), key, head)

    private fun cipher(mode: Int, key: SecretKeySpec, head: ByteArray, n: Long, last: Boolean) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong((n shl 8) or if (last) 1 else 0).array())); updateAAD(head)
    }

    private class Out(private val to: DataOutputStream, private val key: SecretKeySpec, private val head: ByteArray) : OutputStream() {
        private val piece = ByteArray(PIECE); private var full = 0; private var n = 0L
        private fun send(last: Boolean) { val b = cipher(Cipher.ENCRYPT_MODE, key, head, n++, last).doFinal(piece, 0, full); to.writeInt(b.size); to.write(b); full = 0 }
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            var at = off; val end = off + len
            while (at < end) {
                if (full == PIECE) send(false)
                val some = minOf(PIECE - full, end - at); b.copyInto(piece, full, at, at + some); full += some; at += some
            }
        }
        fun finish() { send(true); to.flush() }
        /** The zip on top closes what it writes to; there may be more to say on the line below. */
        override fun close() = Unit
    }

    private class In(private val from: DataInputStream, private val key: SecretKeySpec, private val head: ByteArray) : InputStream() {
        private var piece = ByteArray(0); private var at = 0; private var n = 0L; private var last = false
        private fun next() {
            try {
                val size = from.readInt()
                if (size !in 16..PIECE + 16) throw CrateException()
                val b = ByteArray(size).also(from::readFully)
                piece = try { cipher(Cipher.DECRYPT_MODE, key, head, n, false).doFinal(b) } catch (_: GeneralSecurityException) { cipher(Cipher.DECRYPT_MODE, key, head, n, true).doFinal(b).also { last = true } }
                n++; at = 0
            } catch (_: EOFException) { throw CrateException() } catch (_: GeneralSecurityException) { throw CrateException() }
        }
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 255 }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (at == piece.size) { if (last) return -1; next() }
            return minOf(len, piece.size - at).also { piece.copyInto(b, off, at, at + it); at += it }
        }
        override fun close() = from.close()
    }
}
