package dev.local.vizioremote.protocol

import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class ProtocolTest {
    @Test fun endpointValidationAndNormalization() {
        assertEquals("tv.local", Endpoint("TV.LOCAL").host)
        assertEquals("::1", Endpoint("[::1]", 1).host)
        assertEquals(65535, Endpoint("192.168.1.3", 65535).port)
        listOf("https://tv", "tv/path", "user@tv", "tv?x", "tv#x", "tv:7345", "", "tv host", "tv\\evil", "256.1.2.3", "tv%20x").forEach {
            try { Endpoint(it); fail("accepted $it") } catch (_: IllegalArgumentException) { }
        }
        listOf(0, -1, 65536).forEach { try { Endpoint("tv", it); fail() } catch (_: IllegalArgumentException) {} }
    }

    private fun withTv(block: suspend (MockWebServer, Endpoint, OkHttpTvClient, String) -> Unit) = runBlocking {
        val cert = HeldCertificate.Builder().commonName("unrelated-name").build()
        val server = MockWebServer()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        server.start()
        try {
            val endpoint = Endpoint("localhost", server.port)
            val client = OkHttpTvClient(callTimeoutMillis = 800)
            val fingerprint = client.probeCertificate(endpoint)
            assertTrue(fingerprint.matches(Regex("[0-9a-f]{64}")))
            assertEquals(0, server.requestCount) // TLS-only probe sends neither HTTP nor secrets.
            block(server, endpoint, client, fingerprint)
        } finally { server.shutdown() }
    }
    private fun ok(item: String = "{}") = MockResponse().setBody("""{"STATUS":{"RESULT":"SUCCESS"},"ITEM":$item}""")
    private suspend fun error(kind: TvErrorKind, block: suspend () -> Unit) {
        try { block(); fail("expected $kind") } catch (e: TvException) { assertEquals(kind, e.kind) }
    }

    @Test fun exactPairingProtocolPreservesTypesAndLeadingZeroPin() = withTv { s, e, c, f ->
        s.enqueue(ok("""{"PAIRING_REQ_TOKEN":123456,"CHALLENGE_TYPE":"special"}"""))
        val challenge = c.startPairing(e, f, "stable-uuid", "My Remote")
        val start = s.takeRequest()
        assertEquals("PUT", start.method); assertEquals("/pairing/start", start.path)
        assertEquals("application/json; charset=utf-8", start.getHeader("Content-Type"))
        assertNull(start.getHeader("AUTH"))
        val startBody = JSONObject(start.body.readUtf8())
        assertEquals(setOf("DEVICE_ID", "DEVICE_NAME"), startBody.keySet())
        assertEquals("stable-uuid", startBody.getString("DEVICE_ID"))
        assertEquals("My Remote", startBody.getString("DEVICE_NAME"))
        assertEquals(123456, challenge.requestToken)
        assertEquals("special", challenge.challengeType)
        s.enqueue(ok("""{"AUTH_TOKEN":"secret"}"""))
        assertEquals("secret", c.finishPairing(e, f, "stable-uuid", challenge, "0123"))
        val finish = s.takeRequest(); assertEquals("/pairing/pair", finish.path)
        val body = JSONObject(finish.body.readUtf8())
        assertEquals(4, body.length()); assertEquals("stable-uuid", body.getString("DEVICE_ID"))
        assertEquals(123456, body.get("PAIRING_REQ_TOKEN")); assertEquals("special", body.get("CHALLENGE_TYPE"))
        assertEquals("0123", body.get("RESPONSE_VALUE"))
        s.enqueue(ok()); c.cancelPairing(e, f, "stable-uuid", challenge)
        val cancel = s.takeRequest(); assertEquals("/pairing/cancel", cancel.path)
        val cancelBody = JSONObject(cancel.body.readUtf8())
        assertEquals(4, cancelBody.length())
        assertEquals("stable-uuid", cancelBody.get("DEVICE_ID"))
        assertEquals(123456, cancelBody.get("PAIRING_REQ_TOKEN"))
        assertEquals("special", cancelBody.get("CHALLENGE_TYPE"))
        assertEquals("1111", cancelBody.get("RESPONSE_VALUE"))
    }

    @Test fun allNineExactKeyMappings() = withTv { s, e, c, f ->
        val mappings = listOf(3 to 8, 3 to 0, 3 to 1, 3 to 7, 3 to 2, 4 to 8, 4 to 0, 5 to 1, 5 to 0)
        assertEquals(mappings.size, RemoteKey.entries.size)
        RemoteKey.entries.forEachIndexed { i, key ->
            s.enqueue(ok()); c.sendKey(e, f, "auth-secret", key)
            val request = s.takeRequest(); assertEquals("/key_command/", request.path)
            assertEquals("PUT", request.method); assertEquals("auth-secret", request.getHeader("AUTH"))
            val json = JSONObject(request.body.readUtf8()); assertEquals(1, json.length())
            val keys = json.getJSONArray("KEYLIST"); assertEquals(1, keys.length())
            val k = keys.getJSONObject(0); assertEquals(3, k.length())
            assertEquals(mappings[i].first, k.getInt("CODESET")); assertEquals(mappings[i].second, k.getInt("CODE"))
            assertEquals("KEYPRESS", k.getString("ACTION"))
        }
    }

    @Test fun statusAndMalformedResponsesNeverCountAsSuccess() = withTv { s, e, c, f ->
        listOf("{}", "not json", "{\"STATUS\":{}}", """{"STATUS":{"RESULT":true}}""").forEach {
            s.enqueue(MockResponse().setBody(it))
            error(TvErrorKind.PROTOCOL) { c.sendKey(e, f, "token", RemoteKey.UP) }
        }
        listOf("CHALLENGE_INCORRECT" to TvErrorKind.INVALID_PIN, "INVALID_AUTH_TOKEN" to TvErrorKind.AUTH_REJECTED,
            "PAIRING_DENIED" to TvErrorKind.PERMISSION_DENIED, "FAILURE" to TvErrorKind.PROTOCOL).forEach { (status, kind) ->
            s.enqueue(MockResponse().setBody("""{"STATUS":{"RESULT":"$status","DETAIL":"private"}}"""))
            error(kind) { c.sendKey(e, f, "token", RemoteKey.UP) }
        }
        s.enqueue(MockResponse().setResponseCode(401)); error(TvErrorKind.AUTH_REJECTED) { c.sendKey(e, f, "token", RemoteKey.UP) }
        s.enqueue(ok()); error(TvErrorKind.PROTOCOL) { c.startPairing(e, f, "id", "name") }
        s.enqueue(ok("""{"AUTH_TOKEN":4}""")); error(TvErrorKind.PROTOCOL) { c.finishPairing(e, f, "id", PairingChallenge(1, 1), "0123") }
    }

    @Test fun untrustedAndChangedCertificateRejectBeforeHttp() = withTv { s, e, c, _ ->
        error(TvErrorKind.TLS) { c.sendKey(e, "0".repeat(64), "secret", RemoteKey.UP) }
        try { c.sendKey(e, "", "secret", RemoteKey.UP); fail() } catch (_: IllegalArgumentException) {}
        assertEquals(0, s.requestCount)
    }

    @Test fun redirectsAreNotFollowedAndTimeoutsNotRetried() = withTv { s, e, c, f ->
        val other = MockWebServer(); other.start()
        try {
            s.enqueue(MockResponse().setResponseCode(307).addHeader("Location", other.url("/leak")))
            error(TvErrorKind.PROTOCOL) { c.sendKey(e, f, "secret", RemoteKey.UP) }
            assertEquals(0, other.requestCount)
            s.enqueue(ok().setBodyDelay(2, TimeUnit.SECONDS))
            error(TvErrorKind.TIMEOUT) { c.sendKey(e, f, "secret", RemoteKey.UP) }
            assertEquals(2, s.requestCount)
        } finally { other.shutdown() }
    }

    @Test fun serviceUnavailableRetryAfterZeroIsNeverReplayed() = withTv { s, e, c, f ->
        s.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "0"))
        s.enqueue(ok())
        error(TvErrorKind.PROTOCOL) { c.sendKey(e, f, "secret", RemoteKey.UP) }
        assertEquals(1, s.requestCount)
    }

    @Test fun changedLeafOnSameEndpointIsRejected() = withTv { s, e, c, f ->
        val replacement = HeldCertificate.Builder().commonName("replacement").build()
        s.useHttps(HandshakeCertificates.Builder().heldCertificate(replacement).build().sslSocketFactory(), false)
        error(TvErrorKind.TLS) { c.sendKey(e, f, "secret", RemoteKey.UP) }
        assertEquals(0, s.requestCount)
        assertNotEquals(f, c.probeCertificate(e))
    }

    @Test fun serviceErrorsAndMissingFields() = withTv { s, e, c, f ->
        s.enqueue(MockResponse().setResponseCode(403))
        error(TvErrorKind.PERMISSION_DENIED) { c.sendKey(e, f, "secret", RemoteKey.UP) }
        listOf("{}", "{\"PAIRING_REQ_TOKEN\":null,\"CHALLENGE_TYPE\":1}", "{\"PAIRING_REQ_TOKEN\":{},\"CHALLENGE_TYPE\":1}").forEach {
            s.enqueue(ok(it)); error(TvErrorKind.PROTOCOL) { c.startPairing(e, f, "id", "name") }
        }
    }

    @Test fun concurrentWorkIsRejectedInsteadOfQueued() = withTv { s, e, c, f ->
        s.enqueue(ok().setBodyDelay(300, TimeUnit.MILLISECONDS))
        coroutineScope {
            val first = async { c.sendKey(e, f, "token", RemoteKey.UP) }
            withContext(Dispatchers.IO) { s.takeRequest() }
            error(TvErrorKind.BUSY) { c.sendKey(e, f, "token", RemoteKey.DOWN) }
            first.await()
        }
        assertEquals(1, s.requestCount)
    }
    @Test fun inspectionDeadlineAndCancellationCloseSocket() = runBlocking {
        java.net.ServerSocket(0).use { server ->
            val peer = async(Dispatchers.IO) { server.accept().use { socket -> socket.soTimeout = 1500; while (socket.getInputStream().read() != -1) { } } }
            val c = OkHttpTvClient(connectTimeoutMillis = 500, readTimeoutMillis = 500, callTimeoutMillis = 100)
            error(TvErrorKind.TIMEOUT) { c.probeCertificate(Endpoint("127.0.0.1", server.localPort)) }
            withTimeout(2000) { peer.await() }
        }
        java.net.ServerSocket(0).use { server ->
            val accepted = CompletableDeferred<Unit>()
            val peer = async(Dispatchers.IO) { server.accept().use { socket -> accepted.complete(Unit); socket.soTimeout=1500; while(socket.getInputStream().read()!=-1) { } } }
            val probe = launch { OkHttpTvClient().probeCertificate(Endpoint("127.0.0.1", server.localPort)) }
            accepted.await(); probe.cancelAndJoin(); withTimeout(2000) { peer.await() }
        }
    }
}
