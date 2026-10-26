package com.aegis.chat.net

import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Pure-JVM tests for the streaming `/uploads` body: the JSON envelope must be
 * valid, the base64 payload must round-trip exactly and the progress callback
 * must be the real monotonic 0..1 write fraction (no timer, no fake steps).
 */
class UploadProgressTest {

    private fun envelope(
        filename: String,
        mime: String,
        data: ByteArray,
        progress: MutableList<Float>? = null,
    ): Pair<ProgressUploadBody, String> {
        val body = ProgressUploadBody(filename, mime, data) { fraction -> progress?.add(fraction) }
        val buffer = Buffer()
        body.writeTo(buffer)
        return body to buffer.readUtf8()
    }

    @Test
    fun bodyWritesValidJsonEnvelopeAndBase64Payload() {
        val data = ByteArray(200_000) { index -> (index * 31 + 7).toByte() }
        val progress = mutableListOf<Float>()
        val (body, text) = envelope("照片 文件.bin", "application/octet-stream", data, progress)

        assertTrue("must be a JSON object", text.startsWith("{"))
        assertTrue("must close the JSON object", text.endsWith("\"}"))
        assertEquals(
            "contentLength must match the bytes actually written",
            body.contentLength(),
            text.toByteArray(Charsets.UTF_8).size.toLong(),
        )

        val marker = "\"data\":\""
        val dataStart = text.indexOf(marker) + marker.length
        val base64 = text.substring(dataStart, text.length - 2)
        assertArrayEquals("base64 payload must decode to the original bytes", data, Base64.getDecoder().decode(base64))

        assertTrue("progress must be reported", progress.size > 1)
        assertEquals(0f, progress.first(), 0f)
        assertEquals(1f, progress.last(), 0f)
        progress.zipWithNext().forEach { (before, after) ->
            assertTrue("progress must not go backwards ($before -> $after)", after >= before)
        }
        assertTrue("progress must stay within 0..1", progress.all { it in 0f..1f })
    }

    @Test
    fun bodyEscapesJsonStringsInFilenameAndMime() {
        val data = byteArrayOf(1, 2, 3, 4, 5)
        val (_, text) = envelope("a\"b\\c\n.bin", "text/plain", data)

        assertTrue("quote must be escaped", text.contains("\\\""))
        assertTrue("backslash must be escaped", text.contains("\\\\"))
        assertTrue("newline must be escaped", text.contains("\\n"))
        // The data part still decodes to the original bytes.
        val marker = "\"data\":\""
        val dataStart = text.indexOf(marker) + marker.length
        val base64 = text.substring(dataStart, text.length - 2)
        assertArrayEquals(data, Base64.getDecoder().decode(base64))
    }

    @Test
    fun everyChunkBoundaryStaysValidBase64() {
        // Sizes around the 48 KiB chunk boundary and both base64 remainders.
        for (size in listOf(1, 2, 3, 48 * 1024, 48 * 1024 + 1, 48 * 1024 + 2, 100_000)) {
            val data = ByteArray(size) { (it % 251).toByte() }
            val (_, text) = envelope("f.bin", "application/octet-stream", data)
            val marker = "\"data\":\""
            val dataStart = text.indexOf(marker) + marker.length
            val base64 = text.substring(dataStart, text.length - 2)
            assertArrayEquals("size=$size must round-trip", data, Base64.getDecoder().decode(base64))
        }
    }

    @Test
    fun emptyPayloadProducesEmptyDataAndCompletesProgress() {
        val progress = mutableListOf<Float>()
        val (body, text) = envelope("empty.bin", "application/octet-stream", ByteArray(0), progress)

        assertTrue(text.endsWith("\"data\":\"\"}"))
        assertEquals(body.contentLength(), text.toByteArray(Charsets.UTF_8).size.toLong())
        assertEquals(listOf(0f, 1f), progress)
        assertTrue(body.contentType().toString().startsWith("application/json"))
        assertFalse(progress.any { it < 0f || it > 1f })
    }
}
