package dev.local.vizioremote.ui

import dev.local.vizioremote.discovery.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class NavigationKey { UP, DOWN, LEFT, RIGHT, SELECT, MENU, BACK, VOLUME_UP, VOLUME_DOWN }
enum class Stage { SETUP, TRUST, PIN, REMOTE }
data class RemoteState(
    val stage: Stage = Stage.SETUP,
    val host: String = "",
    val port: String = "7345",
    val fingerprint: String = "",
    val pin: String = "",
    val endpoint: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val needsRepair: Boolean = false,
    val feedback: String? = null,
    val scanning: Boolean = false,
    val discovered: List<DiscoveredTv> = emptyList(),
    val scanMessage: String? = null,
)
class UiFailure(message: String, val requiresRepair: Boolean = false) : Exception(message)

/** Stored auth tokens and raw protocol bodies never cross this UI boundary. */
interface RemoteGateway {
    val endpointLabel: String
    suspend fun restore(): Boolean
    suspend fun inspect(host: String, port: String): String
    suspend fun pair()
    suspend fun finish(pin: String)
    suspend fun cancel()
    suspend fun send(key: NavigationKey)
    suspend fun forget()
}

/** PIN and pairing state live only here/in the gateway, never in saved instance state. */
class RemoteViewModel(private val gateway: RemoteGateway, private val discovery: TvDiscovery? = null) : ViewModel() {
    private val commands = ArrayDeque<NavigationKey>()
    private var commandJob: Job? = null
    private var scanJob: Job? = null
    private var scanGeneration = 0
    private val mutable = MutableStateFlow(RemoteState())
    val state = mutable.asStateFlow()
    init { work { if (gateway.restore()) update { copy(stage = Stage.REMOTE, endpoint = gateway.endpointLabel) } else scan() } }
    fun scan() {
        if (discovery == null || state.value.scanning || state.value.stage != Stage.SETUP) return
        update { copy(scanning = true, scanMessage = null, discovered = emptyList()) }
        val generation = ++scanGeneration
        scanJob = viewModelScope.launch {
            try {
                val found = discovery.discover()
                if (generation != scanGeneration) return@launch
                update { copy(discovered = found, scanMessage = if (found.isEmpty()) "No TVs found. Check Wi-Fi or enter the address below." else "Select your TV below.") }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { update { copy(scanMessage = "Discovery unavailable. Check Wi-Fi or enter the address below.") } }
            finally { if (generation == scanGeneration) update { copy(scanning = false) } }
        }
    }
    fun stopScan() { scanGeneration++; scanJob?.cancel(); scanJob = null; update { copy(scanning = false) } }
    fun selectTv(tv: DiscoveredTv) {
        if (!state.value.busy && state.value.stage == Stage.SETUP) update { copy(host = tv.host, port = tv.port.toString(), fingerprint = "", pin = "", error = null) }
    }
    private fun update(block: RemoteState.() -> RemoteState) { mutable.value = mutable.value.block() }
    private fun work(action: suspend () -> Unit) {
        if (state.value.busy) return
        update { copy(busy = true, error = null, feedback = null) }
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val failure = e as? UiFailure
                update { copy(error = failure?.message ?: "Unable to reach the TV. Check your network and try again.", needsRepair = failure?.requiresRepair ?: false, pin = "") }
            } finally { update { copy(busy = false) } }
        }
    }
    fun editHost(value: String) { if (!state.value.busy && state.value.stage == Stage.SETUP) update { copy(host = value, error = null, pin = "", fingerprint = "") } }
    fun editPort(value: String) { if (!state.value.busy && state.value.stage == Stage.SETUP) update { copy(port = value, error = null, pin = "", fingerprint = "") } }
    fun editPin(value: String) { if (!state.value.busy && state.value.stage == Stage.PIN) update { copy(pin = value.filter(Char::isDigit).take(16), error = null) } }
    fun inspect() {
        if (state.value.stage != Stage.SETUP) return
        stopScan()
        val host = state.value.host.trim(); val port = state.value.port.trim()
        work { val fingerprint = gateway.inspect(host, port); update { copy(stage = Stage.TRUST, fingerprint = fingerprint, endpoint = gateway.endpointLabel) } }
    }
    fun trust() {
        if (state.value.stage != Stage.TRUST) return
        work { gateway.pair(); update { copy(stage = Stage.PIN, fingerprint = "", needsRepair = false) } }
    }
    fun submitPin() {
        if (state.value.stage != Stage.PIN || state.value.pin.isBlank()) return
        val pin = state.value.pin
        work { try { gateway.finish(pin); update { copy(stage = Stage.REMOTE, pin = "", fingerprint = "", endpoint = gateway.endpointLabel, needsRepair = false) } } finally { update { copy(pin = "") } } }
    }
    fun cancel() {
        if (state.value.stage == Stage.REMOTE) return
        stopScan()
        work { try { gateway.cancel() } finally { update { copy(stage = Stage.SETUP, pin = "", fingerprint = "", error = null, needsRepair = false) } } }
    }
    /** Single main-thread owner; bounded FIFO, no retries or command busy/spinner state. */
    fun send(key: NavigationKey) {
        if (state.value.stage != Stage.REMOTE || state.value.needsRepair || state.value.busy) return
        if (commands.size >= 32) {
            update { copy(error = "Too many queued presses. Wait a moment before pressing again.") }
            return
        }
        commands.addLast(key)
        update { copy(error = null, feedback = null) }
        if (commandJob?.isActive == true) return
        commandJob = viewModelScope.launch {
            try {
                while (commands.isNotEmpty()) {
                    gateway.send(commands.removeFirst())
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                // A timed-out key may already have executed. Never retry or replay the backlog.
                commands.clear()
                val failure = e as? UiFailure
                update { copy(error = failure?.message ?: "Unable to reach the TV. Check your network and try again.",
                    needsRepair = failure?.requiresRepair ?: false) }
            } finally { commandJob = null }
        }
    }
    fun forget() {
        if (state.value.busy) return
        commands.clear()
        val active = commandJob
        active?.cancel()
        work {
            active?.join()
            gateway.forget()
            update { RemoteState(host = host, port = port, busy = true) }
        }
    }
}
