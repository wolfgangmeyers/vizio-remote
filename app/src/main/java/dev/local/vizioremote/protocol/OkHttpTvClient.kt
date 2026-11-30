package dev.local.vizioremote.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Each request has an isolated endpoint-bound TLS context; no global trust modifications. */
class OkHttpTvClient(
    private val connectTimeoutMillis: Long = 5_000,
    private val readTimeoutMillis: Long = 5_000,
    private val callTimeoutMillis: Long = 8_000
) : TvClient {
    private val busy = Mutex()
    init { require(connectTimeoutMillis in 1..60_000 && readTimeoutMillis in 1..60_000 && callTimeoutMillis in 1..120_000) }

    private suspend fun <T> exclusive(block: suspend () -> T): T {
        if (!busy.tryLock()) throw TvException(TvErrorKind.BUSY)
        try { return block() } catch (e: SSLException) {
            throw TvException(TvErrorKind.TLS)
        } catch (e: InterruptedIOException) {
            throw TvException(TvErrorKind.TIMEOUT)
        } catch (e: SecurityException) {
            throw TvException(TvErrorKind.PERMISSION_DENIED)
        } catch (e: IOException) {
            throw TvException(TvErrorKind.UNAVAILABLE)
        } finally { busy.unlock() }
    }

    override suspend fun probeCertificate(endpoint: Endpoint): String = exclusive {
        // A raw direct TLS socket cannot send an HTTP request, follow a redirect, use a proxy,
        // or reuse an authenticated connection. Trust is captured, never enrolled here.
        suspendCancellableCoroutine { continuation ->
            val completed = java.util.concurrent.atomic.AtomicBoolean(false)
            val raw = Socket(Proxy.NO_PROXY)
            val executor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
            val deadline = executor.schedule({
                runCatching { raw.close() }
                if (completed.compareAndSet(false, true)) continuation.resumeWithException(java.net.SocketTimeoutException())
            }, callTimeoutMillis, TimeUnit.MILLISECONDS)
            continuation.invokeOnCancellation { completed.set(true); runCatching { raw.close() }; executor.shutdownNow() }
            Thread({
                try {
                    val context = tlsContext(null)
                    raw.use {
                        raw.connect(InetSocketAddress(endpoint.host, endpoint.port), minOf(connectTimeoutMillis, callTimeoutMillis).toInt())
                        raw.soTimeout = minOf(readTimeoutMillis, callTimeoutMillis).toInt()
                        (context.socketFactory.createSocket(raw, endpoint.host, endpoint.port, true) as SSLSocket).use { socket ->
                            socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
                            socket.startHandshake()
                            if (completed.compareAndSet(false, true)) continuation.resume(fingerprint(socket.session.peerCertificates.first() as X509Certificate))
                        }
                    }
                } catch (e: Exception) {
                    if (completed.compareAndSet(false, true)) continuation.resumeWithException(if (deadline.isDone) java.net.SocketTimeoutException() else e)
                } finally { deadline.cancel(false); executor.shutdownNow() }
            }, "tv-certificate-inspection").apply { isDaemon = true }.start()
        }
    }

    override suspend fun startPairing(endpoint: Endpoint, fingerprint: String, deviceId: String, deviceName: String): PairingChallenge = exclusive {
        require(deviceId.isNotBlank() && deviceName.isNotBlank())
        val response = request(endpoint, fingerprint, "/pairing/start", JSONObject().put("DEVICE_ID", deviceId).put("DEVICE_NAME", deviceName))
        val item = response.optJSONObject("ITEM") ?: throw TvException(TvErrorKind.PROTOCOL)
        val token = item.opt("PAIRING_REQ_TOKEN")
        val type = item.opt("CHALLENGE_TYPE")
        if (token == null || type == null || !PairingChallenge.validScalar(token) || !PairingChallenge.validScalar(type)) throw TvException(TvErrorKind.PROTOCOL)
        PairingChallenge(token, type)
    }

    override suspend fun finishPairing(endpoint: Endpoint, fingerprint: String, deviceId: String, challenge: PairingChallenge, pin: String): String = exclusive {
        require(pin.isNotEmpty())
        val response = request(endpoint, fingerprint, "/pairing/pair", challengeBody(deviceId, challenge, pin))
        val token = response.optJSONObject("ITEM")?.opt("AUTH_TOKEN")
        if (token !is String || token.isBlank() || token.any { it.code !in 0x20..0x7e }) throw TvException(TvErrorKind.PROTOCOL)
        token
    }

    override suspend fun cancelPairing(endpoint: Endpoint, fingerprint: String, deviceId: String, challenge: PairingChallenge) { exclusive {
        request(endpoint, fingerprint, "/pairing/cancel", challengeBody(deviceId, challenge, "1111"))
        Unit
    } }

    override suspend fun sendKey(endpoint: Endpoint, fingerprint: String, authToken: String, key: RemoteKey) { exclusive {
        require(authToken.isNotBlank() && authToken.all { it.code in 0x20..0x7e })
        request(endpoint, fingerprint, "/key_command/", JSONObject().put("KEYLIST", JSONArray().put(JSONObject()
            .put("CODESET", key.codeset).put("CODE", key.code).put("ACTION", "KEYPRESS"))), authToken)
        Unit
    } }

    private fun challengeBody(deviceId: String, challenge: PairingChallenge, response: String): JSONObject {
        require(deviceId.isNotBlank())
        return JSONObject().put("DEVICE_ID", deviceId).put("PAIRING_REQ_TOKEN", challenge.requestToken)
            .put("CHALLENGE_TYPE", challenge.challengeType).put("RESPONSE_VALUE", response)
    }

    private suspend fun request(endpoint: Endpoint, accepted: String, path: String, body: JSONObject, auth: String? = null): JSONObject {
        require(accepted.matches(Regex("[0-9a-fA-F]{64}"))) { "Explicit endpoint certificate trust is required" }
        val context = tlsContext(accepted)
        val manager = pinTrustManager(accepted)
        val client = OkHttpClient.Builder()
            .sslSocketFactory(context.socketFactory, manager)
            .hostnameVerifier { hostname, session ->
                hostname == endpoint.host && session.peerPort == endpoint.port &&
                    runCatching { fingerprint(session.peerCertificates.first() as X509Certificate).equals(accepted, true) }.getOrDefault(false)
            }
            .proxy(Proxy.NO_PROXY).protocols(listOf(Protocol.HTTP_1_1))
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            // OkHttp can replay a 503 with Retry-After: 0 even when connection retries
            // are disabled. Suppress that follow-up for these non-idempotent commands.
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                if (response.code == 503) response.newBuilder().header("Retry-After", "86400").build() else response
            }
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            .connectTimeout(connectTimeoutMillis, TimeUnit.MILLISECONDS).readTimeout(readTimeoutMillis, TimeUnit.MILLISECONDS)
            .writeTimeout(readTimeoutMillis, TimeUnit.MILLISECONDS).callTimeout(callTimeoutMillis, TimeUnit.MILLISECONDS)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
            .build()
        val request = Request.Builder().url(endpoint.baseUrl.newBuilder().encodedPath(path).build())
            .put(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .apply { if (auth != null) header("AUTH", auth) }.build()
        try {
            return suspendCancellableCoroutine { continuation ->
                val call = client.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) { continuation.resumeWithException(e) }
                    override fun onResponse(call: Call, response: Response) {
                        try {
                            val result = response.use { parseResponse(it) }
                            continuation.resume(result)
                        } catch (e: Exception) { continuation.resumeWithException(e) }
                    }
                })
            }
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun parseResponse(response: Response): JSONObject {
        if (response.code == 401) throw TvException(TvErrorKind.AUTH_REJECTED)
        if (response.code == 403) throw TvException(TvErrorKind.PERMISSION_DENIED)
        if (!response.isSuccessful) throw TvException(TvErrorKind.PROTOCOL)
        try {
            val body = response.body ?: throw TvException(TvErrorKind.PROTOCOL)
            val source = body.source()
            // Bound untrusted TV responses to avoid retaining arbitrarily large bodies.
            if (source.request(65_537)) throw TvException(TvErrorKind.PROTOCOL)
            val json = JSONObject(source.readUtf8())
            val status = json.optJSONObject("STATUS") ?: throw TvException(TvErrorKind.PROTOCOL)
            val result = status.opt("RESULT") as? String ?: throw TvException(TvErrorKind.PROTOCOL)
            if (result != "SUCCESS") {
                val detail = status.opt("DETAIL") as? String ?: ""
                val combined = "$result $detail".uppercase()
                throw TvException(when {
                    combined.contains("CHALLENGE_INCORRECT") || combined.contains("INVALID_PIN") -> TvErrorKind.INVALID_PIN
                    combined.contains("AUTH") || combined.contains("UNAUTHORIZED") -> TvErrorKind.AUTH_REJECTED
                    combined.contains("DENIED") || combined.contains("BLOCKED") || combined.contains("MAX_CHALLENGES") -> TvErrorKind.PERMISSION_DENIED
                    else -> TvErrorKind.PROTOCOL
                })
            }
            return json
        } catch (_: JSONException) { throw TvException(TvErrorKind.PROTOCOL) }
    }

    private fun tlsContext(accepted: String?): SSLContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(pinTrustManager(accepted)), SecureRandom())
    }

    // TOFU intentionally uses exact leaf identity instead of CA/name/expiry validation:
    // inspection observes only; authenticated requests require the user-enrolled fingerprint.
    private fun pinTrustManager(accepted: String?) = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) { throw CertificateException("Client certificates unsupported") }
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (chain.isEmpty()) throw CertificateException("Missing certificate")
            if (accepted != null && !fingerprint(chain[0]).equals(accepted, true)) throw CertificateException("Certificate mismatch")
        }
    }

    private fun fingerprint(cert: X509Certificate): String = MessageDigest.getInstance("SHA-256")
        .digest(cert.encoded).joinToString("") { "%02x".format(it.toInt() and 255) }
}
