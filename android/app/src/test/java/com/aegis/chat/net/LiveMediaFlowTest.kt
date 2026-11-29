package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.data.MessageStatus
import com.aegis.chat.e2ee.ApiClientE2eeApi
import com.aegis.chat.e2ee.E2eeAccount
import com.aegis.chat.e2ee.MemorySecretStore
import com.aegis.chat.e2ee.MessageEncryption
import com.aegis.chat.e2ee.RoomEncryption
import com.aegis.chat.ui.ChatSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Base64
import java.util.UUID

/**
 * End-to-end check for the final-release features:
 * `/uploads` (attachment storage), `/posts` (publish / archive / restore /
 * delete), **E2EE image messages** (real `/rooms/:id/messages` with `enc`),
 * `/devices` (list + revoke) and owner-only `/admin/settings`.
 *
 * Media E2EE note: since backend 1.3/1.4 an image/file message must carry
 * sealed bytes + `enc.att` metadata. This test seals the bytes locally first,
 * uploads the ciphertext, and has the peer download + decrypt it — the server
 * never stores plaintext media.
 *
 * Opt-in like the other live tests: skipped unless `CHATUI_LIVE_BASE_URL` points
 * at a **throwaway** local server (this registers accounts and mutates settings).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveMediaFlowTest {

    private fun requireBaseUrl(): String {
        val base = System.getenv("CHATUI_LIVE_BASE_URL")
        assumeTrue("CHATUI_LIVE_BASE_URL not set; skipping live media test", !base.isNullOrBlank())
        return base!!
    }

    private fun nickname(prefix: String): String =
        prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(10)

    private fun clientMsgId(): String = "cmid-" + UUID.randomUUID().toString()

    /** Smallest valid PNG (1×1); a real image so the bubble path is exercised. */
    private fun tinyPng(): ByteArray = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==",
    )

    /** A registered account plus its local E2EE identity (keys uploaded at register). */
    private class E2eeAccountContext(
        val account: AuthResult,
        val identity: IdentityKeys,
        val store: MemorySecretStore,
        val e2ee: E2eeAccount,
        val api: ApiClient,
    )

    private suspend fun registerE2eeAccount(
        anonymous: ApiClient,
        baseUrl: String,
        prefix: String,
        deviceId: String,
        deviceName: String? = null,
    ): E2eeAccountContext {
        val identity = IdentityKeys.generate()
        val account = anonymous.register(
            nickname = nickname(prefix),
            password = "secret123",
            deviceId = deviceId,
            deviceName = deviceName,
            publicKey = identity.publicKeyBase64,
        )
        val store = MemorySecretStore()
        val namespace = E2eeAccount.namespace(baseUrl, account.user.id)
        E2eeAccount.saveIdentity(store, namespace, identity)
        val api = ApiClient(baseUrl, tokenProvider = { account.token })
        val e2ee = E2eeAccount(
            myUserId = account.user.id,
            myNickname = account.user.nickname,
            secrets = store,
            namespace = namespace,
            api = ApiClientE2eeApi(api),
        )
        return E2eeAccountContext(account, identity, store, e2ee, api)
    }

    @Test
    fun uploadsPostsEncryptedImageMessagesDevicesAndSettings() = runBlocking {
        val baseUrl = requireBaseUrl()
        val password = "secret123"
        val anonymous = ApiClient(baseUrl)
        val png = tinyPng()
        assertTrue(png.size > 10)

        // This test assumes a fresh throwaway server: the first account is owner.
        val ownerCtx = registerE2eeAccount(
            anonymous,
            baseUrl,
            prefix = "owner",
            deviceId = "dev-owner-1",
            deviceName = "测试手机",
        )
        val owner = ownerCtx.account
        val ownerNickname = owner.user.nickname
        val ownerApi = ownerCtx.api
        assertTrue(owner.token.isNotBlank())

        // ---- owner server settings (real read / write) ----------------------
        val initialSettings = ownerApi.adminSettings()
        println(
            "LIVE admin/settings -> name=${initialSettings.name} registration=${initialSettings.registration} " +
                "retention=${initialSettings.retentionDays}",
        )
        val updatedSettings = ownerApi.updateAdminSettings(
            name = "Task8 联调服务器",
            memberCap = 50,
            registration = "open",
            retentionDays = 7,
        )
        assertEquals("Task8 联调服务器", updatedSettings.name)
        assertEquals(50, updatedSettings.memberCap)
        assertEquals(7, updatedSettings.retentionDays)

        // A normal member must not be able to read/write admin settings.
        val memberCtx = registerE2eeAccount(
            anonymous,
            baseUrl,
            prefix = "member",
            deviceId = "dev-member-1",
        )
        val member = memberCtx.account
        val memberNickname = member.user.nickname
        val memberApi = memberCtx.api
        val memberSettingsError = runCatching { memberApi.adminSettings() }.exceptionOrNull()
        assertTrue("member must get 403", memberSettingsError is ApiException && memberSettingsError.httpStatus == 403)
        val memberWriteError = runCatching {
            memberApi.updateAdminSettings(name = "hacked")
        }.exceptionOrNull()
        assertTrue("member write must get 403", memberWriteError is ApiException && memberWriteError.httpStatus == 403)

        // ---- uploads: auth required, bytes round trip (raw storage API) -----
        val upload = ownerApi.upload("live-test.png", "image/png", png)
        assertTrue("upload id", upload.id.startsWith("up_"))
        assertEquals("image/png", upload.mime)
        assertEquals(png.size.toLong(), upload.size)
        assertArrayEquals(png, ownerApi.downloadUpload(upload.id))
        val anonymousDownload = runCatching { anonymous.downloadUpload(upload.id) }.exceptionOrNull()
        assertTrue(
            "attachment download without token must be 401",
            anonymousDownload is ApiException && anonymousDownload.httpStatus == 401,
        )

        // ---- posts: create / list / archive / restore / author-only / delete
        val post = ownerApi.createPost("联调动态：带一张图", upload.id)
        assertEquals(upload.id, post.attachmentId)
        assertTrue(ownerApi.posts().any { it.id == post.id })
        assertTrue(ownerApi.updatePost(post.id, archived = true).archived)
        assertFalse(ownerApi.updatePost(post.id, archived = false).archived)
        val foreignPatch = runCatching { memberApi.updatePost(post.id, text = "not mine") }.exceptionOrNull()
        assertTrue("non-author patch must be 403", foreignPatch is ApiException && foreignPatch.httpStatus == 403)
        ownerApi.deletePost(post.id)
        assertTrue(ownerApi.posts().none { it.id == post.id })

        // ---- E2EE image through the real ChatSession ------------------------
        // Product rule (1.3+): media messages must be sealed before upload, so the
        // session needs the account's E2EE identity and a room key.
        val imageRoom = ownerApi.createRoom("live-image-room", "group")
        assertEquals(RoomEncryption.Active, ownerCtx.e2ee.ensureRoom(imageRoom))
        val session = ChatSession(
            baseUrl,
            StoredAccount(owner.user.id, ownerNickname, owner.token, "刚刚"),
            e2ee = ownerCtx.e2ee,
        )
        try {
            assertNull(session.openRoom(imageRoom))
            assertNull("E2EE image send must succeed", session.sendImage(png, "chat-live.png", "image/png"))
            val imageMessage = session.messages.firstOrNull {
                it.kind == "image" && it.attachmentId != null
            }
            assertNotNull("image message should be in the timeline", imageMessage)
            assertEquals(MessageStatus.Sent, imageMessage!!.status)

            val stored = ownerApi.messages(imageRoom.id, 0, 50).messages.first { it.id == imageMessage.id }
            val attachmentMeta = stored.enc?.attachment
            assertNotNull("image message must carry enc.att metadata", attachmentMeta)
            assertEquals("chat-live.png", attachmentMeta!!.name)
            assertEquals(png.size.toLong(), attachmentMeta.size)
            val ciphertext = ownerApi.downloadUpload(imageMessage.attachmentId!!)
            assertFalse("server must only serve sealed image bytes", ciphertext.contentEquals(png))
            val opened = ownerCtx.e2ee.decryptAttachment(imageRoom.id, ciphertext, attachmentMeta)
            assertEquals(MessageEncryption.Encrypted, opened.state)
            assertArrayEquals("decrypted image must match the local bytes", png, opened.bytes)
            println(
                "LIVE E2EE session image -> id=${imageMessage.id} attachment=${imageMessage.attachmentId} " +
                    "sealed=${ciphertext.size}B decrypted=${opened.bytes!!.size}B",
            )
        } finally {
            session.closeRoom()
        }

        // ---- peer downloads + decrypts an encrypted DM image ----------------
        // 1.3.0 gates POST /rooms/dm behind friendship.
        LiveTestSupport.becomeFriends(ownerApi, memberApi, ownerNickname, memberNickname)
        val dm = ownerApi.openDirectMessage(memberNickname)
        assertEquals("dm", dm.kind)
        assertEquals(RoomEncryption.Active, ownerCtx.e2ee.ensureRoom(dm))
        assertEquals(RoomEncryption.Active, memberCtx.e2ee.ensureRoom(dm))
        println("LIVE E2EE DM -> id=${dm.id} both sides have the room key")

        val dmFileName = "dm-image.png"
        val sealed = ownerCtx.e2ee.encryptAttachment(dm.id, dmFileName, "image/png", png)!!
        assertFalse("sealed bytes must differ from the image", sealed.ciphertext.contentEquals(png))
        val dmUpload = ownerApi.upload("enc-dm-image.bin", "application/octet-stream", sealed.ciphertext)
        val dmEnc = MessageEnc(
            version = sealed.meta.version,
            alg = sealed.meta.alg,
            epoch = sealed.meta.epoch,
            attachment = sealed.meta,
        )
        val sent = ownerApi.sendMessage(
            roomId = dm.id,
            text = "",
            clientMsgId = clientMsgId(),
            kind = "image",
            attachmentId = dmUpload.id,
            enc = dmEnc,
        )
        assertEquals("image", sent.kind)
        assertNotNull("attachment metadata must round-trip", sent.enc?.attachment)
        assertEquals(dmFileName, sent.enc?.attachment?.name)
        assertEquals(png.size.toLong(), sent.enc?.attachment?.size)

        // Member pulls history (metadata) and downloads the ciphertext.
        val seen = memberApi.messages(dm.id, 0, 50).messages.first { it.id == sent.id }
        assertEquals("image", seen.kind)
        val seenMeta = seen.enc?.attachment
        assertNotNull("history keeps the attachment decryption metadata", seenMeta)
        val downloaded = memberApi.downloadUpload(dmUpload.id)
        assertFalse("server bytes are ciphertext, not the image", downloaded.contentEquals(png))
        val openedByMember = memberCtx.e2ee.decryptAttachment(dm.id, downloaded, seenMeta!!)
        assertEquals(MessageEncryption.Encrypted, openedByMember.state)
        assertArrayEquals("peer decrypts the original image bytes", png, openedByMember.bytes)
        assertNotEquals("server message text must not leak the image", String(png), seen.text)
        println(
            "LIVE E2EE DM image -> sent=${sent.id} ciphertext=${downloaded.size}B " +
                "peerDecrypted=${openedByMember.bytes!!.size}B filename=${seenMeta.name}",
        )

        // ---- devices: second login, list, revoke others ---------------------
        val second = anonymous.login(
            ownerNickname,
            password,
            deviceId = "dev-owner-2",
            deviceName = "测试平板",
        )
        val secondApi = ApiClient(baseUrl, tokenProvider = { second.token })
        val devicesBefore = secondApi.devices()
        println("LIVE devices before revoke -> " + devicesBefore.joinToString { "${it.name}(${it.id}) current=${it.current}" })
        assertTrue("two devices expected", devicesBefore.size >= 2)
        assertTrue("current device must be flagged", devicesBefore.any { it.current })

        secondApi.revokeOtherDevices()
        val devicesAfter = secondApi.devices()
        assertEquals(1, devicesAfter.size)
        assertTrue(devicesAfter[0].current)

        // The revoked first device token must now fail with 401.
        val revokedError = runCatching { ownerApi.devices() }.exceptionOrNull()
        assertTrue(
            "revoked token must be 401",
            revokedError is ApiException && revokedError.httpStatus == 401,
        )

        // ---- restore a sane default for the throwaway server ----------------
        secondApi.updateAdminSettings(name = "SQLite 测试服务器", memberCap = 0, retentionDays = 0)
        Unit
    }
}
