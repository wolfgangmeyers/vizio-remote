package dev.local.vizioremote.discovery

import java.net.ServerSocket
import java.net.URI
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class DescriptionFetchTest {
    private fun response(reply: String, block: (URI) -> Unit) {
        ServerSocket(0).use { server ->
            val worker = thread {
                server.accept().use { socket ->
                    socket.soTimeout = 1000
                    val input = socket.getInputStream().bufferedReader()
                    val first = input.readLine()
                    assertEquals("GET /description.xml HTTP/1.0", first)
                    while (!input.readLine().isNullOrEmpty()) { }
                    socket.getOutputStream().write(reply.toByteArray())
                }
            }
            block(URI("http://127.0.0.1:${server.localPort}/description.xml"))
            worker.join(1500)
            assertFalse(worker.isAlive)
        }
    }
    @Test fun acceptsBoundedPublicXmlAndRejectsRedirectAndEncoding() {
        val xml = "<root><device><manufacturer>VIZIO</manufacturer><friendlyName>TV</friendlyName></device></root>"
        response("HTTP/1.0 200 OK\r\nContent-Length: ${xml.length}\r\n\r\n$xml") { assertEquals("TV", fetchDescription(it, 500)) }
        response("HTTP/1.0 302 Found\r\nLocation: http://elsewhere/\r\n\r\n") { assertNull(fetchDescription(it, 500)) }
        response("HTTP/1.0 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n$xml") { assertNull(fetchDescription(it, 500)) }
        response("HTTP/1.0 200 OK\r\n\r\n" + "x".repeat(42000)) { assertNull(fetchDescription(it, 500)) }
    }
}
