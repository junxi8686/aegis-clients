package com.aegis.chat.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for classifying a decoded QR payload before any navigation.
 * The scanner must never silently treat arbitrary text as a server address.
 */
class ScanPayloadTest {

    @Test
    fun plainHttpServerLinkIsNormalised() {
        val payload = ScanPayloadParser.parse("http://8.163.40.39:8080/api/v1")
        assertTrue(payload is ScanPayload.ServerLink)
        assertEquals("http://8.163.40.39:8080", (payload as ScanPayload.ServerLink).baseUrl)
    }

    @Test
    fun httpsLinkGetsTheHttpsDefaultPort() {
        val payload = ScanPayloadParser.parse("https://chat.example.com")
        assertEquals(
            "https://chat.example.com:443",
            (payload as ScanPayload.ServerLink).baseUrl,
        )
    }

    @Test
    fun serverInviteLinkResolvesToTheServer() {
        val payload = ScanPayloadParser.parse(
            "chatui://join?server=http%3A%2F%2F192.168.1.20%3A9000",
        )
        assertTrue(payload is ScanPayload.ServerLink)
        assertEquals("http://192.168.1.20:9000", (payload as ScanPayload.ServerLink).baseUrl)
    }

    @Test
    fun accountLinkCarriesNicknameAndServer() {
        val payload = ScanPayloadParser.parse(
            "chatui://user?server=http%3A%2F%2F10.0.0.5%3A8080" +
                "&name=%E9%98%BF%E6%BE%88&id=u_123",
        )
        assertTrue(payload is ScanPayload.AccountLink)
        val account = payload as ScanPayload.AccountLink
        assertEquals("阿澈", account.nickname)
        assertEquals("u_123", account.userId)
        assertEquals("http://10.0.0.5:8080", account.serverBaseUrl)
    }

    @Test
    fun accountLinkWithoutServerIsStillUsable() {
        val payload = ScanPayloadParser.parse("chatui://user?name=Bob")
        val account = payload as ScanPayload.AccountLink
        assertEquals("Bob", account.nickname)
        assertEquals(null, account.serverBaseUrl)
    }

    @Test
    fun readableNonQrTextIsReportedBackInsteadOfBeingUsed() {
        val payload = ScanPayloadParser.parse(" wifi: office-5g ")
        assertTrue(payload is ScanPayload.PlainText)
        assertEquals("wifi: office-5g", (payload as ScanPayload.PlainText).text)
    }

    @Test
    fun emptyContentIsUnsupported() {
        assertTrue(ScanPayloadParser.parse("   ") is ScanPayload.Unsupported)
    }

    @Test
    fun brokenInviteLinkIsUnsupported() {
        assertTrue(ScanPayloadParser.parse("chatui://join") is ScanPayload.Unsupported)
        assertTrue(ScanPayloadParser.parse("chatui://join?server=not%20a%20host") is ScanPayload.Unsupported)
        assertTrue(ScanPayloadParser.parse("chatui://unknown?x=1") is ScanPayload.Unsupported)
    }

    @Test
    fun unsupportedSchemeIsNotAServerLink() {
        assertTrue(ScanPayloadParser.parse("ftp://example.com/file") is ScanPayload.PlainText)
    }
}
