// ── SHARED (phase 1) ─────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/crypto/Base64Codec.kt.
// That copy is still the one Android compiles until `shared/` is added to
// android/app/build.gradle.kts (phase 2); delete it then. See shared/README.md.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.crypto

/**
 * Minimal, dependency-free standard base64 (RFC 4648, `+`/`/` alphabet, `=`
 * padding).
 *
 * Tink ships base64 helpers, but only under `subtle`/`internal` (an
 * implementation detail), and `java.util.Base64` is unavailable before Android
 * API 26 while this app still supports API 24. Keeping the codec here keeps the
 * crypto package pure JVM code and identical on every supported API level.
 */
object Base64Codec {

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /** Reverse lookup table; -1 marks a character outside the alphabet. */
    private val REVERSE = IntArray(128) { -1 }.also { table ->
        ALPHABET.forEachIndexed { index, char -> table[char.code] = index }
    }

    /** Encodes [bytes] to padded standard base64. */
    fun encode(bytes: ByteArray): String = encode(bytes, 0, bytes.size)

    /**
     * Encodes `bytes[offset until offset+length]` without copying the slice.
     * Used by the streaming upload body so a large attachment is never doubled
     * in memory just to base64 it.
     */
    fun encode(bytes: ByteArray, offset: Int, length: Int): String {
        if (length == 0) return ""
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size) {
            "invalid base64 slice $offset+$length of ${bytes.size}"
        }
        val out = StringBuilder((length + 2) / 3 * 4)
        var index = offset
        val end = offset + length
        while (index + 2 < end) {
            val b0 = bytes[index].toInt() and 0xFF
            val b1 = bytes[index + 1].toInt() and 0xFF
            val b2 = bytes[index + 2].toInt() and 0xFF
            out.append(ALPHABET[b0 shr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 shr 4)])
            out.append(ALPHABET[((b1 and 0x0F) shl 2) or (b2 shr 6)])
            out.append(ALPHABET[b2 and 0x3F])
            index += 3
        }
        when (end - index) {
            1 -> {
                val b0 = bytes[index].toInt() and 0xFF
                out.append(ALPHABET[b0 shr 2])
                out.append(ALPHABET[(b0 and 0x03) shl 4])
                out.append("==")
            }
            2 -> {
                val b0 = bytes[index].toInt() and 0xFF
                val b1 = bytes[index + 1].toInt() and 0xFF
                out.append(ALPHABET[b0 shr 2])
                out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 shr 4)])
                out.append(ALPHABET[(b1 and 0x0F) shl 2])
                out.append('=')
            }
        }
        return out.toString()
    }

    /**
     * Decodes padded standard base64.
     *
     * @throws MalformedPayloadException when [text] is not canonical base64.
     */
    fun decode(text: String): ByteArray {
        val value = text.trim()
        if (value.isEmpty()) return ByteArray(0)
        if (value.length % 4 != 0) throw MalformedPayloadException("invalid base64 length")
        var padding = 0
        while (padding < 2 && value[value.length - 1 - padding] == '=') padding++
        if (value.substring(0, value.length - padding).contains('=')) {
            throw MalformedPayloadException("invalid base64 padding")
        }
        val out = ByteArray(value.length / 4 * 3 - padding)
        var outIndex = 0
        var accumulator = 0
        var bits = 0
        for (index in value.indices) {
            val char = value[index]
            if (char == '=') continue // only legal in the trailing padding, checked above
            val digit = if (char.code < REVERSE.size) REVERSE[char.code] else -1
            if (digit < 0) throw MalformedPayloadException("invalid base64 character at index $index")
            accumulator = ((accumulator shl 6) or digit) and 0xFFFF
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[outIndex++] = ((accumulator shr bits) and 0xFF).toByte()
            }
        }
        // Leftover bits are zero padding bits; a non-zero value means corruption.
        if (bits > 0 && (accumulator and ((1 shl bits) - 1)) != 0) {
            throw MalformedPayloadException("invalid base64 trailing bits")
        }
        if (outIndex != out.size) throw MalformedPayloadException("invalid base64 length")
        return out
    }
}
