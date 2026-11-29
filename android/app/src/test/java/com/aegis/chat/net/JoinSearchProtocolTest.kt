package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 1.8.0 join flow: name-search results can be joined by room id, and
 * admin/stats exposes the optional online/latency/storage fields (must tolerate
 * older backends that omit them).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class JoinSearchProtocolTest {

    @Test
    fun parsesRoomSearchResults() {
        val room = DtoJson.parseRoomSearch(
            JSONObject(
                """{"id":"r_1","name":"dev-team","kind":"group","memberCount":3,"joinApproval":true}""",
            ),
        )
        assertEquals("r_1", room.id)
        assertEquals("dev-team", room.name)
        assertEquals("group", room.kind)
        assertEquals(3, room.memberCount)
        assertTrue(room.joinApproval)
    }

    @Test
    fun joinByRoomIdResultParsesJoinedAndPending() {
        val joined = DtoJson.parseJoinResult(
            JSONObject(
                """{"status":"joined","room":{"id":"r_1","name":"dev-team","kind":"group","members":[]}}""",
            ),
        )
        assertTrue(joined.isJoined)
        assertEquals("r_1", joined.room?.id)

        val pending = DtoJson.parseJoinResult(
            JSONObject(
                """{"status":"pending","roomId":"r_1",
                   "room":{"id":"r_1","name":"dev-team","kind":"group","members":[]},
                   "request":{"id":"jr_1","roomId":"r_1","userId":"u_2","nickname":"阿白",
                              "roomName":"dev-team","status":"pending"}}""",
            ),
        )
        assertFalse(pending.isJoined)
        assertEquals("pending", pending.request?.status)
    }

    @Test
    fun adminStatsToleratesMissingNewFields() {
        val legacy = DtoJson.parseAdminStats(
            JSONObject(
                """{"cpuPercent":12.5,"memoryPercent":40.0,"uptimeSeconds":100,"users":2,
                   "rooms":1,"channels":1,"groups":0,"dms":0,"messages":5,
                   "storageBytes":1024,"retentionDays":30}""",
            ),
        )
        assertEquals(-1, legacy.onlineUsers)
        assertEquals(-1L, legacy.latencyMs)
        assertEquals(0L, legacy.storageTotalBytes)

        val modern = DtoJson.parseAdminStats(
            JSONObject(
                """{"cpuPercent":1.0,"memoryPercent":2.0,"uptimeSeconds":3,"users":4,
                   "rooms":5,"channels":6,"groups":7,"dms":8,"messages":9,
                   "storageBytes":10,"retentionDays":11,
                   "storageTotalBytes":1000,"onlineUsers":2,"latencyMs":37}""",
            ),
        )
        assertEquals(2, modern.onlineUsers)
        assertEquals(37L, modern.latencyMs)
        assertEquals(1000L, modern.storageTotalBytes)
    }

    @Test
    fun duplicateJoinErrorsShowTheBackendMessage() {
        assertEquals(
            "你已经是该房间成员",
            ApiException("ALREADY_MEMBER", "你已经是该房间成员", 409).userMessage(),
        )
        assertEquals(
            "已有待处理的申请",
            ApiException("REQUEST_PENDING", "已有待处理的申请", 409).userMessage(),
        )
    }
}
