package dev.local.vizioremote.storage

import android.content.Context
import android.content.SharedPreferences

/** Private settings; the application manifest must also exclude backup and device transfer. */
class AndroidSettingsStore(context: Context) : SettingsStore {
    private val delegate = StoredSettings(
        SharedPreferenceValues(context.applicationContext.getSharedPreferences(
            "vizio_remote_private", Context.MODE_PRIVATE)),
        AesGcmTokenCipher(AndroidTokenKeyProvider()),
    )

    // Shared lock protects UUID creation/read-modify-write across adapter instances.
    override fun deviceId(): String = synchronized(lock) { delegate.deviceId() }
    override fun load(): SavedTv? = synchronized(lock) { delegate.load() }
    override fun save(tv: SavedTv) = synchronized(lock) { delegate.save(tv) }
    override fun clear() = synchronized(lock) { delegate.clear() }

    private companion object { val lock = Any() }
}

internal class SharedPreferenceValues(private val prefs: SharedPreferences) : SettingsValues {
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun update(values: Map<String, String>, remove: Set<String>) {
        val editor = prefs.edit()
        remove.forEach { editor.remove(it) }
        values.forEach { (key, value) -> editor.putString(key, value) }
        // Synchronous failure is reported rather than pretending credentials were persisted.
        check(editor.commit()) { "Unable to persist TV settings" }
    }
}
