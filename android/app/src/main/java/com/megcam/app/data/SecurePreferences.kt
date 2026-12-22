package com.megcam.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SecurePreferences(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val encryptedPrefs: SharedPreferences = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "megcam_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    // La clave RTMP se guarda cifrada y nunca se escribe en logs.
    fun saveRtmpKey(key: String) {
        encryptedPrefs.edit().putString(KEY_RTMP_SECRET, key.trim()).apply()
    }

    fun getRtmpKey(): String = encryptedPrefs.getString(KEY_RTMP_SECRET, "") ?: ""

    fun clearRtmpKey() {
        encryptedPrefs.edit().remove(KEY_RTMP_SECRET).apply()
    }

    fun saveMatchConfig(config: MatchConfig) {
        encryptedPrefs.edit().putString(KEY_MATCH_CONFIG, json.encodeToString(config)).apply()
    }

    fun loadMatchConfig(): MatchConfig {
        val raw = encryptedPrefs.getString(KEY_MATCH_CONFIG, null) ?: return MatchConfig()
        return runCatching { json.decodeFromString<MatchConfig>(raw) }.getOrDefault(MatchConfig())
    }

    fun saveRecordings(list: List<RecordedMedia>) {
        encryptedPrefs.edit().putString(KEY_RECORDINGS, json.encodeToString(list)).apply()
    }

    fun loadRecordings(): List<RecordedMedia> {
        val raw = encryptedPrefs.getString(KEY_RECORDINGS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<RecordedMedia>>(raw) }.getOrDefault(emptyList())
    }

    companion object {
        private const val KEY_RTMP_SECRET = "rtmp_stream_key_cipher"
        private const val KEY_MATCH_CONFIG = "match_config_json"
        private const val KEY_RECORDINGS = "recorded_media_list"
    }
}
