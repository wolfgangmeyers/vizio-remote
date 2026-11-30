package dev.local.vizioremote.storage

import java.security.GeneralSecurityException
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.*
import org.junit.Test

class SettingsStoreTest {
    private class Keys : TokenKeyProvider {
        var key: SecretKey? = null
        var invalid = false
        override fun forEncryption(): SecretKey {
            if (invalid) throw GeneralSecurityException("invalidated")
            return key ?: KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { key = it }
        }
        override fun forDecryption(): SecretKey {
            if (invalid) throw GeneralSecurityException("invalidated")
            return key ?: throw GeneralSecurityException("missing")
        }
    }
    private class Memory : SettingsValues {
        val data = mutableMapOf<String, String>()
        override fun get(key: String): String? = data[key]
        override fun update(values: Map<String, String>, remove: Set<String>) {
            remove.forEach { data.remove(it) }
            data.putAll(values)
        }
    }
    private val keys = Keys()
    private val values = Memory()
    private val cipher = AesGcmTokenCipher(keys)
    private val store = StoredSettings(values, cipher)
    private val tv = SavedTv("living-room.local", 7345, "sha256:accepted", "secret-token-123")

    @Test fun roundTripSurvivesStoreRecreationWithoutPlaintextToken() {
        store.save(tv)
        assertFalse(values.data.values.any { it.contains(tv.token) })
        assertEquals(tv, StoredSettings(values, cipher).load())
    }

    @Test fun uuidIsPersistentAndForgetRemovesEverythingExceptUuid() {
        val id = store.deviceId()
        assertEquals(id, UUID.fromString(id).toString())
        store.save(tv)
        store.clear()
        assertNull(store.load())
        assertEquals(id, StoredSettings(values, cipher).deviceId())
        assertEquals(listOf(id), values.data.values.toList())
    }

    @Test fun missingKeyDropsSavedAuthenticationWithoutGeneratingReplacement() {
        val id = store.deviceId()
        store.save(tv)
        keys.key = null
        assertNull(store.load())
        assertNull(keys.key)
        assertEquals(id, store.deviceId())
        assertEquals(listOf(id), values.data.values.toList())
    }

    @Test fun invalidatedKeyDropsAuthenticationSafely() {
        store.save(tv)
        keys.invalid = true
        assertNull(store.load())
        assertTrue(values.data.isEmpty())
    }

    @Test fun replacementKeyCannotDecryptOldToken() {
        store.save(tv)
        keys.key = null
        keys.forEncryption()
        assertNull(store.load())
    }

    @Test fun cipherRoundTripAndRandomizedEncryption() {
        val aad = TokenBinding(tv.host, tv.port, tv.fingerprint)
        val first = cipher.encrypt(tv.token, aad)
        val second = cipher.encrypt(tv.token, aad)
        assertEquals(tv.token, cipher.decrypt(first, aad))
        assertFalse(first.contentEquals(second))
    }

    @Test fun tokenIsBoundToHostPortAndFingerprint() {
        val binding = TokenBinding(tv.host, tv.port, tv.fingerprint)
        val encrypted = cipher.encrypt(tv.token, binding)
        listOf(binding.copy(host = "other.local"), binding.copy(port = 9000),
            binding.copy(fingerprint = "different")).forEach { changed ->
            try {
                cipher.decrypt(encrypted, changed)
                fail("Changed endpoint must not decrypt")
            } catch (_: GeneralSecurityException) { }
        }
    }

    @Test fun tamperedEndpointIsDiscardedByStore() {
        store.save(tv)
        val hostKey = values.data.entries.single { it.value == tv.host }.key
        values.data[hostKey] = "attacker.local"
        assertNull(store.load())
        assertTrue(values.data.isEmpty())
    }

    @Test fun malformedCiphertextIsDiscarded() {
        store.save(tv)
        val cipherKey = values.data.keys.single { it.contains("cipher") }
        values.data[cipherKey] = "not base64!"
        assertNull(store.load())
        assertTrue(values.data.isEmpty())
    }

    @Test fun savingNewEndpointReplacesOldCredentials() {
        store.save(tv)
        val replacement = SavedTv("new.local", 9000, "new-cert", "new-token")
        store.save(replacement)
        assertEquals(replacement, store.load())
    }
}
