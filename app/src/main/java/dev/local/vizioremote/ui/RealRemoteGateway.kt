package dev.local.vizioremote.ui

import android.content.Context
import dev.local.vizioremote.protocol.*
import dev.local.vizioremote.storage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class RealRemoteGateway(private val store: SettingsStore, private val client: TvClient) : RemoteGateway {
    constructor(context: Context) : this(AndroidSettingsStore(context), OkHttpTvClient())
    private var endpoint: Endpoint? = null
    private var fingerprint: String? = null
    private var challenge: PairingChallenge? = null
    private var token: String? = null
    override val endpointLabel: String get() = endpoint?.toString().orEmpty()
    private suspend fun <T> safely(block: suspend () -> T): T = try { block() }
    catch (e: TvException) { throw UiFailure(e.message ?: "TV request failed.", e.kind == TvErrorKind.AUTH_REJECTED || e.kind == TvErrorKind.TLS) }
    catch (e: IllegalArgumentException) { throw UiFailure("Enter a valid hostname or IP address and a port from 1 to 65535. Do not enter a URL.") }

    override suspend fun restore(): Boolean = safely {
        val saved = withContext(Dispatchers.IO) { store.load() } ?: return@safely false
        endpoint = Endpoint(saved.host, saved.port); fingerprint = saved.fingerprint; token = saved.token
        true
    }
    override suspend fun inspect(host: String, port: String): String = safely {
        clearMemory()
        val selected = Endpoint(host, port.toIntOrNull() ?: throw IllegalArgumentException())
        withContext(Dispatchers.IO) { store.clear() }
        val observed = client.probeCertificate(selected)
        endpoint = selected; fingerprint = observed
        observed
    }
    override suspend fun pair(): Unit = safely {
        challenge = client.startPairing(requireNotNull(endpoint), requireNotNull(fingerprint), withContext(Dispatchers.IO) { store.deviceId() }, "Local Remote")
    }
    override suspend fun finish(pin: String): Unit = safely {
        val selected = requireNotNull(endpoint); val accepted = requireNotNull(fingerprint)
        val received = client.finishPairing(selected, accepted, withContext(Dispatchers.IO) { store.deviceId() }, requireNotNull(challenge), pin)
        // A failed disk write must not leave an apparently successful remote.
        withContext(Dispatchers.IO) { store.save(SavedTv(selected.host, selected.port, accepted, received)) }
        token = received; challenge = null
    }
    override suspend fun cancel() {
        try {
            challenge?.let { client.cancelPairing(requireNotNull(endpoint), requireNotNull(fingerprint), withContext(Dispatchers.IO) { store.deviceId() }, it) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Best effort: never trap the user in pairing. */ }
        finally { clearMemory() }
    }
    override suspend fun send(key: NavigationKey): Unit = safely {
        client.sendKey(requireNotNull(endpoint), requireNotNull(fingerprint), requireNotNull(token), when (key) {
            NavigationKey.UP -> RemoteKey.UP; NavigationKey.DOWN -> RemoteKey.DOWN
            NavigationKey.LEFT -> RemoteKey.LEFT; NavigationKey.RIGHT -> RemoteKey.RIGHT
            NavigationKey.SELECT -> RemoteKey.SELECT; NavigationKey.MENU -> RemoteKey.MENU; NavigationKey.BACK -> RemoteKey.BACK
            NavigationKey.VOLUME_UP -> RemoteKey.VOLUME_UP; NavigationKey.VOLUME_DOWN -> RemoteKey.VOLUME_DOWN
        })
    }
    override suspend fun forget() {
        withContext(Dispatchers.IO) { store.clear() }
        clearMemory()
    }
    private fun clearMemory() { endpoint = null; fingerprint = null; challenge = null; token = null }
}
