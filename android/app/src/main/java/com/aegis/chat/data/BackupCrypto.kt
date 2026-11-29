package com.aegis.chat.data

import com.aegis.chat.crypto.Base64Codec
import com.aegis.chat.crypto.CryptoException
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based container for `.aegisbak` files (AES-256-GCM + PBKDF2).
 *
 * Layout (see /tmp/NOTES-client-export.md for the full spec):
 *
 * ```
 * AEGISBAK/1\n
 * kind=full|keys\n
 * alg=AES-256-GCM\n
 * kdf=PBKDF2-HMAC-SHA256\n
 * iter=<n>\n
 * salt=<base64, 16 bytes>\n
 * nonce=<base64, 12 bytes>\n
 * payload=<plaintext length>\n
 * rooms=<n>\n
 * messages=<n>\n
 * roomKeys=<n>\n
 * identity=0|1\n
 * createdAt=<epoch millis>\n
 * app=<app version>\n
 * checksum=sha256:<hex of the ciphertext>\n
 * \n
 * <ciphertext>
 * ```
 *
 * The header block *without* the `checksum=` line is the AEAD associated data,
 * so the KDF parameters, the kind tag and every count are authenticated: a
 * file whose header was edited no longer opens. The trailing `sha256:` value
 * covers the ciphertext only and is what lets the reader tell "wrong password"
 * (tag mismatch, checksum fine) apart from "damaged file" (checksum mismatch) —
 * a wrong password must never be reported as corruption, and a damaged file
 * must never be silently deleted.
 *
 * Why a hand-written PBKDF2 instead of `SecretKeyFactory("PBKDF2WithHmacSHA256")`:
 * that JCA algorithm only exists from Android 8 (API 26) while this app still
 * supports API 24, and a single code path keeps the JVM unit tests byte-identical
 * to what the phone computes. HMAC-SHA256 itself is available everywhere.
 *
 * No third-party crypto: `javax.crypto` only (the app already relies on Tink for
 * the E2EE layer, which is unrelated to this transport container).
 */
object BackupCrypto {

    /**
     * Copy for the messages below. `data/` has no CompositionLocal, so this resolves
     * the language in effect at the moment a message is built: every one of them is
     * produced inside the `throw` itself, never cached, so a language switch is picked
     * up by the next failure.
     */
    private val s: Strings get() = stringsNow()

    /** First line of every container; the suffix is the format version. */
    const val MAGIC = "AEGISBAK"

    /** Container version this build writes and the highest one it reads. */
    const val FORMAT_VERSION: Int = 1

    /** Only cipher we write; kept in the header so an upgrade is self-describing. */
    const val ALGORITHM = "AES-256-GCM"

    /** Only KDF we write. */
    const val KDF = "PBKDF2-HMAC-SHA256"

    /**
     * PBKDF2 iterations written into new files (stored per file, so raising this
     * later still lets old backups open). 200k on a mid-range phone costs
     * roughly a quarter of a second, once per export/import.
     */
    const val DEFAULT_ITERATIONS: Int = 200_000

    /** Refuse to derive a key from parameters outside this range (DoS guard). */
    const val MIN_ITERATIONS: Int = 10_000
    const val MAX_ITERATIONS: Int = 2_000_000

    const val SALT_BYTES = 16
    const val NONCE_BYTES = 12
    const val TAG_BITS = 128

    /** Minimum password length for a new archive (also enforced by the UI). */
    const val MIN_PASSWORD_LENGTH = 8

    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val MAC_ALGORITHM = "HmacSHA256"
    private const val KEY_BYTES = 32

    /** Upper bound for a header block; a real one is ~250 bytes. */
    private const val MAX_HEADER_BYTES = 8 * 1024

    // -- Public API -----------------------------------------------------------

    /** What the caller knows before the payload is sealed. */
    data class HeaderInput(
        val kind: BackupKind,
        val roomCount: Int,
        val messageCount: Int,
        val roomKeyCount: Int,
        val identityIncluded: Boolean,
        val createdAtMillis: Long,
        val appVersion: String,
        val iterations: Int = DEFAULT_ITERATIONS,
    )

    /** The readable part of a container (no password needed to look at it). */
    class Header(
        val formatVersion: Int,
        val kind: BackupKind,
        val algorithm: String,
        val kdf: String,
        val iterations: Int,
        val salt: ByteArray,
        val nonce: ByteArray,
        val payloadLength: Int,
        val roomCount: Int,
        val messageCount: Int,
        val roomKeyCount: Int,
        val identityIncluded: Boolean,
        val createdAtMillis: Long,
        val appVersion: String,
        val checksumHex: String,
    )

    /** A container that was successfully opened: header + decrypted payload. */
    class Opened(val header: Header, val payload: ByteArray)

    /**
     * Seals [payload] with a key derived from [password].
     *
     * @throws BackupFormatException when the password is too short or the
     *   platform lacks the primitives (nothing is written in that case).
     */
    fun seal(
        payload: ByteArray,
        password: String,
        input: HeaderInput,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        checkPassword(password)
        requireLength(input.iterations)

        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val core = buildCore(input, salt, nonce, payload.size)
        val associatedData = core.toByteArray(Charsets.UTF_8)
        val ciphertext = try {
            val keyBytes = pbkdf2Sha256(
                password.toByteArray(Charsets.UTF_8),
                salt,
                input.iterations,
                KEY_BYTES,
            )
            try {
                val cipher = Cipher.getInstance(TRANSFORM)
                cipher.init(
                    Cipher.ENCRYPT_MODE,
                    SecretKeySpec(keyBytes, "AES"),
                    GCMParameterSpec(TAG_BITS, nonce),
                )
                cipher.updateAAD(associatedData)
                cipher.doFinal(payload)
            } finally {
                keyBytes.fill(0)
            }
        } catch (e: GeneralSecurityException) {
            throw BackupFormatException(s.backupErrInitCipher(e.message ?: s.commonUnknownError), e)
        }

        val checksum = sha256Hex(ciphertext)
        return buildString(core.length + checksum.length + 32) {
            append(core)
            append("checksum=sha256:").append(checksum).append('\n')
            append('\n')
        }.toByteArray(Charsets.UTF_8) + ciphertext
    }

    /**
     * Reads the header of [file] without touching the payload. Used to show
     * "这是 2026-11-28 的密钥备份" before the user types the password.
     */
    fun inspect(file: ByteArray): Header = parseContainer(file).first

    /**
     * Verifies the checksum and decrypts the payload.
     *
     * @throws BackupFormatException when the container is malformed, truncated
     *   or has been modified (checksum / magic / version problems).
     * @throws BackupPasswordException when the ciphertext is intact but the
     *   password (or the authenticated header) does not open it. The file is
     *   only read here — callers keep it untouched.
     */
    fun open(file: ByteArray, password: String): Opened {
        val (header, associatedData, ciphertext) = parseContainer(file)
        if (ciphertext.isEmpty()) {
            throw BackupFormatException(s.backupErrNoPayloadData)
        }
        val keyBytes = try {
            pbkdf2Sha256(password.toByteArray(Charsets.UTF_8), header.salt, header.iterations, KEY_BYTES)
        } catch (e: GeneralSecurityException) {
            throw BackupFormatException(s.backupErrKdf(e.message ?: s.commonUnknownError), e)
        }
        val plaintext = try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(TAG_BITS, header.nonce),
            )
            cipher.updateAAD(associatedData)
            cipher.doFinal(ciphertext)
        } catch (e: GeneralSecurityException) {
            throw BackupPasswordException(s.backupErrHeaderTampered, e)
        } finally {
            keyBytes.fill(0)
        }
        return Opened(header, plaintext)
    }

    // -- Password policy / strength ------------------------------------------

    /** Returns a user-facing problem, or null when [password] is acceptable. */
    fun passwordProblem(password: String): String? = when {
        password.isEmpty() -> s.backupPasswordEmpty
        password.length < MIN_PASSWORD_LENGTH -> s.backupPasswordTooShort(MIN_PASSWORD_LENGTH)
        password.isBlank() -> s.backupPasswordOnlySpaces
        else -> null
    }

    /** Throws when [password] may not be used for a new archive. */
    fun checkPassword(password: String) {
        passwordProblem(password)?.let { throw BackupFormatException(it) }
    }

    /** Coarse strength meter for the "口令强度" hint under the field. */
    fun strengthOf(password: String): PasswordStrength {
        if (passwordProblem(password) != null) return PasswordStrength.TooShort
        val classes = listOf(
            password.any { it.isLowerCase() },
            password.any { it.isUpperCase() },
            password.any { it.isDigit() },
            password.any { !it.isLetterOrDigit() },
        ).count { it }
        var score = classes
        if (password.length >= 12) score += 1
        if (password.length >= 16) score += 1
        // "aaaaaaaaaaaa" is long but trivially guessable.
        if (password.toSet().size <= 3) score -= 1
        return when {
            score <= 2 -> PasswordStrength.Weak
            score == 3 -> PasswordStrength.Fair
            else -> PasswordStrength.Strong
        }
    }

    // -- Internals ------------------------------------------------------------

    private fun buildCore(
        input: HeaderInput,
        salt: ByteArray,
        nonce: ByteArray,
        payloadLength: Int,
    ): String = buildString(256) {
        append(MAGIC).append('/').append(FORMAT_VERSION).append('\n')
        append("kind=").append(input.kind.tag).append('\n')
        append("alg=").append(ALGORITHM).append('\n')
        append("kdf=").append(KDF).append('\n')
        append("iter=").append(input.iterations).append('\n')
        append("salt=").append(Base64Codec.encode(salt)).append('\n')
        append("nonce=").append(Base64Codec.encode(nonce)).append('\n')
        append("payload=").append(payloadLength).append('\n')
        append("rooms=").append(input.roomCount).append('\n')
        append("messages=").append(input.messageCount).append('\n')
        append("roomKeys=").append(input.roomKeyCount).append('\n')
        append("identity=").append(if (input.identityIncluded) 1 else 0).append('\n')
        append("createdAt=").append(input.createdAtMillis).append('\n')
        append("app=").append(sanitize(input.appVersion)).append('\n')
    }

    private fun sanitize(value: String): String =
        value.replace('\n', ' ').replace('\r', ' ').trim().ifEmpty { "unknown" }

    /**
     * Splits a container into header, associated data and ciphertext, verifying
     * everything that can be verified without the password.
     */
    private fun parseContainer(file: ByteArray): Triple<Header, ByteArray, ByteArray> {
        if (file.size < 16) throw BackupFormatException(s.backupFormatTooShort)
        var separator = -1
        var index = 0
        while (index + 1 < file.size) {
            if (file[index] == '\n'.code.toByte() && file[index + 1] == '\n'.code.toByte()) {
                separator = index
                break
            }
            index++
            if (index > MAX_HEADER_BYTES) break
        }
        if (separator <= 0) {
            throw BackupFormatException(s.backupFormatNoSeparator)
        }
        val headerText = String(file, 0, separator, Charsets.UTF_8)
        val lastNewline = headerText.lastIndexOf('\n')
        if (lastNewline < 0) {
            throw BackupFormatException(s.backupFormatHeaderIncomplete)
        }
        // The checksum line is not part of the authenticated header: it covers
        // the ciphertext, which only exists after sealing.
        val core = headerText.substring(0, lastNewline + 1)
        val checksumLine = headerText.substring(lastNewline + 1)
        val ciphertext = file.copyOfRange(separator + 2, file.size)

        val lines = core.split('\n').filter { it.isNotEmpty() }
        if (lines.isEmpty()) throw BackupFormatException(s.backupFormatHeaderEmpty)
        val magicLine = lines.first()
        if (!magicLine.startsWith("$MAGIC/")) {
            throw BackupFormatException(s.backupFormatNotAegisbak)
        }
        val version = magicLine.removePrefix("$MAGIC/").toIntOrNull()
            ?: throw BackupFormatException(s.backupFormatVersionUnreadable)
        if (version < 1) throw BackupFormatException(s.backupFormatVersionInvalid)
        if (version > FORMAT_VERSION) {
            throw BackupFormatException(s.backupFormatNewerApp(version))
        }

        val fields = LinkedHashMap<String, String>()
        lines.drop(1).forEach { line ->
            val split = line.indexOf('=')
            if (split <= 0) throw BackupFormatException(s.backupFormatUnknownLine(line))
            val key = line.substring(0, split)
            val value = line.substring(split + 1)
            if (fields.put(key, value) != null) throw BackupFormatException(s.backupFormatDuplicateField(key))
        }

        val kind = BackupKind.fromTag(fields.required("kind"))
        val algorithm = fields.required("alg")
        if (algorithm != ALGORITHM) throw BackupFormatException(s.backupFormatUnsupportedAlgorithm(algorithm))
        val kdf = fields.required("kdf")
        if (kdf != KDF) throw BackupFormatException(s.backupFormatUnsupportedKdf(kdf))
        val iterations = fields.required("iter").toIntOrNull()
            ?: throw BackupFormatException(s.backupFormatIterationsInvalid)
        requireLength(iterations)
        val salt = decodeB64(fields.required("salt"), "salt")
        if (salt.size != SALT_BYTES) throw BackupFormatException(s.backupFormatSaltInvalid)
        val nonce = decodeB64(fields.required("nonce"), "nonce")
        if (nonce.size != NONCE_BYTES) throw BackupFormatException(s.backupFormatNonceInvalid)
        val payloadLength = fields.required("payload").toIntOrNull()
            ?: throw BackupFormatException(s.backupFormatPayloadLengthInvalid)
        if (payloadLength < 0) throw BackupFormatException(s.backupFormatPayloadLengthInvalid)
        if (ciphertext.size != payloadLength + TAG_BITS / 8) {
            throw BackupFormatException(
                s.backupFormatTruncated(payloadLength, ciphertext.size),
            )
        }
        val expected = fields.requiredInteger("rooms")
        val messages = fields.requiredInteger("messages")
        val roomKeys = fields.requiredInteger("roomKeys")
        val identity = fields.required("identity") == "1"
        val createdAt = fields.required("createdAt").toLongOrNull()
            ?: throw BackupFormatException(s.backupFormatCreatedAtInvalid)
        val appVersion = fields.required("app")

        val checksum = checksumLine.removePrefix("checksum=sha256:")
        if (!checksumLine.startsWith("checksum=sha256:") || checksum.length != 64) {
            throw BackupFormatException(s.backupFormatChecksumMissing)
        }
        if (!checksum.equals(sha256Hex(ciphertext), ignoreCase = true)) {
            throw BackupFormatException(s.backupFormatChecksumMismatch)
        }

        val header = Header(
            formatVersion = version,
            kind = kind,
            algorithm = algorithm,
            kdf = kdf,
            iterations = iterations,
            salt = salt,
            nonce = nonce,
            payloadLength = payloadLength,
            roomCount = expected,
            messageCount = messages,
            roomKeyCount = roomKeys,
            identityIncluded = identity,
            createdAtMillis = createdAt,
            appVersion = appVersion,
            checksumHex = checksum,
        )
        return Triple(header, core.toByteArray(Charsets.UTF_8), ciphertext)
    }

    private fun Map<String, String>.required(name: String): String =
        this[name] ?: throw BackupFormatException(s.backupFormatMissingField(name))

    private fun Map<String, String>.requiredInteger(name: String): Int =
        required(name).toIntOrNull()?.takeIf { it >= 0 }
            ?: throw BackupFormatException(s.backupFormatInvalidField(name))

    private fun decodeB64(text: String, name: String): ByteArray = try {
        Base64Codec.decode(text)
    } catch (e: CryptoException) {
        throw BackupFormatException(s.backupFormatBadBase64(name), e)
    }

    private fun requireLength(iterations: Int) {
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw BackupFormatException(s.backupFormatIterationsOutOfRange(iterations))
        }
    }

    /**
     * PBKDF2-HMAC-SHA256 (RFC 8018 §5.2), 32-byte output.
     *
     * `Mac.doFinal` re-arms the instance with the same key, so one Mac per
     * derivation is enough; `Mac` is not thread-safe, hence the local instance.
     */
    internal fun pbkdf2Sha256(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        length: Int,
    ): ByteArray {
        require(iterations >= 1) { "iterations must be >= 1" }
        require(length >= 1) { "length must be >= 1" }
        val mac = Mac.getInstance(MAC_ALGORITHM)
        mac.init(SecretKeySpec(password, MAC_ALGORITHM))
        val blockSize = mac.macLength
        val blocks = (length + blockSize - 1) / blockSize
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
                for (i in accumulated.indices) {
                    accumulated[i] = (accumulated[i].toInt() xor u[i].toInt()).toByte()
                }
            }
            System.arraycopy(accumulated, 0, derived, (block - 1) * blockSize, blockSize)
            accumulated.fill(0)
            u.fill(0)
        }
        return if (derived.size == length) derived else derived.copyOf(length)
    }

    /** Lower-case hex SHA-256 of [bytes]. */
    internal fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = CharArray(digest.size * 2)
        val alphabet = "0123456789abcdef"
        digest.forEachIndexed { index, byte ->
            val value = byte.toInt() and 0xFF
            hex[index * 2] = alphabet[value ushr 4]
            hex[index * 2 + 1] = alphabet[value and 0x0F]
        }
        digest.fill(0)
        return String(hex)
    }
}

/** What an archive carries; also written into the header as `kind=`. */
enum class BackupKind(val tag: String) {
    /** Conversations + messages + keys. */
    Full("full"),

    /** Identity + room keys only (no message content). */
    Keys("keys"),
    ;

    /**
     * Display name only. [tag] is what the container header stores and what every
     * `.aegisbak` written so far carries, so it must never follow the language.
     */
    val label: String get() = when (this) {
        Full -> stringsNow().backupKindFull
        Keys -> stringsNow().backupKindKeys
    }

    companion object {
        fun fromTag(tag: String): BackupKind =
            entries.firstOrNull { it.tag == tag }
                ?: throw BackupFormatException(stringsNow().backupFormatUnknownKind(tag))
    }
}

/** Coarse password quality used by the hint under the password field. */
enum class PasswordStrength {
    TooShort,
    Weak,
    Fair,
    Strong,
    ;

    val label: String get() = when (this) {
        TooShort -> stringsNow().backupStrengthTooShortLabel
        Weak -> stringsNow().backupStrengthWeakLabel
        Fair -> stringsNow().backupStrengthFairLabel
        Strong -> stringsNow().backupStrengthStrongLabel
    }

    val hint: String get() = when (this) {
        TooShort -> stringsNow().backupStrengthTooShortHint
        Weak -> stringsNow().backupStrengthWeakHint
        Fair -> stringsNow().backupStrengthFairHint
        Strong -> stringsNow().backupStrengthStrongHint
    }
}

/* 三个异常类已迁到 shared/.../data/BackupExceptions.kt（同包），此处不再重复定义。 */
