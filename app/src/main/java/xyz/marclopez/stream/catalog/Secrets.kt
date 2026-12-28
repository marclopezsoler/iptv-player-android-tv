package xyz.marclopez.stream.catalog

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import xyz.marclopez.stream.source.Credentials
import kotlinx.serialization.json.Json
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
class LinkVault(master: ByteArray) {
    private val vault = Vault(SecretKeySpec(master, 0, 32, "AES"))
    private val mac = SecretKeySpec(master, 32, 32, "HmacSHA256")

    fun hide(text: String) = MARK + vault.seal(text.toByteArray())
    /** Public addresses are stored as they are. */
    fun show(text: String) = if (text.startsWith(MARK)) vault.open(text.removePrefix(MARK))?.let { String(it) }.orEmpty() else text
    fun id(text: String): String {
        val sum = Mac.getInstance("HmacSHA256").apply { init(mac) }.doFinal(text.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(sum.copyOf(16))
    }

    companion object {
        private const val MARK = "v1:"
        const val SIZE = 64
    }
}

/** The main key never leaves the device's key store. */
class KeystoreSecrets(private val context: Context) : Secrets {
    private val main by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        Vault(
            (store.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256).build(),
                )
                generateKey()
            },
        )
    }

    private val links by lazy {
        val store = context.getSharedPreferences("vault", Context.MODE_PRIVATE)
        val master = store.getString("links", null)?.let(main::open)
            ?: ByteArray(LinkVault.SIZE).also { SecureRandom().nextBytes(it); store.edit().putString("links", main.seal(it)).commit() }
        LinkVault(master)
    }

    override fun seal(c: Credentials) = main.seal(Json.encodeToString(Credentials.serializer(), c).toByteArray())
    override fun open(s: String) = main.open(s)?.let { Json.decodeFromString(Credentials.serializer(), String(it)) } ?: Credentials()
    override fun hide(text: String) = links.hide(text)
    override fun show(text: String) = links.show(text)
    override fun id(text: String) = links.id(text)

    private companion object { const val ALIAS = "stream" }
}
