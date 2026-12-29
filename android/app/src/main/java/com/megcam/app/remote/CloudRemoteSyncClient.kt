package com.megcam.app.remote

import com.megcam.app.data.NewsConfig
import com.megcam.app.data.NewsLiveState
import com.megcam.app.data.NewsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cliente REST ligero para sincronizar salas de MegCam con Cloud Firestore (4G/5G)
 * usando el proyecto y base de datos configurados en firebase-applet-config.json.
 * No requiere el plugin google-services.json para compilar el APK.
 * Todas las escrituras respetan firestore.rules y requieren un Firebase ID Token verificado.
 */
object CloudRemoteSyncClient {
    const val PROJECT_ID = "gen-lang-client-0333832131"
    const val DATABASE_ID = "ai-studio-megcam-4714e781-7be2-468b-9cbe-81964a0c8156"
    private const val BASE_URL =
        "https://firestore.googleapis.com/v1/projects/$PROJECT_ID/databases/$DATABASE_ID/documents"

    data class RemoteNewsSnapshot(
        val roomId: String,
        val isLive: Boolean,
        val micMuted: Boolean,
        val activePauseId: Int,
        val theme: NewsTheme,
        val channelName: String,
        val location: String,
        val headline: String,
        val subheadline: String,
        val lowerThirdVisible: Boolean,
        val speakerName: String,
        val speakerRole: String,
        val speakerVisible: Boolean,
        val tickerText: String,
        val tickerEnabled: Boolean,
        val breakingActive: Boolean,
        val lastCommandSeq: Long,
        val lastCommandType: String
    )

    suspend fun fetchRoom(roomId: String, idToken: String): Result<RemoteNewsSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = URL("$BASE_URL/remoteRooms/$roomId")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Authorization", "Bearer $idToken")
                }
                val code = conn.responseCode
                val body = readBody(conn)
                conn.disconnect()
                if (code !in 200..299) {
                    throw IllegalStateException("Firestore HTTP $code: $body")
                }
                val fields = JSONObject(body).getJSONObject("fields")
                val themeStr = strField(fields, "newsTheme", "noticiero").uppercase()
                RemoteNewsSnapshot(
                    roomId = strField(fields, "roomId", roomId),
                    isLive = boolField(fields, "isLive", false),
                    micMuted = boolField(fields, "micMuted", false),
                    activePauseId = intField(fields, "activePauseId", 0),
                    theme = NewsTheme.entries.firstOrNull { it.name == themeStr } ?: NewsTheme.NOTICIERO,
                    channelName = strField(fields, "channelName", ""),
                    location = strField(fields, "location", ""),
                    headline = strField(fields, "headline", ""),
                    subheadline = strField(fields, "subheadline", ""),
                    lowerThirdVisible = boolField(fields, "lowerThirdVisible", true),
                    speakerName = strField(fields, "speakerName", ""),
                    speakerRole = strField(fields, "speakerRole", ""),
                    speakerVisible = boolField(fields, "speakerVisible", false),
                    tickerText = strField(fields, "tickerText", ""),
                    tickerEnabled = boolField(fields, "tickerEnabled", true),
                    breakingActive = boolField(fields, "breakingActive", false),
                    lastCommandSeq = longField(fields, "lastCommandSeq", 0L),
                    lastCommandType = strField(fields, "lastCommandType", "none")
                )
            }
        }

    suspend fun patchHostNews(
        roomId: String,
        ownerUid: String,
        idToken: String,
        config: NewsConfig,
        state: NewsLiveState,
        micMuted: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val mask = listOf(
                "mode", "isLive", "micMuted", "activePauseId", "newsTheme",
                "channelName", "location", "headline", "subheadline", "lowerThirdVisible",
                "speakerName", "speakerRole", "speakerVisible", "tickerText", "tickerEnabled",
                "breakingActive", "lastUpdatedBy", "updatedAt"
            ).joinToString("&") { "updateMask.fieldPaths=$it" }

            val fields = JSONObject().apply {
                put("mode", s("news"))
                put("isLive", b(true))
                put("micMuted", b(micMuted))
                put("activePauseId", i((state.activePauseScreenId ?: 0).coerceIn(0, 4)))
                put("newsTheme", s(config.theme.name.lowercase()))
                put("channelName", s(config.channelName.take(40)))
                put("location", s(config.locationTag.take(60)))
                put("headline", s(state.headline.take(160)))
                put("subheadline", s(state.subheadline.take(220)))
                put("lowerThirdVisible", b(state.showLowerThird))
                put("speakerName", s(state.speakerName.take(80)))
                put("speakerRole", s(state.speakerRole.take(100)))
                put("speakerVisible", b(state.showSpeakerCard))
                put("tickerText", s(state.tickerText.take(500)))
                put("tickerEnabled", b(state.showTicker))
                put("breakingActive", b(state.breakingActive))
                put("lastUpdatedBy", s(ownerUid))
            }
            val payload = JSONObject().put("fields", fields).toString()

            val url = URL("$BASE_URL/remoteRooms/$roomId?$mask")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "PATCH"
                doOutput = true
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Authorization", "Bearer $idToken")
                setRequestProperty("Content-Type", "application/json")
            }
            OutputStreamWriter(conn.outputStream).use { it.write(payload) }
            val code = conn.responseCode
            val body = readBody(conn)
            conn.disconnect()
            if (code !in 200..299) {
                throw IllegalStateException("Firestore PATCH HTTP $code: $body")
            }
        }
    }

    private fun s(v: String) = JSONObject().put("stringValue", v)
    private fun b(v: Boolean) = JSONObject().put("booleanValue", v)
    private fun i(v: Int) = JSONObject().put("integerValue", v.toString())

    private fun strField(fields: JSONObject, key: String, fallback: String): String =
        fields.optJSONObject(key)?.optString("stringValue", fallback) ?: fallback

    private fun boolField(fields: JSONObject, key: String, fallback: Boolean): Boolean =
        fields.optJSONObject(key)?.optBoolean("booleanValue", fallback) ?: fallback

    private fun intField(fields: JSONObject, key: String, fallback: Int): Int =
        fields.optJSONObject(key)?.optString("integerValue", fallback.toString())?.toIntOrNull() ?: fallback

    private fun longField(fields: JSONObject, key: String, fallback: Long): Long =
        fields.optJSONObject(key)?.optString("integerValue", fallback.toString())?.toLongOrNull() ?: fallback

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream)).use { it.readText() }
    }
}
