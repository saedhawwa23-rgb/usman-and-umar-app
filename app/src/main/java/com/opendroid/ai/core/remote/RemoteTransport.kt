package com.opendroid.ai.core.remote

import android.annotation.SuppressLint
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * How the phone reaches the desktop agent.
 *
 * Plain TCP remains available only for legacy, explicitly trusted LAN integrations. New desktop
 * connections use [TrustOnFirstUse] and become [Pinned] after the owner accepts the certificate.
 */
sealed interface RemoteTlsMode {
    /** Plain TCP, retained only for legacy compatibility. */
    data object Plain : RemoteTlsMode

    /** Plain TCP inside the Tailscale encrypted/authenticated mesh. */
    data object Tailscale : RemoteTlsMode

    /** TLS that captures the presented leaf certificate for an explicit owner trust decision. */
    data object TrustOnFirstUse : RemoteTlsMode

    /** TLS with the server certificate pinned to the previously trusted SHA-256 fingerprint. */
    data class Pinned(val fingerprintSha256: String) : RemoteTlsMode
}

/** Result of opening a desktop socket, including the certificate observed during TOFU. */
data class OpenedRemoteSocket(
    val socket: Socket,
    val presentedFingerprint: String? = null,
)

/** Normalises a certificate fingerprint so `AA:BB` and `aabb` compare equal. */
fun normaliseFingerprint(value: String): String =
    value.filter { it.isLetterOrDigit() }.lowercase()

/** The SHA-256 fingerprint of a certificate, in the same normalised form. */
fun fingerprintOf(certificate: X509Certificate): String =
    MessageDigest.getInstance("SHA-256")
        .digest(certificate.encoded)
        .joinToString("") { "%02x".format(it) }

object RemoteTransport {

    const val CONNECT_TIMEOUT_MS = 10_000

    /** Backwards-compatible socket-only API used by existing transport tests. */
    fun open(host: String, port: Int, mode: RemoteTlsMode): Socket =
        openForSession(host, port, mode).socket

    fun openForSession(host: String, port: Int, mode: RemoteTlsMode): OpenedRemoteSocket = when (mode) {
        is RemoteTlsMode.Plain, RemoteTlsMode.Tailscale -> OpenedRemoteSocket(
            Socket().apply { connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS) },
        )
        is RemoteTlsMode.Pinned -> OpenedRemoteSocket(openTls(host, port, PinningTrustManager(mode.fingerprintSha256)))
        RemoteTlsMode.TrustOnFirstUse -> {
            val trustManager = CapturingTrustManager()
            OpenedRemoteSocket(
                socket = openTls(host, port, trustManager),
                presentedFingerprint = trustManager.fingerprint,
            )
        }
    }

    private fun openTls(host: String, port: Int, trustManager: X509TrustManager): SSLSocket {
        val context = SSLContext.getInstance("TLSv1.3").apply {
            init(null, arrayOf(trustManager), null)
        }
        val socket = context.socketFactory.createSocket() as SSLSocket
        socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        // The agent's certificate carries CN=opendroid-agent, not the host name. The fingerprint
        // is the identity check, so hostname verification would reject valid LAN or mesh IPs.
        val params = socket.sslParameters
        params.endpointIdentificationAlgorithm = null
        socket.sslParameters = params
        socket.enabledProtocols = arrayOf("TLSv1.3", "TLSv1.2")
        socket.startHandshake()
        return socket
    }

    @SuppressLint("CustomX509TrustManager")
    private class CapturingTrustManager : X509TrustManager {
        @Volatile
        var fingerprint: String? = null
            private set

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("This side is a TLS client; it does not accept client certificates")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("The desktop presented no certificate")
            leaf.checkValidity()
            fingerprint = fingerprintOf(leaf)
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** Accepts exactly one certificate: the fingerprint recorded after the owner trusted it. */
    @SuppressLint("CustomX509TrustManager")
    private class PinningTrustManager(expectedFingerprint: String) : X509TrustManager {
        private val expected = normaliseFingerprint(expectedFingerprint).also {
            require(it.isNotEmpty()) { "A pinned connection needs the desktop's certificate fingerprint" }
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("This side is a TLS client; it does not accept client certificates")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("The desktop presented no certificate")
            val actual = fingerprintOf(leaf)
            if (!MessageDigest.isEqual(actual.toByteArray(), expected.toByteArray())) {
                throw CertificateException(
                    "The desktop's certificate does not match the trusted computer. " +
                        "The pairing may be stale, or something is intercepting the connection.",
                )
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
