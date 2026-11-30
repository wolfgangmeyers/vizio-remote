package dev.local.vizioremote.discovery

import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CastDiscoveryTest {
    @Test fun `physical cast advert uses friendly name and control port only after verification`() = runTest {
        var calls = 0
        val tv = nsdCandidate("_googlecast._tcp.", "cast-id", "192.168.1.100", 8009,
            mapOf("fn" to "Living Room", "md" to "V4K50M-0810")) { host, port ->
            calls++; assertEquals("192.168.1.100", host); assertEquals(7345, port); true
        }
        assertEquals(DiscoveredTv("Living Room", "192.168.1.100", 7345), tv)
        assertEquals(1, calls)
    }
    @Test fun `Android resolved service leading dot is normalized`() = runTest {
        assertEquals(DiscoveredTv("Living Room", "192.168.1.100", 7345),
            nsdCandidate("._googlecast._tcp", "id", "192.168.1.100", 8009, mapOf("fn" to "Living Room")) { _, _ -> true })
    }
    @Test fun `native keeps advertised port and name without probing`() = runTest {
        assertEquals(DiscoveredTv("Bedroom", "192.168.1.100", 9000),
            nsdCandidate("_viziocast._tcp", "id", "192.168.1.100", 9000, mapOf("name" to "Bedroom")) { _, _ -> error("probe") })
    }
    @Test fun `unknown invalid and unrelated cast never listed`() = runTest {
        for ((type, host) in listOf("_other._tcp" to "192.168.1.100", "_googlecast._tcp" to "8.8.8.8")) {
            assertNull(nsdCandidate(type, "id", host, 8009, emptyMap()) { _, _ -> error("probe") })
        }
        assertNull(nsdCandidate("_googlecast._tcp", "VIZIO", "192.168.1.100", 8009, mapOf("md" to "VIZIO")) { _, _ -> false })
        assertNull(nsdCandidate("_googlecast._tcp", "id", "192.168.1.100", 8009, emptyMap()) { _, _ -> throw java.io.IOException() })
    }
    @Test fun `verification has deadline cleanup and propagates cancellation`() = runTest {
        var cleaned = 0
        suspend fun candidate(): DiscoveredTv? = nsdCandidate("_googlecast._tcp", "id", "192.168.1.100", 8009, emptyMap()) { _, _ ->
            try { awaitCancellation() } finally { cleaned++ }
        }
        val timed = async { candidate() }; advanceUntilIdle()
        assertNull(timed.await()); assertEquals(1, cleaned)
        val cancelled = launch { candidate() }; runCurrent(); cancelled.cancelAndJoin()
        assertEquals(2, cleaned)
    }
    @Test fun `fallback name sanitized and empty friendly name ignored`() = runTest {
        assertEquals("cast-id", nsdCandidate("_googlecast._tcp", "cast-id", "192.168.1.100", 8009, mapOf("fn" to " ")) { _, _ -> true }!!.name)
        assertEquals("Living Room", nsdCandidate("_googlecast._tcp", "id", "192.168.1.100", 8009, mapOf("fn" to "Living\n Room")) { _, _ -> true }!!.name)
    }
    @Test fun `certificate requires exact organization not CN or substring`() {
        assertTrue(isVizioSubject(X500Principal("CN=MT5581.prod.vizio.com,O=VIZIO Inc")))
        for (dn in listOf("CN=VIZIO Inc,O=Google LLC", "CN=MT5581.prod.vizio.com", "O=Not VIZIO Inc", "CN=foo\\,O=VIZIO Inc")) {
            assertFalse(dn, isVizioSubject(X500Principal(dn)))
        }
    }
}
