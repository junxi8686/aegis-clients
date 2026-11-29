package com.aegis.chat.call

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.i18n.StringsZh
import com.aegis.chat.net.IceCandidateDto
import com.aegis.chat.net.ServerEvent
import com.aegis.chat.net.WsClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Wire-format tests between the app and the backend's call-signalling relay:
 * the exact frames from server/README.md (`call:offer/answer/ice/hangup/busy/
 * reject`, `call:unavailable`) must round-trip. Robolectric provides real
 * `org.json` on the JVM.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CallProtocolTest {

    @Test
    fun parsesOfferWithFromUser() {
        val event = WsClient.parseEvent(
            """{"t":"call:offer","callId":"c1","fromUserId":"u1","toUserId":"u2","sdp":"v=0\r\nm=audio 9"}""",
        )
        assertTrue(event is ServerEvent.CallSignal)
        val signal = event as ServerEvent.CallSignal
        assertEquals("call:offer", signal.type)
        assertEquals("c1", signal.callId)
        assertEquals("u1", signal.fromUserId)
        assertEquals("u2", signal.toUserId)
        assertEquals("v=0\r\nm=audio 9", signal.sdp)
        assertNull(signal.candidate)
    }

    @Test
    fun parsesAnswerSdp() {
        val signal = WsClient.parseEvent(
            """{"t":"call:answer","callId":"c1","fromUserId":"u2","toUserId":"u1","sdp":"v=0\r\nm=video 9"}""",
        ) as ServerEvent.CallSignal
        assertEquals("call:answer", signal.type)
        assertEquals("v=0\r\nm=video 9", signal.sdp)
    }

    @Test
    fun parsesIceCandidate() {
        val signal = WsClient.parseEvent(
            """{"t":"call:ice","callId":"c1","fromUserId":"u1","toUserId":"u2",
               "candidate":{"candidate":"candidate:1 1 udp 2122260223 192.168.1.5 50000 typ host",
               "sdpMid":"0","sdpMLineIndex":0}}""".trimIndent(),
        ) as ServerEvent.CallSignal
        assertEquals("call:ice", signal.type)
        val candidate = signal.candidate
        assertTrue(candidate != null)
        assertTrue(candidate!!.candidate.startsWith("candidate:1"))
        assertEquals("0", candidate.sdpMid)
        assertEquals(0, candidate.sdpMLineIndex)
    }

    @Test
    fun parsesControlFrames() {
        for (type in listOf("call:hangup", "call:busy", "call:reject")) {
            val signal = WsClient.parseEvent(
                """{"t":"$type","callId":"c1","fromUserId":"u1","toUserId":"u2"}""",
            ) as ServerEvent.CallSignal
            assertEquals(type, signal.type)
            assertEquals("c1", signal.callId)
        }
    }

    @Test
    fun parsesUnavailableWithCodeAndReason() {
        val event = WsClient.parseEvent(
            """{"t":"call:unavailable","callId":"c1","toUserId":"u2","code":"CALL_TARGET_OFFLINE","reason":"offline"}""",
        )
        assertTrue(event is ServerEvent.CallUnavailable)
        val unavailable = event as ServerEvent.CallUnavailable
        assertEquals("c1", unavailable.callId)
        assertEquals("u2", unavailable.toUserId)
        assertEquals("CALL_TARGET_OFFLINE", unavailable.code)
        assertEquals("offline", unavailable.reason)
        // 文案走 i18n：显式传 StringsZh，断言不随测试进程的默认语言漂移
        //（Robolectric 默认 en，旧的写死中文断言会失败）。
        assertEquals(StringsZh.callUserOffline, unavailableReasonText(unavailable.code, StringsZh))
    }

    @Test
    fun parsesBadCallFrameAsServerError() {
        val event = WsClient.parseEvent("""{"t":"error","code":"BAD_CALL_FRAME","message":"缺少 callId"}""")
        assertTrue(event is ServerEvent.Error)
        assertEquals("BAD_CALL_FRAME", (event as ServerEvent.Error).code)
    }

    @Test
    fun buildsOfferAndAnswerFrames() {
        val offer = CallWire.offer("u2", "c1", "v=0\r\nm=video 9")
        assertEquals("call:offer", offer.getString("t"))
        assertEquals("u2", offer.getString("toUserId"))
        assertEquals("c1", offer.getString("callId"))
        assertEquals("v=0\r\nm=video 9", offer.getString("sdp"))

        val answer = CallWire.answer("u2", "c1", "answer-sdp")
        assertEquals("call:answer", answer.getString("t"))
        assertEquals("answer-sdp", answer.getString("sdp"))
    }

    @Test
    fun buildsControlFramesWithoutOptionalFields() {
        assertEquals("call:hangup", CallWire.hangup("u2", "c1").getString("t"))
        assertEquals("call:busy", CallWire.busy("u2", "c1").getString("t"))
        assertEquals("call:reject", CallWire.reject("u2", "c1").getString("t"))
    }

    @Test
    fun buildsIceFrameWithCandidateObject() {
        val frame: JSONObject = CallWire.ice(
            toUserId = "u2",
            callId = "c1",
            candidate = IceCandidateDto("candidate:1 typ host", "audio", 0),
        )
        assertEquals("call:ice", frame.getString("t"))
        val candidate = frame.getJSONObject("candidate")
        assertEquals("candidate:1 typ host", candidate.getString("candidate"))
        assertEquals("audio", candidate.getString("sdpMid"))
        assertEquals(0, candidate.getInt("sdpMLineIndex"))
    }

    @Test
    fun callWireFramesParseBackOnTheOtherSide() {
        // What we send must look like what the callee will receive (server adds fromUserId).
        val sent = CallWire.offer("u2", "c1", "sdp-offer")
        val received = JSONObject(sent.toString()).put("fromUserId", "u1")
        val event = WsClient.parseEvent(received.toString()) as ServerEvent.CallSignal
        assertEquals("call:offer", event.type)
        assertEquals("c1", event.callId)
        assertEquals("u1", event.fromUserId)
        assertEquals("sdp-offer", event.sdp)
    }
}
