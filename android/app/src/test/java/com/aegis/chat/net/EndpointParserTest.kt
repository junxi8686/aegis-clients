package com.aegis.chat.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure-JVM tests for the "user typed an address" parser. */
class EndpointParserTest {

    @Test
    fun bareHostGetsHttpAndDefaultPort() {
        assertEquals("http://192.168.1.5:8080", EndpointParser.normalize("192.168.1.5"))
        assertEquals("http://chat.example.com:8080", EndpointParser.normalize("chat.example.com"))
    }

    @Test
    fun hostAndPortAreKept() {
        assertEquals("http://192.168.1.10:9000", EndpointParser.normalize("192.168.1.10:9000"))
        assertEquals("http://chat.example.com:443", EndpointParser.normalize("chat.example.com:443"))
    }

    @Test
    fun httpsDefaultsToPort443() {
        assertEquals("https://chat.example.com:443", EndpointParser.normalize("https://chat.example.com"))
        assertEquals("https://chat.example.com:8443", EndpointParser.normalize("https://chat.example.com:8443"))
    }

    @Test
    fun pathsQueriesAndFragmentsAreDropped() {
        assertEquals("http://127.0.0.1:8080", EndpointParser.normalize("http://127.0.0.1:8080/"))
        assertEquals("http://127.0.0.1:8080", EndpointParser.normalize("http://127.0.0.1:8080/api/v1"))
        assertEquals("http://127.0.0.1:8080", EndpointParser.normalize("  http://127.0.0.1:8080/?a=1#x  "))
    }

    @Test
    fun websocketSchemesMapToHttpSchemes() {
        assertEquals("http://127.0.0.1:8080", EndpointParser.normalize("ws://127.0.0.1:8080"))
        assertEquals("https://chat.example.com:443", EndpointParser.normalize("wss://chat.example.com"))
    }

    @Test
    fun ipv6LiteralsStayBracketed() {
        val endpoint = EndpointParser.parse("[::1]:9000")
        assertEquals("http://[::1]:9000", endpoint?.baseUrl)
        assertEquals("ws://[::1]:9000/ws", endpoint?.wsUrl)
    }

    @Test
    fun wsUrlFollowsTheScheme() {
        assertEquals("ws://192.168.1.5:8080/ws", EndpointParser.parse("192.168.1.5")?.wsUrl)
        assertEquals("wss://example.com:443/ws", EndpointParser.parse("https://example.com")?.wsUrl)
    }

    @Test
    fun invalidInputIsRejected() {
        assertNull(EndpointParser.parse(""))
        assertNull(EndpointParser.parse("   "))
        assertNull(EndpointParser.parse("http://"))
        assertNull(EndpointParser.parse("host:abc"))
        assertNull(EndpointParser.parse("host:70000"))
        assertNull(EndpointParser.parse("ftp://host"))
        assertNull(EndpointParser.parse("bad host:8080"))
    }
}
