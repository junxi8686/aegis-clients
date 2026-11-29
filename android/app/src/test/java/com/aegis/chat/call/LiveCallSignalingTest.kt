package com.aegis.chat.call

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.IceCandidateDto
import com.aegis.chat.net.LiveTestSupport
import com.aegis.chat.net.ServerEvent
import com.aegis.chat.net.WsClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Opt-in end-to-end test of the backend call-signalling relay (no media: a real
 * device/emulator is needed for WebRTC itself).
 *
 * It exercises exactly what the app sends/receives through [WsClient] +
 * [CallWire]: offer/answer/ice/reject/busy forwarding, and the
 * `call:unavailable` (offline) path.
 *
 * Skipped unless `CHATUI_LIVE_BASE_URL` points at a throwaway local server:
 * ```
 * $env:CHATUI_LIVE_BASE_URL="http://127.0.0.1:18080"
 * ```
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveCallSignalingTest {

    private fun requireBaseUrl(): String {
        val base = System.getenv("CHATUI_LIVE_BASE_URL")
        assumeTrue("CHATUI_LIVE_BASE_URL not set; skipping live call test", !base.isNullOrBlank())
        return base!!
    }

    private fun nickname(prefix: String): String =
        prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(10)

    private fun callId(): String = "call-" + UUID.randomUUID().toString().replace("-", "").take(12)

    private class EventPump(client: WsClient, scope: CoroutineScope) {
        private val channel = Channel<ServerEvent>(Channel.UNLIMITED)
        private val job = scope.launch {
            client.events().collect { event -> channel.send(event) }
        }

        suspend fun await(
            timeoutMs: Long = 20_000,
            predicate: (ServerEvent) -> Boolean,
        ): ServerEvent = withTimeout(timeoutMs) {
            while (true) {
                val event = channel.receive()
                if (predicate(event)) return@withTimeout event
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }

        fun stop() = job.cancel()
    }

    @Test
    fun realSignallingRelayOfferAnswerIceRejectBusy() = runBlocking {
        val baseUrl = requireBaseUrl()
        val password = "secret123"
        val anonymous = ApiClient(baseUrl)
        val nicknameA = nickname("callA")
        val nicknameB = nickname("callB")
        val accountA = anonymous.register(nicknameA, password)
        val accountB = anonymous.register(nicknameB, password)
        val apiA = ApiClient(baseUrl, tokenProvider = { accountA.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { accountB.token })
        LiveTestSupport.becomeFriends(apiA, apiB, nicknameA, nicknameB)

        val wsA = WsClient(baseUrl) { accountA.token }
        val wsB = WsClient(baseUrl) { accountB.token }
        val eventsA = EventPump(wsA, this)
        val eventsB = EventPump(wsB, this)
        eventsA.await { it is ServerEvent.Connected }
        eventsB.await { it is ServerEvent.Connected }
        println("LIVE call: both sockets connected")

        val id = callId()
        val offerSdp = "v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n"
        assertTrue(wsA.send(CallWire.offer(accountB.user.id, id, offerSdp)))

        val offer = eventsB.await {
            it is ServerEvent.CallSignal && it.type == "call:offer" && it.callId == id
        } as ServerEvent.CallSignal
        assertEquals(accountA.user.id, offer.fromUserId)
        assertEquals(accountB.user.id, offer.toUserId)
        assertEquals(offerSdp, offer.sdp)
        assertEquals(CallMedia.Audio, CallPermissions.mediaFromSdp(offer.sdp))
        println("LIVE call offer relayed A->B callId=${offer.callId}")

        assertTrue(wsB.send(CallWire.answer(accountA.user.id, id, "v=0\r\nanswer")))
        val answer = eventsA.await {
            it is ServerEvent.CallSignal && it.type == "call:answer" && it.callId == id
        } as ServerEvent.CallSignal
        assertEquals(accountB.user.id, answer.fromUserId)
        assertEquals("v=0\r\nanswer", answer.sdp)
        println("LIVE call answer relayed B->A")

        val candidate = IceCandidateDto(
            candidate = "candidate:1 1 udp 2122260223 192.168.1.5 50000 typ host",
            sdpMid = "0",
            sdpMLineIndex = 0,
        )
        assertTrue(wsA.send(CallWire.ice(accountB.user.id, id, candidate)))
        val ice = eventsB.await {
            it is ServerEvent.CallSignal && it.type == "call:ice" && it.callId == id
        } as ServerEvent.CallSignal
        assertEquals(candidate.candidate, ice.candidate?.candidate)
        assertEquals("0", ice.candidate?.sdpMid)
        println("LIVE call ICE relayed A->B (${ice.candidate?.candidate?.take(40)}…)")

        assertTrue(wsB.send(CallWire.reject(accountA.user.id, id)))
        eventsA.await { it is ServerEvent.CallSignal && it.type == "call:reject" && it.callId == id }
        println("LIVE call reject relayed B->A")

        assertTrue(wsB.send(CallWire.busy(accountA.user.id, id)))
        eventsA.await { it is ServerEvent.CallSignal && it.type == "call:busy" && it.callId == id }
        println("LIVE call busy relayed B->A")

        eventsA.stop()
        eventsB.stop()
    }

    @Test
    fun offlineCalleeGetsUnavailableCode() = runBlocking {
        val baseUrl = requireBaseUrl()
        val password = "secret123"
        val anonymous = ApiClient(baseUrl)
        val nicknameA = nickname("callOffA")
        val nicknameB = nickname("callOffB")
        val accountA = anonymous.register(nicknameA, password)
        val accountB = anonymous.register(nicknameB, password)
        val apiA = ApiClient(baseUrl, tokenProvider = { accountA.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { accountB.token })
        LiveTestSupport.becomeFriends(apiA, apiB, nicknameA, nicknameB)

        // Only A connects: B is a real friend but offline.
        val wsA = WsClient(baseUrl) { accountA.token }
        val eventsA = EventPump(wsA, this)
        eventsA.await { it is ServerEvent.Connected }

        val id = callId()
        assertTrue(wsA.send(CallWire.offer(accountB.user.id, id, "v=0\r\nm=audio 9")))
        val unavailable = eventsA.await {
            it is ServerEvent.CallUnavailable && it.callId == id
        } as ServerEvent.CallUnavailable
        assertEquals("CALL_TARGET_OFFLINE", unavailable.code)
        assertTrue(unavailableReasonText(unavailable.code).contains("不在线"))
        println("LIVE call unavailable -> ${unavailable.code}/${unavailable.reason}")

        eventsA.stop()
        delay(50)
    }
}
