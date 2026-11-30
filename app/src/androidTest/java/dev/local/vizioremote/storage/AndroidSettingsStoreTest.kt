package dev.local.vizioremote.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the real private preferences and Android Keystore; run only in the test app sandbox. */
@RunWith(AndroidJUnit4::class)
class AndroidSettingsStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val tv = SavedTv("tv.local", 7345, "accepted-cert", "instrumentation-secret")

    @Before fun reset() {
        context.getSharedPreferences("vizio_remote_private", Context.MODE_PRIVATE).edit().clear().commit()
        deleteKey()
    }

    @After fun cleanup() = reset()

    @Test fun realKeystoreRoundTripAndForgetPreservesUuid() {
        val first = AndroidSettingsStore(context)
        val id = first.deviceId()
        first.save(tv)
        val recreated = AndroidSettingsStore(context)
        assertEquals(tv, recreated.load())
        assertEquals(id, recreated.deviceId())
        val prefs = context.getSharedPreferences("vizio_remote_private", Context.MODE_PRIVATE)
        assertFalse(prefs.all.values.any { it.toString().contains(tv.token) })
        recreated.clear()
        assertNull(first.load())
        assertEquals(id, first.deviceId())
    }

    @Test fun deletedKeystoreKeyDropsAuthenticationAndAllowsFreshPairing() {
        val store = AndroidSettingsStore(context)
        val id = store.deviceId()
        store.save(tv)
        deleteKey()
        assertNull(AndroidSettingsStore(context).load())
        assertFalse(keyStore().containsAlias("dev.local.vizioremote.auth.v1"))
        assertEquals(id, store.deviceId())
        store.save(tv.copy(token = "fresh-pairing-token"))
        assertEquals("fresh-pairing-token", store.load()?.token)
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun deleteKey() = keyStore().deleteEntry("dev.local.vizioremote.auth.v1")
}
