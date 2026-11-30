package dev.local.vizioremote.discovery

import java.net.*
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import kotlinx.coroutines.*

internal const val DIAL = "urn:dial-multiscreen-org:device:dial:1"
internal const val KINOMA = "urn:schemas-kinoma-com:device:shell:1"
private const val MAX_XML = 32768

internal fun descriptionUrl(reply: String, sender: InetAddress): URI? = try {
    require(reply.length <= 8192 && reply.lineSequence().first().trim() == "HTTP/1.1 200 OK")
    val headers = mutableMapOf<String, String>()
    reply.lineSequence().drop(1).filter { it.contains(':') }.forEach {
        val key = it.substringBefore(':').trim().lowercase(Locale.ROOT)
        require(!headers.containsKey(key))
        headers[key] = it.substringAfter(':').trim()
    }
    require(headers["st"] in setOf(DIAL, KINOMA))
    val uri = URI(headers["location"] ?: "")
    require(uri.scheme == "http" && uri.rawUserInfo == null && uri.rawFragment == null)
    require(uri.port == -1 || uri.port in 1..65535)
    val address = localAddress(uri.host?.removePrefix("[")?.removeSuffix("]") ?: "")
    require(address != null && address == sender)
    uri
} catch (_: Exception) { null }

internal fun descriptionName(xml: String): String? = try {
    require(xml.length <= MAX_XML && !xml.contains("<!DOCTYPE", true) && !xml.contains("<!ENTITY", true))
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        isExpandEntityReferences = false
    }
    val builder = factory.newDocumentBuilder()
    builder.setEntityResolver { _, _ -> throw IllegalArgumentException("External entity") }
    builder.setErrorHandler(DefaultHandler())
    val doc = builder.parse(InputSource(StringReader(xml)))
    val devices = doc.getElementsByTagNameNS("*", "device")
    var result: String? = null
    for (i in 0 until devices.length) {
        val device = devices.item(i)
        var manufacturer = ""
        var name = "VIZIO TV"
        val children = device.childNodes
        for (j in 0 until children.length) {
            val node = children.item(j)
            when (node.localName ?: node.nodeName) {
                "manufacturer" -> manufacturer = node.textContent.trim()
                "friendlyName" -> name = node.textContent
            }
        }
        if (manufacturer.equals("VIZIO", true) || manufacturer.equals("VIZIO, Inc.", true)) {
            result = name; break
        }
    }
    result
} catch (_: Exception) { null }

/** Two requests total, at most 32 datagrams and four same-sender description fetches. */
internal suspend fun discoverSsdp(): List<DiscoveredTv> = withContext(Dispatchers.IO) {
    val deadline = System.nanoTime() + 2_000_000_000L
    val results = linkedMapOf<Pair<String, Int>, DiscoveredTv>()
    val seen = mutableSetOf<InetAddress>()
    DatagramSocket().use { socket ->
        socket.soTimeout = 150
        for (target in listOf(DIAL, KINOMA)) {
            ensureActive()
            val request = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: $target\r\n\r\n".toByteArray(Charsets.US_ASCII)
            socket.send(DatagramPacket(request, request.size, InetAddress.getByName("239.255.255.250"), 1900))
        }
        var packets = 0
        var fetches = 0
        while (System.nanoTime() < deadline && packets < 32) {
            ensureActive()
            val packet = DatagramPacket(ByteArray(8192), 8192)
            try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
            packets++
            val uri = descriptionUrl(String(packet.data, 0, packet.length, Charsets.US_ASCII), packet.address) ?: continue
            if (fetches >= 4 || packet.address in seen) continue
            fetches++
            val remaining = ((deadline - System.nanoTime()) / 1_000_000).toInt()
            if (remaining < 50) break
            fetchDescription(uri, minOf(remaining, 250))?.let { name ->
                seen.add(packet.address)
                // DIAL's HTTP port is NOT the control port. Offer documented SmartCast default;
                // legacy 9000 remains available via manual entry (never probe/pair automatically).
                validTv(DiscoveredTv(name, packet.address.hostAddress ?: "", 7345))?.let {
                    results.putIfAbsent(it.host to it.port, it)
                }
            }
        }
    }
    results.values.toList()
}

/** Public SSDP metadata only: direct same-sender socket, never a PIN/token or proxy. */
internal fun fetchDescription(uri: URI, timeout: Int): String? = try {
    Socket(Proxy.NO_PROXY).use { socket ->
        socket.connect(InetSocketAddress(uri.host, if (uri.port == -1) 80 else uri.port), timeout)
        socket.soTimeout = timeout
        val path = uri.rawPath.ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
        require(path.none { it == '\r' || it == '\n' })
        socket.getOutputStream().write(("GET $path HTTP/1.0\r\nHost: ${uri.rawAuthority}\r\nConnection: close\r\nAccept-Encoding: identity\r\n\r\n").toByteArray(Charsets.US_ASCII))
        val output = java.io.ByteArrayOutputStream()
        var expected: Int? = null
        val buffer = ByteArray(2048)
        val deadline = System.nanoTime() + timeout * 1_000_000L
        while (output.size() <= MAX_XML + 8192 && System.nanoTime() < deadline) {
            val n = socket.getInputStream().read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            val current = output.toString("UTF-8")
            val boundary = current.indexOf("\r\n\r\n")
            if (boundary >= 0 && expected == null) {
                require(boundary <= 8192)
                val lengths = current.substring(0, boundary).lineSequence().drop(1)
                    .filter { it.startsWith("Content-Length:", true) }.toList()
                require(lengths.size <= 1)
                if (lengths.isNotEmpty()) {
                    val length = lengths.single().substringAfter(":").trim().toInt()
                    require(length in 0..MAX_XML); expected = boundary + 4 + length
                }
            }
            if (expected != null && output.size() >= expected!!) break
        }
        require(output.size() <= MAX_XML + 8192 && System.nanoTime() < deadline)
        require(expected == null || output.size() == expected)
        val reply = output.toString("UTF-8")
        val split = reply.indexOf("\r\n\r\n")
        require(split in 1..8192)
        val headers = reply.substring(0, split)
        require(headers.lineSequence().first().matches(Regex("HTTP/1\\.[01] 200(?: .*)?")))
        require(!headers.contains("transfer-encoding:", true) && !headers.contains("content-encoding:", true))
        descriptionName(reply.substring(split + 4))
    }
} catch (_: Exception) { null }
