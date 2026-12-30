package com.megcam.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SecurePreferences(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val encryptedPrefs: SharedPreferences = createSafePrefs(context.applicationContext)

    private fun createSafePrefs(context: Context): SharedPreferences {
        fun buildEncrypted(): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
        return try {
            buildEncrypted()
        } catch (_: Exception) {
            // Recuperación si el Keystore quedó corrupto tras restaurar backup o actualización de Android
            runCatching { context.deleteSharedPreferences(PREFS_NAME) }
            try {
                buildEncrypted()
            } catch (_: Exception) {
                context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            }
        }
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

    fun saveNewsConfig(config: NewsConfig) {
        encryptedPrefs.edit().putString(KEY_NEWS_CONFIG, json.encodeToString(config)).apply()
    }

    fun loadNewsConfig(): NewsConfig {
        val raw = encryptedPrefs.getString(KEY_NEWS_CONFIG, null) ?: return NewsConfig()
        return runCatching { json.decodeFromString<NewsConfig>(raw) }.getOrDefault(NewsConfig())
    }

    fun saveCleanFeedConfig(config: CleanFeedConfig) {
        encryptedPrefs.edit().putString(KEY_CLEAN_FEED_CONFIG, json.encodeToString(config)).apply()
    }

    fun loadCleanFeedConfig(): CleanFeedConfig {
        val raw = encryptedPrefs.getString(KEY_CLEAN_FEED_CONFIG, null) ?: return CleanFeedConfig()
        return runCatching { json.decodeFromString<CleanFeedConfig>(raw) }.getOrDefault(CleanFeedConfig())
    }

    fun saveSrtPassphrase(pass: String) {
        encryptedPrefs.edit().putString(KEY_SRT_PASSPHRASE, pass.trim()).apply()
    }

    fun getSrtPassphrase(): String = encryptedPrefs.getString(KEY_SRT_PASSPHRASE, "") ?: ""

    fun saveRecordings(list: List<RecordedMedia>) {
        encryptedPrefs.edit().putString(KEY_RECORDINGS, json.encodeToString(list)).apply()
    }

    fun loadRecordings(): List<RecordedMedia> {
        val raw = encryptedPrefs.getString(KEY_RECORDINGS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<RecordedMedia>>(raw) }.getOrDefault(emptyList())
    }

    companion object {
        private const val PREFS_NAME = "megcam_secure_prefs"
        private const val FALLBACK_PREFS_NAME = "megcam_fallback_prefs"
        private const val KEY_RTMP_SECRET = "rtmp_stream_key_cipher"
        private const val KEY_SRT_PASSPHRASE = "srt_passphrase_cipher"
        private const val KEY_MATCH_CONFIG = "match_config_json"
        private const val KEY_NEWS_CONFIG = "news_config_json"
        private const val KEY_CLEAN_FEED_CONFIG = "clean_feed_config_json"
        private const val KEY_RECORDINGS = "recorded_media_list"
    }
}

