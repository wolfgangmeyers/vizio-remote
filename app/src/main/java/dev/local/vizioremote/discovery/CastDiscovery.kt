package dev.local.vizioremote.discovery

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.*
import kotlin.coroutines.resume

internal val nsdTypes = listOf("_viziocast._tcp", "_googlecast._tcp")

/** Metadata policy only; the injected probe never grants trust or performs pairing. */
internal suspend fun nsdCandidate(
    type: String, serviceName: String, host: String, port: Int, attributes: Map<String, String>,
    verify: suspend (String, Int) -> Boolean
): DiscoveredTv? {
    val kind = type.trim('.')
    if (kind !in nsdTypes) return null
    val cast = kind == "_googlecast._tcp"
    val name = attributes[if (cast) "fn" else "name"]?.takeIf { it.isNotBlank() } ?: serviceName
    val tv = validTv(DiscoveredTv(name, host, if (cast) 7345 else port)) ?: return null
    if (!cast) return tv
    val verified = withTimeoutOrNull(1000) {
        try { verify(tv.host, tv.port) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { false }
    } ?: false
    return tv.takeIf { verified }
}

/** Parse canonical RDN boundaries without treating escaped commas/pluses as attributes. */
internal fun isVizioSubject(subject: X500Principal): Boolean {
    val parts = mutableListOf<String>()
    val part = StringBuilder()
    var escaped = false
    for (c in subject.getName(X500Principal.CANONICAL)) {
        if (!escaped && (c == ',' || c == '+')) {
            parts += part.toString(); part.setLength(0)
        } else { part.append(c) }
        escaped = !escaped && c == '\\'
    }
    parts += part.toString()
    return parts.any { it == "o=vizio inc" }
}

/** Unauthenticated TLS observation only. No HTTP, credentials, persistence, or global TLS changes.
 * Caller supplies the total deadline; cancellation closes the socket even during handshake.
 */
internal suspend fun probeVizio(host: String, port: Int): Boolean = suspendCancellableCoroutine { continuation ->
    val raw = Socket(Proxy.NO_PROXY)
    continuation.invokeOnCancellation { runCatching { raw.close() } }
    Thread({
        val result = try {
            raw.use {
                val context = SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf<TrustManager>(object : X509TrustManager {
                        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                    }), null)
                }
                if (!continuation.isActive) return@Thread
                raw.connect(InetSocketAddress(host, port), 1000)
                raw.soTimeout = 1000
                (context.socketFactory.createSocket(raw, host, port, true) as SSLSocket).use { tls ->
                    tls.enabledProtocols = tls.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
                    tls.startHandshake()
                    isVizioSubject((tls.session.peerCertificates.first() as X509Certificate).subjectX500Principal)
                }
            }
        } catch (_: Exception) { false }
        continuation.resume(result)
    }, "vizio-discovery-certificate").apply { isDaemon = true }.start()
}
