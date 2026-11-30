package dev.local.vizioremote.discovery

import java.net.InetAddress
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** Candidates only: discovery never authenticates, enrolls trust, or pairs a TV. */
interface TvDiscovery { suspend fun discover(): List<DiscoveredTv> }
data class DiscoveredTv(val name: String, val host: String, val port: Int)

internal interface NsdEvents { fun found(id: String) }
internal interface NsdScan : AutoCloseable {
    fun start(events: NsdEvents)
    fun resolve(id: String, done: (DiscoveredTv?) -> Unit)
    override fun close()
}
private sealed interface Event {
    data class Found(val id: String) : Event
    data class Resolved(val tv: DiscoveredTv?) : Event
}

/** One consumer owns queue/results; callbacks only offer bounded events. */
internal suspend fun collectNsd(scan: NsdScan, durationMs: Long): List<DiscoveredTv> {
    val events = Channel<Event>(128)
    val results = linkedMapOf<Pair<String, Int>, DiscoveredTv>()
    val seen = mutableSetOf<String>()
    val pending = ArrayDeque<String>()
    var resolving = false
    try {
        withTimeoutOrNull(durationMs) {
            scan.start(object : NsdEvents {
                override fun found(id: String) { events.trySend(Event.Found(id)) }
            })
            for (event in events) {
                when (event) {
                    is Event.Found -> if (seen.size < 64 && seen.add(event.id)) pending.add(event.id)
                    is Event.Resolved -> {
                        resolving = false
                        event.tv?.let(::validTv)?.let { results.putIfAbsent(it.host to it.port, it) }
                    }
                }
                if (!resolving && pending.isNotEmpty()) {
                    resolving = true
                    scan.resolve(pending.removeFirst()) { events.trySend(Event.Resolved(it)) }
                }
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        // NSD unavailable/permission denied: caller retains manual entry and fallback.
    } finally {
        events.close()
        try { scan.close() } catch (_: Exception) { }
    }
    return results.values.toList()
}

/** No DNS lookups: only RFC1918, link-local, and IPv6 ULA literal unicast addresses. */
internal fun localAddress(host: String): InetAddress? = try {
    require('%' !in host) // Protocol Endpoint does not support scoped IPv6 literals.
    val bare = host
    val address = when {
        ':' in bare && bare.matches(Regex("[0-9a-fA-F:.]+")) -> InetAddress.getByName(host)
        bare.matches(Regex("[0-9]+(\\.[0-9]+){3}")) && bare.split('.').all { it.toIntOrNull() in 0..255 } -> InetAddress.getByName(host)
        else -> null
    }
    address?.takeIf {
        !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isMulticastAddress &&
            (it.isSiteLocalAddress || it.isLinkLocalAddress || (it.address.size == 16 && (it.address[0].toInt() and 0xfe) == 0xfc))
    }
} catch (_: Exception) { null }

internal fun validTv(tv: DiscoveredTv): DiscoveredTv? {
    if (tv.port !in 1..65535) return null
    val address = localAddress(tv.host) ?: return null
    val name = tv.name.filterNot { it.isISOControl() }.trim().take(128).ifEmpty { "VIZIO TV" }
    return DiscoveredTv(name, address.hostAddress ?: return null, tv.port)
}
