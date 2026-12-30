package xyz.marclopez.stream.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** What came of typing a PIN. */
sealed interface Tried {
    data object Right : Tried
    /** [left] more tries before having to wait. */
    data class Wrong(val left: Int) : Tried
    data class Wait(val ms: Long) : Tried
}

/** The one PIN of this device. What it locks is in [Lock]; the queries themselves leave that out while the [Gate] is shut. */
class Locks(private val dao: CatalogDao, private val secrets: Secrets, private val elapsed: () -> Long) {
    /** Null without a PIN. */
    val state: Flow<Gate?> = dao.gateFlow()
    private val one = Mutex()
    /** Not the time of day, which anyone can change. A restart begins the wait again. */
    private var since = elapsed()

    /** Sets or changes the PIN, which leaves everything open. Refused while shut. */
    suspend fun set(pin: String): Boolean = one.withLock {
        if (!valid(pin) || dao.gate()?.shut == true) return false
        dao.saveGate(Gate(pin = seal(pin), shut = false))
        true
    }

    suspend fun open(pin: String): Tried = one.withLock {
        val gate = dao.gate() ?: return Tried.Right
        left(gate.wrong).let { if (it > 0) return Tried.Wait(it) }
        // Counted first, so that closing the app meanwhile gains nothing.
        val wrong = gate.wrong + 1
        dao.wrongTries(wrong)
        if (matches(pin, gate.pin)) { dao.openGate(); return Tried.Right }
        since = elapsed()
        if (wrong < TRIES) Tried.Wrong(TRIES - wrong) else Tried.Wait(pause(wrong))
    }

    suspend fun shut() = one.withLock { dao.shutGate() }

    /** The locks themselves are kept, in case a PIN is set again. Refused while shut. */
    suspend fun remove(): Boolean = one.withLock {
        if (dao.gate()?.shut == true) return false
        dao.dropGate()
        true
    }

    /** Milliseconds until the next try. */
    suspend fun waiting(): Long = left(dao.gate()?.wrong ?: 0)
    private fun left(wrong: Int) = maxOf(0, pause(wrong) - (elapsed() - since))

    private suspend fun seal(pin: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val b = Base64.getEncoder()
        return secrets.hide("$ROUNDS:${b.encodeToString(salt)}:${b.encodeToString(hash(pin, salt, ROUNDS))}")
    }

    /** A device that has lost its key can no longer tell, and stays shut. */
    private suspend fun matches(pin: String, sealed: String): Boolean {
        val parts = secrets.show(sealed).split(':')
        if (parts.size != 3 || !valid(pin)) return false
        val b = Base64.getDecoder()
        return MessageDigest.isEqual(hash(pin, b.decode(parts[1]), parts[0].toInt()), b.decode(parts[2]))
    }

    private suspend fun hash(pin: String, salt: ByteArray, rounds: Int) = withContext(Dispatchers.Default) {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, rounds, 256)).encoded
    }

    companion object {
        const val DIGITS = 4
        private const val TRIES = 5
        private const val ROUNDS = 60_000
        private fun valid(pin: String) = pin.length == DIGITS && pin.all { it in '0'..'9' }
        private fun pause(wrong: Int) = if (wrong < TRIES) 0L else minOf(30_000L shl minOf(wrong - TRIES, 10), 15 * 60_000L)
    }
}
