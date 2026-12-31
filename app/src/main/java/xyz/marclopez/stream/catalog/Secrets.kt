package xyz.marclopez.stream.catalog

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import xyz.marclopez.stream.source.Credentials
import kotlinx.serialization.json.Json
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface Secrets {
    fun seal(c: Credentials): String
    /** Empty credentials when the device has lost its key, so the login is simply asked for again. */
    fun open(s: String): Credentials
    /** For stream addresses, which often carry a login or a token. */
    fun hide(text: String): String
    fun show(text: String): String
    /** A stable name for [text] that says nothing about it. */
    fun id(text: String): String
}

/** AES-256-GCM: unreadable without the key, and any change to the stored text is noticed. */
class Vault(private val key: SecretKey) {
    fun seal(plain: ByteArray): String {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key) }
        val body = cipher.doFinal(plain)
        return Base64.getEncoder().encodeToString(cipher.iv + body)
    }

    fun open(s: String): ByteArray? = try {
        val all = Base64.getDecoder().decode(s)
        Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, all, 0, 12)) }.doFinal(all, 12, all.size - 12)
    } catch (_: GeneralSecurityException) { null } catch (_: RuntimeException) { null }

    private companion object { const val MODE = "AES/GCM/NoPadding" }
}

/** Playlists hold tens of thousands of addresses, too many for the key store itself, so they get a key of their own. */
class LinkVault(master: ByteArray, /** Keys used while [master] could not be read. */ others: List<ByteArray> = emptyList()) {
    private val older = others.map { Vault(SecretKeySpec(it, 0, 32, "AES")) }
    private val vault = Vault(SecretKeySpec(master, 0, 32, "AES"))
    private val mac = SecretKeySpec(master, 32, 32, "HmacSHA256")

    fun hide(text: String) = MARK + vault.seal(text.toByteArray())
    /** Public addresses are stored as they are. */
    fun show(text: String) = if (text.startsWith(MARK)) text.removePrefix(MARK).let { t -> vault.open(t) ?: older.firstNotNullOfOrNull { it.open(t) } }?.let { String(it) }.orEmpty() else text
    fun id(text: String): String {
        val sum = Mac.getInstance("HmacSHA256").apply { init(mac) }.doFinal(text.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(sum.copyOf(16))
    }

    companion object {
        private const val MARK = "v1:"
        const val SIZE = 64
    }
}

/**
 * The key for links, kept sealed in [kept]. One that cannot be read now may be readable next time, so it is never replaced:
 * a new one is put beside it, and whatever either of them hid can be shown once both are readable.
 */
internal fun linkVault(kept: SharedPreferences, seal: (ByteArray) -> String, open: (String) -> ByteArray?): LinkVault {
    val names = generateSequence(0) { it + 1 }.map { if (it == 0) "links" else "links.$it" }
    val used = names.takeWhile(kept::contains).toList()
    fun read() = used.mapNotNull { n -> kept.getString(n, null)?.let(open)?.takeIf { it.size == LinkVault.SIZE } }
    var keys = read()
    for (wait in PATIENCE) if (keys.size < used.size) { Thread.sleep(wait); keys = read() }
    if (keys.isEmpty()) {
        val fresh = ByteArray(LinkVault.SIZE).also { SecureRandom().nextBytes(it) }
        kept.edit().putString(names.elementAt(used.size), seal(fresh)).commit()
        keys = listOf(fresh)
    }
    return LinkVault(keys.first(), keys.drop(1))
}

/** The key store of some devices fails now and then, and works again a moment later. */
private val PATIENCE = longArrayOf(100, 300)

/** The main key never leaves the device's key store. */
class KeystoreSecrets(private val context: Context) : Secrets {
    private fun key(alias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        // Making another under the same name would destroy the one that is there.
        if (store.containsAlias(alias)) throw GeneralSecurityException("not readable now")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build(),
            )
            generateKey()
        }
    }

    private fun vault(alias: String): Vault? {
        for (wait in longArrayOf(0) + PATIENCE) {
            Thread.sleep(wait)
            try { return Vault(key(alias)) } catch (_: GeneralSecurityException) { } catch (_: IOException) { } catch (_: RuntimeException) { }
        }
        return null
    }

    /** The first one seals. The spare is there only on a device whose first key once could not be read. */
    private val mains by lazy {
        val first = vault(ALIAS)
        val state = context.getSharedPreferences("vault", Context.MODE_PRIVATE)
        if (first == null) state.edit().putBoolean(SPARE, true).commit()
        val spare = if (state.getBoolean(SPARE, false)) vault(SPARE) else null
        // Without any key store the app still works, but a login lasts only until it is closed.
        listOfNotNull(first, spare).ifEmpty { listOf(Vault(SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES"))) }
    }
    private fun unseal(s: String) = mains.firstNotNullOfOrNull { it.open(s) }

    private val links by lazy { linkVault(context.getSharedPreferences("vault", Context.MODE_PRIVATE), { mains.first().seal(it) }, ::unseal) }

    override fun seal(c: Credentials) = mains.first().seal(Json.encodeToString(Credentials.serializer(), c).toByteArray())
    override fun open(s: String) = unseal(s)?.let { Json.decodeFromString(Credentials.serializer(), String(it)) } ?: Credentials()
    override fun hide(text: String) = links.hide(text)
    override fun show(text: String) = links.show(text)
    override fun id(text: String) = links.id(text)

    private companion object { const val ALIAS = "stream"; const val SPARE = "stream.spare" }
}
