package com.aegis.chat.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.net.AttachmentEnc
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Offline cache round-trip for encrypted attachments and voice duration: after
 * restarting the app the bubble must still know how to decrypt the blob and how
 * long the voice message is.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ChatCacheAttachmentTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun room() = RoomDto(
        id = "r_1",
        name = "综合",
        kind = "group",
        members = listOf(RoomMember("u_1", "我"), RoomMember("u_2", "小林")),
        createdAt = "2026-10-25T12:00:00.000Z",
    )

    private fun cachedVoice(durationMs: Long): CachedMessage {
        val meta = AttachmentEnc(
            version = 1,
            alg = "AES-256-GCM",
            epoch = 4,
            name = "voice-1.m4a",
            size = 4321,
            mime = "audio/mp4",
            durationMs = durationMs,
        )
        return CachedMessage(
            id = "m_voice",
            roomId = "r_1",
            seq = 7,
            senderId = "u_2",
            senderName = "小林",
            text = "",
            replyToId = null,
            replyToSender = null,
            replyToText = null,
            forwardedFrom = null,
            pinned = false,
            edited = false,
            createdAt = "2026-10-25T12:00:07.000Z",
            createdAtMillis = ReadTracker.epochMillis("2026-10-25T12:00:07.000Z"),
            clientMsgId = "cmid-1",
            kind = "voice",
            attachmentId = "up_voice",
            encrypted = true,
            notEncrypted = false,
            decryptFailed = false,
            status = MessageStatus.Sent,
            fileName = "voice-1.m4a",
            fileMime = "audio/mp4",
            fileSize = 4321,
            attachmentEnc = meta,
            durationMs = durationMs,
        )
    }

    @Test
    fun voiceAttachmentAndDurationSurviveAReload() {
        val cache = ChatCache(context, "s_1", "u_1")
        cache.clear()
        cache.saveRooms(listOf(room()))
        cache.saveMessage(cachedVoice(9_500))
        cache.close()

        // A brand-new instance (cold start) must read everything back.
        val reopened = ChatCache(context, "s_1", "u_1")
        val loaded = reopened.loadMessages("r_1").single()
        assertEquals("voice", loaded.kind)
        assertEquals("up_voice", loaded.attachmentId)
        assertEquals(9_500L, loaded.durationMs)
        assertEquals("voice-1.m4a", loaded.fileName)
        assertEquals("audio/mp4", loaded.fileMime)
        val meta = loaded.attachmentEnc
        assertNotNull("decryption metadata must be cached", meta)
        assertEquals(4, meta!!.epoch)
        assertEquals(9_500L, meta.durationMs)
        assertTrue(loaded.encrypted)
        reopened.close()
    }

    @Test
    fun cachedE2eeImageKeepsItsEpochMetadata() {
        val cache = ChatCache(context, "s_1", "u_1")
        cache.clear()
        cache.saveRooms(listOf(room()))
        val meta = AttachmentEnc(1, "AES-256-GCM", 3, "photo.jpg", 2_048, "image/jpeg")
        cache.saveMessage(
            cachedVoice(0).copy(
                id = "m_image",
                seq = 8,
                kind = "image",
                attachmentId = "up_image",
                attachmentEnc = meta,
                fileName = "photo.jpg",
                fileMime = "image/jpeg",
                fileSize = 2_048,
            ),
        )
        val loaded = cache.loadMessages("r_1").single()
        assertEquals("image", loaded.kind)
        assertEquals(3, loaded.attachmentEnc?.epoch)
        assertEquals(2_048L, loaded.attachmentEnc?.size)
        cache.close()
    }
}
