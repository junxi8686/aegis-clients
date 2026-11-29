package com.aegis.chat.net

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * Certificate-pinning tests for the official server.
 *
 * Covers: the bundled cert covers IP 8.163.40.39; a pinned trust manager accepts
 * only the matching certificate; a real local HTTPS server works when pinned and
 * is rejected when the pin does not match; the hostname (IP/DNS SAN) is still
 * verified; and a failed TLS handshake maps to a clear ApiException.
 *
 * Test certificates live in `src/test/resources/tls/` and are NOT shipped.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class TlsPinningTest {

    private val context: android.content.Context =
        ApplicationProvider.getApplicationContext()

    // -- Helpers --------------------------------------------------------------

    private fun readTextResource(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("tls/$name")) {
            "missing test resource tls/$name"
        }.bufferedReader().use { it.readText() }

    private fun parseCertificate(pem: String): X509Certificate {
        val der = pemToDer(pem)
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    private fun pemToDer(pem: String): ByteArray =
        Base64.getMimeDecoder().decode(
            pem.lineSequence().filterNot { it.startsWith("-----") }.joinToString(""),
        )

    private fun serverContext(certName: String, keyName: String): SSLContext {
        val certificate = parseCertificate(readTextResource(certName))
        val keyDer = pemToDer(readTextResource(keyName))
        val privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(keyDer))
        val keyStore = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        keyStore.setKeyEntry("server", privateKey, charArrayOf('x'), arrayOf(certificate))
        val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(keyStore, charArrayOf('x'))
        return SSLContext.getInstance("TLS").apply {
            init(keyManagerFactory.keyManagers, null, null)
        }
    }

    private fun httpsMockServer(certName: String, keyName: String): MockWebServer =
        MockWebServer().apply {
            useHttps(serverContext(certName, keyName).socketFactory, false)
            enqueue(MockResponse().setBody("""{"name":"pin-test"}"""))
            start()
        }

    private fun get(client: OkHttpClient, url: String): Int =
        client.newCall(Request.Builder().url(url).build()).execute().use { it.code }

    // -- Bundled certificate --------------------------------------------------

    @Test
    fun bundledCertificateCoversThePublicServerIp() {
        TlsPinning.configure(context)
        val der = TlsPinning.pinnedCertificateDer()
        assertNotNull("TlsPinning.configure must load res/raw/tls_official_cert.pem", der)

        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der!!)) as X509Certificate
        val sans = certificate.subjectAlternativeNames.orEmpty()
        val ipSan = sans.any { entry ->
            entry.size >= 2 && entry[0] == 7 && entry[1] == "8.163.40.39"
        }
        assertTrue("bundled certificate must have SAN IP 8.163.40.39, got $sans", ipSan)
        assertTrue(
            "certificate must still be valid (5-year self-signed)",
            certificate.notAfter.after(java.util.Date()),
        )
    }

    @Test
    fun officialUrlDetection() {
        // 官方地址是常量（0.1.x 端口 8443 → 8444）；断言直接引用它，端口再变
        // 时这条测试只验证「匹配规则」，不会因为写死的旧端口而失败。
        val official = TlsPinning.OFFICIAL_BASE_URL
        assertTrue(TlsPinning.isOfficial(official))
        assertTrue(TlsPinning.isOfficial(" $official/ "))
        assertFalse(TlsPinning.isOfficial(official.replaceFirst("https://", "http://")))
        assertFalse(TlsPinning.isOfficial(official.replaceFirst(Regex(":\\d+"), ":1")))
        assertFalse(TlsPinning.isOfficial("http://192.168.1.5:8080"))
        assertFalse(TlsPinning.isOfficial(null))
    }

    // -- Trust manager --------------------------------------------------------

    @Test
    fun pinnedTrustManagerAcceptsOnlyThePinnedCertificate() {
        val correct = parseCertificate(readTextResource("test_server.crt"))
        val wrong = parseCertificate(readTextResource("wrong_server.crt"))
        val trustManager = TlsPinning.trustManagerFor(correct.encoded)

        // Correct leaf: accepted (no exception).
        trustManager.checkServerTrusted(arrayOf(correct), "RSA")

        try {
            trustManager.checkServerTrusted(arrayOf(wrong), "RSA")
            fail("a different certificate must be rejected")
        } catch (expected: CertificateException) {
            assertTrue(expected.message.orEmpty().isNotBlank())
        }
    }

    // -- Real HTTPS handshake -------------------------------------------------

    @Test
    fun pinnedClientConnectsWhenCertificateMatches() {
        val server = httpsMockServer("test_server.crt", "test_server.key")
        try {
            val pinned = parseCertificate(readTextResource("test_server.crt"))
            val client = TlsPinning.clientWithTrust(
                OkHttpClient(),
                TlsPinning.trustManagerFor(pinned.encoded),
            )
            assertEquals(200, get(client, "https://127.0.0.1:${server.port}/"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun pinnedClientRejectsDifferentCertificate() {
        val server = httpsMockServer("test_server.crt", "test_server.key")
        try {
            val wrongPin = parseCertificate(readTextResource("wrong_server.crt"))
            val client = TlsPinning.clientWithTrust(
                OkHttpClient(),
                TlsPinning.trustManagerFor(wrongPin.encoded),
            )
            try {
                get(client, "https://127.0.0.1:${server.port}/")
                fail("handshake must fail when the server certificate is not pinned")
            } catch (expected: IOException) {
                assertTrue(
                    "expected a TLS negotiation failure, got ${expected.javaClass.name}",
                    expected is javax.net.ssl.SSLException ||
                        expected.cause is javax.net.ssl.SSLException,
                )
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun hostnameIsStillVerifiedForIpSan() {
        // This test certificate only has SAN DNS:localhost, not IP 127.0.0.1.
        val server = httpsMockServer("localhost_server.crt", "localhost_server.key")
        try {
            val certificate = parseCertificate(readTextResource("localhost_server.crt"))
            val client = TlsPinning.clientWithTrust(
                OkHttpClient(),
                TlsPinning.trustManagerFor(certificate.encoded),
            )
            // DNS SAN matches localhost: allowed.
            assertEquals(200, get(client, "https://localhost:${server.port}/"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun pinnedClientRejectsMismatchedHostnameIp() {
        val server = httpsMockServer("localhost_server.crt", "localhost_server.key")
        try {
            val certificate = parseCertificate(readTextResource("localhost_server.crt"))
            val client = TlsPinning.clientWithTrust(
                OkHttpClient(),
                TlsPinning.trustManagerFor(certificate.encoded),
            )
            try {
                get(client, "https://127.0.0.1:${server.port}/")
                fail("IP 127.0.0.1 must fail hostname verification for a DNS-only certificate")
            } catch (expected: IOException) {
                assertTrue(expected is javax.net.ssl.SSLException || expected is IOException)
            }
        } finally {
            server.shutdown()
        }
    }

    // -- ApiClient error mapping ---------------------------------------------

    @Test
    fun apiClientTurnsTlsFailureIntoClearError() = runBlocking {
        val server = httpsMockServer("test_server.crt", "test_server.key")
        try {
            val wrongPin = parseCertificate(readTextResource("wrong_server.crt"))
            val client = TlsPinning.clientWithTrust(
                OkHttpClient(),
                TlsPinning.trustManagerFor(wrongPin.encoded),
            )
            val api = ApiClient("https://127.0.0.1:${server.port}", client = client)
            try {
                api.serverInfo()
                fail("request must fail on certificate mismatch")
            } catch (e: ApiException) {
                assertEquals("TLS_ERROR", e.code)
                assertTrue(e.userMessage().contains("证书"))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun certPinMismatchHasActionableUserMessage() {
        val message = ApiException("CERT_PIN_MISMATCH", "pin mismatch").userMessage()
        assertTrue(message.contains("内置证书"))
        assertTrue(message.contains("升级 App"))
    }
}
