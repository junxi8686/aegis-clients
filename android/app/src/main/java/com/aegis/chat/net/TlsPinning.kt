package com.aegis.chat.net

import android.content.Context
import android.util.Base64
import android.util.Log
import com.aegis.chat.R
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Certificate pinning for the official server.
 *
 * The public server uses a self-signed certificate (SAN: IP 8.163.40.39) whose
 * PEM is bundled in `res/raw/tls_official_cert.pem`. For the official base URL
 * the app replaces OkHttp's system trust with a [PinnedTrustManager] that only
 * accepts that exact certificate; hostname verification still runs afterwards
 * through OkHttp's platform verifier (so the IP SAN has to match). Any other
 * server the user adds by hand keeps the normal system-CA client, and plain
 * HTTP is still allowed (with the UI's cleartext warning).
 *
 * Consequence: rotating the server certificate requires shipping a new app
 * build with the new raw certificate.
 */
object TlsPinning {

    const val OFFICIAL_BASE_URL = "https://8.163.40.39:8443"

    private const val TAG = "TlsPinning"

    @Volatile
    private var pinnedDer: ByteArray? = null

    @Volatile
    private var pinnedRestClient: OkHttpClient? = null

    @Volatile
    private var pinnedWsClient: OkHttpClient? = null

    /**
     * Loads the bundled certificate once per process. Safe to call from
     * composition; a missing/invalid resource leaves pinning disabled so the
     * failure is a normal TLS error instead of a crash.
     */
    fun configure(context: Context) {
        if (pinnedDer != null) return
        synchronized(this) {
            if (pinnedDer != null) return
            val pem = try {
                context.applicationContext.resources
                    .openRawResource(R.raw.tls_official_cert)
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            } catch (e: Exception) {
                Log.w(TAG, "无法读取内置官方证书: ${e.message}")
                return
            }
            val certificate = parsePemCertificate(pem)
            if (certificate == null) {
                Log.w(TAG, "内置官方证书解析失败，已禁用证书锁定")
                return
            }
            val der = certificate.encoded
            val trustManager = PinnedTrustManager(der)
            val sslContext = sslContextFor(trustManager)
            pinnedRestClient = ApiClient.sharedClient.newBuilder()
                .sslSocketFactory(sslContext.socketFactory, trustManager)
                .build()
            pinnedWsClient = ApiClient.baseWebSocketClient.newBuilder()
                .sslSocketFactory(sslContext.socketFactory, trustManager)
                .build()
            pinnedDer = der
        }
    }

    /** True for the official server URL (with or without a trailing slash). */
    fun isOfficial(baseUrl: String?): Boolean =
        baseUrl != null && baseUrl.trim().trimEnd('/').equals(OFFICIAL_BASE_URL, ignoreCase = true)

    /** REST client for [baseUrl]: pinned only for the official server. */
    fun restClientFor(baseUrl: String, fallback: OkHttpClient = ApiClient.sharedClient): OkHttpClient =
        if (isOfficial(baseUrl)) pinnedRestClient ?: fallback else fallback

    /** WebSocket client for [baseUrl]; [fallback] is the long-lived socket client. */
    fun webSocketClientFor(baseUrl: String, fallback: OkHttpClient): OkHttpClient =
        if (isOfficial(baseUrl)) pinnedWsClient ?: fallback else fallback

    /** The pinned certificate as DER (tests/inspection); null until [configure]. */
    fun pinnedCertificateDer(): ByteArray? = pinnedDer

    /** Parses one PEM `CERTIFICATE` block (throws nothing: null on bad input). */
    fun parsePemCertificate(pem: String): X509Certificate? = try {
        val base64 = pem.lineSequence()
            .filterNot { it.startsWith("-----") }
            .joinToString("")
            .trim()
        val der = Base64.decode(base64, Base64.DEFAULT)
        CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as? X509Certificate
    } catch (e: Exception) {
        null
    }

    /** Trust manager that only accepts [pinnedDer] as the server leaf certificate. */
    fun trustManagerFor(pinnedDer: ByteArray): X509TrustManager = PinnedTrustManager(pinnedDer)

    /** Builds a client trusting only [trustManager] (used by tests + [configure]). */
    fun clientWithTrust(
        base: OkHttpClient,
        trustManager: X509TrustManager,
    ): OkHttpClient {
        val sslContext = sslContextFor(trustManager)
        return base.newBuilder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .build()
    }

    private fun sslContextFor(trustManager: X509TrustManager): SSLContext =
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), SecureRandom())
        }

    /**
     * Trusts exactly one leaf certificate (constant-time DER compare) and checks
     * its validity window. The self-signed cert is the only issuer, so no chain
     * is walked.
     */
    class PinnedTrustManager(private val pinnedDer: ByteArray) : X509TrustManager {

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) throw CertificateException("缺少客户端证书")
            checkPinned(chain[0])
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) throw CertificateException("服务器未提供证书")
            checkPinned(chain[0])
        }

        private fun checkPinned(certificate: X509Certificate) {
            if (!MessageDigest.isEqual(certificate.encoded, pinnedDer)) {
                throw CertificateException("服务器证书与 App 内置证书不匹配（pinning 失败）")
            }
            certificate.checkValidity()
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
