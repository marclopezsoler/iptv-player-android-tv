package app.finestra.tv.catalog

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.finestra.tv.source.Credentials
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface Secrets {
    fun seal(c: Credentials): String
    fun open(s: String): Credentials
}

/** AES key that never leaves the device's key store. */
class KeystoreSecrets : Secrets {
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build(),
            )
            generateKey()
        }
    }

    override fun seal(c: Credentials): String {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key) }
        val body = cipher.doFinal(Json.encodeToString(Credentials.serializer(), c).toByteArray())
        return Base64.getEncoder().encodeToString(cipher.iv + body)
    }

    override fun open(s: String): Credentials {
        val all = Base64.getDecoder().decode(s)
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, all, 0, 12)) }
        return Json.decodeFromString(Credentials.serializer(), String(cipher.doFinal(all, 12, all.size - 12)))
    }

    private companion object { const val ALIAS = "finestra"; const val MODE = "AES/GCM/NoPadding" }
}
