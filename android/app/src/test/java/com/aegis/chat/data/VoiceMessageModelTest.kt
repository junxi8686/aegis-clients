package com.aegis.chat.data

import com.aegis.chat.net.AttachmentEnc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice-message bubble model: kind, duration label and one-line summary. */
class VoiceMessageModelTest {

    private fun voice(durationMs: Long) = Message(
        id = "m_voice",
        text = "",
        time = "21:00",
        roomId = "r_1",
        kind = "voice",
        attachmentId = "up_1",
        fileMime = "audio/mp4",
        fileSize = 1234,
        durationMs = durationMs,
        attachmentEnc = AttachmentEnc(
            version = 1,
            alg = "AES-256-GCM",
            epoch = 1,
            name = "voice.m4a",
            size = 1234,
            mime = "audio/mp4",
            durationMs = durationMs,
        ),
    )

    @Test
    fun voiceAndOtherAttachmentsAreDistinguished() {
        assertTrue(voice(7_000).isVoice)
        assertFalse(voice(7_000).isImage)
        assertFalse(voice(7_000).isFile)
        val text = Message(id = "m_1", text = "hi", time = "21:00")
        assertFalse(text.isVoice)
    }

    @Test
    fun durationFallsBackToTheEncryptedMetadata() {
        val message = voice(0).copy(attachmentEnc = voice(9_000).attachmentEnc)
        assertEquals(9_000L, message.voiceDurationMs)
    }

    @Test
    fun durationLabelsAreMinuteSecond() {
        assertEquals("0:00", formatVoiceDuration(0))
        assertEquals("0:07", formatVoiceDuration(7_000))
        assertEquals("1:03", formatVoiceDuration(63_000))
        assertEquals("2:00", formatVoiceDuration(120_000))
    }

    @Test
    fun summaryMentionsVoiceAndLength() {
        assertTrue(voice(7_000).summary.startsWith("[语音]"))
        assertTrue(voice(7_000).summary.contains("0:07"))
    }
}
