// ── SHARED (S4 / 第二刀) ─────────────────────────────────────────────────
// New platform seam. Before this file, AES-GCM / PBKDF2 / HMAC / SHA-256 were
// reached straight through `javax.crypto` from `data/BackupCrypto.kt` and
// `data/SearchIndex.kt`, i.e. the two clients would each have had to re-derive
// them. Tink is *not* involved and is not needed: this is plain JCE, so the
// seam costs one `expect` and two ~150-line `actual`s, not a Tink-in-common
// gymnastics exercise.
//
// The Tink half of `crypto/` (IdentityKeys / RoomKey / KeyExchange /
// EpochManager) is untouched by this file — see §3 of
// /tmp/NOTES-shared-s4-crypto.md.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.crypto

/**
 * Sizes of the AES-256-GCM primitives both hosts implement.
 *
 * Kept outside the `expect object` so the two `actual`s share one source of
 * truth instead of three copies of `12` / `128` / `32`. The values are on the
 * wire (`.aegisbak` headers store `nonce=` and `iter=`), so **never change
 * them**, add a version instead.
 */
object AeadFormat {

    /** AES-256 key size in bytes (32 = 256 bits). */
    const val KEY_BYTES: Int = 32

    /** GCM nonce ("IV") size in bytes: 96 bits is the GCM-recommended size. */
    const val NONCE_BYTES: Int = 12

    /** Authentication tag in bits (128 = the maximum for GCM). */
    const val TAG_BITS: Int = 128

    /** Authentication tag in bytes. */
    const val TAG_BYTES: Int = TAG_BITS / 8
}

/**
 * The symmetric primitives the shared layer needs, implemented with the platform
 * crypto provider (JCE on both hosts: `javax.crypto` is in the JVM *and* in
 * Android from API 1, so the two `actual`s are deliberately near-identical).
 *
 * Every method is static-ish, blocking and **thread-safe per call** (each call
 * creates its own `Cipher`/`Mac`; the only shared object is a `SecureRandom`,
 * which is itself thread-safe). Nothing here holds key material beyond the
 * duration of a call, and no method logs a key.
 *
 * Failure contract:
 *  - `open` / `openWithNonce` return **null** on any authentication failure
 *    (wrong key, tampered ciphertext, mismatched AAD). They never throw for
 *    "this ciphertext is not mine" — that is a normal event (a wrong password in
 *    the backup reader), and callers must be able to tell it apart from a
 *    programming error without catching exceptions.
 *  - a *structural* problem (a nonce of the wrong length, a key of the wrong
 *    length, an unavailable algorithm) is a programming error and throws.
 */
expect object Aead {

    /**
     * Seals [plaintext] and **prefixes the random nonce**:
     * `nonce (12) || ciphertext (n) || tag (16)`.
     *
     * This is the convenient shape for a self-contained blob (a search-index
     * row, a cache value). It is *not* the `.aegisbak` shape — that container
     * stores the nonce in its authenticated header, so it needs
     * [sealWithNonce].
     *
     * @param aad authenticated but not stored; null means "no associated data"
     *   (an empty array is equivalent).
     */
    fun seal(key: ByteArray, plaintext: ByteArray, aad: ByteArray?): ByteArray

    /**
     * Opens a blob produced by [seal]. Returns null when the tag does not verify
     * or [sealed] is shorter than nonce + tag.
     */
    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray?): ByteArray?

    /**
     * Seals [plaintext] with a **caller-supplied** [nonce] and returns the bare
     * ciphertext + tag (no prefix).
     *
     * The caller owns nonce uniqueness: re-using a (key, nonce) pair breaks GCM
     * catastrophically. The `.aegisbak` container draws a fresh random nonce per
     * file and stores it in the header, which is why it cannot use [seal].
     *
     * @throws IllegalArgumentException when [nonce] is not [AeadFormat.NONCE_BYTES]
     *   long or [key] is not a valid AES key size.
     */
    fun sealWithNonce(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray?,
    ): ByteArray

    /** Opens [ciphertext] (tag included) produced by [sealWithNonce]; null on failure. */
    fun openWithNonce(
        key: ByteArray,
        nonce: ByteArray,
        ciphertext: ByteArray,
        aad: ByteArray?,
    ): ByteArray?

    /** [size] bytes from a cryptographically strong RNG. */
    fun randomBytes(size: Int): ByteArray

    /**
     * PBKDF2-HMAC-SHA256 (RFC 8018 §5.2: `U1 = HMAC(P, S || INT32_BE(i))`,
     * `Un = HMAC(P, Un-1)`, `T = U1 xor … xor Uc`), [len] bytes of output.
     *
     * Both `actual`s use this hand-written HMAC loop rather than
     * `SecretKeyFactory("PBKDF2WithHmacSHA256")`: that JCA algorithm only exists
     * from **Android 8 (API 26)** while the app still supports API 24, and one
     * algorithm both hosts implement identically keeps phone, desktop and the JVM
     * unit tests byte-for-byte compatible (the `.aegisbak` header authenticates
     * the derived key's output, so a byte of drift is an unreadable backup).
     *
     * **Why it is not `for (…) Aead.hmacSha256(…)`:** PBKDF2 spends `iterations`
     * HMAC evaluations per block (200 000 for a new archive), and
     * [hmacSha256] has to create a fresh `Mac` per call — an instantiation cost
     * that turns a ~250 ms derivation into minutes. Each `actual` therefore keeps
     * **one** `Mac` instance and reuses it (`doFinal` re-arms the key), which is
     * what the Android original already did.
     *
     * @param iterations must be >= 1 (the caller enforces its own policy range,
     *   e.g. `BackupCrypto.MIN_ITERATIONS`).
     * @param len output length in bytes; a normal AES-256 key is [AeadFormat.KEY_BYTES].
     */
    fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, len: Int): ByteArray

    /** HMAC-SHA256 of [data] under [key] (32-byte tag). */
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray

    /** Plain SHA-256 of [data] (32 bytes). */
    fun sha256(data: ByteArray): ByteArray
}

/**
 * Comparison that does not leak *where* two byte arrays first differ, for
 * checking a MAC/checksum/tag that an attacker can influence.
 *
 * Implemented here instead of as an `actual` because it needs no platform API at
 * all — there is nothing to specialise, and a hand-written loop is exactly what
 * `MessageDigest.isEqual` does on the JVM (`SearchIndex` uses that today for its
 * file-header check; `BackupCrypto` compares a hex digest case-insensitively).
 *
 * Length is compared first and non-constant-time: the length of a SHA-256 digest
 * is public knowledge, so that is not a leak.
 */
fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
    if (a.size != b.size) return false
    var difference = 0
    for (index in a.indices) {
        difference = difference or (a[index].toInt() xor b[index].toInt())
    }
    return difference == 0
}
