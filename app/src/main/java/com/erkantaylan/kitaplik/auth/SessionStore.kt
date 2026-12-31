package com.erkantaylan.kitaplik.auth

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Tokens(
    val access: String,
    val refresh: String,
    val expiresAtMillis: Long,
)

/** Everything the app remembers about who is signed in. */
@Serializable
data class SavedSession(
    val tokens: Tokens? = null,
    val name: String = "",
    /** The server ended the session, as opposed to the person signing out. */
    val ended: Boolean = false,
    val pending: PendingSignIn? = null,
)

interface SessionStore {
    fun load(): SavedSession
    fun save(session: SavedSession)
}

/**
 * The session, encrypted at rest under a Keystore-backed key.
 *
 * Excluded from Android's backup (see `backup_rules.xml`): the key never leaves
 * the phone, so a copy restored elsewhere could not be read there anyway.
 */
class EncryptedSessionStore(private val context: Context) : SessionStore {

    private val json = Json { ignoreUnknownKeys = true }

    private val prefs: SharedPreferences = try {
        open()
    } catch (_: Exception) {
        // Unreadable: a restored copy, or a lost key. It only means signing in
        // again, which beats an app that will not start.
        context.deleteSharedPreferences(FILE)
        open()
    }

    override fun load(): SavedSession =
        runCatching { json.decodeFromString<SavedSession>(prefs.getString(KEY, null)!!) }
            .getOrDefault(SavedSession())

    // commit, not apply: the server has already replaced the old refresh token
    // by the time a new one is saved, so losing it would end the session.
    @SuppressLint("ApplySharedPref", "UseKtx")
    override fun save(session: SavedSession) {
        prefs.edit().putString(KEY, json.encodeToString(session)).commit()
    }

    private fun open(): SharedPreferences = EncryptedSharedPreferences.create(
        context,
        FILE,
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    companion object {
        private const val FILE = "session"
        private const val KEY = "session_v1"

        /** The first version kept a cloud storage credential in this file. */
        private const val OLD_CREDENTIALS = "drive_credentials"

        /** Erases what that version stored. Harmless when there is nothing. */
        fun eraseOldCredentials(context: Context) {
            context.deleteSharedPreferences(OLD_CREDENTIALS)
        }
    }
}
