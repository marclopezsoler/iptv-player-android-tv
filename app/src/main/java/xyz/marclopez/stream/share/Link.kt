package xyz.marclopez.stream.share

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Inet6Address
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** What a phone hands to a TV: which title, never an address or a login. The TV looks it up in its own profile. */
@Serializable
data class Handed(val kind: String, val key: String, val title: String, val season: Int = 0, val number: Int = 0, val at: Long = 0)

/** A device this one trusts. [id] is what the other calls itself, [key] a secret only the two know. */
@Serializable
class Paired(val id: String, val key: String, val name: String)

enum class Answer { PLAYING, MISSING, STRANGER, SILENT }

/**
 * Pairing: both make a key pair for the occasion and agree on a secret. The TV commits to its random part before it sees the
 * phone's, so somebody in between cannot steer both sides to the same six digits; the viewers compare those. After that every
 * hand-over is encrypted with a key made of the secret and fresh random parts from both, so a recorded one cannot be repeated.
 */
object Link {
    private const val PAIR = "stream pair 1"
    private const val SEND = "stream send 1"
    private const val LARGEST = 8192
    private val random = SecureRandom()

    class Me(val id: String, val name: String)

    private fun DataOutputStream.put(b: ByteArray) { writeShort(b.size); write(b); flush() }
    private fun DataInputStream.take(): ByteArray {
        val n = readUnsignedShort()
        if (n > LARGEST) throw IOException("too long")
        return ByteArray(n).also(::readFully)
    }
    private fun nonce() = ByteArray(32).also(random::nextBytes)
    private fun mac(key: ByteArray, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")); parts.forEach { update(sized(it)) } }.doFinal()
    private fun hash(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").apply { parts.forEach { update(sized(it)) } }.digest()
    /** With its length in front, so that two different lists of parts never read the same. */
    private fun sized(b: ByteArray) = byteArrayOf((b.size shr 8).toByte(), b.size.toByte()) + b
    private fun same(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    fun newId() = hex(nonce().copyOf(8))
    /** Names and ids come from another device, so only what can be shown on one line is kept. */
    fun clean(s: String) = s.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.trim().take(40)

    private fun keys() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    /** [confirm] shows the number and returns what the viewer said. Null when either side said no. */
    suspend fun pair(s: Socket, me: Me, phone: Boolean, confirm: suspend (name: String, number: String) -> Boolean): Paired? {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        val mine = keys(); val myKey = mine.public.encoded; val myPart = nonce()
        val hello: List<ByteArray>; val theirKey: ByteArray; val theirPart: ByteArray; val who: String; val id: String
        if (phone) {
            hello = listOf(PAIR.toByteArray(), me.id.toByteArray(), me.name.toByteArray(), myKey)
            hello.forEach { o.put(it) }
            val tv = List(4) { i.take() }
            theirKey = tv[2]
            o.put(myPart); theirPart = i.take()
            if (!same(tv[3], hash("part".toByteArray(), theirKey, myKey, theirPart))) throw GeneralSecurityException("changed its mind")
            id = String(tv[0]); who = String(tv[1])
            return finish(s, i, o, hash(*hello.toTypedArray(), *tv.toTypedArray(), myPart, theirPart), agree(mine.private, theirKey), true, id, who, confirm)
        }
        val from = listOf(PAIR.toByteArray()) + List(3) { i.take() } // the first part was read to tell what this is
        theirKey = from[3]; id = String(from[1]); who = String(from[2])
        val tv = listOf(me.id.toByteArray(), me.name.toByteArray(), myKey, hash("part".toByteArray(), myKey, theirKey, myPart))
        tv.forEach { o.put(it) }
        theirPart = i.take(); o.put(myPart)
        return finish(s, i, o, hash(*from.toTypedArray(), *tv.toTypedArray(), theirPart, myPart), agree(mine.private, theirKey), false, id, who, confirm)
    }

    private fun agree(mine: java.security.PrivateKey, theirs: ByteArray): ByteArray = KeyAgreement.getInstance("ECDH").run {
        init(mine); doPhase(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(theirs)), true); generateSecret()
    }

    private suspend fun finish(s: Socket, i: DataInputStream, o: DataOutputStream, all: ByteArray, secret: ByteArray, phone: Boolean, id: String, who: String, confirm: suspend (String, String) -> Boolean): Paired? {
        val digits = hash("number".toByteArray(), all).take(8).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 255) }.and(Long.MAX_VALUE) % 1_000_000
        val key = mac(mac(all, secret), "key".toByteArray())
        val yes = { fromPhone: Boolean -> mac(key, (if (fromPhone) "phone" else "tv").toByteArray()) }
        s.soTimeout = 60_000
        return coroutineScope {
            // Read while the question is open: if the other side goes away, so does the question.
            val theirs = async(Dispatchers.IO) { i.take() }
            if (!confirm(clean(who), "%06d".format(java.util.Locale.ROOT, digits))) { s.close(); theirs.join(); return@coroutineScope null }
            o.put(yes(phone))
            if (!same(theirs.await(), yes(!phone))) throw GeneralSecurityException("not the same key")
            Paired(clean(id), hex(key), clean(who))
        }
    }

    private fun session(p: Paired, phonePart: ByteArray, tvPart: ByteArray) = SecretKeySpec(mac(bytes(p.key), "session".toByteArray(), phonePart, tvPart), "AES")
    private fun seal(k: SecretKeySpec, way: String, text: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, k); updateAAD(way.toByteArray()); iv + doFinal(text) }
    private fun open(k: SecretKeySpec, way: String, b: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        if (b.size < 28) throw GeneralSecurityException("too short")
        init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, b, 0, 12)); updateAAD(way.toByteArray()); doFinal(b, 12, b.size - 12)
    }

    /** From the phone. */
    fun send(s: Socket, me: Me, tv: Paired, what: Handed): Answer {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        val part = nonce()
        o.put(SEND.toByteArray()); o.put(me.id.toByteArray()); o.put(part)
        val theirs = i.take()
        if (theirs.isEmpty()) return Answer.STRANGER
        val k = session(tv, part, theirs)
        o.put(seal(k, "to tv", Json.encodeToString(what).toByteArray()))
        s.soTimeout = 25_000 // the TV may have to ask its provider for the episodes
        return if (open(k, "to phone", i.take()).contentEquals(byteArrayOf(1))) Answer.PLAYING else Answer.MISSING
    }

    /** On the TV: one visitor. [pairing] is null unless the viewer opened the screen for it. */
    suspend fun receive(s: Socket, me: Me, known: (String) -> Paired?, pairing: (suspend (String, String) -> Boolean)?, paired: (Paired) -> Unit, play: suspend (Handed) -> Boolean) {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        when (String(i.take())) {
            PAIR -> if (pairing != null) pair(s, me, false, pairing)?.let(paired)
            SEND -> {
                val phone = known(String(i.take())); val part = i.take()
                if (phone == null) { o.put(ByteArray(0)); return }
                val mine = nonce(); o.put(mine)
                val k = session(phone, part, mine)
                val what = Json.decodeFromString<Handed>(String(open(k, "to tv", i.take())))
                o.put(seal(k, "to phone", byteArrayOf(if (play(what)) 1 else 0)))
            }
        }
    }

    /** Only from the same network, never from the internet. */
    fun near(a: InetAddress) = a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress || (a is Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc)

    /** Ends [block] and the connection after [ms], or as soon as the caller loses interest, even in the middle of waiting for the other side. */
    suspend fun <T> within(s: Socket, ms: Long, block: suspend () -> T): T = coroutineScope {
        val watch = launch(Dispatchers.Default) { try { delay(ms) } finally { runCatching { s.close() } } }
        try { withContext(Dispatchers.IO) { block() } } finally { watch.cancel() }
    }
}

/** The question whether both screens show the same [number]. */
class Asking(val name: String, val number: String) { val answer = CompletableDeferred<Boolean>() }
