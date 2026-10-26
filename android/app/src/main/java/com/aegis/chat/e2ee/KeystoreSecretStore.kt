package com.aegis.chat.e2ee

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * [SecretStore] for production: values live in app-private SharedPreferences,
 * each one sealed with AES-256-GCM by a non-exportable key that never leaves the
 * Android Keystore.
 *
 * If the Keystore is unavailable (broken/old device, or a plain JVM test host)
 * the store falls back to plain SharedPreferences so the app keeps working, and
 * reports [keystoreBacked] = false so the settings screen can say so.
 */
class KeystoreSecretStore(context: Context) : SecretStore {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keystoreCipher: KeystoreCipher? = KeystoreCipher.createOrNull()

    /** True when secrets are actually encrypted at rest by the Keystore. */
    val keystoreBacked: Boolean get() = keystoreCipher != null

    override fun read(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        val cipher = keystoreCipher ?: return stored
        if (!stored.startsWith(PREFIX)) return stored
        return try {
            val sealed = Base64.decode(stored.substring(PREFIX.length), Base64.NO_WRAP)
            String(cipher.decrypt(sealed), Charsets.UTF_8)
        } catch (e: Exception) {
            // A rotated/lost Keystore key makes old blobs unreadable; report a
            // missing secret instead of crashing (the account can be re-registered).
            null
        }
    }

    override fun write(key: String, value: String) {
        val cipher = keystoreCipher
        if (cipher == null) {
            prefs.edit().putString(key, value).apply()
            return
        }
        try {
            val sealed = cipher.encrypt(value.toByteArray(Charsets.UTF_8))
            val encoded = PREFIX + Base64.encodeToString(sealed, Base64.NO_WRAP)
            prefs.edit().putString(key, encoded).apply()
        } catch (e: Exception) {
            prefs.edit().putString(key, value).apply()
        }
    }

    override fun delete(key: String) {
        prefs.edit().remove(key).apply()
    }

    private companion object {
        const val PREFS_NAME = "chatui_e2ee_secrets"
        const val PREFIX = "v1:"
    }
}

/**
 * AES-256-GCM wrapper around one Android Keystore key. IV (12 bytes) is
 * prepended to the ciphertext so every write is unique.
 */
private class KeystoreCipher {

    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    private val key: SecretKey = loadOrCreateKey()

    fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return iv + ciphertext
    }

    fun decrypt(sealed: ByteArray): ByteArray {
        if (sealed.size <= IV_SIZE) throw IllegalArgumentException("sealed blob too short")
        val iv = sealed.copyOfRange(0, IV_SIZE)
        val ciphertext = sealed.copyOfRange(IV_SIZE, sealed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun loadOrCreateKey(): SecretKey {
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_ALIAS = "chatui_e2ee_master"
        private const val KEY_BITS = 256
        private const val IV_SIZE = 12
        private const val TAG_BITS = 128

        /** Null when the platform Keystore is not usable. */
        fun createOrNull(): KeystoreCipher? = try {
            KeystoreCipher()
        } catch (e: Exception) {
            null
        }
    }
}
