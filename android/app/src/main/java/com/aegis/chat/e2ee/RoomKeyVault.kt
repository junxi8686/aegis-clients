package com.aegis.chat.e2ee

import com.aegis.chat.crypto.Base64Codec

/**
 * Serializes one room's `epoch -> room-key keyset` map for a [SecretStore].
 *
 * The server only hands out the *current* epoch's wrapped key, so historical
 * epochs must survive locally or old messages become unreadable after a key
 * rotation. A tiny deterministic text format is used instead of JSON so this
 * code stays pure JVM (no `org.json` in plain unit tests).
 *
 * Format: `1:<base64>;2:<base64>` (epochs ascending).
 */
internal object RoomKeyVault {

    fun encode(keys: Map<Int, ByteArray>): String =
        keys.entries
            .sortedBy { it.key }
            .joinToString(";") { (epoch, bytes) -> "$epoch:${Base64Codec.encode(bytes)}" }

    fun decode(text: String): Map<Int, ByteArray> {
        val result = LinkedHashMap<Int, ByteArray>()
        text.split(';').forEach { entry ->
            if (entry.isBlank()) return@forEach
            val separator = entry.indexOf(':')
            if (separator <= 0) return@forEach
            val epoch = entry.substring(0, separator).toIntOrNull() ?: return@forEach
            val bytes = runCatching { Base64Codec.decode(entry.substring(separator + 1)) }.getOrNull()
                ?: return@forEach
            result[epoch] = bytes
        }
        return result
    }
}
