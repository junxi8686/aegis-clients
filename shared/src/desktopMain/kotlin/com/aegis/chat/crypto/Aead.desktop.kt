// ── SHARED / desktopMain (S4 / 第二刀) ──────────────────────────────────
// `actual` for commonMain's `crypto/Aead.kt`, on the desktop JVM. Same JDK
// classes the Android target uses (`javax.crypto` is in both), so the body is
// byte-identical to `androidMain/.../Aead.android.kt` on purpose — the ONLY
// difference is this header. Keeping them identical is what makes a future
// `jvmCommonMain` merge a copy-paste, and what makes "phone decrypts desktop
// ciphertext" true by construction rather than by testing.
//
// The desktop *client* does not consume this module yet (it still compiles its
// own `com.aegis.desktop.crypto`); this actual exists so `shared` links on the
// `jvm("desktop")` target. See /tmp/NOTES-shared-s4-crypto.md §4.3.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.crypto

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

actual object Aead {

    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val KEY_ALGORITHM = "AES"
    private const val MAC_ALGORITHM = "HmacSHA256"
    private const val DIGEST_ALGORITHM = "SHA-256"

    /** Reused: `SecureRandom` is thread-safe, and re-seeding per call is waste. */
    private val random = SecureRandom()

    actual fun seal(key: ByteArray, plaintext: ByteArray, aad: ByteArray?): ByteArray {
        val nonce = randomBytes(AeadFormat.NONCE_BYTES)
        return nonce + sealWithNonce(key, nonce, plaintext, aad)
    }

    actual fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray?): ByteArray? {
        if (sealed.size < AeadFormat.NONCE_BYTES + AeadFormat.TAG_BYTES) return null
        val nonce = sealed.copyOfRange(0, AeadFormat.NONCE_BYTES)
        val ciphertext = sealed.copyOfRange(AeadFormat.NONCE_BYTES, sealed.size)
        return openWithNonce(key, nonce, ciphertext, aad)
    }

    actual fun sealWithNonce(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray?,
    ): ByteArray {
        requireKey(key)
        requireNonce(nonce)
        return cipher(Cipher.ENCRYPT_MODE, key, nonce, aad).doFinal(plaintext)
    }

    actual fun openWithNonce(
        key: ByteArray,
        nonce: ByteArray,
        ciphertext: ByteArray,
        aad: ByteArray?,
    ): ByteArray? {
        requireKey(key)
        requireNonce(nonce)
        return try {
            cipher(Cipher.DECRYPT_MODE, key, nonce, aad).doFinal(ciphertext)
        } catch (e: GeneralSecurityException) {
            // AEADBadTagException, or an IllegalBlockSize/InvalidKey from a
            // provider that defects on odd sizes: "this is not my ciphertext".
            null
        }
    }

    actual fun randomBytes(size: Int): ByteArray {
        require(size >= 0) { "size must be >= 0, got $size" }
        val bytes = ByteArray(size)
        random.nextBytes(bytes)
        return bytes
    }

    /**
     * PBKDF2-HMAC-SHA256 with **one** `Mac` instance.
     *
     * `Mac.doFinal` re-arms the instance with the same key, so one Mac covers
     * all `iterations` rounds of all blocks; `Mac` is not thread-safe, hence a
     * local instance per call. Byte-compatible with the loop the Android app has
     * shipped since 0.1 (`BackupCrypto.pbkdf2Sha256`) and with the desktop copy.
     */
    actual fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, len: Int): ByteArray {
        require(iterations >= 1) { "iterations must be >= 1" }
        require(len >= 1) { "length must be >= 1" }
        val mac = Mac.getInstance(MAC_ALGORITHM)
        mac.init(SecretKeySpec(password, MAC_ALGORITHM))
        val blockSize = mac.macLength
        val blocks = (len + blockSize - 1) / blockSize
        val derived = ByteArray(blocks * blockSize)
        val counter = ByteArray(4)
        for (block in 1..blocks) {
            counter[0] = (block ushr 24).toByte()
            counter[1] = (block ushr 16).toByte()
            counter[2] = (block ushr 8).toByte()
            counter[3] = block.toByte()
            mac.update(salt)
            mac.update(counter)
            var u = mac.doFinal()
            val accumulated = u.copyOf()
            for (round in 1 until iterations) {
                u = mac.doFinal(u)
                for (index in accumulated.indices) {
                    accumulated[index] = (accumulated[index].toInt() xor u[index].toInt()).toByte()
                }
            }
            System.arraycopy(accumulated, 0, derived, (block - 1) * blockSize, blockSize)
            accumulated.fill(0)
            u.fill(0)
        }
        return if (derived.size == len) derived else derived.copyOf(len)
    }

    actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(MAC_ALGORITHM)
        mac.init(SecretKeySpec(key, MAC_ALGORITHM))
        return mac.doFinal(data)
    }

    actual fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance(DIGEST_ALGORITHM).digest(data)

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray?): Cipher {
        val instance = Cipher.getInstance(TRANSFORM)
        instance.init(
            mode,
            SecretKeySpec(key, KEY_ALGORITHM),
            GCMParameterSpec(AeadFormat.TAG_BITS, nonce),
        )
        // A zero-length AAD and "no updateAAD call" are the same GCM input; the
        // guard only avoids provider-specific quirks on empty arrays.
        if (aad != null && aad.isNotEmpty()) instance.updateAAD(aad)
        return instance
    }

    private fun requireKey(key: ByteArray) {
        require(key.size == 16 || key.size == 24 || key.size == AeadFormat.KEY_BYTES) {
            "AES key must be 16, 24 or ${AeadFormat.KEY_BYTES} bytes, got ${key.size}"
        }
    }

    private fun requireNonce(nonce: ByteArray) {
        require(nonce.size == AeadFormat.NONCE_BYTES) {
            "GCM nonce must be ${AeadFormat.NONCE_BYTES} bytes, got ${nonce.size}"
        }
    }
}
