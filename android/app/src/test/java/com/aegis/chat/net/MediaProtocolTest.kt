package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** JSON parsing of the 1.1 protocol additions (attachments, posts, devices, settings). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class MediaProtocolTest {

    @Test
    fun parsesImageMessageFields() {
        val message = MessageDto.fromJson(
            org.json.JSONObject(
                """
                {"id":"m_1","roomId":"r_1","seq":3,"senderId":"u_1","senderName":"Alice",
                 "text":"","kind":"image","attachmentId":"up_9","createdAt":"2026-10-25T12:00:00.000Z"}
                """.trimIndent(),
            ),
        )
        assertEquals("image", message.kind)
        assertEquals("up_9", message.attachmentId)
        assertTrue(message.isImage)
    }

    @Test
    fun plainTextMessageHasNoAttachment() {
        val message = MessageDto.fromJson(
            org.json.JSONObject(
                """{"id":"m_2","roomId":"r_1","seq":4,"senderId":"u_1","senderName":"Alice","text":"hi"}""",
            ),
        )
        assertNull(message.kind)
        assertNull(message.attachmentId)
        assertFalse(message.isImage)
    }

    @Test
    fun parsesPost() {
        val post = PostDto.fromJson(
            org.json.JSONObject(
                """
                {"id":"p_1","authorId":"u_1","authorName":"Alice","text":"hello",
                 "attachmentId":"up_2","createdAt":"2026-10-25T12:00:00.000Z","archived":true}
                """.trimIndent(),
            ),
        )
        assertEquals("p_1", post.id)
        assertEquals("u_1", post.authorId)
        assertEquals("Alice", post.authorName)
        assertEquals("up_2", post.attachmentId)
        assertTrue(post.archived)
    }

    @Test
    fun parsesDeviceAndFlagsCurrent() {
        val devices = listOf(
            DeviceDto.fromJson(
                org.json.JSONObject("""{"id":"d_1","name":"Pixel 8","lastSeen":"2026-10-25T12:00:00.000Z","current":true}"""),
            ),
            DeviceDto.fromJson(org.json.JSONObject("""{"id":"d_2","name":"PC"}""")),
        )
        assertTrue(devices[0].current)
        assertFalse(devices[1].current)
        assertEquals("d_2", devices[1].id)
        assertEquals("PC", devices[1].name)
    }

    @Test
    fun parsesUpload() {
        val upload = UploadDto.fromJson(
            org.json.JSONObject(
                """{"id":"up_1","url":"/api/v1/uploads/up_1","filename":"a.png","mime":"image/png","size":42}""",
            ),
        )
        assertEquals("up_1", upload.id)
        assertEquals("image/png", upload.mime)
        assertEquals(42L, upload.size)
    }

    @Test
    fun parsesAdminSettingsWithDefaults() {
        val settings = AdminSettings.fromJson(
            org.json.JSONObject(
                """{"name":"官方服务器","memberCap":12,"registration":"invite","inviteCode":"X7K","retentionDays":7}""",
            ),
        )
        assertEquals("官方服务器", settings.name)
        assertEquals(12, settings.memberCap)
        assertEquals("invite", settings.registration)
        assertEquals("X7K", settings.inviteCode)
        assertEquals(7, settings.retentionDays)

        val empty = AdminSettings.fromJson(org.json.JSONObject("{}"))
        assertEquals("open", empty.registration)
        assertEquals(0, empty.memberCap)
        assertEquals(0, empty.retentionDays)
    }
}
