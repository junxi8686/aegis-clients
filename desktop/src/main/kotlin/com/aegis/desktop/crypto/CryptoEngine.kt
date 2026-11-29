package com.aegis.desktop.crypto

import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.hybrid.HybridConfig
import java.security.GeneralSecurityException

/**
 * One-time Tink bootstrap plus the algorithm identifiers used on the wire.
 *
 * Tink requires every primitive/key manager to be registered before keys are
 * generated or parsed. Registration is process-wide, idempotent and cheap after
 * the first call, so every public entry point calls [ensureRegistered] instead
 * of relying on application startup ordering. This is what keeps the whole
 * `crypto` package usable from plain JVM unit tests (no Application/Context).
 */
object CryptoEngine {

    /** Payload format version carried in every encrypted message. */
    const val VERSION: Int = 1

    /** Algorithm tag for sealed room messages: AES-256-GCM (via Tink AEAD). */
    const val ALG_AES256_GCM: String = "AES256_GCM"

    /**
     * Algorithm tag for the wrapped room-key envelope: HPKE with X25519 KEM,
     * HKDF-SHA256 KDF and AES-256-GCM content encryption.
     */
    const val ALG_HYBRID: String = "DHKEM_X25519_HKDF_SHA256_HKDF_SHA256_AES_256_GCM"

    @Volatile
    private var registered = false

    /** Registers the Tink AEAD and hybrid primitives exactly once. */
    fun ensureRegistered() {
        if (registered) return
        synchronized(this) {
            if (registered) return
            try {
                AeadConfig.register()
                HybridConfig.register()
            } catch (e: GeneralSecurityException) {
                throw CryptoException("failed to initialise the crypto engine", e)
            }
            registered = true
        }
    }
}
