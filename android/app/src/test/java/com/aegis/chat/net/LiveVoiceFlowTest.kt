package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.e2ee.ApiClientE2eeApi
import com.aegis.chat.e2ee.E2eeAccount
import com.aegis.chat.e2ee.MemorySecretStore
import com.aegis.chat.e2ee.MessageEncryption
import com.aegis.chat.e2ee.RoomEncryption
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Voice messages (backend 1.6.0): sealed AAC bytes are uploaded as ciphertext
 * and referenced by `kind=voice`; `durationMs` and `enc.att` round-trip through
 * REST/history, and the peer downloads + decrypts the exact recorded bytes.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveVoiceFlowTest {

    private fun requireBaseUrl(): String {
        val base = System.getenv("CHATUI_LIVE_BASE_URL")
        assumeTrue("CHATUI_LIVE_BASE_URL not set; skipping live voice test", !base.isNullOrBlank())
        return base!!
    }

    private fun nickname(prefix: String) = prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(10)

    private class Ctx(
        val account: AuthResult,
        val e2ee: E2eeAccount,
        val api: ApiClient,
    )

    private suspend fun register(
        anonymous: ApiClient,
        baseUrl: String,
        prefix: String,
    ): Ctx {
        val identity = IdentityKeys.generate()
        val account = anonymous.register(
            nickname(prefix),
            "secret123",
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
        return Ctx(account, e2ee, api)
    }

    @Test
    fun realEncryptedVoiceMessageRoundTrip() = runBlocking {
        val baseUrl = requireBaseUrl()
        val anonymous = ApiClient(baseUrl)
        val a = register(anonymous, baseUrl, "voiceA")
        val b = register(anonymous, baseUrl, "voiceB")
        LiveTestSupport.becomeFriends(a.api, b.api, a.account.user.nickname, b.account.user.nickname)

        val dm = a.api.openDirectMessage(b.account.user.nickname)
        assertEquals(RoomEncryption.Active, a.e2ee.ensureRoom(dm))
        assertEquals(RoomEncryption.Active, b.e2ee.ensureRoom(dm))
        println("LIVE-VOICE dm=${dm.id} room keys active for both sides")

        // Fake AAC frame bytes: the server never parses the audio, it must just
        // store what the client sealed.
        val plain = ByteArray(4_096) { index -> (index * 7 % 251).toByte() }
        val durationMs = 7_400L
        val sealed = a.e2ee.encryptAttachment(dm.id, "voice-live.m4a", "audio/mp4", plain)!!
        assertFalse("voice bytes must be sealed", sealed.ciphertext.contentEquals(plain))
        val upload = a.api.upload("enc-voice.bin", "application/octet-stream", sealed.ciphertext)
        val enc = MessageEnc(
            version = sealed.meta.version,
            alg = sealed.meta.alg,
            epoch = sealed.meta.epoch,
            attachment = sealed.meta.copy(durationMs = durationMs),
        )
        val sent = a.api.sendMessage(
            roomId = dm.id,
            text = "",
            clientMsgId = "cmid-" + UUID.randomUUID(),
            kind = "voice",
            attachmentId = upload.id,
            enc = enc,
            durationMs = durationMs,
        )
        assertEquals("voice", sent.kind)
        assertEquals(durationMs, sent.durationMs)
        assertNotNull("enc.att must round-trip", sent.enc?.attachment)
        assertEquals("voice-live.m4a", sent.enc?.attachment?.name)
        assertEquals("audio/mp4", sent.enc?.attachment?.mime)
        assertEquals(durationMs, sent.enc?.attachment?.durationMs)
        println(
            "LIVE-VOICE sent id=${sent.id} kind=${sent.kind} durationMs=${sent.durationMs} " +
                "attachment=${upload.id}",
        )

        // Peer history: same kind/duration/metadata, ciphertext can be opened.
        val seen = b.api.messages(dm.id, 0, 50).messages.first { it.id == sent.id }
        assertEquals("voice", seen.kind)
        assertEquals(durationMs, seen.durationMs)
        assertEquals("voice-live.m4a", seen.enc?.attachment?.name)
        val downloaded = b.api.downloadUpload(upload.id)
        assertFalse("server only serves ciphertext", downloaded.contentEquals(plain))
        val opened = b.e2ee.decryptAttachment(dm.id, downloaded, seen.enc!!.attachment!!)
        assertEquals(MessageEncryption.Encrypted, opened.state)
        assertArrayEquals("peer decrypts the recorded voice bytes", plain, opened.bytes)
        assertEquals("", seen.text)
        println(
            "LIVE-VOICE peer -> kind=${seen.kind} durationMs=${seen.durationMs} " +
                "ciphertext=${downloaded.size}B decrypted=${opened.bytes!!.size}B",
        )

        // The voice kind is validated by the server: missing duration must be 400.
        val missingDuration = runCatching {
            a.api.sendMessage(
                roomId = dm.id,
                text = "",
                clientMsgId = "cmid-" + UUID.randomUUID(),
                kind = "voice",
                attachmentId = upload.id,
                enc = enc,
            )
        }.exceptionOrNull()
        assertTrue(
            "server must reject kind=voice without durationMs",
            missingDuration is ApiException && missingDuration.httpStatus == 400,
        )
        println("LIVE-VOICE validation -> kind=voice without durationMs rejected (400)")
    }
}
