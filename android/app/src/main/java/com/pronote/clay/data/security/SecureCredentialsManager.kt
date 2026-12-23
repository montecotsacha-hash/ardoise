package com.pronote.clay.data.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.pronote.clay.core.Logger

/**
 * SecureCredentialsManager — the only place secrets are written.
 *
 * Backed by Android Keystore via EncryptedSharedPreferences: the master key
 * lives in the Keystore and never leaves the device. Credentials are therefore
 * never stored in plain SharedPreferences, never in the database, and never
 * logged.
 *
 * Prefer the session token over the password whenever the connector can issue
 * one: [StoredCredentials.password] stays null in that case.
 */
class SecureCredentialsManager(context: Context) : com.pronote.clay.data.CredentialVault {

    data class StoredCredentials(
        val schoolUrl: String,
        val schoolName: String,
        val username: String,
        val token: String? = null,
        val expiresAt: Long = 0L,
        /** Stable app/device identifier required to resume Pawnote mobile sessions. */
        val deviceUuid: String? = null,
        /** Only kept when the connector cannot issue a durable token. */
        val password: String? = null,
    )

    /** Null quand le Keystore est indisponible : le repli est purement mémoire. */
    private val prefs: SharedPreferences? = createEncryptedPrefs(context)

    /** Repli en mémoire vive uniquement (jamais écrit sur le disque). */
    private val memory = mutableMapOf<String, Any?>()

    private fun createEncryptedPrefs(context: Context): SharedPreferences? {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (error: Throwable) {
            Logger.error("Keystore unavailable, secure storage disabled", error)
            // Fail closed: une carte en mémoire vive signifie que la session est
            // perdue au redémarrage plutôt qu'écrite en clair sur le disque.
            null
        }
    }

    override fun save(accountId: String, credentials: StoredCredentials) {
        val values = mapOf(
            "url" to credentials.schoolUrl,
            "school" to credentials.schoolName,
            "user" to credentials.username,
            "token" to credentials.token,
            "expires" to credentials.expiresAt,
            "device_uuid" to credentials.deviceUuid,
            "pass" to credentials.password,
        )
        val encrypted = prefs
        if (encrypted == null) {
            values.forEach { (field, value) -> memory[key(accountId, field)] = value }
            return
        }
        encrypted.edit()
            .putString(key(accountId, "url"), credentials.schoolUrl)
            .putString(key(accountId, "school"), credentials.schoolName)
            .putString(key(accountId, "user"), credentials.username)
            .putString(key(accountId, "token"), credentials.token)
            .putLong(key(accountId, "expires"), credentials.expiresAt)
            .putString(key(accountId, "device_uuid"), credentials.deviceUuid)
            .putString(key(accountId, "pass"), credentials.password)
            .apply()
    }

    override fun load(accountId: String): StoredCredentials? {
        val encrypted = prefs
        val url = if (encrypted != null) {
            encrypted.getString(key(accountId, "url"), null)
        } else {
            memory[key(accountId, "url")] as? String
        } ?: return null
        fun string(field: String) = if (encrypted != null) {
            encrypted.getString(key(accountId, field), null)
        } else {
            memory[key(accountId, field)] as? String
        }
        val expires = if (encrypted != null) {
            encrypted.getLong(key(accountId, "expires"), 0L)
        } else {
            memory[key(accountId, "expires")] as? Long ?: 0L
        }
        return StoredCredentials(
            schoolUrl = url,
            schoolName = string("school") ?: "",
            username = string("user") ?: "",
            token = string("token"),
            expiresAt = expires,
            deviceUuid = string("device_uuid"),
            password = string("pass"),
        )
    }

    override fun clear(accountId: String) {
        val encrypted = prefs
        if (encrypted == null) {
            listOf("url", "school", "user", "token", "expires", "device_uuid", "pass")
                .forEach { memory.remove(key(accountId, it)) }
            return
        }
        encrypted.edit()
            .remove(key(accountId, "url"))
            .remove(key(accountId, "school"))
            .remove(key(accountId, "user"))
            .remove(key(accountId, "token"))
            .remove(key(accountId, "expires"))
            .remove(key(accountId, "device_uuid"))
            .remove(key(accountId, "pass"))
            .apply()
    }

    /** Key rotation: wipe every stored secret so the next save re-encrypts. */
    fun rotate() {
        prefs?.edit()?.clear()?.apply()
        memory.clear()
    }

    private fun key(accountId: String, field: String) = "$accountId.$field"

    private companion object {
        const val PREFS_NAME = "pronote_secure_credentials"
    }
}
