package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Client/server compatibility: /server/info apiVersion/minClientVersion/features. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class VersionCompatTest {

    @Test
    fun comparesDottedVersions() {
        assertEquals(0, VersionCompat.compare("1.8.0", "1.8"))
        assertTrue((VersionCompat.compare("0.1", "1.0") ?: 0) < 0)
        assertTrue((VersionCompat.compare("1.8.0", "1.7.1") ?: 0) > 0)
        assertNull(VersionCompat.compare("dev", "1.0"))
    }

    @Test
    fun clientTooOldWhenBelowServerMinimum() {
        assertTrue(VersionCompat.clientTooOld("0.1", "1.2"))
        assertFalse(VersionCompat.clientTooOld("1.3", "1.2"))
        assertFalse(VersionCompat.clientTooOld("0.1", null))
        assertTrue(VersionCompat.warning("0.1", "1.8", "1.2")!!.contains("请升级 App"))
    }

    @Test
    fun serverTooOldGetsSoftWarning() {
        assertTrue(VersionCompat.serverTooOld("1.2"))
        assertFalse(VersionCompat.serverTooOld("1.8"))
        assertTrue(VersionCompat.warning("1.3", "1.2", null)!!.contains("服务器版本较旧"))
        assertNull(VersionCompat.warning("1.3", "1.8", "1.2"))
    }

    @Test
    fun serverInfoParsesNewFieldsAndToleratesOldOnes() {
        val modern = DtoJson.parseServerInfo(
            JSONObject(
                """{"name":"Aegis Official","version":"1.8.0","retentionDays":30,
                   "registration":"open","apiVersion":"1.8","minClientVersion":"1.3",
                   "features":["voice","join_by_room_id","account_deletion"]}""",
            ),
        )
        assertEquals("1.8", modern.apiVersion)
        assertEquals("1.3", modern.minClientVersion)
        assertTrue(modern.hasFeature("voice"))
        assertTrue(modern.hasFeature("join_by_room_id"))
        assertFalse(modern.hasFeature("unknown_feature"))

        val legacy = DtoJson.parseServerInfo(
            JSONObject("""{"name":"old","version":"1.1.0","retentionDays":0,"registration":"open"}"""),
        )
        assertNull(legacy.apiVersion)
        assertNull(legacy.minClientVersion)
        assertTrue(legacy.features.isEmpty())
    }

    @Test
    fun unknownFeatureStringsAreIgnored() {
        val info = DtoJson.parseServerInfo(
            JSONObject("""{"name":"x","apiVersion":"1.9","features":["future_thing",""]}"""),
        )
        // `ServerInfo.features` 是 `List<String>`（线上 JSON 数组），不是 Set。
        assertEquals(listOf("future_thing"), info.features)
    }
}
