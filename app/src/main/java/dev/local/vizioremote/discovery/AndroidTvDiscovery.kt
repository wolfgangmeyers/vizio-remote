package dev.local.vizioremote.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** ~6 seconds total: mDNS first (4s), then bounded SSDP (2s) only if no mDNS result. */
class AndroidTvDiscovery(context: Context) : TvDiscovery {
    private val app = context.applicationContext
    private val mutex = Mutex()
    override suspend fun discover(): List<DiscoveredTv> = mutex.withLock {
        val manager = app.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val found = if (manager != null) collectNsd(AndroidNsdScan(manager), 4000) else emptyList()
        if (found.isNotEmpty()) return@withLock found
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("vizio-discovery")
        try {
            lock?.setReferenceCounted(false)
            lock?.acquire()
            discoverSsdp()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        } finally {
            if (lock?.isHeld == true) lock.release()
        }
    }
}

@Suppress("DEPRECATION")
private class AndroidNsdScan(private val manager: NsdManager) : NsdScan {
    // Legacy Android has no cancellation API for resolveService. Scope bookkeeping to
    // this scan so a missing platform callback cannot poison all future scans. Android
    // rejects any still-active platform overlap via onResolveFailed; queued work stays bounded.
    private val legacyResolveBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val services = linkedMapOf<String, NsdServiceInfo>()
    private var closed = false
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Synchronized override fun start(events: NsdEvents) {
        for (type in nsdTypes) {
            val callback = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String) = Unit
                override fun onDiscoveryStopped(type: String) = Unit
                override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
                override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
                override fun onServiceLost(info: NsdServiceInfo) = Unit
                override fun onServiceFound(info: NsdServiceInfo) {
                    synchronized(this@AndroidNsdScan) {
                        if (closed || services.size >= 64 || info.serviceType.trim('.') !in nsdTypes) return
                        val id = "${info.serviceType.trim('.')}:${info.serviceName}"
                        if (services.putIfAbsent(id, info) == null) events.found(id)
                    }
                }
            }
            listeners += callback
            try { manager.discoverServices("$type.", NsdManager.PROTOCOL_DNS_SD, callback) }
            catch (_: Exception) { /* The other service type may still be available. */ }
        }
    }
    @Synchronized override fun resolve(id: String, done: (DiscoveredTv?) -> Unit) {
        if (closed) return
        val info = services[id] ?: return done(null)
        if (!legacyResolveBusy.compareAndSet(false, true)) return done(null)
        try {
            manager.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                    legacyResolveBusy.set(false)
                    done(null)
                }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    legacyResolveBusy.set(false)
                    synchronized(this@AndroidNsdScan) {
                        if (closed) return
                        scope.launch {
                            val tv = info.host?.hostAddress?.let { host ->
                                nsdCandidate(info.serviceType, info.serviceName, host, info.port,
                                    info.attributes.mapValues { it.value.toString(Charsets.UTF_8) }, ::probeVizio)
                            }
                            done(tv)
                        }
                    }
                }
            })
        } catch (_: Exception) {
            legacyResolveBusy.set(false)
            done(null)
        }
    }
    @Synchronized override fun close() {
        if (closed) return
        closed = true
        legacyResolveBusy.set(false)
        services.clear()
        scope.cancel()
        listeners.forEach { try { manager.stopServiceDiscovery(it) } catch (_: Exception) { } }
        listeners.clear()
    }
}
