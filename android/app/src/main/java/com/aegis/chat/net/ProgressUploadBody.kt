package com.aegis.chat.net

import com.aegis.chat.crypto.Base64Codec
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

/**
 * Streaming body for `POST /uploads`.
 *
 * The backend contract is a JSON envelope `{filename,mime,data}` where `data` is
 * base64. Building that as one big `String` would double a 10 MB file in memory
 * (base64 + JSON copy) and would give no progress information. Instead this body
 * writes the envelope incrementally:
 *
 *  - the JSON prefix (already escaped) and the closing `"}`;
 *  - the base64 payload in 48 KiB chunks (a multiple of 3, so only the final
 *    chunk carries `=` padding and plain concatenation stays valid);
 *  - [onProgress] on the OkHttp write thread with the real fraction of plaintext
 *    bytes written (0f first, 1f after the last chunk).
 *
 * `contentLength` is exact, so OkHttp sends `Content-Length` (no chunked
 * transfer) and interceptors/proxies see a normal request.
 */
class ProgressUploadBody(
    filename: String,
    mime: String,
    private val data: ByteArray,
    private val onProgress: ((Float) -> Unit)? = null,
) : RequestBody() {

    private val prefix: ByteArray =
        ("{\"filename\":" + jsonQuote(filename) + ",\"mime\":" + jsonQuote(mime) + ",\"data\":\"")
            .toByteArray(Charsets.UTF_8)

    private val base64Length: Long = ((data.size + 2) / 3) * 4L

    override fun contentType(): MediaType = JSON_MEDIA

    override fun contentLength(): Long = prefix.size + base64Length + CLOSING.size

    override fun writeTo(sink: BufferedSink) {
        sink.write(prefix)
        onProgress?.invoke(0f)
        if (data.isEmpty()) {
            sink.write(CLOSING)
            onProgress?.invoke(1f)
            return
        }
        var offset = 0
        while (offset < data.size) {
            val count = minOf(CHUNK_BYTES, data.size - offset)
            // Chunks are multiples of 3 (except the last), so concatenating their
            // padded encodings yields one valid base64 payload.
            sink.writeUtf8(Base64Codec.encode(data, offset, count))
            offset += count
            onProgress?.invoke(offset.toFloat() / data.size.toFloat())
        }
        sink.write(CLOSING)
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val CLOSING = "\"}".toByteArray(Charsets.UTF_8)

        /** Multiple of 3 so every non-final chunk encodes without padding. */
        private const val CHUNK_BYTES = 48 * 1024

        /** Minimal JSON string escaping (keeps this body testable on the plain JVM). */
        internal fun jsonQuote(value: String): String {
            val out = StringBuilder(value.length + 2)
            out.append('"')
            value.forEach { char ->
                when (char) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    '\b' -> out.append("\\b")
                    '\u000C' -> out.append("\\f")
                    else -> if (char < ' ') {
                        out.append("\\u").append(String.format("%04x", char.code))
                    } else {
                        out.append(char)
                    }
                }
            }
            out.append('"')
            return out.toString()
        }
    }
}
