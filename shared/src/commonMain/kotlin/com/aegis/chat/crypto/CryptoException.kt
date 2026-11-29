// ── SHARED (phase 1) ─────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/crypto/CryptoException.kt.
// That copy is still the one Android compiles until `shared/` is added to
// android/app/build.gradle.kts (phase 2); delete it then. See shared/README.md.
//
// Changed for commonMain:
//   - KDoc no longer links java.security.GeneralSecurityException
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.crypto

/**
 * Base type for every failure raised by the client-side E2EE core.
 *
 * All crypto helpers are written to never leak a raw Tink/JCE exception to the
 * caller: Tink throws checked `java.security.GeneralSecurityException`s whose
 * messages are developer-oriented ("decryption failed"), so they are re-wrapped
 * into the specific subclasses below. The UI only needs to catch
 * [CryptoException] and decide between "show a retry" and "this message is
 * corrupt".
 */
open class CryptoException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** The payload string does not follow the `{v,alg,epoch,ct}` wire format. */
class MalformedPayloadException(message: String, cause: Throwable? = null) : CryptoException(message, cause)

/**
 * No room key is known for the payload's epoch.
 *
 * This is expected right after joining a room (history contains messages from
 * older epochs): the caller should fetch the wrapped room key for [epoch] from
 * the server, import it and retry. It is *not* a corruption signal.
 */
class UnknownEpochException(val epoch: Int) : CryptoException("no room key for epoch $epoch")

/**
 * AEAD or HPKE decryption failed.
 *
 * Either the key is wrong (wrong epoch, wrong recipient), the associated data
 * does not match (message metadata was tampered with) or the ciphertext itself
 * was modified. Deliberately does not distinguish those cases further — that
 * would leak information to a network attacker.
 */
class DecryptionFailedException(message: String, cause: Throwable? = null) : CryptoException(message, cause)

/** A serialized key blob (identity keyset, room key, wrapped key) is not usable. */
class InvalidKeyException(message: String, cause: Throwable? = null) : CryptoException(message, cause)
