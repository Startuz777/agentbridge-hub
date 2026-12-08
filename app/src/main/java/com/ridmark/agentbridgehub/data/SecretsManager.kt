package com.ridmark.agentbridgehub.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Wrapper around [EncryptedSharedPreferences] for app-private secrets.
 *
 * [init] must be called once from
 * [com.ridmark.agentbridgehub.AgentBridgeHubApplication.onCreate]; until then the store is inert
 * (reads return `null`, writes are dropped) instead of throwing an
 * `UninitializedPropertyAccessException`.
 *
 * PROJECT_SPEC.md §13: secrets live only in app-private encrypted storage (Android Keystore),
 * never in the repository, the logs or the Room schema.
 */
object SecretsManager {

    private const val TAG = "SecretsManager"
    private const val PREF_NAME = "agentbridge_secrets"

    @Volatile
    private var prefs: SharedPreferences? = null

    /** True once [init] succeeded and the encrypted store is usable. */
    val isInitialized: Boolean get() = prefs != null

    /** Opens the encrypted store. Safe to call more than once; failures leave it inert. */
    fun init(context: Context) {
        if (prefs != null) return
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            prefs = EncryptedSharedPreferences.create(
                context,
                PREF_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (t: Throwable) {
            // A broken Keystore must not crash the app: secrets simply stay unavailable.
            Log.e(TAG, "Failed to open the encrypted preferences store", t)
            prefs = null
        }
    }

    fun putString(key: String, value: String?) {
        prefs?.edit()?.putString(key, value ?: "")?.apply()
    }

    fun getString(key: String, defaultValue: String? = null): String? =
        prefs?.getString(key, defaultValue)

    fun remove(key: String) {
        prefs?.edit()?.remove(key)?.apply()
    }

    fun clear() {
        prefs?.edit()?.clear()?.apply()
    }
}
