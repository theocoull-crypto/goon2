package app.phonepilot

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    init {
        // Version 1 worked with a key for the Claude API. It isn't needed any more, so it shouldn't stay on the phone.
        if (prefs.contains("api_key")) prefs.edit { remove("api_key"); remove("model"); remove("steps") }
    }

    /** Opens the phone's address at ngrok. Like the key below, it is stored encrypted. */
    var ngrokToken: String?
        get() = prefs.getString("ngrok_token", null)?.let(Vault::open)
        set(value) = prefs.edit { if (value == null) remove("ngrok_token") else putString("ngrok_token", Vault.close(value)) }

    /** Claude has to send this along with everything it asks for. Made up on the phone, and only known to the user's connector. */
    val connectorKey: String
        get() = prefs.getString("connector_key", null)?.let(Vault::open) ?: newConnectorKey()

    /** Makes a new key. Whoever has the old one can't reach the phone any more. */
    fun newConnectorKey(): String {
        val random = SecureRandom()
        val key = List(KEY_GROUPS) { String(CharArray(4) { KEY_LETTERS[random.nextInt(KEY_LETTERS.length)] }) }.joinToString("-")
        prefs.edit { putString("connector_key", Vault.close(key)) }
        metClaude = false
        return key
    }

    /** The phone's public address, as ngrok last gave it. */
    var address: String?
        get() = prefs.getString("address", null)
        set(value) = prefs.edit { if (value == null) remove("address") else putString("address", value) }

    /** Whether Claude has ever got through with the current key. */
    var metClaude: Boolean
        get() = prefs.getBoolean("met_claude", false)
        set(value) = prefs.edit { putBoolean("met_claude", value) }

    /** The main switch: whether Claude can reach this phone at all. */
    var reachable: Boolean
        get() = prefs.getBoolean("reachable", true)
        set(value) = prefs.edit { putBoolean("reachable", value) }

    /** Ask when Claude wants to start using the phone. */
    var askToStart: Boolean
        get() = prefs.getBoolean("ask_to_start", true)
        set(value) = prefs.edit { putBoolean("ask_to_start", value) }

    /** Ask before steps that send, buy, delete and the like. */
    var askFirst: Boolean
        get() = prefs.getBoolean("ask_first", true)
        set(value) = prefs.edit { putBoolean("ask_first", value) }

    private companion object {
        /** Without the letters and digits that look alike, in case somebody types the key by hand. */
        const val KEY_LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"
        const val KEY_GROUPS = 6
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
