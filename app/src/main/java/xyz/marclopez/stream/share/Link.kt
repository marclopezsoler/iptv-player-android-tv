package xyz.marclopez.stream.share

import xyz.marclopez.stream.catalog.Crate
import xyz.marclopez.stream.catalog.MOST_VIEWERS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import xyz.marclopez.stream.catalog.Note
import xyz.marclopez.stream.catalog.digest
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

/**
 * What a phone hands to a TV: which title, never an address or a login. The TV looks it up in its own profile.
 * [how] it should start while something else plays there: [ASKS] to be told so first, [INSTEAD] of it or [BESIDE] it. An older phone says nothing.
 */
@Serializable
data class Handed(val kind: String, val key: String, val title: String, val season: Int = 0, val number: Int = 0, val at: Long = 0, val how: String = "") {
    companion object { const val ASKS = "?"; const val INSTEAD = "instead"; const val BESIDE = "beside" }
}

/** A device this one trusts. [id] is what the other calls itself, [key] a secret only the two know. */
@Serializable
data class Paired(val id: String, val key: String, val name: String, val sync: Boolean = false, val last: Long = 0, val host: String = "", val port: Int = 0,
    /** Which viewers here are somebody there too, and what the two devices call each. Null until it was decided. */ val who: Map<Long, String>? = null)

/** [BUSY] when something else plays there, [FULL] when nothing can be added to it either, [DECLINED] by whoever sits in front of it. */
enum class Answer(val code: Int) { MISSING(0), PLAYING(1), /** It only listens for syncing, and Stream is not on its screen. */ SILENT(2), BUSY(3), FULL(4), DECLINED(5), STRANGER(-1) }

/** How it went: [NOTHING] when the two have no profile in common, [REFUSED] when the other side has not turned it on. */
enum class Synced { DONE, NOTHING, REFUSED, SILENT }

/**
 * How devices write to each other. Versions differ, and nobody has to update, so what a newer one adds is passed over.
 * Versions before 2.10.3 refuse a whole message with something unknown in it: to them nothing new may be sent, see [Tv.asks].
 */
internal val Words = Json { ignoreUnknownKeys = true }

/** What this device can compare with another. */
interface Book {
    /** Those that [peer] may have too. */
    suspend fun profiles(peer: String): Set<String>
    suspend fun read(profile: String, peer: String): List<Note>
    suspend fun merge(profile: String, notes: List<Note>, peer: String)
    /** Those to compare, of the ones [both] devices have. */
    fun settle(both: Set<String>): Set<String> = both
}

/** Somebody who watches on the other device. [name] is empty for a main one without any. [link]: see [Paired.who]. */
@Serializable
data class Seat(val id: Long, val name: String, val link: String = "", /** Sees only what was chosen for them. What that is stays on each device. */ val kids: Boolean = false, /** Only the PIN leads to what is theirs there. */ val locked: Boolean = false)

/** What was decided about one viewer there: [id], or a new one called [name], goes by [link] from now on. */
@Serializable
data class Match(val link: String, val id: Long? = null, val name: String = "", val kids: Boolean = false)

@Serializable
private class Decided(/** Null to only ask who there is. */ val all: List<Match>? = null)
@Serializable
private class Told(val seats: List<Seat>, val done: Set<String> = emptySet())

/** Who watches on this device. */
interface People {
    suspend fun all(): List<xyz.marclopez.stream.catalog.Viewer>
    /** The one of that name, new if there was none. Null when there is no room. */
    suspend fun add(name: String, kids: Boolean = false): Long?
}
/** Tells a paired device who watches here, and hears what was decided there. */
interface Desk {
    suspend fun seats(peer: String): List<Seat>
    /** The links that are in use from now on. */
    suspend fun decide(peer: String, all: List<Match>): Set<String>
}

/** A recording asked of another device. [source] goes by a name only the two can work out, see [Link.sourceName]; [channel] is what the provider calls it. */
@Serializable
data class Wish(val source: String, val key: String, val channel: String, val title: String, val start: Long, val stop: Long)
/** A recording planned or running there. */
@Serializable
data class Plan(val id: Long, val source: String, val key: String, val channel: String, val title: String, val start: Long, val stop: Long, val running: Boolean = false)
/** Asks for the recordings of [sources], after one to [add] or to [drop]. [mine] are those of the device that asks, or null if it does not say. */
@Serializable
class Booking(val sources: Set<String>, val add: Wish? = null, val drop: Long? = null, val mine: List<Plan>? = null)
/** [how] is the name of an [Outcome]; [sources] are those of the ones asked about that it has too. */
@Serializable
class Booked(val how: String, val plans: List<Plan>, val sources: Set<String> = emptySet())
/** [UNKNOWN]: it does not have that channel, or may not record it. [NOWHERE]: it has nowhere to put it. */
enum class Outcome { DONE, UNKNOWN, NOWHERE }
/** The same as [Plan], with the source as this device knows it. */
data class Tape(val id: Long, val source: Long, val key: String, val channel: String, val title: String, val start: Long, val stop: Long, val running: Boolean)
/** What a paired device may do with the recordings of this one. */
interface Tapes {
    /** What identifies each source that another device may have too. */
    suspend fun sources(): Map<Long, String>
    suspend fun plans(): List<Tape>
    suspend fun add(source: Long, w: Wish): Outcome
    suspend fun drop(id: Long)
    /** What [peer] says it will record itself. */
    fun told(peer: Paired, plans: List<Tape>)
}

@Serializable
private class Page(val common: Int, val notes: Map<String, List<Note>>)

/**
 * Pairing: both make a key pair for the occasion and agree on a secret. The TV commits to its random part before it sees the
 * phone's, so somebody in between cannot steer both sides to the same six digits; the viewers compare those. After that every
 * hand-over is encrypted with a key made of the secret and fresh random parts from both, so a recorded one cannot be repeated.
 */
object Link {
    private const val PAIR = "stream pair 1"
    private const val SEND = "stream send 1"
    private const val SYNC = "stream sync 1"
    private const val PLACES = "stream places 1"
    private const val READ = "stream read 1"
    private const val MOVE = "stream move 1"
    private const val WHO = "stream viewers 1"
    private const val RECORD = "stream record 1"
    private const val LARGEST = 8192
    /** Packed, and unpacked: years of watching fit, and a broken or hostile device cannot fill the memory. */
    private const val PAGE = 4 shl 20
    private const val OPEN_PAGE = 24 shl 20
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

    internal fun session(p: Paired, phonePart: ByteArray, tvPart: ByteArray) = SecretKeySpec(mac(bytes(p.key), "session".toByteArray(), phonePart, tvPart), "AES")
    internal fun seal(k: SecretKeySpec, way: String, text: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, k); updateAAD(way.toByteArray()); iv + doFinal(text) }
    internal fun open(k: SecretKeySpec, way: String, b: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        if (b.size < 28) throw GeneralSecurityException("too short")
        init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, b, 0, 12)); updateAAD(way.toByteArray()); doFinal(b, 12, b.size - 12)
    }

    /**
     * Hands over everything: the two compare the six digits, and the key they then have is used for this and nothing else.
     * True once the other side has read it to the end and put it away.
     */
    suspend fun give(s: Socket, me: Me, confirm: suspend (String, String) -> Boolean, pack: suspend (java.io.OutputStream) -> Unit): Boolean {
        val p = pair(s, me, true, confirm) ?: return false
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        val part = nonce()
        o.put(part); val k = session(p, part, i.take())
        val out = s.getOutputStream().buffered(1 shl 16)
        withContext(Dispatchers.IO) { Crate.write(out, crate(k), MOVE.toByteArray()) { to -> kotlinx.coroutines.runBlocking { pack(to) } } }
        out.flush()
        // It may have a large playlist to write down first.
        s.soTimeout = 5 * 60_000
        return open(k, "moved", i.take()).contentEquals(byteArrayOf(1))
    }

    /** The other end of [give]. Null when the sides did not agree. */
    suspend fun take(s: Socket, me: Me, confirm: suspend (String, String) -> Boolean, unpack: suspend (java.io.InputStream) -> Unit): Boolean? {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        if (String(i.take()) != PAIR) return null
        val p = pair(s, me, false, confirm) ?: return null
        val part = i.take(); val mine = nonce()
        o.put(mine); val k = session(p, part, mine)
        s.soTimeout = 60_000
        unpack(Crate.read(s.getInputStream(), crate(k), MOVE.toByteArray()))
        o.put(seal(k, "moved", byteArrayOf(1)))
        return true
    }
    private fun crate(k: SecretKeySpec) = SecretKeySpec(mac(k.encoded, "crate".toByteArray()), "AES")

    /** From the phone. */
    fun send(s: Socket, me: Me, tv: Paired, what: Handed): Answer {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        val part = nonce()
        o.put(SEND.toByteArray()); o.put(me.id.toByteArray()); o.put(part)
        val theirs = i.take()
        if (theirs.isEmpty()) return Answer.STRANGER
        val k = session(tv, part, theirs)
        o.put(seal(k, "to tv", Words.encodeToString(what).toByteArray()))
        // The TV may have to ask its provider for the episodes, and then whoever is in front of it.
        s.soTimeout = if (what.how == Handed.INSTEAD || what.how == Handed.BESIDE) 70_000 else 25_000
        val code = open(k, "to phone", i.take()).singleOrNull()?.toInt()
        return Answer.entries.find { it.code == code } ?: Answer.MISSING
    }

    internal fun DataOutputStream.page(k: SecretKeySpec, way: String, text: String) {
        val packed = java.io.ByteArrayOutputStream().also { b -> java.util.zip.GZIPOutputStream(b).use { it.write(text.toByteArray()) } }.toByteArray()
        val b = seal(k, way, packed)
        if (b.size > PAGE) throw IOException("too long")
        writeInt(b.size); write(b); flush()
    }
    internal fun DataInputStream.page(k: SecretKeySpec, way: String): String {
        val n = readInt()
        if (n !in 28..PAGE) throw IOException("too long")
        val packed = open(k, way, ByteArray(n).also(::readFully))
        val out = java.io.ByteArrayOutputStream(); val part = ByteArray(8192)
        java.util.zip.GZIPInputStream(packed.inputStream()).use { z -> while (true) { val r = z.read(part); if (r < 0) break; out.write(part, 0, r); if (out.size() > OPEN_PAGE) throw IOException("too long") } }
        return out.toString("UTF-8")
    }
    /** Profiles go by a name only these two devices can work out. */
    private suspend fun names(p: Paired, book: Book) = book.profiles(p.id).associateBy { hex(mac(bytes(p.key), "profile".toByteArray(), it.toByteArray())) }

    /**
     * From the device that was just opened, or has something new. First only fingerprints are compared, so when nothing changed
     * nothing else is sent. Each message is sealed for its own place in the conversation and cannot be repeated in another.
     */
    suspend fun sync(s: Socket, me: Me, other: Paired, book: Book): Synced {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        val part = nonce()
        o.put(SYNC.toByteArray()); o.put(me.id.toByteArray()); o.put(part)
        val theirs = i.take()
        if (theirs.isEmpty()) return Synced.REFUSED
        val k = session(other, part, theirs)
        s.soTimeout = 25_000
        val names = names(other, book)
        val mine = names.mapValues { book.read(it.value, other.id) }
        o.page(k, "sync 1", Words.encodeToString(mine.mapValues { digest(it.value) }))
        val page = Words.decodeFromString<Page>(i.page(k, "sync 2"))
        o.page(k, "sync 3", Words.encodeToString(Page(page.common, mine.filterKeys { it in page.notes })))
        for ((name, notes) in page.notes) names[name]?.let { book.merge(it, notes, other.id) }
        if (!open(k, "sync 4", i.take()).contentEquals(byteArrayOf(1))) throw IOException("not done")
        return if (page.common == 0) Synced.NOTHING else Synced.DONE
    }

    /** Whether the two had a profile in common. */
    private suspend fun answerSync(i: DataInputStream, o: DataOutputStream, s: Socket, other: Paired, part: ByteArray, book: Book): Boolean {
        val fresh = nonce(); o.put(fresh)
        val k = session(other, part, fresh)
        s.soTimeout = 25_000
        val theirs = Words.decodeFromString<Map<String, String>>(i.page(k, "sync 1"))
        val names = names(other, book).filterKeys { it in theirs }.let { n -> val these = book.settle(n.values.toSet()); n.filterValues { it in these } }
        val differ = names.mapValues { book.read(it.value, other.id) }.filter { (n, notes) -> digest(notes) != theirs[n] }
        o.page(k, "sync 2", Words.encodeToString(Page(names.size, differ)))
        for ((name, notes) in Words.decodeFromString<Page>(i.page(k, "sync 3")).notes) if (name in differ) book.merge(names.getValue(name), notes, other.id)
        o.put(seal(k, "sync 4", byteArrayOf(1)))
        return names.isNotEmpty()
    }

    /** Tells [other] which places it may use, and hears which of its own this device may. Null when the other side has not turned it on. */
    fun places(s: Socket, me: Me, other: Paired, mine: Offer): Offer? {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        val part = nonce()
        o.put(PLACES.toByteArray()); o.put(me.id.toByteArray()); o.put(part)
        val theirs = i.take()
        if (theirs.isEmpty()) return null
        val k = session(other, part, theirs)
        o.page(k, "places 1", Words.encodeToString(mine))
        return Words.decodeFromString<Offer>(i.page(k, "places 2"))
    }

    /** Who watches on [other], after telling it what was [decided], if anything. Null when the other side has not turned syncing on. */
    fun who(s: Socket, me: Me, other: Paired, decided: List<Match>? = null): Pair<List<Seat>, Set<String>>? {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        val part = nonce()
        o.put(WHO.toByteArray()); o.put(me.id.toByteArray()); o.put(part)
        val theirs = i.take()
        if (theirs.isEmpty()) return null
        val k = session(other, part, theirs)
        o.page(k, "who 1", Words.encodeToString(Decided(decided)))
        return Words.decodeFromString<Told>(i.page(k, "who 2")).let { t -> t.seats.take(MOST_VIEWERS).map { it.copy(name = clean(it.name)) } to t.done }
    }

    /** What a source is called between two devices. It tells nobody else anything. */
    fun sourceName(p: Paired, identity: String) = hex(mac(bytes(p.key), "record".toByteArray(), identity.toByteArray()))

    /** Asks [other] about its recordings. Null when it does not sync. An older version hangs up. */
    fun book(s: Socket, me: Me, other: Paired, what: Booking): Booked? {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        val part = nonce()
        o.put(RECORD.toByteArray()); o.put(me.id.toByteArray()); o.put(part)
        val theirs = i.take()
        if (theirs.isEmpty()) return null
        val k = session(other, part, theirs)
        o.page(k, "record 1", Words.encodeToString(what))
        return Words.decodeFromString<Booked>(i.page(k, "record 2"))
    }

    /** To read files of [other]. Null when it does not share. */
    fun wire(s: Socket, me: Me, other: Paired): Lend.Wire? {
        val i = DataInputStream(s.getInputStream().buffered(1 shl 16)); val o = DataOutputStream(s.getOutputStream().buffered(1 shl 16))
        val part = nonce()
        o.put(READ.toByteArray()); o.put(me.id.toByteArray()); o.put(part)
        val theirs = i.take()
        return if (theirs.isEmpty()) null else Lend.Wire(s, i, o, session(other, part, theirs))
    }

    /** What [receive] needs for sharing. [met] hears where the other can be asked; [hold] lets a proven reader stay. */
    class Sharing(val lender: Lender, val port: Int, val met: (Paired, Int) -> Unit = { _, _ -> }, val hold: () -> Unit = {})

    /** On the TV: one visitor. [pairing] is null unless the viewer opened the screen for it. */
    suspend fun receive(s: Socket, me: Me, known: (String) -> Paired?, pairing: (suspend (String, String) -> Boolean)?, paired: (Paired) -> Unit, book: Book? = null, synced: (Paired) -> Unit = {}, sharing: Sharing? = null, desk: Desk? = null, tapes: Tapes? = null, play: suspend (Handed, Paired) -> Answer) {
        val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
        when (String(i.take())) {
            PAIR -> if (pairing != null) pair(s, me, false, pairing)?.let(paired)
            SEND -> {
                val phone = known(String(i.take())); val part = i.take()
                if (phone == null) { o.put(ByteArray(0)); return }
                val mine = nonce(); o.put(mine)
                val k = session(phone, part, mine)
                val what = Words.decodeFromString<Handed>(String(open(k, "to tv", i.take())))
                o.put(seal(k, "to phone", byteArrayOf(play(what, phone).let {
                    // An older phone knows only the first three.
                    if (what.how.isEmpty() && it.code > 2) Answer.SILENT else it
                }.code.toByte())))
            }
            // Both sides have to have turned it on.
            SYNC -> {
                val other = known(String(i.take()))?.takeIf { it.sync }; val part = i.take()
                if (other == null || book == null) { o.put(ByteArray(0)); return }
                if (answerSync(i, o, s, other, part, book)) synced(other)
            }
            PLACES -> {
                val other = known(String(i.take()))?.takeIf { it.sync }; val part = i.take()
                if (other == null || sharing == null) { o.put(ByteArray(0)); return }
                val fresh = nonce(); o.put(fresh)
                val k = session(other, part, fresh)
                s.soTimeout = 25_000
                val theirs = Words.decodeFromString<Offer>(i.page(k, "places 1"))
                o.page(k, "places 2", Words.encodeToString(Offer(sharing.port, sharing.lender.offer())))
                sharing.met(other, theirs.port)
                sharing.lender.take(other, theirs.places)
            }
            WHO -> {
                val other = known(String(i.take()))?.takeIf { it.sync }; val part = i.take()
                if (other == null || desk == null) { o.put(ByteArray(0)); return }
                val fresh = nonce(); o.put(fresh)
                val k = session(other, part, fresh)
                val done = Words.decodeFromString<Decided>(i.page(k, "who 1")).all?.let { desk.decide(other.id, it.take(MOST_VIEWERS)) }.orEmpty()
                o.page(k, "who 2", Words.encodeToString(Told(desk.seats(other.id), done)))
            }
            RECORD -> {
                val other = known(String(i.take()))?.takeIf { it.sync }; val part = i.take()
                if (other == null || tapes == null) { o.put(ByteArray(0)); return }
                val fresh = nonce(); o.put(fresh)
                val k = session(other, part, fresh)
                s.soTimeout = 25_000
                val b = Words.decodeFromString<Booking>(i.page(k, "record 1"))
                // Only sources both have are spoken of.
                val both = tapes.sources().mapValues { sourceName(other, it.value) }.filterValues { it in b.sources }
                val ours = both.entries.associate { it.value to it.key }
                b.mine?.let { l -> tapes.told(other, l.take(200).mapNotNull { x -> ours[x.source]?.let { Tape(x.id, it, x.key, x.channel, x.title, x.start, x.stop, x.running) } }) }
                val how = b.add?.let { w -> both.entries.find { it.value == w.source }?.let { tapes.add(it.key, w) } ?: Outcome.UNKNOWN } ?: Outcome.DONE
                if (b.drop != null && tapes.plans().any { it.id == b.drop && it.source in both }) tapes.drop(b.drop)
                o.page(k, "record 2", Words.encodeToString(Booked(how.name, tapes.plans().mapNotNull { x -> both[x.source]?.let { Plan(x.id, it, x.key, x.channel, x.title, x.start, x.stop, x.running) } }, both.values.toSet())))
            }
            READ -> {
                val other = known(String(i.take()))?.takeIf { it.sync }; val part = i.take()
                if (other == null || sharing == null) { o.put(ByteArray(0)); return }
                val fresh = nonce(); o.put(fresh)
                Lend.answer(i, DataOutputStream(s.getOutputStream().buffered(1 shl 16)), s, session(other, part, fresh), sharing.lender, sharing.hold) { known(other.id)?.let { it.sync && it.key == other.key } == true }
            }
        }
    }

    /** Only from the same network, never from the internet. */
    fun near(a: InetAddress) = a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress || (a is Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc)

    /** Ends [block] and the connection after [ms], or as soon as the caller loses interest, even in the middle of waiting for the other side. */
    suspend fun <T> within(s: Socket, ms: Long, held: CompletableDeferred<Unit>? = null, block: suspend () -> T): T = coroutineScope {
        // One that is [held] may stay until it ends by itself.
        val watch = launch(Dispatchers.Default) { try { if (held == null) delay(ms) else if (withTimeoutOrNull(ms) { held.await() } != null) awaitCancellation() } finally { runCatching { s.close() } } }
        try { withContext(Dispatchers.IO) { block() } } finally { watch.cancel() }
    }
}

/** The question whether both screens show the same [number]. */
class Asking(val name: String, val number: String) { val answer = CompletableDeferred<Boolean>() }
