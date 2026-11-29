// ── SHARED (phase 1) ─────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/crypto/CryptoCodec.kt.
// That copy is still the one Android compiles until `shared/` is added to
// android/app/build.gradle.kts (phase 2); delete it then. See shared/README.md.
//
// Changed for commonMain:
//   - CryptoEngine.VERSION / ALG_* -> CryptoWire.* (the Tink engine stays per-platform)
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.crypto

/**
 * One encrypted message payload as it travels over the wire and is stored by
 * the server: `{v, alg, epoch, ct}`.
 *
 * - [version] — wire format version, currently [CryptoWire.VERSION].
 * - [alg] — cipher algorithm tag, currently [CryptoWire.ALG_AES256_GCM].
 * - [epoch] — room-key epoch the ciphertext was sealed with; lets receivers
 *   pick the right historical key.
 * - [ciphertextBase64] — standard base64 of the AES-GCM output.
 *
 * The first three fields are authenticated as AEAD associated data (see
 * [CryptoCodec.associatedData]), so a server cannot relabel a message's epoch
 * or algorithm without breaking decryption.
 */
data class EncryptedPayload(
    val version: Int,
    val alg: String,
    val epoch: Int,
    val ciphertextBase64: String,
) {
    /** Serializes this payload to its JSON-shaped wire form. */
    fun encode(): String = CryptoCodec.encode(this)
}

/**
 * Encoder/decoder for the `{v,alg,epoch,ct}` payload.
 *
 * A tiny hand-written parser is used instead of `org.json`: the latter is
 * stubbed out in plain-JVM unit tests, and avoiding it keeps this package
 * testable without Robolectric. The format is intentionally strict — anything
 * that is not exactly the documented shape is rejected as
 * [MalformedPayloadException], because lenient parsing of attacker-controlled
 * metadata is exactly where downgrade bugs hide.
 */
object CryptoCodec {

    private const val VERSION_FIELD = "v"
    private const val ALG_FIELD = "alg"
    private const val EPOCH_FIELD = "epoch"
    private const val CIPHERTEXT_FIELD = "ct"

    private val ALG_PATTERN = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val BASE64_PATTERN = Regex("^[A-Za-z0-9+/]*={0,2}$")

    /** Upper bound on a payload string; guards the parser against garbage input. */
    private const val MAX_PAYLOAD_CHARS = 4 * 1024 * 1024

    /** Serializes [payload] into `{"v":1,"alg":"...","epoch":N,"ct":"..."}`. */
    fun encode(payload: EncryptedPayload): String {
        if (payload.version < 1) throw CryptoException("invalid payload version ${payload.version}")
        if (!ALG_PATTERN.matches(payload.alg)) throw CryptoException("invalid payload algorithm tag")
        if (payload.epoch < 0) throw CryptoException("invalid payload epoch ${payload.epoch}")
        validateBase64(payload.ciphertextBase64)
        // Field order is fixed so payloads are byte-for-byte reproducible and
        // easy to eyeball in logs/tests.
        return buildString(payload.ciphertextBase64.length + 64) {
            append('{')
            append('"').append(VERSION_FIELD).append("\":").append(payload.version).append(',')
            append('"').append(ALG_FIELD).append("\":\"").append(payload.alg).append("\",")
            append('"').append(EPOCH_FIELD).append("\":").append(payload.epoch).append(',')
            append('"').append(CIPHERTEXT_FIELD).append("\":\"").append(payload.ciphertextBase64).append('"')
            append('}')
        }
    }

    /** Convenience overload that builds and encodes a payload in one call. */
    fun encode(version: Int, alg: String, epoch: Int, ciphertextBase64: String): String =
        encode(EncryptedPayload(version, alg, epoch, ciphertextBase64))

    /**
     * Parses the wire form produced by [encode].
     *
     * @throws MalformedPayloadException when the text is not a payload, misses
     *   a field, has a duplicate field, a non-integer epoch or a non-base64
     *   ciphertext, or carries an unsupported version.
     */
    fun decode(text: String): EncryptedPayload {
        if (text.length > MAX_PAYLOAD_CHARS) {
            throw MalformedPayloadException("payload is too large (${text.length} chars)")
        }
        val trimmed = text.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            throw MalformedPayloadException("payload is not a JSON object")
        }
        val fields = parseFields(trimmed.substring(1, trimmed.length - 1))
        val version = intField(fields, VERSION_FIELD)
        if (version < 1 || version > CryptoWire.VERSION) {
            throw MalformedPayloadException("unsupported payload version $version")
        }
        val alg = fields[ALG_FIELD] ?: throw MalformedPayloadException("payload is missing '$ALG_FIELD'")
        if (!ALG_PATTERN.matches(alg)) throw MalformedPayloadException("payload has an invalid algorithm tag")
        val epoch = intField(fields, EPOCH_FIELD)
        if (epoch < 0) throw MalformedPayloadException("payload has an invalid epoch $epoch")
        val ciphertext = fields[CIPHERTEXT_FIELD]
            ?: throw MalformedPayloadException("payload is missing '$CIPHERTEXT_FIELD'")
        if (!BASE64_PATTERN.matches(ciphertext) || ciphertext.length % 4 != 0) {
            throw MalformedPayloadException("payload ciphertext is not base64")
        }
        return EncryptedPayload(version, alg, epoch, ciphertext)
    }

    /**
     * AEAD associated data for [payload]: binds version, algorithm and epoch to
     * the ciphertext. [RoomKey] re-derives exactly this value when decrypting.
     */
    fun associatedData(payload: EncryptedPayload): ByteArray =
        associatedData(payload.version, payload.alg, payload.epoch)

    /** AEAD associated data builder for raw field values. */
    fun associatedData(version: Int, alg: String, epoch: Int): ByteArray =
        "chatui-e2ee-v1|v=$version|alg=$alg|epoch=$epoch".toByteArray(Charsets.UTF_8)

    // -- strict mini parser ---------------------------------------------------

    private fun parseFields(inner: String): Map<String, String> {
        if (inner.contains('\\')) throw MalformedPayloadException("escaped strings are not supported")
        val fields = LinkedHashMap<String, String>()
        var index = 0
        fun skipWhitespace() {
            while (index < inner.length && inner[index].isWhitespace()) index++
        }
        while (true) {
            skipWhitespace()
            if (index >= inner.length) break
            if (inner[index] != '"') throw MalformedPayloadException("payload keys must be quoted")
            val keyEnd = inner.indexOf('"', index + 1)
            if (keyEnd < 0) throw MalformedPayloadException("unterminated payload key")
            val key = inner.substring(index + 1, keyEnd)
            index = keyEnd + 1
            skipWhitespace()
            if (index >= inner.length || inner[index] != ':') {
                throw MalformedPayloadException("payload key '$key' has no value")
            }
            index++
            skipWhitespace()
            if (index >= inner.length) throw MalformedPayloadException("payload key '$key' has no value")
            val value: String
            if (inner[index] == '"') {
                val valueEnd = inner.indexOf('"', index + 1)
                if (valueEnd < 0) throw MalformedPayloadException("unterminated payload value for '$key'")
                value = inner.substring(index + 1, valueEnd)
                index = valueEnd + 1
            } else {
                val valueStart = index
                while (index < inner.length && inner[index] != ',') index++
                value = inner.substring(valueStart, index).trim()
            }
            if (fields.put(key, value) != null) throw MalformedPayloadException("duplicate payload field '$key'")
            skipWhitespace()
            if (index >= inner.length) break
            if (inner[index] != ',') throw MalformedPayloadException("payload fields must be comma separated")
            index++
        }
        return fields
    }

    private fun intField(fields: Map<String, String>, name: String): Int {
        val raw = fields[name] ?: throw MalformedPayloadException("payload is missing '$name'")
        return raw.toIntOrNull() ?: throw MalformedPayloadException("payload field '$name' is not an integer")
    }

    private fun validateBase64(text: String) {
        if (!BASE64_PATTERN.matches(text) || text.length % 4 != 0) {
            throw CryptoException("ciphertext is not base64")
        }
    }
}
