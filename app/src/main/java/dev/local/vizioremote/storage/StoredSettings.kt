package dev.local.vizioremote.storage

import java.util.Base64
import java.util.UUID

/** Small atomic persistence seam; values contain no plaintext authentication token. */
internal interface SettingsValues {
    fun get(key: String): String?
    fun update(values: Map<String, String>, remove: Set<String> = emptySet())
}

internal class StoredSettings(
    private val values: SettingsValues,
    private val cipher: TokenCipher,
) : SettingsStore {
    @Synchronized override fun deviceId(): String {
        values.get(DEVICE_ID)?.let { return it }
        return UUID.randomUUID().toString().also { values.update(mapOf(DEVICE_ID to it)) }
    }

    @Synchronized override fun load(): SavedTv? {
        try {
            val host = values.get(HOST)
            if (host == null) {
                clear()
                return null
            }
            val port = requireNotNull(values.get(PORT)).toInt()
            val fingerprint = requireNotNull(values.get(FINGERPRINT))
            require(host.isNotBlank() && port in 1..65535 && fingerprint.isNotBlank())
            val bytes = Base64.getDecoder().decode(requireNotNull(values.get(CIPHERTEXT)))
            val token = cipher.decrypt(bytes, TokenBinding(host, port, fingerprint))
            require(token.isNotEmpty())
            return SavedTv(host, port, fingerprint, token)
        } catch (_: Exception) {
            // Includes missing/invalidated keys, authentication failure and malformed records.
            // Never log credentials or silently generate a replacement decryption key.
            clear()
            return null
        }
    }

    @Synchronized override fun save(tv: SavedTv) {
        require(tv.host.isNotBlank() && tv.port in 1..65535 && tv.fingerprint.isNotBlank())
        require(tv.token.isNotEmpty())
        val encrypted = cipher.encrypt(tv.token, TokenBinding(tv.host, tv.port, tv.fingerprint))
        values.update(mapOf(HOST to tv.host, PORT to tv.port.toString(),
            FINGERPRINT to tv.fingerprint, CIPHERTEXT to Base64.getEncoder().encodeToString(encrypted)))
    }

    @Synchronized override fun clear() = values.update(emptyMap(), TV_KEYS)

    private companion object {
        const val DEVICE_ID = "device_id"
        const val HOST = "tv_host"
        const val PORT = "tv_port"
        const val FINGERPRINT = "tv_fingerprint"
        const val CIPHERTEXT = "tv_ciphertext_v1"
        val TV_KEYS = setOf(HOST, PORT, FINGERPRINT, CIPHERTEXT)
    }
}
