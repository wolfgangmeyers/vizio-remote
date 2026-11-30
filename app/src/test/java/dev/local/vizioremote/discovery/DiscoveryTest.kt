package dev.local.vizioremote.discovery

import java.net.InetAddress
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryTest {
    private class Fake : NsdScan {
        lateinit var events: NsdEvents
        val requests = mutableListOf<String>()
        var closes = 0
        var completion: ((DiscoveredTv?) -> Unit)? = null
        override fun start(events: NsdEvents) { this.events = events }
        override fun resolve(id: String, done: (DiscoveredTv?) -> Unit) { requests += id; completion = done }
        override fun close() { closes++ }
    }
    @Test fun `resolves serially deduplicates endpoints and stops at deadline`() = runTest {
        val fake = Fake()
        val scan = async { collectNsd(fake, 1000) }
        runCurrent()
        fake.events.found("one"); fake.events.found("two"); fake.events.found("two")
        runCurrent()
        assertEquals(listOf("one"), fake.requests)
        fake.completion!!(DiscoveredTv("TV", "192.168.1.2", 7345)); runCurrent()
        assertEquals(listOf("one", "two"), fake.requests)
        fake.completion!!(DiscoveredTv("Duplicate", "192.168.1.2", 7345)); runCurrent()
        advanceTimeBy(1000); runCurrent()
        assertEquals(listOf(DiscoveredTv("TV", "192.168.1.2", 7345)), scan.await())
        assertEquals(1, fake.closes)
        fake.events.found("late"); assertEquals(2, fake.requests.size)
    }
    @Test fun `cancellation closes outstanding resolution`() = runTest {
        val fake = Fake(); val scan = launch { collectNsd(fake, 1000) }
        runCurrent(); fake.events.found("one"); runCurrent()
        scan.cancelAndJoin(); assertEquals(1, fake.closes)
        fake.completion!!(DiscoveredTv("late", "192.168.1.2", 7345))
    }
    @Test fun `announcement flood is bounded and invalid endpoints discarded`() = runTest {
        val fake = Fake(); val scan = async { collectNsd(fake, 1000) }; runCurrent()
        repeat(10000) { fake.events.found("$it") }; runCurrent()
        repeat(100) { fake.completion?.invoke(DiscoveredTv("bad", "127.0.0.1", 7345)); runCurrent() }
        advanceTimeBy(1000); runCurrent()
        assertTrue(scan.await().isEmpty()); assertTrue(fake.requests.size <= 64)
    }
    @Test fun `stalled resolver never overlaps and deadline still closes scan`() = runTest {
        val fake = Fake(); val scan = async { collectNsd(fake, 1000) }; runCurrent()
        fake.events.found("stuck"); fake.events.found("queued"); runCurrent()
        advanceTimeBy(1000); runCurrent()
        assertTrue(scan.await().isEmpty())
        assertEquals(listOf("stuck"), fake.requests)
        assertEquals(1, fake.closes)
    }
    @Test fun `failed resolution advances to next candidate`() = runTest {
        val fake = Fake(); val scan = async { collectNsd(fake, 1000) }; runCurrent()
        fake.events.found("bad"); fake.events.found("good"); runCurrent()
        fake.completion!!(null); runCurrent()
        fake.completion!!(DiscoveredTv("Good", "192.168.1.4", 9000)); runCurrent()
        advanceTimeBy(1000); runCurrent()
        assertEquals(9000, scan.await().single().port)
    }
    @Test fun `start failure still cleans up`() = runTest {
        var closed = false
        val result = collectNsd(object : NsdScan {
            override fun start(events: NsdEvents) { throw IllegalStateException() }
            override fun resolve(id: String, done: (DiscoveredTv?) -> Unit) = Unit
            override fun close() { closed = true }
        }, 100)
        assertTrue(result.isEmpty()); assertTrue(closed)
    }
    @Test fun `only literal local unicast endpoints accepted`() {
        for (host in listOf("127.0.0.1", "0.0.0.0", "8.8.8.8", "224.0.0.1", "example.com", "::1")) {
            assertNull(localAddress(host))
        }
        assertNotNull(localAddress("192.168.1.3")); assertNotNull(localAddress("fd12::1"))
        assertNull(validTv(DiscoveredTv("bad", "192.168.1.3", 0)))
    }
    @Test fun `ssdp filters target and pins description to packet sender`() {
        val sender = InetAddress.getByName("192.168.1.2")
        fun reply(location: String, st: String = DIAL) = "HTTP/1.1 200 OK\r\nST: $st\r\nLOCATION: $location\r\n\r\n"
        assertNotNull(descriptionUrl(reply("http://192.168.1.2:8008/ssdp.xml"), sender))
        for (url in listOf("http://192.168.1.3/x", "http://localhost/x", "file:///x", "http://user@192.168.1.2/x", "http://127.0.0.1/x", "http://192.168.1.2/x#fragment")) {
            assertNull(descriptionUrl(reply(url), sender))
        }
        assertNull(descriptionUrl(reply("http://192.168.1.2/x", "ssdp:all"), sender))
    }
    @Test fun `description requires VIZIO and rejects DTD entity oversized XML`() {
        fun xml(m: String) = "<root><device><manufacturer>$m</manufacturer><friendlyName>Living room</friendlyName></device></root>"
        assertEquals("Living room", descriptionName(xml("VIZIO")))
        assertNull(descriptionName(xml("Other")))
        assertNull(descriptionName("<!DOCTYPE root [<!ENTITY x SYSTEM 'file:///etc/passwd'>]>" + xml("&x;")))
        assertNull(descriptionName(" ".repeat(40000) + xml("VIZIO")))
    }
}
