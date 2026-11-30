package dev.local.vizioremote.storage

/** An authenticated TV. The caller supplies the same normalized host/fingerprint used for TLS. */
data class SavedTv(val host: String, val port: Int, val fingerprint: String, val token: String)

interface SettingsStore {
    fun deviceId(): String
    fun load(): SavedTv?
    fun save(tv: SavedTv)
    /** Forgets endpoint, trust and authentication, but preserves the installation UUID. */
    fun clear()
}
