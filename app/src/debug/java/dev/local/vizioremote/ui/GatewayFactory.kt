package dev.local.vizioremote.ui

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.delay

/** Only compiled into debug APKs. No fake switch or fake implementation in release. */
object GatewayFactory {
    fun discovery(context: Context, intent: Intent): dev.local.vizioremote.discovery.TvDiscovery = if (intent.getBooleanExtra("dev.local.vizioremote.FAKE_TV", false)) object : dev.local.vizioremote.discovery.TvDiscovery { override suspend fun discover(): List<dev.local.vizioremote.discovery.DiscoveredTv> { delay(150); return listOf(dev.local.vizioremote.discovery.DiscoveredTv("Living Room TV", "192.168.1.20", 7345)) } } else dev.local.vizioremote.discovery.AndroidTvDiscovery(context)

    fun create(context: Context, intent: Intent): RemoteGateway =
        if (intent.getBooleanExtra("dev.local.vizioremote.FAKE_TV", false))
            FakeTvGateway(intent.getBooleanExtra("dev.local.vizioremote.FAKE_ERROR", false))
        else RealRemoteGateway(context)
}

private class FakeTvGateway(private val commandError: Boolean) : RemoteGateway {
    override var endpointLabel = ""
        private set
    private var trusted = false
    private var challenge = false
    override suspend fun restore() = false
    override suspend fun inspect(host: String, port: String): String {
        delay(150)
        endpointLabel = try { dev.local.vizioremote.protocol.Endpoint(host, port.toIntOrNull() ?: 0).toString() } catch (_: IllegalArgumentException) { throw UiFailure("Enter a valid TV address and port.") }
        return "ab".repeat(32)
    }
    override suspend fun pair() { delay(150); trusted = true; challenge = true }
    override suspend fun finish(pin: String) {
        check(trusted && challenge)
        delay(150)
        if (pin != "0123") throw UiFailure("Incorrect PIN. Try again. Debug TV PIN: 0123.")
        challenge = false
    }
    override suspend fun cancel() { challenge = false; trusted = false }
    override suspend fun send(key: NavigationKey) {
        delay(350)
        if (commandError) throw UiFailure("TV timed out. Check your network and try again.")
    }
    override suspend fun forget() { challenge = false; trusted = false; endpointLabel = "" }
}
