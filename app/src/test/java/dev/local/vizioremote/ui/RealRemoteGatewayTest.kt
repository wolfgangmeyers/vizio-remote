package dev.local.vizioremote.ui

import dev.local.vizioremote.protocol.*
import dev.local.vizioremote.storage.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RealRemoteGatewayTest {
    private class Store : SettingsStore {
        var tv: SavedTv? = SavedTv("tv.local",7345,"ab".repeat(32),"token")
        var fail = false
        override fun deviceId() = "uuid"
        override fun load() = tv
        override fun save(tv: SavedTv) { if (fail) error("disk"); this.tv = tv }
        override fun clear() { if (fail) error("disk"); tv = null }
    }
    private class Client : TvClient {
        var sent = 0
        var failure: TvErrorKind? = null
        override suspend fun probeCertificate(endpoint: Endpoint) = "ab".repeat(32)
        override suspend fun startPairing(endpoint: Endpoint,fingerprint:String,deviceId:String,deviceName:String) = PairingChallenge(1,1)
        override suspend fun finishPairing(endpoint: Endpoint,fingerprint:String,deviceId:String,challenge:PairingChallenge,pin:String) = "new-token"
        override suspend fun cancelPairing(endpoint: Endpoint,fingerprint:String,deviceId:String,challenge:PairingChallenge) { throw TvException(TvErrorKind.TIMEOUT) }
        override suspend fun sendKey(endpoint: Endpoint,fingerprint:String,authToken:String,key:RemoteKey) { failure?.let { throw TvException(it) }; sent++ }
    }
    @Test fun failedForgetPreservesUsableMemoryAndTimeoutRetainsToken() = runBlocking {
        val store=Store(); val client=Client(); val gateway=RealRemoteGateway(store,client)
        assertTrue(gateway.restore()); store.fail=true
        try { gateway.forget(); fail() } catch (_: IllegalStateException) { }
        gateway.send(NavigationKey.UP); assertEquals(1,client.sent)
        client.failure=TvErrorKind.TIMEOUT
        try { gateway.send(NavigationKey.UP); fail() } catch(e:UiFailure) { assertFalse(e.requiresRepair) }
        assertEquals("token",store.tv?.token)
        client.failure=TvErrorKind.AUTH_REJECTED
        try { gateway.send(NavigationKey.UP); fail() } catch(e:UiFailure) { assertTrue(e.requiresRepair) }
    }
    @Test fun cancellationClearsMemoryEvenIfTvUnavailableAndSaveFailureNotReady() = runBlocking {
        val store=Store(); store.tv=null; val gateway=RealRemoteGateway(store,Client())
        gateway.inspect("tv.local","7345"); gateway.pair(); gateway.cancel()
        assertEquals("",gateway.endpointLabel)
        gateway.inspect("other.local","9000"); gateway.pair(); store.fail=true
        try { gateway.finish("0123"); fail() } catch (_:IllegalStateException) { }
        assertNull(store.tv)
        try { gateway.send(NavigationKey.UP); fail() } catch (_:UiFailure) { }
    }
}
