package com.megcam.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.megcam.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val releaseNotes: String,
    val signedRelease: Boolean
)

object AppUpdater {
    // Apunta al último release público de GitHub Actions (version.json generado automáticamente)
    private const val GITHUB_REPO = "oseba772-ops/MegCam"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"

    suspend fun checkForUpdate(): AppUpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "MegCam-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            val body = BufferedReader(
                InputStreamReader(if (code in 200..299) conn.inputStream else conn.errorStream)
            ).use { it.readText() }
            conn.disconnect()
            if (code !in 200..299) return@withContext null

            val release = JSONObject(body)
            val assets = release.optJSONArray("assets") ?: return@withContext null

            var versionJsonUrl: String? = null
            var apkUrl: String? = null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name", "")
                val dl = asset.optString("browser_download_url", "")
                if (name == "version.json") versionJsonUrl = dl
                if (name.endsWith(".apk") && apkUrl == null) apkUrl = dl
            }

            if (versionJsonUrl != null) {
                val vConn = (URL(versionJsonUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                val vBody = BufferedReader(InputStreamReader(vConn.inputStream)).use { it.readText() }
                vConn.disconnect()
                val vJson = JSONObject(vBody)
                val remoteCode = vJson.optInt("versionCode", 0)
                val remoteName = vJson.optString("versionName", release.optString("tag_name", ""))
                val dlUrl = vJson.optString("downloadUrl", apkUrl ?: "")
                val notes = vJson.optString("releaseNotes", release.optString("body", "Mejoras y correcciones"))
                val signed = vJson.optBoolean("signedRelease", false)
                if (remoteCode > BuildConfig.VERSION_CODE && dlUrl.isNotBlank()) {
                    return@withContext AppUpdateInfo(remoteCode, remoteName, dlUrl, notes, signed)
                }
            }
            null
        }.getOrNull()
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val outFile = File(dir, "MegCam-update.apk")
            if (outFile.exists()) outFile.delete()

            val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", "MegCam-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("No se pudo descargar (HTTP $code)")
            }

            val total = conn.contentLengthLong.coerceAtLeast(1L)
            var downloaded = 0L
            conn.inputStream.use { input ->
                outFile.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var read = input.read(buffer)
                    while (read != -1) {
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(((downloaded * 100L) / total).toInt().coerceIn(0, 100))
                        read = input.read(buffer)
                    }
                }
            }
            conn.disconnect()
            outFile
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
