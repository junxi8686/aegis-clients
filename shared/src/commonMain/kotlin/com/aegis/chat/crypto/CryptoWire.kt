package com.aegis.chat.crypto

/**
 * Wire-format constants shared by every client.
 *
 * **Why this file exists.** They used to live on `CryptoEngine`, together with
 * the Tink bootstrap (`AeadConfig.register()` / `HybridConfig.register()`), and
 * Tink is JVM-only — so `CryptoEngine` cannot move to `commonMain` in one piece.
 * The constants, however, are needed by the pure wire codec ([CryptoCodec]),
 * which does move. Splitting them keeps the platform half free of wire knowledge
 * and the wire half free of Tink.
 *
 * Phase 3 keeps the API stable by aliasing:
 * `CryptoEngine.VERSION = CryptoWire.VERSION` (and the two `ALG_*` values), so no
 * call site changes when the engine is finally unified behind `expect/actual`.
 * Until then `CryptoEngine` stays where it is: `crypto/CryptoEngine.kt` in
 * `android/app/...` and `desktop/src/android-compat/kotlin/...`.
 *
 * These values are on the wire and in stored ciphertext — **never renumber or
 * rename them**, add a new constant instead.
 */
object CryptoWire {

    /** Payload format version carried in every encrypted message. */
    const val VERSION: Int = 1

    /** Algorithm tag for sealed room messages: AES-256-GCM (via Tink AEAD). */
    const val ALG_AES256_GCM: String = "AES256_GCM"

    /**
     * Algorithm tag for the wrapped room-key envelope: HPKE with X25519 KEM,
     * HKDF-SHA256 KDF and AES-256-GCM content encryption.
     */
    const val ALG_HYBRID: String = "DHKEM_X25519_HKDF_SHA256_HKDF_SHA256_AES_256_GCM"
}
