package dev.local.vizioremote.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun before() { Dispatchers.setMain(dispatcher) }
    @After fun after() { Dispatchers.resetMain() }

    private class Fake : RemoteGateway {
        var sends = 0
        val keys = mutableListOf<NavigationKey>()
        var sendError: UiFailure? = null
        var cleared = false
        var pin = ""
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun restore(): Boolean = false
        override suspend fun inspect(host: String, port: String) = "AA:BB"
        override suspend fun pair() = Unit
        override suspend fun finish(pin: String) { this.pin = pin; if (pin != "0123") throw UiFailure("Incorrect PIN. Try again.") }
        override suspend fun cancel() = Unit
        override suspend fun send(key: NavigationKey) { sends++; keys += key; gate?.await(); sendError?.let { throw it } }
        override suspend fun forget() { cleared = true }
        override val endpointLabel = "tv.local:7345"
    }
    private suspend fun ready(vm: RemoteViewModel) {
        vm.editHost("tv.local"); vm.inspect(); dispatcher.scheduler.advanceUntilIdle()
        vm.trust(); dispatcher.scheduler.advanceUntilIdle()
        vm.editPin("0123"); vm.submitPin(); dispatcher.scheduler.advanceUntilIdle()
    }
    @Test fun trustGateAndLeadingZeroPin() = runTest(dispatcher) {
        val fake = Fake(); val vm = RemoteViewModel(fake); runCurrent()
        vm.editHost("tv.local"); vm.inspect(); runCurrent()
        assertEquals(Stage.TRUST, vm.state.value.stage)
        vm.submitPin(); runCurrent(); assertEquals("", fake.pin)
        vm.trust(); runCurrent(); vm.editPin("0123"); vm.submitPin(); runCurrent()
        assertEquals("0123", fake.pin); assertEquals(Stage.REMOTE, vm.state.value.stage)
        assertEquals("", vm.state.value.pin)
    }
    @Test fun commandsQueueInOrderWithoutBusyUi() = runTest(dispatcher) {
        val fake = Fake(); val vm = RemoteViewModel(fake); runCurrent(); ready(vm)
        fake.gate = CompletableDeferred()
        val keys = listOf(NavigationKey.UP, NavigationKey.RIGHT, NavigationKey.SELECT, NavigationKey.VOLUME_UP)
        keys.forEach(vm::send); runCurrent()
        assertEquals(1, fake.sends); assertFalse(vm.state.value.busy)
        fake.gate!!.complete(Unit); runCurrent()
        assertEquals(keys, fake.keys); assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.feedback)
    }
    @Test fun failedCommandDropsBacklogWithoutRetry() = runTest(dispatcher) {
        val fake = Fake(); val vm = RemoteViewModel(fake); runCurrent(); ready(vm)
        fake.gate = CompletableDeferred(); fake.sendError = UiFailure("Timed out")
        repeat(5) { vm.send(NavigationKey.UP) }; runCurrent()
        fake.gate!!.complete(Unit); runCurrent()
        assertEquals(1, fake.sends); assertEquals("Timed out", vm.state.value.error)
        fake.sendError = null; vm.send(NavigationKey.DOWN); runCurrent()
        assertEquals(2, fake.sends)
    }
    @Test fun forgetCancelsActiveCommandAndDropsQueue() = runTest(dispatcher) {
        val fake = Fake(); val vm = RemoteViewModel(fake); runCurrent(); ready(vm)
        fake.gate = CompletableDeferred()
        repeat(5) { vm.send(NavigationKey.UP) }; runCurrent()
        vm.forget(); runCurrent(); fake.gate!!.complete(Unit); runCurrent()
        assertEquals(1, fake.sends); assertTrue(fake.cleared); assertEquals(Stage.SETUP, vm.state.value.stage)
    }
    @Test fun queueIsBounded() = runTest(dispatcher) {
        val fake = Fake(); val vm = RemoteViewModel(fake); runCurrent(); ready(vm)
        fake.gate = CompletableDeferred()
        repeat(100) { vm.send(NavigationKey.UP) }; runCurrent()
        assertNotNull(vm.state.value.error)
        fake.gate!!.complete(Unit); runCurrent()
        assertTrue(fake.sends <= 33)
    }
    @Test fun invalidPinCanRecoverAndCancelClearsSecrets() = runTest(dispatcher) {
        val fake = Fake(); val vm = RemoteViewModel(fake); runCurrent()
        vm.editHost("tv.local"); vm.inspect(); runCurrent(); vm.trust(); runCurrent()
        vm.editPin("9999"); vm.submitPin(); runCurrent()
        assertEquals(Stage.PIN, vm.state.value.stage); assertNotNull(vm.state.value.error)
        assertEquals("", vm.state.value.pin)
        vm.cancel(); runCurrent(); assertEquals(Stage.SETUP, vm.state.value.stage)
        assertEquals("", vm.state.value.fingerprint)
    }
    @Test fun forgetClearsSavedCredentialsAndUi() = runTest(dispatcher) {
        val fake = Fake(); val vm = RemoteViewModel(fake); runCurrent(); ready(vm)
        vm.forget(); runCurrent()
        assertTrue(fake.cleared); assertEquals(Stage.SETUP, vm.state.value.stage)
        assertEquals("", vm.state.value.pin); assertEquals("", vm.state.value.fingerprint)
    }
    @Test fun discoverySelectDoesNotBypassTrust() = runTest(dispatcher) {
        val candidate = dev.local.vizioremote.discovery.DiscoveredTv("Living Room", "192.168.1.20", 7345)
        var scans = 0
        val discovery = object : dev.local.vizioremote.discovery.TvDiscovery {
            override suspend fun discover(): List<dev.local.vizioremote.discovery.DiscoveredTv> { scans++; return listOf(candidate) }
        }
        val fake = Fake(); val vm = RemoteViewModel(fake, discovery); runCurrent()
        assertEquals(1, scans); assertEquals(listOf(candidate), vm.state.value.discovered)
        vm.selectTv(candidate)
        assertEquals("192.168.1.20", vm.state.value.host); assertEquals(Stage.SETUP, vm.state.value.stage)
        assertEquals("", fake.pin)
        vm.inspect(); runCurrent(); assertEquals(Stage.TRUST, vm.state.value.stage)
    }
    @Test fun emptyDiscoveryLeavesManualFallback() = runTest(dispatcher) {
        val discovery = object : dev.local.vizioremote.discovery.TvDiscovery { override suspend fun discover() = emptyList<dev.local.vizioremote.discovery.DiscoveredTv>() }
        val vm = RemoteViewModel(Fake(), discovery); runCurrent()
        assertFalse(vm.state.value.scanning); assertNotNull(vm.state.value.scanMessage)
        vm.editHost("tv.local"); vm.inspect(); runCurrent(); assertEquals(Stage.TRUST, vm.state.value.stage)
    }
    @Test fun scanCanBeStoppedWithoutTrustingCandidate() = runTest(dispatcher) {
        var cancelled = false
        val discovery = object : dev.local.vizioremote.discovery.TvDiscovery {
            override suspend fun discover(): List<dev.local.vizioremote.discovery.DiscoveredTv> {
                try { kotlinx.coroutines.awaitCancellation() } finally { cancelled = true }
            }
        }
        val vm = RemoteViewModel(Fake(), discovery); runCurrent()
        assertTrue(vm.state.value.scanning); vm.stopScan(); runCurrent()
        assertTrue(cancelled); assertFalse(vm.state.value.scanning); assertEquals(Stage.SETUP, vm.state.value.stage)
    }
}
