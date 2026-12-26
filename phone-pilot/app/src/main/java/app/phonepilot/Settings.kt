package app.phonepilot

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import app.phonepilot.claude.ClaudeModel
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Stored encrypted, with a key that never leaves the phone's secure hardware. */
    var apiKey: String?
        get() = prefs.getString("api_key", null)?.let(Vault::open)
        set(value) = prefs.edit { if (value == null) remove("api_key") else putString("api_key", Vault.close(value)) }

    var model: ClaudeModel
        get() = ClaudeModel.fromId(prefs.getString("model", null))
        set(value) = prefs.edit { putString("model", value.id) }

    var askFirst: Boolean
        get() = prefs.getBoolean("ask_first", true)
        set(value) = prefs.edit { putBoolean("ask_first", value) }

    var stepsBeforeCheckIn: Int
        get() = prefs.getInt("steps", STEP_CHOICES[1])
        set(value) = prefs.edit { putInt("steps", value) }

    companion object {
        val STEP_CHOICES = listOf(30, 60, 150)
    }
}

/** Encrypts text with a key kept in Android's keystore. */
private object Vault {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "settings"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    fun close(text: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    /** Null when it can't be read, for example after the phone's lock data was reset. The user then enters it again. */
    fun open(sealed: String): String? = runCatching {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
    }.getOrNull()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }
}
