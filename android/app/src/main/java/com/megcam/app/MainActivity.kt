package com.megcam.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.megcam.app.data.*
import com.megcam.app.remote.RemoteScoreboardServer
import com.megcam.app.service.BroadcastForegroundService
import com.megcam.app.stream.ConnectionStatus
import com.megcam.app.stream.MegCamStreamController
import com.megcam.app.ui.CleanFeedScreen
import com.megcam.app.ui.theme.*
import com.megcam.app.update.AppUpdateInfo
import com.megcam.app.update.AppUpdater
import com.pedro.encoder.utils.gl.AspectRatioMode
import com.pedro.library.view.OpenGlView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed class MegCamScreen {
    data object Home : MegCamScreen()
    data class Wizard(val step: Int = 1) : MegCamScreen()
    data object Broadcast : MegCamScreen()
    data object NewsBroadcast : MegCamScreen()
    data object CleanFeed : MegCamScreen()
    data class Gallery(val highlightsOnly: Boolean = false) : MegCamScreen()
    data object Settings : MegCamScreen()
}

private val TEAM_COLOR_PRESETS = listOf(
    "#58A6D8",
    "#DB3D36",
    "#FFD738",
    "#6AAC6F",
    "#FFFFFF",
    "#1E293B",
    "#F97316",
    "#9333EA"
)

private data class VideoQualityPreset(
    val label: String,
    val prefer1080p: Boolean,
    val bitrateKbps: Int,
    val fps: Int
)

private val SPORTS_QUALITY_PRESETS = listOf(
    VideoQualityPreset("1080p HQ (8.5M)", true, 8500, 30),
    VideoQualityPreset("1080p Ultra (10M)", true, 10000, 30),
    VideoQualityPreset("1080p Pro (12M)", true, 12000, 30),
    VideoQualityPreset("1080p 60fps", true, 10000, 60),
    VideoQualityPreset("1080p Est. (6M)", true, 6000, 30),
    VideoQualityPreset("720p HD (4.5M)", false, 4500, 30)
)

private fun parseColorHex(hex: String, fallback: Color = MegBlue): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

private fun persistReadUri(context: Context, uri: Uri) {
    runCatching {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
    }
}

private fun isVideoUri(context: Context, uri: Uri): Boolean {
    val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
    if (mime != null) return mime.startsWith("video/")
    val lower = uri.toString().lowercase()
    return lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".mov")
}

private fun copyUriToInternalMedia(context: Context, uri: Uri, isVideo: Boolean): String {
    persistReadUri(context, uri)
    val ext = if (isVideo) "mp4" else "png"
    return runCatching {
        val dir = File(context.filesDir, "media").apply { mkdirs() }
        val dst = File(dir, "meg_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            dst.outputStream().use { output -> input.copyTo(output) }
        }
        if (dst.exists() && dst.length() > 0L) dst.absolutePath else uri.toString()
    }.getOrDefault(uri.toString())
}

private fun shortUriLabel(uriString: String?, isVideo: Boolean = false): String {
    if (uriString.isNullOrBlank()) return "Sin archivo"
    val label = uriString.substringAfterLast('/').substringAfterLast("%2F").take(18)
    val type = if (isVideo) "VIDEO" else "IMG"
    return "$type · $label"
}

class MainActivity : ComponentActivity() {
    private lateinit var prefs: SecurePreferences
    private var isBroadcastModeActive = false

    private fun applyImmersiveMode(enabled: Boolean) {
        isBroadcastModeActive = enabled
        runCatching {
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            if (enabled) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                WindowCompat.setDecorFitsSystemWindows(window, true)
                controller.show(WindowInsetsCompat.Type.systemBars())
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && isBroadcastModeActive) {
            applyImmersiveMode(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        prefs = SecurePreferences(this)

        setContent {
            MegCamTheme {
                MegCamRootApp(
                    prefs = prefs,
                    onOrientationChange = { landscape ->
                        runCatching {
                            requestedOrientation = if (landscape) {
                                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                        }
                        applyImmersiveMode(landscape)
                    }
                )
            }
        }
    }
}

@Composable
private fun MegCamRootApp(
    prefs: SecurePreferences,
    onOrientationChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf<MegCamScreen>(MegCamScreen.Home) }
    var config by remember { mutableStateOf(prefs.loadMatchConfig()) }
    var newsConfig by remember { mutableStateOf(prefs.loadNewsConfig()) }
    var cleanFeedConfig by remember { mutableStateOf(prefs.loadCleanFeedConfig()) }
    var srtPassphrase by remember { mutableStateOf(prefs.getSrtPassphrase()) }
    var rtmpKey by remember { mutableStateOf(prefs.getRtmpKey()) }
    var recordings by remember { mutableStateOf(prefs.loadRecordings()) }
    var scoreState by remember { mutableStateOf(ScoreState(timerSeconds = config.sport.defaultDurationSeconds)) }

    var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateChecking by remember { mutableStateOf(false) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableIntStateOf(0) }
    var updateStatusMsg by remember { mutableStateOf<String?>(null) }
    var updateSettingsMsg by remember { mutableStateOf<String?>(null) }

    val updateConfig: (MatchConfig) -> Unit = { updated ->
        config = updated
        prefs.saveMatchConfig(updated)
    }

    val updateNewsConfig: (NewsConfig) -> Unit = { updated ->
        newsConfig = updated
        prefs.saveNewsConfig(updated)
    }

    val updateCleanFeedConfig: (CleanFeedConfig) -> Unit = { updated ->
        cleanFeedConfig = updated
        prefs.saveCleanFeedConfig(updated)
    }

    LaunchedEffect(Unit) {
        val found = AppUpdater.checkForUpdate()
        if (found != null) {
            updateInfo = found
            showUpdateDialog = true
        }
    }

    LaunchedEffect(screen) {
        onOrientationChange(
            screen is MegCamScreen.Broadcast ||
                screen is MegCamScreen.NewsBroadcast ||
                screen is MegCamScreen.CleanFeed
        )
    }

    when (val current = screen) {
        is MegCamScreen.Home -> HomeScreen(
            recordingsCount = recordings.count { !it.isHighlight },
            highlightsCount = recordings.count { it.isHighlight },
            onNewMatch = {
                scoreState = ScoreState(timerSeconds = config.sport.defaultDurationSeconds)
                screen = MegCamScreen.Wizard(1)
            },
            onOpenNews = { screen = MegCamScreen.NewsBroadcast },
            onOpenCleanFeed = { screen = MegCamScreen.CleanFeed },
            onOpenVideos = { screen = MegCamScreen.Gallery(false) },
            onOpenHighlights = { screen = MegCamScreen.Gallery(true) },
            onOpenSettings = { screen = MegCamScreen.Settings }
        )

        is MegCamScreen.Wizard -> WizardScreen(
            step = current.step,
            config = config,
            rtmpKey = rtmpKey,
            onConfigChange = updateConfig,
            onRtmpKeyChange = {
                rtmpKey = it
                prefs.saveRtmpKey(it)
            },
            onStepChange = { screen = MegCamScreen.Wizard(it) },
            onCancel = { screen = MegCamScreen.Home },
            onLaunchBroadcast = {
                scoreState = ScoreState(timerSeconds = config.sport.defaultDurationSeconds)
                screen = MegCamScreen.Broadcast
            }
        )

        is MegCamScreen.Broadcast -> BroadcastScreen(
            config = config,
            rtmpKey = rtmpKey,
            scoreState = scoreState,
            onConfigChange = updateConfig,
            onScoreStateChange = { scoreState = it },
            onMediaSaved = { media ->
                val updated = listOf(media) + recordings
                recordings = updated
                prefs.saveRecordings(updated)
            },
            onExit = {
                context.stopService(Intent(context, BroadcastForegroundService::class.java))
                screen = MegCamScreen.Home
            }
        )

        is MegCamScreen.NewsBroadcast -> NewsBroadcastScreen(
            config = newsConfig,
            rtmpKey = rtmpKey,
            onConfigChange = updateNewsConfig,
            onRtmpKeyChange = {
                rtmpKey = it
                prefs.saveRtmpKey(it)
            },
            onMediaSaved = { media ->
                val updated = listOf(media) + recordings
                recordings = updated
                prefs.saveRecordings(updated)
            },
            onExit = {
                context.stopService(Intent(context, BroadcastForegroundService::class.java))
                screen = MegCamScreen.Home
            }
        )

        is MegCamScreen.CleanFeed -> CleanFeedScreen(
            config = cleanFeedConfig,
            srtPassphrase = srtPassphrase,
            onConfigChange = updateCleanFeedConfig,
            onSrtPassphraseChange = {
                srtPassphrase = it
                prefs.saveSrtPassphrase(it)
            },
            onExit = {
                context.stopService(Intent(context, BroadcastForegroundService::class.java))
                screen = MegCamScreen.Home
            }
        )

        is MegCamScreen.Gallery -> GalleryScreen(
            items = recordings.filter { !current.highlightsOnly || it.isHighlight },
            highlightsOnly = current.highlightsOnly,
            onDelete = { media ->
                runCatching { File(media.path).delete() }
                val updated = recordings.filterNot { it.id == media.id }
                recordings = updated
                prefs.saveRecordings(updated)
            },
            onShare = { media ->
                val file = File(media.path)
                if (file.exists()) {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Compartir video"))
                }
            },
            onBack = { screen = MegCamScreen.Home }
        )

        is MegCamScreen.Settings -> SettingsScreen(
            config = config,
            rtmpKey = rtmpKey,
            currentVersion = BuildConfig.VERSION_NAME,
            updateChecking = updateChecking,
            updateStatusText = updateSettingsMsg,
            onCheckForUpdates = {
                if (!updateChecking) {
                    updateChecking = true
                    updateSettingsMsg = "Buscando actualizaciones..."
                    scope.launch {
                        val found = AppUpdater.checkForUpdate()
                        updateChecking = false
                        if (found != null) {
                            updateInfo = found
                            updateStatusMsg = null
                            updateSettingsMsg = "Disponible: v${found.versionName}"
                            showUpdateDialog = true
                        } else {
                            updateSettingsMsg = "Ya tenés la última versión (${BuildConfig.VERSION_NAME})"
                        }
                    }
                }
            },
            onConfigChange = updateConfig,
            onRtmpKeySave = {
                rtmpKey = it
                prefs.saveRtmpKey(it)
            },
            onRtmpKeyClear = {
                rtmpKey = ""
                prefs.clearRtmpKey()
            },
            onBack = { screen = MegCamScreen.Home }
        )
    }

    val info = updateInfo
    if (showUpdateDialog && info != null) {
        val canInstall = AppUpdater.canInstallPackages(context)
        AlertDialog(
            onDismissRequest = { if (!updateDownloading) showUpdateDialog = false },
            containerColor = MegSurface,
            titleContentColor = MegYellow,
            textContentColor = MegWhite,
            title = { Text("Nueva versión disponible (v${info.versionName})", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(info.releaseNotes, color = MegWhite, fontSize = 13.sp)
                    if (!info.signedRelease) {
                        Text(
                            "Aviso: esta compilación todavía no usa firma fija de producción. Si Android rechaza instalar encima, configurá los 4 Secrets de firma en GitHub.",
                            color = MegYellow,
                            fontSize = 11.sp
                        )
                    }
                    if (!canInstall) {
                        Text(
                            "Android te pedirá habilitar 'Instalar apps desconocidas' para MegCam la primera vez.",
                            color = MegBlue,
                            fontSize = 12.sp
                        )
                    }
                    if (updateDownloading) {
                        LinearProgressIndicator(
                            progress = { updateProgress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = MegYellow,
                            trackColor = MegBorder
                        )
                        Text("Descargando... $updateProgress%", color = MegMuted, fontSize = 12.sp)
                    }
                    updateStatusMsg?.let { msg ->
                        Text(msg, color = MegRed, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !updateDownloading,
                    colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack),
                    onClick = {
                        if (!AppUpdater.canInstallPackages(context)) {
                            AppUpdater.openInstallPermissionSettings(context)
                            return@Button
                        }
                        updateDownloading = true
                        updateProgress = 0
                        updateStatusMsg = null
                        scope.launch {
                            val result = AppUpdater.downloadApk(context, info.downloadUrl) { pct ->
                                updateProgress = pct
                            }
                            updateDownloading = false
                            result.onSuccess { file ->
                                val ok = AppUpdater.installApk(context, file)
                                if (!ok) {
                                    updateStatusMsg = "No se pudo abrir el instalador de Android."
                                } else {
                                    showUpdateDialog = false
                                }
                            }.onFailure { err ->
                                updateStatusMsg = err.message ?: "Error al descargar la actualización."
                            }
                        }
                    }
                ) {
                    Text(
                        when {
                            updateDownloading -> "Descargando..."
                            !canInstall -> "Dar permiso"
                            else -> "Actualizar ahora"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                if (!updateDownloading) {
                    TextButton(onClick = { showUpdateDialog = false }) {
                        Text("Más tarde", color = MegMuted)
                    }
                }
            }
        )
    }
}

@Composable
private fun HomeScreen(
    recordingsCount: Int,
    highlightsCount: Int,
    onNewMatch: () -> Unit,
    onOpenNews: () -> Unit,
    onOpenCleanFeed: () -> Unit,
    onOpenVideos: () -> Unit,
    onOpenHighlights: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MegBlack)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.megcam_logo),
                contentDescription = "MegCam",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, MegBorder, RoundedCornerShape(14.dp))
            )
            Column {
                Text("MegCam", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = MegYellow)
                Text("Transmisión deportiva y de eventos en vivo", color = MegMuted, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(6.dp))

        HomeMenuCard(
            title = "Nuevo partido",
            subtitle = "Deporte, equipos, destino, patrocinadores y pausas",
            accent = MegYellow,
            icon = Icons.Default.Videocam,
            onClick = onNewMatch
        )
        HomeMenuCard(
            title = "Eventos / Noticias",
            subtitle = "Zócalos TV, marquesina deslizante, oradores y último momento",
            accent = MegRed,
            icon = Icons.Default.Campaign,
            onClick = onOpenNews
        )
        HomeMenuCard(
            title = "Señal limpia (vMix / Zoom)",
            subtitle = "SRT 1080p directo a vMix, vMix Call en alta calidad y Zoom",
            accent = MegBlue,
            icon = Icons.Default.Cast,
            onClick = onOpenCleanFeed
        )
        HomeMenuCard(
            title = "Videos guardados",
            subtitle = "$recordingsCount grabaciones en el dispositivo",
            accent = MegBlue,
            icon = Icons.Default.VideoLibrary,
            onClick = onOpenVideos
        )
        HomeMenuCard(
            title = "Highlights y repeticiones",
            subtitle = "$highlightsCount jugadas destacadas guardadas",
            accent = MegGreen,
            icon = Icons.Default.Bolt,
            onClick = onOpenHighlights
        )
        HomeMenuCard(
            title = "Ajustes",
            subtitle = "Clave RTMP cifrada y silencio automático en tandas",
            accent = MegWhite,
            icon = Icons.Default.Settings,
            onClick = onOpenSettings
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Creador: Sebastián Ojeda",
            color = MegMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}

@Composable
private fun HomeMenuCard(
    title: String,
    subtitle: String,
    accent: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MegSurface, RoundedCornerShape(14.dp))
            .border(1.dp, MegBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(32.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MegWhite)
            Text(subtitle, fontSize = 13.sp, color = MegMuted)
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MegMuted)
    }
}

@Composable
private fun WizardScreen(
    step: Int,
    config: MatchConfig,
    rtmpKey: String,
    onConfigChange: (MatchConfig) -> Unit,
    onRtmpKeyChange: (String) -> Unit,
    onStepChange: (Int) -> Unit,
    onCancel: () -> Unit,
    onLaunchBroadcast: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestConfig by rememberUpdatedState(config)
    var pendingTarget by remember { mutableStateOf<String?>(null) }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val target = pendingTarget
        pendingTarget = null
        if (uri == null || target == null) return@rememberLauncherForActivityResult
        scope.launch {
            val (videoFlag, localPath) = withContext(Dispatchers.IO) {
                val vf = isVideoUri(context, uri)
                vf to copyUriToInternalMedia(context, uri, vf)
            }
            val cfg = latestConfig
            when (target) {
                "home_crest" -> onConfigChange(cfg.copy(home = cfg.home.copy(crestUri = localPath)))
                "away_crest" -> onConfigChange(cfg.copy(away = cfg.away.copy(crestUri = localPath)))
                "sponsor" -> if (cfg.sponsorUris.size < 6) {
                    onConfigChange(cfg.copy(sponsorUris = cfg.sponsorUris + localPath))
                }
                else -> if (target.startsWith("pause_")) {
                    val id = target.removePrefix("pause_").toIntOrNull()
                    if (id != null) {
                        val updated = cfg.pauseScreens.map { p ->
                            if (p.id == id) p.copy(imageUri = localPath, isVideo = videoFlag) else p
                        }
                        onConfigChange(cfg.copy(pauseScreens = updated))
                    }
                }
            }
        }
    }

    val launchMediaPicker: (String) -> Unit = { target ->
        pendingTarget = target
        mediaPicker.launch(arrayOf("image/*", "video/*"))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MegBlack)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = { if (step > 1) onStepChange(step - 1) else onCancel() }) {
                Text(if (step > 1) "Atrás" else "Cancelar", color = MegMuted)
            }
            Text("Paso $step de 4", color = MegYellow, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(64.dp))
        }

        Box(Modifier.weight(1f)) {
            when (step) {
                1 -> LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(SportType.entries) { sport ->
                        val selected = config.sport == sport
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (selected) MegYellow else MegSurface, RoundedCornerShape(10.dp))
                                .border(1.dp, if (selected) MegYellow else MegBorder, RoundedCornerShape(10.dp))
                                .clickable { onConfigChange(config.copy(sport = sport)) }
                                .padding(14.dp)
                        ) {
                            Column {
                                Text(
                                    sport.displayName,
                                    color = if (selected) MegBlack else MegWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "${sport.periodLabel} · ${if (sport.usesSets) "Por sets" else "Por puntos"}",
                                    color = if (selected) MegBlack.copy(alpha = 0.7f) else MegMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                2 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        TeamEditorCard(
                            title = "Equipo local",
                            team = config.home,
                            onChange = { onConfigChange(config.copy(home = it)) },
                            onPickCrest = { launchMediaPicker("home_crest") },
                            onClearCrest = { onConfigChange(config.copy(home = config.home.copy(crestUri = null))) }
                        )
                    }
                    item {
                        TeamEditorCard(
                            title = "Equipo visitante",
                            team = config.away,
                            onChange = { onConfigChange(config.copy(away = it)) },
                            onPickCrest = { launchMediaPicker("away_crest") },
                            onClearCrest = { onConfigChange(config.copy(away = config.away.copy(crestUri = null))) }
                        )
                    }
                    item {
                        Text("Estilo de marcador", color = MegMuted, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ScoreboardStyle.entries.forEach { style ->
                                FilterChip(
                                    selected = config.scoreboardStyle == style,
                                    onClick = { onConfigChange(config.copy(scoreboardStyle = style)) },
                                    label = { Text(style.displayName) }
                                )
                            }
                        }
                    }
                    item {
                        Text("Vista previa TV (${config.sport.displayName})", color = MegMuted, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MegSurface, RoundedCornerShape(10.dp))
                                .border(1.dp, MegBorder, RoundedCornerShape(10.dp))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Box(
                                Modifier
                                    .size(width = 6.dp, height = 28.dp)
                                    .background(parseColorHex(config.home.colorHex, MegBlue), RoundedCornerShape(3.dp))
                            )
                            Text(config.home.shortName, color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("0 - 0", color = MegYellow, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace, fontSize = 20.sp)
                            Text(config.away.shortName, color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Box(
                                Modifier
                                    .size(width = 6.dp, height = 28.dp)
                                    .background(parseColorHex(config.away.colorHex, MegRed), RoundedCornerShape(3.dp))
                            )
                        }
                    }
                }

                3 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(StreamDestination.entries) { dest ->
                        val selected = config.destination == dest
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (selected) MegElevated else MegSurface, RoundedCornerShape(10.dp))
                                .border(1.dp, if (selected) MegYellow else MegBorder, RoundedCornerShape(10.dp))
                                .clickable {
                                    onConfigChange(config.copy(destination = dest, rtmpUrl = dest.defaultRtmpUrl))
                                }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(dest.displayName, color = MegWhite, fontWeight = FontWeight.Medium)
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Grabar mientras transmite", color = MegWhite)
                                Text("Apagado por defecto para no llenar la memoria", color = MegMuted, fontSize = 12.sp)
                            }
                            Switch(
                                checked = config.recordWhileStreaming,
                                onCheckedChange = { onConfigChange(config.copy(recordWhileStreaming = it)) }
                            )
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Silenciar micrófono en tanda", color = MegWhite)
                                Text("Se apaga automáticamente al mostrar una pausa publicitaria", color = MegMuted, fontSize = 12.sp)
                            }
                            Switch(
                                checked = config.muteMicOnAdBreak,
                                onCheckedChange = { onConfigChange(config.copy(muteMicOnAdBreak = it)) }
                            )
                        }
                    }
                    item {
                        Text("Duración de highlight / repetición", color = MegMuted, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(5, 10, 15, 20).forEach { sec ->
                                FilterChip(
                                    selected = config.highlightSeconds == sec,
                                    onClick = { onConfigChange(config.copy(highlightSeconds = sec)) },
                                    label = { Text("${sec}s") }
                                )
                            }
                        }
                    }
                }

                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (config.destination != StreamDestination.SOLO_GRABAR) {
                        item {
                            OutlinedTextField(
                                value = config.rtmpUrl,
                                onValueChange = { onConfigChange(config.copy(rtmpUrl = it)) },
                                label = { Text("URL RTMP") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        item {
                            OutlinedTextField(
                                value = rtmpKey,
                                onValueChange = onRtmpKeyChange,
                                label = { Text("Clave RTMP (cifrada)") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MegSurface, RoundedCornerShape(12.dp))
                                .border(1.dp, MegBorder, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Patrocinadores (${config.sponsorUris.size}/6)", color = MegWhite, fontWeight = FontWeight.SemiBold)
                                Button(
                                    onClick = { launchMediaPicker("sponsor") },
                                    enabled = config.sponsorUris.size < 6,
                                    colors = ButtonDefaults.buttonColors(containerColor = MegBlue, contentColor = MegBlack)
                                ) { Text("Agregar") }
                            }
                            Text("Formatos aceptados: PNG, JPG, WebP o video MP4/WebM", color = MegMuted, fontSize = 11.sp)
                            config.sponsorUris.forEachIndexed { idx, uri ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(MegElevated, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(shortUriLabel(uri), color = MegWhite, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(
                                        onClick = {
                                            val updated = config.sponsorUris.filterIndexed { i, _ -> i != idx }
                                            onConfigChange(config.copy(sponsorUris = updated))
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Quitar", tint = MegRed, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Text("Pantallas de pausa y tandas publicitarias (4)", color = MegYellow, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    items(config.pauseScreens, key = { it.id }) { pause ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MegSurface, RoundedCornerShape(12.dp))
                                .border(1.dp, MegBorder, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = pause.title,
                                onValueChange = { text ->
                                    val updated = config.pauseScreens.map { if (it.id == pause.id) it.copy(title = text) else it }
                                    onConfigChange(config.copy(pauseScreens = updated))
                                },
                                label = { Text("Título pausa ${pause.id}") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = pause.subtitle,
                                onValueChange = { text ->
                                    val updated = config.pauseScreens.map { if (it.id == pause.id) it.copy(subtitle = text) else it }
                                    onConfigChange(config.copy(pauseScreens = updated))
                                },
                                label = { Text("Subtítulo") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Silenciar micrófono (tanda)", color = MegMuted, fontSize = 12.sp)
                                Switch(
                                    checked = pause.isAdBreak,
                                    onCheckedChange = { checked ->
                                        val updated = config.pauseScreens.map { if (it.id == pause.id) it.copy(isAdBreak = checked) else it }
                                        onConfigChange(config.copy(pauseScreens = updated))
                                    }
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(onClick = { launchMediaPicker("pause_${pause.id}") }) {
                                    Text("PNG / JPG / Video", fontSize = 12.sp, color = MegWhite)
                                }
                                Text(
                                    shortUriLabel(pause.imageUri, pause.isVideo),
                                    color = if (pause.imageUri != null) MegGreen else MegMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (pause.imageUri != null) {
                                    IconButton(
                                        onClick = {
                                            val updated = config.pauseScreens.map {
                                                if (it.id == pause.id) it.copy(imageUri = null, isVideo = false) else it
                                            }
                                            onConfigChange(config.copy(pauseScreens = updated))
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Quitar", tint = MegRed, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            if (pause.isVideo) {
                                Text("Este video se reproducirá en loop directamente en la transmisión en vivo y en la grabación MP4.", color = MegGreen, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { if (step < 4) onStepChange(step + 1) else onLaunchBroadcast() },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
        ) {
            Text(if (step < 4) "Siguiente" else "Ir a transmisión", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun TeamEditorCard(
    title: String,
    team: TeamConfig,
    onChange: (TeamConfig) -> Unit,
    onPickCrest: () -> Unit,
    onClearCrest: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MegSurface, RoundedCornerShape(12.dp))
            .border(1.dp, MegBorder, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, color = MegYellow, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = team.name,
                onValueChange = { onChange(team.copy(name = it, shortName = it.take(3).uppercase().ifBlank { "EQ" })) },
                label = { Text("Nombre") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = team.shortName,
                onValueChange = { onChange(team.copy(shortName = it.take(4).uppercase())) },
                label = { Text("Sigla") },
                singleLine = true,
                modifier = Modifier.width(88.dp)
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TEAM_COLOR_PRESETS.forEach { hex ->
                val selected = team.colorHex.equals(hex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(parseColorHex(hex))
                        .border(if (selected) 3.dp else 1.dp, if (selected) MegYellow else MegBorder, CircleShape)
                        .clickable { onChange(team.copy(colorHex = hex)) }
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onPickCrest) {
                Text("Escudo (PNG/JPG/Video)", color = MegWhite, fontSize = 12.sp)
            }
            Text(
                shortUriLabel(team.crestUri),
                color = if (team.crestUri != null) MegGreen else MegMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (team.crestUri != null) {
                IconButton(onClick = onClearCrest, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Quitar escudo", tint = MegRed, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun BroadcastScreen(
    config: MatchConfig,
    rtmpKey: String,
    scoreState: ScoreState,
    onConfigChange: (MatchConfig) -> Unit,
    onScoreStateChange: (ScoreState) -> Unit,
    onMediaSaved: (RecordedMedia) -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var isFullscreen by remember { mutableStateOf(false) }
    var micMuted by remember { mutableStateOf(false) }
    var micBeforeAdBreak by remember { mutableStateOf<Boolean?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var cameraRotationDeg by remember { mutableIntStateOf(0) }
    var isLiveOrRec by remember { mutableStateOf(false) }
    var isLocalRec by remember { mutableStateOf(false) }
    var showExitConfirmDialog by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(ConnectionStatus.IDLE) }
    var statusDetail by remember { mutableStateOf<String?>(null) }
    var sponsorIndex by remember { mutableIntStateOf(0) }
    var surfaceVersion by remember { mutableIntStateOf(0) }
    var replayBannerSeconds by remember { mutableStateOf<Int?>(null) }
    var isReplayLive by remember { mutableStateOf(false) }
    var noticeText by remember { mutableStateOf<String?>(null) }
    var showPauseDialog by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var timerDraftMinutes by remember { mutableStateOf("0") }
    var timerDraftSeconds by remember { mutableStateOf("00") }
    var pendingPauseUploadId by remember { mutableStateOf<Int?>(null) }
    var adLoopActive by remember { mutableStateOf(false) }

    val latestConfig by rememberUpdatedState(config)
    val latestScore by rememberUpdatedState(scoreState)
    val latestMicMuted by rememberUpdatedState(micMuted)
    val latestMicBeforeAd by rememberUpdatedState(micBeforeAdBreak)

    var hasPermissions by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    val batteryPct = remember {
        val bm = context.getSystemService(BatteryManager::class.java)
        bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    }

    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val streamController = remember {
        MegCamStreamController(
            context = context,
            onStatusChange = { st, detail ->
                status = st
                statusDetail = detail
            },
            onHighlightSaved = { file, dur ->
                onMediaSaved(
                    RecordedMedia(
                        id = UUID.randomUUID().toString(),
                        title = "Repetición ${dur / 1000}s · ${latestConfig.home.shortName} vs ${latestConfig.away.shortName}",
                        sportName = latestConfig.sport.displayName,
                        path = file.absolutePath,
                        isHighlight = true,
                        durationMs = dur,
                        sizeBytes = file.length(),
                        createdAt = System.currentTimeMillis()
                    )
                )
                noticeText = "Repetición de ${dur / 1000}s guardada en Movies/MegCam"
            },
            onHighlightError = { msg ->
                noticeText = msg
            },
            onFullRecordingReady = { file, dur ->
                onMediaSaved(
                    RecordedMedia(
                        id = UUID.randomUUID().toString(),
                        title = "${latestConfig.home.name} vs ${latestConfig.away.name}",
                        sportName = latestConfig.sport.displayName,
                        path = file.absolutePath,
                        isHighlight = false,
                        durationMs = dur,
                        sizeBytes = file.length(),
                        createdAt = System.currentTimeMillis()
                    )
                )
                noticeText = "Video del partido guardado en Movies/MegCam"
            }
        ).also {
            it.setReplayBufferEnabled(true)
            it.configureVideoQuality(
                prefer1080p = latestConfig.prefer1080p,
                bitrateKbps = latestConfig.videoQualityBitrateKbps,
                fps = latestConfig.videoFps
            )
        }
    }

    val applyPauseSelection: (Int?) -> Unit = { pauseId ->
        val nextPause = latestConfig.pauseScreens.firstOrNull { it.id == pauseId }
        val isAd = nextPause?.isAdBreak == true
        if (isAd && latestConfig.muteMicOnAdBreak) {
            if (latestMicBeforeAd == null) {
                micBeforeAdBreak = latestMicMuted
            }
            micMuted = true
            streamController.setAudioMuted(true)
            noticeText = "Tanda activa: micrófono silenciado automáticamente"
        } else if (latestMicBeforeAd != null) {
            val restored = latestMicBeforeAd!!
            micMuted = restored
            streamController.setAudioMuted(restored)
            micBeforeAdBreak = null
            noticeText = if (restored) "De vuelta en vivo (micrófono silenciado)" else "De vuelta en vivo (micrófono activo)"
        }
        onScoreStateChange(latestScore.copy(activePauseScreenId = pauseId))
    }

    val triggerReplay: (Int) -> Unit = { sec ->
        if (!isLiveOrRec) {
            noticeText = "Tocá Comienzo para iniciar el vivo antes de pasar una repetición"
        } else if (isReplayLive) {
            streamController.stopLiveReplay()
            isReplayLive = false
            noticeText = "De vuelta en vivo"
        } else {
            replayBannerSeconds = sec
            val target = File(context.filesDir, "highlights/repeticion_${sec}s_${System.currentTimeMillis()}.mp4")
            val started = streamController.triggerInstantReplay(
                seconds = sec,
                destinationFile = target,
                onReplayStarted = {
                    isReplayLive = true
                    replayBannerSeconds = null
                    noticeText = "REPETICIÓN ${sec}s EN VIVO"
                },
                onReplayFinished = {
                    isReplayLive = false
                    replayBannerSeconds = null
                }
            )
            noticeText = if (started) {
                "Preparando repetición ${sec}s…"
            } else {
                "Tocá Comienzo para iniciar el vivo (${sec}s)"
            }
        }
    }

    val pauseMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val slotId = pendingPauseUploadId
        pendingPauseUploadId = null
        if (uri == null || slotId == null) return@rememberLauncherForActivityResult
        noticeText = "Cargando archivo en pausa $slotId…"
        scope.launch {
            val (videoFlag, localPath) = withContext(Dispatchers.IO) {
                val vf = isVideoUri(context, uri)
                vf to copyUriToInternalMedia(context, uri, vf)
            }
            val updated = latestConfig.pauseScreens.map { p ->
                if (p.id == slotId) p.copy(imageUri = localPath, isVideo = videoFlag) else p
            }
            onConfigChange(latestConfig.copy(pauseScreens = updated))
            noticeText = "${if (videoFlag) "Video" else "Imagen"} cargada en pausa $slotId"
        }
    }

    val sponsorMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null || latestConfig.sponsorUris.size >= 6) return@rememberLauncherForActivityResult
        noticeText = "Cargando patrocinador…"
        scope.launch {
            val (_, localPath) = withContext(Dispatchers.IO) {
                val vf = isVideoUri(context, uri)
                vf to copyUriToInternalMedia(context, uri, vf)
            }
            onConfigChange(latestConfig.copy(sponsorUris = latestConfig.sponsorUris + localPath))
            noticeText = "Patrocinador agregado (${latestConfig.sponsorUris.size + 1}/6)"
        }
    }

    val remoteServer = remember {
        RemoteScoreboardServer(
            getConfig = { latestConfig },
            getState = { latestScore },
            onScoreAction = { team, delta, wicket ->
                mainHandler.post {
                    onScoreStateChange(SportsRules.applyScore(latestConfig.sport, latestScore, team == "home", delta, wicket))
                }
            },
            onPeriodAction = { delta ->
                mainHandler.post {
                    onScoreStateChange(latestScore.copy(period = (latestScore.period + delta).coerceAtLeast(1)))
                }
            },
            onTimerToggle = {
                mainHandler.post {
                    onScoreStateChange(latestScore.copy(timerRunning = !latestScore.timerRunning))
                }
            },
            onTimerReset = {
                mainHandler.post {
                    onScoreStateChange(latestScore.copy(timerSeconds = latestConfig.sport.defaultDurationSeconds, timerRunning = false))
                }
            },
            onPauseSelect = { id ->
                mainHandler.post { applyPauseSelection(id) }
            }
        )
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        hasPermissions = result[Manifest.permission.CAMERA] == true && result[Manifest.permission.RECORD_AUDIO] == true
    }

    LaunchedEffect(Unit) {
        if (!hasPermissions) {
            val perms = buildList {
                add(Manifest.permission.CAMERA)
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permLauncher.launch(perms.toTypedArray())
        }
        runCatching { remoteServer.start() }
    }

    LaunchedEffect(configuration.orientation, configuration.screenWidthDp, configuration.screenHeightDp) {
        delay(120)
        streamController.syncDisplayRotation()
    }

    BackHandler {
        when {
            showPauseDialog -> showPauseDialog = false
            showTimerDialog -> showTimerDialog = false
            showExitConfirmDialog -> showExitConfirmDialog = false
            isFullscreen -> isFullscreen = false
            isLiveOrRec -> showExitConfirmDialog = true
            else -> onExit()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { remoteServer.stop() }
            streamController.dispose()
        }
    }

    LaunchedEffect(scoreState.timerRunning) {
        while (scoreState.timerRunning) {
            delay(1000)
            val s = latestScore
            val next = if (latestConfig.sport.isCountDown) {
                (s.timerSeconds - 1).coerceAtLeast(0)
            } else s.timerSeconds + 1
            val nextShot = if (latestConfig.sport == SportType.BASQUET && s.shotClockSeconds > 0) {
                s.shotClockSeconds - 1
            } else s.shotClockSeconds
            onScoreStateChange(s.copy(timerSeconds = next, shotClockSeconds = nextShot))
        }
    }

    LaunchedEffect(config.sponsorUris.size) {
        if (config.sponsorUris.size > 1) {
            while (true) {
                delay(8000)
                sponsorIndex = (sponsorIndex + 1) % config.sponsorUris.size
            }
        } else {
            sponsorIndex = 0
        }
    }

    LaunchedEffect(replayBannerSeconds) {
        if (replayBannerSeconds != null) {
            delay(1600)
            replayBannerSeconds = null
        }
    }

    LaunchedEffect(noticeText) {
        if (noticeText != null) {
            delay(3200)
            noticeText = null
        }
    }

    LaunchedEffect(adLoopActive, scoreState.activePauseScreenId, config.pauseScreens) {
        if (!adLoopActive || scoreState.activePauseScreenId == null) return@LaunchedEffect
        val loaded = config.pauseScreens.filter { !it.imageUri.isNullOrBlank() }
        if (loaded.size <= 1) return@LaunchedEffect
        while (adLoopActive && latestScore.activePauseScreenId != null) {
            delay(10_000)
            val currentIdx = loaded.indexOfFirst { it.id == latestScore.activePauseScreenId }
            val nextAd = loaded[(currentIdx + 1) % loaded.size]
            applyPauseSelection(nextAd.id)
        }
    }

    LaunchedEffect(config.prefer1080p, config.videoQualityBitrateKbps, config.videoFps) {
        streamController.configureVideoQuality(
            prefer1080p = config.prefer1080p,
            bitrateKbps = config.videoQualityBitrateKbps,
            fps = config.videoFps
        )
    }

    LaunchedEffect(config, scoreState, sponsorIndex, replayBannerSeconds, surfaceVersion) {
        streamController.updateOverlay(config, scoreState, sponsorIndex, replayBannerSeconds)
    }

    val actionButtons = remember(config.sport) { SportsRules.actionButtonsFor(config.sport) }
    val activePause = config.pauseScreens.firstOrNull { it.id == scoreState.activePauseScreenId }

    val isLandscapeReady = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MegBlack)
    ) {
        val previewW = if (isFullscreen) maxWidth else maxWidth * 0.44f
        val previewH = if (isFullscreen) maxHeight else (previewW * 9f / 16f).coerceAtMost(maxHeight * 0.50f)

        // Superficie de cámara OpenGlView siempre montada en proporción 16:9 exacta (sin estiramiento ancho en pantallas 20:9)
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .width(previewW)
                .height(previewH)
                .background(Color.Black)
                .border(if (isFullscreen) 0.dp else 1.dp, if (isFullscreen) Color.Transparent else MegBorder),
            contentAlignment = Alignment.Center
        ) {
            if (hasPermissions && isLandscapeReady) {
                AndroidView(
                    factory = { ctx ->
                        OpenGlView(ctx).also { view ->
                            view.setAspectRatioMode(AspectRatioMode.Adjust)
                            streamController.attachPreview(view)
                            view.holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) {
                                    streamController.onSurfaceReady()
                                    surfaceVersion += 1
                                }

                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                    // No reiniciar cámara ni llamar GL recursivamente en surfaceChanged
                                }

                                override fun surfaceDestroyed(holder: SurfaceHolder) {
                                    streamController.onSurfaceDestroyed()
                                }
                            })
                        }
                    },
                    modifier = Modifier.aspectRatio(16f / 9f)
                )
            } else if (hasPermissions) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Fijando horizontal…", color = MegYellow, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Falta permiso de cámara", color = MegWhite, fontSize = 11.sp)
                    Button(
                        onClick = {
                            permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
                    ) { Text("Permitir", fontSize = 11.sp) }
                }
            }

            // Los videos de pausa y las repeticiones instantáneas se renderizan dentro de OpenGlView (SurfaceFilterRender),
            // saliendo en vivo en YouTube/RTMP y en la grabación MP4.
            if (isReplayLive) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MegRed.copy(alpha = 0.94f))
                        .border(1.dp, MegYellow, RoundedCornerShape(10.dp))
                        .clickable {
                            streamController.stopLiveReplay()
                            isReplayLive = false
                            noticeText = "De vuelta en vivo"
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("● REPETICIÓN EN VIVO", color = MegWhite, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    Text("✕ VOLVER", color = MegYellow, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Botón expandir / contraer pantalla completa en esquina superior derecha (lejos de botones del sistema)
            IconButton(
                onClick = { isFullscreen = !isFullscreen },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(40.dp)
                    .background(Color.Black.copy(alpha = 0.78f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
            ) {
                Icon(
                    if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    contentDescription = "Pantalla completa",
                    tint = MegYellow,
                    modifier = Modifier.size(22.dp)
                )
            }

            // En vista completa del vivo: barra deslizadora de ZOOM, ángulo, repetir y minimizar (siempre dentro del área segura)
            if (isFullscreen) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(16.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "ZOOM ${"%.1f".format(zoom)}x",
                        color = MegYellow,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Slider(
                        value = zoom,
                        onValueChange = {
                            zoom = it
                            streamController.setZoom(it)
                        },
                        valueRange = 1f..4f,
                        modifier = Modifier.weight(1f).height(26.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = MegYellow,
                            activeTrackColor = MegYellow,
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                        )
                    )
                    Button(
                        onClick = {
                            cameraRotationDeg = streamController.rotateCameraAngle()
                            noticeText = "Ángulo de cámara: $cameraRotationDeg°"
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MegElevated, contentColor = MegYellow)
                    ) { Text("${cameraRotationDeg}°", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    if (activePause != null) {
                        Button(
                            onClick = {
                                adLoopActive = false
                                applyPauseSelection(null)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite)
                        ) { Text("Detener tanda", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    }
                    Button(
                        onClick = { showPauseDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MegElevated, contentColor = MegWhite)
                    ) { Text("⋯", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = { isFullscreen = false },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
                    ) { Text("Marcador", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }

        // MODO CONSOLA CÓMODA (misma distribución que la captura del usuario)
        if (!isFullscreen) {
            // Panel superior derecho (al lado de la cámara 16:9)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .width(maxWidth - previewW)
                    .height(previewH)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Fila 1: < VOLVER | Puntuación remota | Tres puntos (⋯)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = { if (isLiveOrRec) showExitConfirmDialog = true else onExit() },
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("< VOLVER", color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(
                        modifier = Modifier
                            .background(MegSurface, RoundedCornerShape(10.dp))
                            .border(1.dp, MegBorder, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column {
                            Text("PUNTUACIÓN REMOTA", color = MegWhite, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text("Código ${remoteServer.accessCode}", color = MegGreen, fontSize = 10.sp)
                        }
                    }
                    IconButton(
                        onClick = { showPauseDialog = true },
                        modifier = Modifier
                            .size(36.dp)
                            .background(MegElevated, RoundedCornerShape(10.dp))
                            .border(1.dp, MegYellow, RoundedCornerShape(10.dp))
                    ) {
                        Icon(Icons.Default.MoreHoriz, contentDescription = "Opciones", tint = MegYellow)
                    }
                }

                // Fila 2: Mic | Flip | Ángulo cámara | Cronómetro grande editable + Play/Pause
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                micMuted = !micMuted
                                micBeforeAdBreak = null
                                streamController.setAudioMuted(micMuted)
                            },
                            modifier = Modifier
                                .size(38.dp)
                                .background(MegSurface, CircleShape)
                                .border(1.dp, if (micMuted) MegRed else MegBorder, CircleShape)
                        ) {
                            Icon(if (micMuted) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = "Mic", tint = if (micMuted) MegRed else MegWhite, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { streamController.switchCamera() },
                            modifier = Modifier.size(36.dp).background(MegSurface, CircleShape).border(1.dp, MegBorder, CircleShape)
                        ) {
                            Icon(Icons.Default.Cameraswitch, contentDescription = "Cambiar cámara", tint = MegWhite, modifier = Modifier.size(18.dp))
                        }
                        Button(
                            onClick = {
                                cameraRotationDeg = streamController.rotateCameraAngle()
                                noticeText = "Ángulo de cámara: $cameraRotationDeg°"
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MegSurface, contentColor = MegYellow)
                        ) {
                            Text("${cameraRotationDeg}°", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Pastilla grande de cronómetro editable
                    Row(
                        modifier = Modifier
                            .background(MegSurface, RoundedCornerShape(28.dp))
                            .border(1.dp, MegBorder, RoundedCornerShape(28.dp))
                            .padding(start = 14.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
                            .clickable {
                                timerDraftMinutes = (latestScore.timerSeconds / 60).toString()
                                timerDraftSeconds = "%02d".format(latestScore.timerSeconds % 60)
                                showTimerDialog = true
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column {
                            Text(if (config.sport.isCountDown) "CUENTA ATRÁS" else "CONTAR HASTA", color = MegMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Default.Edit, contentDescription = null, tint = MegYellow, modifier = Modifier.size(14.dp))
                                Text(
                                    SportsRules.formatTimer(scoreState.timerSeconds),
                                    color = MegWhite,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                        IconButton(
                            onClick = { onScoreStateChange(latestScore.copy(timerRunning = !latestScore.timerRunning)) },
                            modifier = Modifier.size(40.dp).background(MegYellow, CircleShape)
                        ) {
                            Icon(
                                if (scoreState.timerRunning) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Reloj",
                                tint = MegBlack,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }

                // Fila 3: Barra deslizadora de ZOOM + Extra rápido / Detener publicidad
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("ZOOM ${"%.1f".format(zoom)}x", color = MegYellow, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Slider(
                        value = zoom,
                        onValueChange = {
                            zoom = it
                            streamController.setZoom(it)
                        },
                        valueRange = 1f..4f,
                        modifier = Modifier.weight(1f).height(24.dp),
                        colors = SliderDefaults.colors(thumbColor = MegYellow, activeTrackColor = MegYellow)
                    )
                    if (activePause != null) {
                        Button(
                            onClick = {
                                adLoopActive = false
                                applyPauseSelection(null)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite)
                        ) { Text("Detener tanda", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                    } else if (config.sport == SportType.FUTBOL || config.sport == SportType.FUTSAL || config.sport == SportType.HANDBALL || config.sport == SportType.RUGBY) {
                        OutlinedButton(
                            onClick = { onScoreStateChange(latestScore.copy(addedTimeMinutes = (latestScore.addedTimeMinutes + 1).coerceAtMost(15))) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp)
                        ) { Text("+${scoreState.addedTimeMinutes}' extra", color = MegGreen, fontSize = 10.sp) }
                    } else if (config.sport == SportType.BASQUET) {
                        OutlinedButton(
                            onClick = { onScoreStateChange(latestScore.copy(shotClockSeconds = 24)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp)
                        ) { Text("Pos ${scoreState.shotClockSeconds}s", color = MegYellow, fontSize = 10.sp) }
                    }
                }
            }

            // FILA CENTRAL: Dos tarjetas gigantes Local / Visitante con - / Score / +
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 58.dp, start = 10.dp, end = 10.dp)
                    .fillMaxWidth()
                    .height((maxHeight - previewH - 68.dp).coerceAtLeast(100.dp)),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Tarjeta LOCAL
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(MegSurface, RoundedCornerShape(14.dp))
                        .border(1.dp, MegBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(12.dp).background(parseColorHex(config.home.colorHex, MegBlue), CircleShape))
                        Text(config.home.shortName, color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(
                            onClick = { onScoreStateChange(SportsRules.applyScore(config.sport, latestScore, true, -1)) },
                            modifier = Modifier.size(48.dp).background(MegElevated, CircleShape)
                        ) { Text("−", color = MegWhite, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("PUNTO", color = MegMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            Text(
                                SportsRules.formatScore(config.sport, scoreState, true),
                                color = MegWhite,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        IconButton(
                            onClick = { onScoreStateChange(SportsRules.applyScore(config.sport, latestScore, true, actionButtons.firstOrNull()?.delta ?: 1)) },
                            modifier = Modifier.size(48.dp).background(MegYellow, CircleShape)
                        ) { Text("+", color = MegBlack, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
                    }
                    if (actionButtons.size > 2) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            actionButtons.forEach { btn ->
                                Button(
                                    onClick = { onScoreStateChange(SportsRules.applyScore(config.sport, latestScore, true, btn.delta, btn.isWicket)) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MegElevated, contentColor = MegWhite)
                                ) { Text(btn.label, fontSize = 10.sp) }
                            }
                        }
                    }
                }

                // Tarjeta VISITANTE
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(MegSurface, RoundedCornerShape(14.dp))
                        .border(1.dp, MegBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(12.dp).background(parseColorHex(config.away.colorHex, MegRed), CircleShape))
                        Text(config.away.shortName, color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(
                            onClick = { onScoreStateChange(SportsRules.applyScore(config.sport, latestScore, false, -1)) },
                            modifier = Modifier.size(48.dp).background(MegElevated, CircleShape)
                        ) { Text("−", color = MegWhite, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("PUNTO", color = MegMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            Text(
                                SportsRules.formatScore(config.sport, scoreState, false),
                                color = MegWhite,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        IconButton(
                            onClick = { onScoreStateChange(SportsRules.applyScore(config.sport, latestScore, false, actionButtons.firstOrNull()?.delta ?: 1)) },
                            modifier = Modifier.size(48.dp).background(MegYellow, CircleShape)
                        ) { Text("+", color = MegBlack, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
                    }
                    if (actionButtons.size > 2) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            actionButtons.forEach { btn ->
                                Button(
                                    onClick = { onScoreStateChange(SportsRules.applyScore(config.sport, latestScore, false, btn.delta, btn.isWicket)) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MegElevated, contentColor = MegWhite)
                                ) { Text(btn.label, fontSize = 10.sp) }
                            }
                        }
                    }
                }
            }

            // BARRA INFERIOR FIJA (Comienzo | Estado | Repetición 5/10/15s | Set/Período -/+ | Batería)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(52.dp)
                    .background(MegSurface)
                    .border(1.dp, MegBorder)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Comienzo / Detener + control manual REC / Solo vivo
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        onClick = {
                            if (!isLiveOrRec) {
                                runCatching {
                                    ContextCompat.startForegroundService(context, Intent(context, BroadcastForegroundService::class.java))
                                }
                                val endpoint = if (config.destination == StreamDestination.SOLO_GRABAR || config.rtmpUrl.isBlank()) null
                                else "${config.rtmpUrl.trimEnd('/')}/$rtmpKey"
                                val shouldRecord = config.destination == StreamDestination.SOLO_GRABAR || config.recordWhileStreaming
                                val outFile = if (shouldRecord) {
                                    File(context.filesDir, "videos/megcam_${System.currentTimeMillis()}.mp4")
                                } else null
                                val started = streamController.startLiveOrRecord(endpoint, shouldRecord, outFile)
                                isLiveOrRec = started
                                isLocalRec = started && shouldRecord
                            } else {
                                val (file, dur) = streamController.stopAll()
                                isLiveOrRec = false
                                isLocalRec = false
                                isReplayLive = false
                                replayBannerSeconds = null
                                if (file != null && file.exists()) {
                                    onMediaSaved(
                                        RecordedMedia(
                                            id = UUID.randomUUID().toString(),
                                            title = "${config.home.name} vs ${config.away.name}",
                                            sportName = config.sport.displayName,
                                            path = file.absolutePath,
                                            isHighlight = false,
                                            durationMs = dur,
                                            sizeBytes = file.length(),
                                            createdAt = System.currentTimeMillis()
                                        )
                                    )
                                }
                            }
                        },
                        modifier = Modifier.size(38.dp).background(MegRed, CircleShape).border(2.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                    ) {
                        if (isLiveOrRec) Icon(Icons.Default.Stop, contentDescription = "Detener", tint = MegWhite, modifier = Modifier.size(20.dp))
                    }
                    Column {
                        val liveLabel = when {
                            !isLiveOrRec -> "Comienzo"
                            config.destination == StreamDestination.SOLO_GRABAR -> "GRABANDO"
                            isLocalRec -> "EN VIVO · REC"
                            else -> "EN VIVO"
                        }
                        Text(liveLabel, color = if (isLiveOrRec) MegGreen else MegWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(status.label + (statusDetail?.let { " · $it" } ?: ""), color = MegMuted, fontSize = 10.sp)
                    }
                    if (config.destination != StreamDestination.SOLO_GRABAR) {
                        val recOn = if (isLiveOrRec) isLocalRec else config.recordWhileStreaming
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (recOn) MegRed else MegElevated)
                                .border(1.dp, if (recOn) MegRed else MegBorder, RoundedCornerShape(14.dp))
                                .clickable {
                                    if (!isLiveOrRec) {
                                        val next = !config.recordWhileStreaming
                                        onConfigChange(config.copy(recordWhileStreaming = next))
                                        noticeText = if (next) "Grabación local ACTIVADA para este vivo" else "Solo transmisión (no guarda video)"
                                    } else if (!isLocalRec) {
                                        val outFile = File(context.filesDir, "videos/megcam_${System.currentTimeMillis()}.mp4")
                                        if (streamController.startLocalRecording(outFile)) {
                                            isLocalRec = true
                                            noticeText = "Grabación local iniciada"
                                        } else {
                                            noticeText = "No se pudo iniciar grabación local"
                                        }
                                    } else {
                                        val (file, dur) = streamController.stopLocalRecording()
                                        isLocalRec = false
                                        if (file != null && file.exists()) {
                                            onMediaSaved(
                                                RecordedMedia(
                                                    id = UUID.randomUUID().toString(),
                                                    title = "${config.home.name} vs ${config.away.name}",
                                                    sportName = config.sport.displayName,
                                                    path = file.absolutePath,
                                                    isHighlight = false,
                                                    durationMs = dur,
                                                    sizeBytes = file.length(),
                                                    createdAt = System.currentTimeMillis()
                                                )
                                            )
                                        }
                                        noticeText = "Grabación local detenida y guardada"
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(if (recOn) "● REC" else "Solo vivo", color = MegWhite, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Repetición 5 / 10 / 15s (guarda clip MP4 y lo pasa EN VIVO al instante)
                Row(
                    modifier = Modifier
                        .background(if (isReplayLive) MegRed else MegYellow, RoundedCornerShape(20.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isReplayLive) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black.copy(alpha = 0.35f))
                                .clickable {
                                    streamController.stopLiveReplay()
                                    isReplayLive = false
                                    noticeText = "De vuelta en vivo"
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("● EN VIVO (Volver)", color = MegWhite, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    } else {
                        Text("REP", color = MegBlack, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        listOf(5, 10, 15).forEach { sec ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MegBlack.copy(alpha = 0.16f))
                                    .clickable { triggerReplay(sec) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text("${sec}s", color = MegBlack, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Set / Período -/+
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        onClick = { onScoreStateChange(latestScore.copy(period = (latestScore.period - 1).coerceAtLeast(1))) },
                        modifier = Modifier.size(32.dp).background(MegElevated, CircleShape)
                    ) { Text("−", color = MegWhite, fontWeight = FontWeight.Bold) }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${scoreState.period}", color = MegWhite, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                        Text(config.sport.periodLabel.uppercase(), color = MegMuted, fontSize = 9.sp)
                    }
                    IconButton(
                        onClick = { onScoreStateChange(latestScore.copy(period = latestScore.period + 1)) },
                        modifier = Modifier.size(32.dp).background(MegElevated, CircleShape)
                    ) { Text("+", color = MegWhite, fontWeight = FontWeight.Bold) }
                }

                Text(if (batteryPct >= 0) "$batteryPct%" else "", color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (noticeText != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .background(Color.Black.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                    .border(1.dp, MegYellow, RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(noticeText!!, color = MegYellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (showPauseDialog) {
        AlertDialog(
            onDismissRequest = { showPauseDialog = false },
            containerColor = MegSurface,
            title = { Text("Opciones en vivo (⋯)", color = MegYellow, fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text("ESTILO DE MARCADOR", color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ScoreboardStyle.entries.forEach { st ->
                                FilterChip(
                                    selected = config.scoreboardStyle == st,
                                    onClick = { onConfigChange(config.copy(scoreboardStyle = st)) },
                                    label = { Text(st.displayName, fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    item {
                        HorizontalDivider(color = MegBorder)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "CALIDAD DE VIDEO (${if (config.prefer1080p) "1080p" else "720p"} · ${config.videoQualityBitrateKbps / 1000f} Mbps · ${config.videoFps} fps)",
                            color = MegWhite,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text(
                            "Se aplica al iniciar el próximo vivo o grabación (16:9 horizontal fija, audio 48 kHz estéreo)",
                            color = MegMuted,
                            fontSize = 10.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SPORTS_QUALITY_PRESETS.forEach { p ->
                                val selected = config.prefer1080p == p.prefer1080p &&
                                    config.videoQualityBitrateKbps == p.bitrateKbps &&
                                    config.videoFps == p.fps
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        onConfigChange(
                                            config.copy(
                                                prefer1080p = p.prefer1080p,
                                                videoQualityBitrateKbps = p.bitrateKbps,
                                                videoFps = p.fps
                                            )
                                        )
                                        noticeText = "Calidad fijada: ${p.label}"
                                    },
                                    label = { Text(p.label, fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    item {
                        HorizontalDivider(color = MegBorder)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("TEXTO / BANNER EN VIVO", color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text("Se muestra en la parte inferior del video", color = MegMuted, fontSize = 10.sp)
                            }
                            Switch(
                                checked = config.bannerTextEnabled,
                                onCheckedChange = { onConfigChange(config.copy(bannerTextEnabled = it)) }
                            )
                        }
                        OutlinedTextField(
                            value = config.bannerText,
                            onValueChange = { onConfigChange(config.copy(bannerText = it)) },
                            placeholder = { Text("Ej: ¡Dejá tu like y suscribite!") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        HorizontalDivider(color = MegBorder)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("PATROCINADORES (${config.sponsorUris.size}/6)", color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            OutlinedButton(
                                onClick = { sponsorMediaPicker.launch(arrayOf("image/*", "video/*")) },
                                enabled = config.sponsorUris.size < 6,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp)
                            ) { Text("Añadir PNG/JPG/Video", color = MegBlue, fontSize = 11.sp) }
                        }
                    }

                    item {
                        HorizontalDivider(color = MegBorder)
                        Spacer(Modifier.height(6.dp))
                        val loadedAds = config.pauseScreens.filter { !it.imageUri.isNullOrBlank() }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (loadedAds.size > 1) {
                                Button(
                                    onClick = {
                                        if (adLoopActive) {
                                            adLoopActive = false
                                        } else {
                                            adLoopActive = true
                                            val current = scoreState.activePauseScreenId
                                            if (current == null || loadedAds.none { it.id == current }) {
                                                applyPauseSelection(loadedAds.first().id)
                                            }
                                        }
                                        showPauseDialog = false
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (adLoopActive) MegRed else MegYellow,
                                        contentColor = if (adLoopActive) MegWhite else MegBlack
                                    )
                                ) {
                                    Text(
                                        if (adLoopActive) "Detener tanda automática" else "Reproducir todas en loop automático",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    adLoopActive = false
                                    applyPauseSelection(null)
                                    showPauseDialog = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = MegGreen, contentColor = MegBlack)
                            ) { Text("VOLVER EN VIVO (quitar tanda)", fontWeight = FontWeight.Bold) }
                        }
                    }

                    items(config.pauseScreens, key = { it.id }) { pause ->
                        val isActive = scoreState.activePauseScreenId == pause.id
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isActive) MegElevated else MegBlack, RoundedCornerShape(10.dp))
                                .border(1.dp, if (isActive) MegRed else MegBorder, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(pause.title, color = MegWhite, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Text(
                                        "${if (pause.isAdBreak) "Tanda (silencia mic)" else "Pausa"} · ${shortUriLabel(pause.imageUri, pause.isVideo)}",
                                        color = MegMuted,
                                        fontSize = 11.sp
                                    )
                                }
                                Button(
                                    onClick = {
                                        if (isActive) {
                                            adLoopActive = false
                                            applyPauseSelection(null)
                                        } else {
                                            applyPauseSelection(pause.id)
                                        }
                                        showPauseDialog = false
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isActive) MegRed else MegYellow,
                                        contentColor = if (isActive) MegWhite else MegBlack
                                    )
                                ) { Text(if (isActive) "Quitar" else "Mostrar", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        pendingPauseUploadId = pause.id
                                        pauseMediaPicker.launch(arrayOf("image/*", "video/*"))
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(30.dp)
                                ) { Text("Añadir imagen / video", color = MegBlue, fontSize = 11.sp) }
                                if (pause.imageUri != null) {
                                    OutlinedButton(
                                        onClick = {
                                            val updated = config.pauseScreens.map {
                                                if (it.id == pause.id) it.copy(imageUri = null, isVideo = false) else it
                                            }
                                            onConfigChange(config.copy(pauseScreens = updated))
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) { Text("Quitar archivo", color = MegRed, fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPauseDialog = false }) { Text("Cerrar", color = MegYellow) }
            }
        )
    }

    if (showTimerDialog) {
        AlertDialog(
            onDismissRequest = { showTimerDialog = false },
            containerColor = MegSurface,
            title = { Text("Editar cronómetro", color = MegWhite) },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = timerDraftMinutes,
                        onValueChange = { timerDraftMinutes = it.filter(Char::isDigit).take(3) },
                        label = { Text("Min") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = timerDraftSeconds,
                        onValueChange = { timerDraftSeconds = it.filter(Char::isDigit).take(2) },
                        label = { Text("Seg") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val mins = timerDraftMinutes.toIntOrNull() ?: 0
                    val secs = (timerDraftSeconds.toIntOrNull() ?: 0).coerceIn(0, 59)
                    onScoreStateChange(latestScore.copy(timerSeconds = mins * 60 + secs))
                    showTimerDialog = false
                }) { Text("Aplicar", color = MegYellow) }
            },
            dismissButton = {
                TextButton(onClick = { showTimerDialog = false }) { Text("Cancelar", color = MegMuted) }
            }
        )
    }

    if (showExitConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showExitConfirmDialog = false },
            containerColor = MegSurface,
            title = { Text("¿Salir del vivo?", color = MegYellow, fontWeight = FontWeight.Bold) },
            text = { Text("Estás transmitiendo o grabando. Si salís se va a detener la emisión.", color = MegWhite) },
            confirmButton = {
                Button(
                    onClick = {
                        showExitConfirmDialog = false
                        onExit()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite)
                ) { Text("Salir igual", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirmDialog = false }) { Text("Seguir transmitiendo", color = MegGreen) }
            }
        )
    }
}

@Composable
private fun NewsBroadcastScreen(
    config: NewsConfig,
    rtmpKey: String,
    onConfigChange: (NewsConfig) -> Unit,
    onRtmpKeyChange: (String) -> Unit,
    onMediaSaved: (RecordedMedia) -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()

    var liveState by remember {
        mutableStateOf(
            NewsLiveState(
                headline = config.headlines.firstOrNull()?.title ?: "COBERTURA ESPECIAL EN VIVO",
                subheadline = config.headlines.firstOrNull()?.subtitle ?: "Seguimos minuto a minuto las últimas novedades"
            )
        )
    }
    var isFullscreen by remember { mutableStateOf(false) }
    var micMuted by remember { mutableStateOf(false) }
    var micBeforeAdBreak by remember { mutableStateOf<Boolean?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var cameraRotationDeg by remember { mutableIntStateOf(0) }
    var isLiveOrRec by remember { mutableStateOf(false) }
    var isLocalRec by remember { mutableStateOf(false) }
    var showExitConfirmDialog by remember { mutableStateOf(false) }
    var showOptionsDialog by remember { mutableStateOf(false) }
    var showRemoteDialog by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(ConnectionStatus.IDLE) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var statusDetail by remember { mutableStateOf<String?>(null) }
    var sponsorIndex by remember { mutableIntStateOf(0) }
    var tickerOffsetPx by remember { mutableFloatStateOf(0f) }
    var surfaceVersion by remember { mutableIntStateOf(0) }
    var noticeText by remember { mutableStateOf<String?>(null) }
    var pendingPauseUploadId by remember { mutableStateOf<Int?>(null) }
    var adLoopActive by remember { mutableStateOf(false) }
    var controlTab by remember { mutableIntStateOf(0) } // 0=Zócalo, 1=Cola, 2=Orador, 3=Marquesina

    val latestConfig by rememberUpdatedState(config)
    val latestLive by rememberUpdatedState(liveState)
    val latestMicMuted by rememberUpdatedState(micMuted)
    val latestMicBeforeAd by rememberUpdatedState(micBeforeAdBreak)

    var hasPermissions by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    val batteryPct = remember {
        val bm = context.getSystemService(BatteryManager::class.java)
        bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    }

    val streamController = remember {
        MegCamStreamController(
            context = context,
            onStatusChange = { st, detail ->
                status = st
                statusDetail = detail
            },
            onHighlightSaved = { _, _ -> },
            onHighlightError = { msg -> noticeText = msg }
        )
    }

    val applyPauseSelection: (Int?) -> Unit = { pauseId ->
        val nextPause = latestConfig.pauseScreens.firstOrNull { it.id == pauseId }
        val isAd = nextPause?.isAdBreak == true
        if (isAd && latestConfig.muteMicOnAdBreak) {
            if (latestMicBeforeAd == null) {
                micBeforeAdBreak = latestMicMuted
            }
            micMuted = true
            streamController.setAudioMuted(true)
            noticeText = "Tanda activa: micrófono silenciado automáticamente"
        } else if (latestMicBeforeAd != null) {
            val restored = latestMicBeforeAd!!
            micMuted = restored
            streamController.setAudioMuted(restored)
            micBeforeAdBreak = null
            noticeText = if (restored) "De vuelta en vivo (micrófono silenciado)" else "De vuelta en vivo (micrófono activo)"
        }
        liveState = latestLive.copy(activePauseScreenId = pauseId)
    }

    val channelLogoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        noticeText = "Cargando logo del canal…"
        scope.launch {
            val localPath = withContext(Dispatchers.IO) { copyUriToInternalMedia(context, uri, false) }
            onConfigChange(latestConfig.copy(channelLogoUri = localPath))
            noticeText = "Logo del canal actualizado"
        }
    }

    val sponsorMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null || latestConfig.sponsorUris.size >= 6) return@rememberLauncherForActivityResult
        noticeText = "Cargando patrocinador…"
        scope.launch {
            val localPath = withContext(Dispatchers.IO) {
                val vf = isVideoUri(context, uri)
                copyUriToInternalMedia(context, uri, vf)
            }
            onConfigChange(latestConfig.copy(sponsorUris = latestConfig.sponsorUris + localPath))
            noticeText = "Patrocinador agregado (${latestConfig.sponsorUris.size + 1}/6)"
        }
    }

    val pauseMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val slotId = pendingPauseUploadId
        pendingPauseUploadId = null
        if (uri == null || slotId == null) return@rememberLauncherForActivityResult
        noticeText = "Cargando archivo en pausa $slotId…"
        scope.launch {
            val (videoFlag, localPath) = withContext(Dispatchers.IO) {
                val vf = isVideoUri(context, uri)
                vf to copyUriToInternalMedia(context, uri, vf)
            }
            val updated = latestConfig.pauseScreens.map { p ->
                if (p.id == slotId) p.copy(imageUri = localPath, isVideo = videoFlag) else p
            }
            onConfigChange(latestConfig.copy(pauseScreens = updated))
            noticeText = "${if (videoFlag) "Video" else "Imagen"} cargada en pausa $slotId"
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        hasPermissions = result[Manifest.permission.CAMERA] == true && result[Manifest.permission.RECORD_AUDIO] == true
    }

    val remoteServer = remember {
        RemoteScoreboardServer(
            mode = "news",
            getNewsConfig = { latestConfig },
            getNewsState = { latestLive },
            getMicMuted = { latestMicMuted },
            onMicToggle = {
                mainHandler.post {
                    micMuted = !latestMicMuted
                    micBeforeAdBreak = null
                    streamController.setAudioMuted(micMuted)
                }
            },
            onPauseSelect = { id ->
                mainHandler.post {
                    adLoopActive = false
                    applyPauseSelection(id)
                }
            },
            onNewsStateUpdate = { next ->
                mainHandler.post { liveState = next }
            },
            onNewsThemeChange = { theme ->
                mainHandler.post { onConfigChange(latestConfig.copy(theme = theme)) }
            }
        )
    }

    LaunchedEffect(Unit) {
        if (!hasPermissions) {
            val perms = buildList {
                add(Manifest.permission.CAMERA)
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permLauncher.launch(perms.toTypedArray())
        }
        runCatching { remoteServer.start() }
    }

    LaunchedEffect(configuration.orientation, configuration.screenWidthDp, configuration.screenHeightDp) {
        delay(120)
        streamController.syncDisplayRotation()
    }

    BackHandler {
        when {
            showRemoteDialog -> showRemoteDialog = false
            showOptionsDialog -> showOptionsDialog = false
            showExitConfirmDialog -> showExitConfirmDialog = false
            isFullscreen -> isFullscreen = false
            isLiveOrRec -> showExitConfirmDialog = true
            else -> onExit()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { remoteServer.stop() }
            streamController.dispose()
        }
    }

    LaunchedEffect(config.sponsorUris.size) {
        if (config.sponsorUris.size > 1) {
            while (true) {
                delay(8000)
                sponsorIndex = (sponsorIndex + 1) % config.sponsorUris.size
            }
        } else {
            sponsorIndex = 0
        }
    }

    LaunchedEffect(liveState.showTicker, liveState.activePauseScreenId) {
        if (liveState.showTicker && liveState.activePauseScreenId == null) {
            while (latestLive.showTicker && latestLive.activePauseScreenId == null) {
                delay(120)
                tickerOffsetPx += 14f
            }
        }
    }

    LaunchedEffect(noticeText) {
        if (noticeText != null) {
            delay(3200)
            noticeText = null
        }
    }

    LaunchedEffect(adLoopActive, liveState.activePauseScreenId, config.pauseScreens) {
        if (!adLoopActive || liveState.activePauseScreenId == null) return@LaunchedEffect
        val loaded = config.pauseScreens.filter { !it.imageUri.isNullOrBlank() }
        if (loaded.size <= 1) return@LaunchedEffect
        while (adLoopActive && latestLive.activePauseScreenId != null) {
            delay(10_000)
            val currentIdx = loaded.indexOfFirst { it.id == latestLive.activePauseScreenId }
            val nextAd = loaded[(currentIdx + 1) % loaded.size]
            applyPauseSelection(nextAd.id)
        }
    }

    LaunchedEffect(config, liveState, sponsorIndex, tickerOffsetPx, surfaceVersion) {
        streamController.updateNewsOverlay(config, liveState, sponsorIndex, tickerOffsetPx)
    }

    val activePause = config.pauseScreens.firstOrNull { it.id == liveState.activePauseScreenId }
    val isLandscapeReady = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MegBlack)
    ) {
        val previewW = if (isFullscreen) maxWidth else maxWidth * 0.44f
        val previewH = if (isFullscreen) maxHeight else (previewW * 9f / 16f).coerceAtMost(maxHeight * 0.56f)

        // Vista de cámara persistente en proporción 16:9 exacta (sin estiramiento ancho en pantallas 20:9)
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .width(previewW)
                .height(previewH)
                .background(Color.Black)
                .border(if (isFullscreen) 0.dp else 1.dp, if (isFullscreen) Color.Transparent else MegBorder),
            contentAlignment = Alignment.Center
        ) {
            if (hasPermissions && isLandscapeReady) {
                AndroidView(
                    factory = { ctx ->
                        OpenGlView(ctx).also { view ->
                            view.setAspectRatioMode(AspectRatioMode.Adjust)
                            streamController.attachPreview(view)
                            view.holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) {
                                    streamController.onSurfaceReady()
                                    surfaceVersion += 1
                                }

                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

                                override fun surfaceDestroyed(holder: SurfaceHolder) {
                                    streamController.onSurfaceDestroyed()
                                }
                            })
                        }
                    },
                    modifier = Modifier.aspectRatio(16f / 9f)
                )
            } else if (hasPermissions) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Fijando horizontal…", color = MegYellow, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Falta permiso de cámara", color = MegWhite, fontSize = 11.sp)
                    Button(
                        onClick = { permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) },
                        colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
                    ) { Text("Permitir", fontSize = 11.sp) }
                }
            }

            // Los videos publicitarios se transmiten en vivo dentro de OpenGlView (SurfaceFilterRender).

            IconButton(
                onClick = { isFullscreen = !isFullscreen },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(40.dp)
                    .background(Color.Black.copy(alpha = 0.78f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
            ) {
                Icon(
                    if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    contentDescription = "Pantalla completa",
                    tint = MegYellow,
                    modifier = Modifier.size(22.dp)
                )
            }

            // Controles en pantalla completa: Zoom + ángulo + Último Momento + Detener tanda + Opciones + Estudio
            if (isFullscreen) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(16.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("ZOOM ${"%.1f".format(zoom)}x", color = MegYellow, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Slider(
                        value = zoom,
                        onValueChange = {
                            zoom = it
                            streamController.setZoom(it)
                        },
                        valueRange = 1f..4f,
                        modifier = Modifier.weight(1f).height(26.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = MegYellow,
                            activeTrackColor = MegYellow,
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                        )
                    )
                    Button(
                        onClick = {
                            cameraRotationDeg = streamController.rotateCameraAngle()
                            noticeText = "Ángulo: $cameraRotationDeg°"
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MegElevated, contentColor = MegYellow)
                    ) { Text("${cameraRotationDeg}°", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = { liveState = latestLive.copy(breakingActive = !latestLive.breakingActive) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (liveState.breakingActive) MegRed else MegElevated,
                            contentColor = MegWhite
                        )
                    ) { Text("Urgente", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    if (activePause != null) {
                        Button(
                            onClick = {
                                adLoopActive = false
                                applyPauseSelection(null)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite)
                        ) { Text("Detener tanda", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    }
                    Button(
                        onClick = { isFullscreen = false },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
                    ) { Text("Estudio", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }

        if (!isFullscreen) {
            // Controles rápidos debajo de la cámara (izquierda)
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = previewH + 6.dp, start = 10.dp, end = 10.dp)
                    .width(previewW - 20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ZOOM ${"%.1f".format(zoom)}x", color = MegYellow, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Slider(
                        value = zoom,
                        onValueChange = {
                            zoom = it
                            streamController.setZoom(it)
                        },
                        valueRange = 1f..4f,
                        modifier = Modifier.weight(1f).height(24.dp),
                        colors = SliderDefaults.colors(thumbColor = MegYellow, activeTrackColor = MegYellow)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            micMuted = !micMuted
                            micBeforeAdBreak = null
                            streamController.setAudioMuted(micMuted)
                        },
                        modifier = Modifier.size(34.dp).background(MegSurface, CircleShape).border(1.dp, if (micMuted) MegRed else MegBorder, CircleShape)
                    ) {
                        Icon(if (micMuted) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = "Mic", tint = if (micMuted) MegRed else MegWhite, modifier = Modifier.size(16.dp))
                    }
                    IconButton(
                        onClick = { streamController.switchCamera() },
                        modifier = Modifier.size(34.dp).background(MegSurface, CircleShape).border(1.dp, MegBorder, CircleShape)
                    ) {
                        Icon(Icons.Default.Cameraswitch, contentDescription = "Cambiar cámara", tint = MegWhite, modifier = Modifier.size(16.dp))
                    }
                    Button(
                        onClick = {
                            cameraRotationDeg = streamController.rotateCameraAngle()
                            noticeText = "Ángulo: $cameraRotationDeg°"
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MegSurface, contentColor = MegYellow)
                    ) { Text("${cameraRotationDeg}°", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = { liveState = latestLive.copy(breakingActive = !latestLive.breakingActive) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp).weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (liveState.breakingActive) MegRed else MegElevated,
                            contentColor = MegWhite
                        )
                    ) { Text(if (liveState.breakingActive) "QUITAR URGENTE" else "ÚLTIMO MOMENTO", fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
                }
            }

            // Panel derecho: Consola de Eventos / Noticias
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .width(maxWidth - previewW)
                    .height(maxHeight - 54.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = { if (isLiveOrRec) showExitConfirmDialog = true else onExit() },
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text("< VOLVER", color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("EVENTOS / NOTICIAS", color = MegYellow, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { showRemoteDialog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MegElevated, contentColor = MegBlue)
                        ) { Text("Remoto", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                        IconButton(
                            onClick = { showOptionsDialog = true },
                            modifier = Modifier.size(34.dp).background(MegElevated, RoundedCornerShape(10.dp)).border(1.dp, MegYellow, RoundedCornerShape(10.dp))
                        ) {
                            Icon(Icons.Default.MoreHoriz, contentDescription = "Opciones", tint = MegYellow)
                        }
                    }
                }

                // Selector de estilo visual TV
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    NewsTheme.entries.forEach { t ->
                        FilterChip(
                            selected = config.theme == t,
                            onClick = { onConfigChange(config.copy(theme = t)) },
                            label = { Text(t.displayName, fontSize = 11.sp) }
                        )
                    }
                }

                // Pestañas de control
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("Zócalo", "Cola", "Orador", "Ticker").forEachIndexed { idx, label ->
                        val selected = controlTab == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) MegYellow else MegSurface)
                                .border(1.dp, if (selected) MegYellow else MegBorder, RoundedCornerShape(8.dp))
                                .clickable { controlTab = idx }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = if (selected) MegBlack else MegWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(MegSurface, RoundedCornerShape(12.dp))
                        .border(1.dp, MegBorder, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (controlTab) {
                        0 -> item {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Mostrar zócalo principal", color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Switch(
                                    checked = liveState.showLowerThird,
                                    onCheckedChange = { liveState = latestLive.copy(showLowerThird = it) }
                                )
                            }
                            OutlinedTextField(
                                value = liveState.headline,
                                onValueChange = { liveState = latestLive.copy(headline = it) },
                                label = { Text("Titular") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = liveState.subheadline,
                                onValueChange = { liveState = latestLive.copy(subheadline = it) },
                                label = { Text("Subtítulo / Bajada") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    if (liveState.headline.isNotBlank()) {
                                        val entry = NewsHeadline(
                                            id = UUID.randomUUID().toString(),
                                            title = liveState.headline.trim(),
                                            subtitle = liveState.subheadline.trim()
                                        )
                                        onConfigChange(config.copy(headlines = listOf(entry) + config.headlines))
                                        noticeText = "Titular guardado en la cola"
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MegBlue, contentColor = MegBlack),
                                modifier = Modifier.fillMaxWidth().height(36.dp)
                            ) { Text("Guardar en cola de titulares", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                        }

                        1 -> items(config.headlines, key = { it.id }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MegBlack, RoundedCornerShape(8.dp))
                                    .border(1.dp, MegBorder, RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (item.subtitle.isNotBlank()) {
                                        Text(item.subtitle, color = MegMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Button(
                                    onClick = {
                                        liveState = latestLive.copy(headline = item.title, subheadline = item.subtitle, showLowerThird = true)
                                        noticeText = "Titular al aire"
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
                                ) { Text("Al aire", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                IconButton(
                                    onClick = {
                                        onConfigChange(config.copy(headlines = config.headlines.filterNot { it.id == item.id }))
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Borrar", tint = MegRed, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        2 -> item {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Mostrar placa de orador", color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Switch(
                                    checked = liveState.showSpeakerCard,
                                    onCheckedChange = { liveState = latestLive.copy(showSpeakerCard = it) }
                                )
                            }
                            OutlinedTextField(
                                value = liveState.speakerName,
                                onValueChange = { liveState = latestLive.copy(speakerName = it) },
                                label = { Text("Nombre del invitado / orador") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = liveState.speakerRole,
                                onValueChange = { liveState = latestLive.copy(speakerRole = it) },
                                label = { Text("Cargo / Rol") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        else -> item {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Marquesina deslizante (ticker)", color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Switch(
                                    checked = liveState.showTicker,
                                    onCheckedChange = { liveState = latestLive.copy(showTicker = it) }
                                )
                            }
                            OutlinedTextField(
                                value = liveState.tickerText,
                                onValueChange = { liveState = latestLive.copy(tickerText = it) },
                                label = { Text("Texto continuo en la base") },
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // Barra inferior fija
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(50.dp)
                    .background(MegSurface)
                    .border(1.dp, MegBorder)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        onClick = {
                            if (!isLiveOrRec) {
                                runCatching {
                                    ContextCompat.startForegroundService(context, Intent(context, BroadcastForegroundService::class.java))
                                }
                                val endpoint = if (config.destination == StreamDestination.SOLO_GRABAR || config.rtmpUrl.isBlank()) null
                                else "${config.rtmpUrl.trimEnd('/')}/$rtmpKey"
                                val shouldRecord = config.destination == StreamDestination.SOLO_GRABAR || config.recordWhileStreaming
                                val outFile = if (shouldRecord) {
                                    File(context.filesDir, "videos/megcam_evento_${System.currentTimeMillis()}.mp4")
                                } else null
                                val started = streamController.startLiveOrRecord(endpoint, shouldRecord, outFile)
                                isLiveOrRec = started
                                isLocalRec = started && shouldRecord
                            } else {
                                val (file, dur) = streamController.stopAll()
                                isLiveOrRec = false
                                isLocalRec = false
                                if (file != null && file.exists()) {
                                    onMediaSaved(
                                        RecordedMedia(
                                            id = UUID.randomUUID().toString(),
                                            title = liveState.headline.ifBlank { config.channelName },
                                            sportName = "Eventos / Noticias",
                                            path = file.absolutePath,
                                            isHighlight = false,
                                            durationMs = dur,
                                            sizeBytes = file.length(),
                                            createdAt = System.currentTimeMillis()
                                        )
                                    )
                                }
                            }
                        },
                        modifier = Modifier.size(36.dp).background(MegRed, CircleShape).border(2.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                    ) {
                        if (isLiveOrRec) Icon(Icons.Default.Stop, contentDescription = "Detener", tint = MegWhite, modifier = Modifier.size(18.dp))
                    }
                    Column {
                        val liveLabel = when {
                            !isLiveOrRec -> "Comienzo"
                            config.destination == StreamDestination.SOLO_GRABAR -> "GRABANDO"
                            isLocalRec -> "EN VIVO · REC"
                            else -> "EN VIVO"
                        }
                        Text(liveLabel, color = if (isLiveOrRec) MegGreen else MegWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(status.label + (statusDetail?.let { " · $it" } ?: ""), color = MegMuted, fontSize = 10.sp)
                    }
                    if (config.destination != StreamDestination.SOLO_GRABAR) {
                        val recOn = if (isLiveOrRec) isLocalRec else config.recordWhileStreaming
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (recOn) MegRed else MegElevated)
                                .border(1.dp, if (recOn) MegRed else MegBorder, RoundedCornerShape(14.dp))
                                .clickable {
                                    if (!isLiveOrRec) {
                                        val next = !config.recordWhileStreaming
                                        onConfigChange(config.copy(recordWhileStreaming = next))
                                        noticeText = if (next) "Grabación local ACTIVADA para este vivo" else "Solo transmisión (no guarda video)"
                                    } else if (!isLocalRec) {
                                        val outFile = File(context.filesDir, "videos/megcam_evento_${System.currentTimeMillis()}.mp4")
                                        if (streamController.startLocalRecording(outFile)) {
                                            isLocalRec = true
                                            noticeText = "Grabación local iniciada"
                                        } else {
                                            noticeText = "No se pudo iniciar grabación local"
                                        }
                                    } else {
                                        val (file, dur) = streamController.stopLocalRecording()
                                        isLocalRec = false
                                        if (file != null && file.exists()) {
                                            onMediaSaved(
                                                RecordedMedia(
                                                    id = UUID.randomUUID().toString(),
                                                    title = liveState.headline.ifBlank { config.channelName },
                                                    sportName = "Eventos / Noticias",
                                                    path = file.absolutePath,
                                                    isHighlight = false,
                                                    durationMs = dur,
                                                    sizeBytes = file.length(),
                                                    createdAt = System.currentTimeMillis()
                                                )
                                            )
                                        }
                                        noticeText = "Grabación local detenida y guardada"
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(if (recOn) "● REC" else "Solo vivo", color = MegWhite, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (activePause != null) {
                    Button(
                        onClick = {
                            adLoopActive = false
                            applyPauseSelection(null)
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite)
                    ) { Text("Detener tanda", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                } else {
                    Text(
                        "${config.channelName} · ${config.destination.displayName}",
                        color = MegMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(if (batteryPct >= 0) "$batteryPct%" else "", color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (noticeText != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .background(Color.Black.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                    .border(1.dp, MegYellow, RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(noticeText!!, color = MegYellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (showOptionsDialog) {
        AlertDialog(
            onDismissRequest = { showOptionsDialog = false },
            containerColor = MegSurface,
            title = { Text("Estudio Eventos / Noticias (⋯)", color = MegYellow, fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text("CANAL Y EMISIÓN", color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        OutlinedTextField(
                            value = config.channelName,
                            onValueChange = { onConfigChange(config.copy(channelName = it)) },
                            label = { Text("Nombre del canal / evento") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = config.locationTag,
                            onValueChange = { onConfigChange(config.copy(locationTag = it)) },
                            label = { Text("Ubicación (opcional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { channelLogoPicker.launch(arrayOf("image/*")) }) {
                                Text("Logo canal (PNG/JPG)", color = MegBlue, fontSize = 11.sp)
                            }
                            if (config.channelLogoUri != null) {
                                TextButton(onClick = { onConfigChange(config.copy(channelLogoUri = null)) }) {
                                    Text("Quitar", color = MegRed, fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    item {
                        HorizontalDivider(color = MegBorder)
                        Text("DESTINO RTMP", color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StreamDestination.entries.forEach { d ->
                                FilterChip(
                                    selected = config.destination == d,
                                    onClick = { onConfigChange(config.copy(destination = d, rtmpUrl = d.defaultRtmpUrl)) },
                                    label = { Text(d.displayName, fontSize = 10.sp) }
                                )
                            }
                        }
                        if (config.destination != StreamDestination.SOLO_GRABAR) {
                            OutlinedTextField(
                                value = config.rtmpUrl,
                                onValueChange = { onConfigChange(config.copy(rtmpUrl = it)) },
                                label = { Text("URL RTMP") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = rtmpKey,
                                onValueChange = onRtmpKeyChange,
                                label = { Text("Clave RTMP (cifrada)") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    item {
                        HorizontalDivider(color = MegBorder)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("PATROCINADORES (${config.sponsorUris.size}/6)", color = MegWhite, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            OutlinedButton(
                                onClick = { sponsorMediaPicker.launch(arrayOf("image/*", "video/*")) },
                                enabled = config.sponsorUris.size < 6,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp)
                            ) { Text("Añadir", color = MegBlue, fontSize = 11.sp) }
                        }
                        config.sponsorUris.forEachIndexed { idx, uri ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(shortUriLabel(uri), color = MegMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                IconButton(
                                    onClick = { onConfigChange(config.copy(sponsorUris = config.sponsorUris.filterIndexed { i, _ -> i != idx })) },
                                    modifier = Modifier.size(26.dp)
                                ) { Icon(Icons.Default.Delete, contentDescription = "Quitar", tint = MegRed, modifier = Modifier.size(16.dp)) }
                            }
                        }
                    }

                    item {
                        HorizontalDivider(color = MegBorder)
                        val loadedAds = config.pauseScreens.filter { !it.imageUri.isNullOrBlank() }
                        if (loadedAds.size > 1) {
                            Button(
                                onClick = {
                                    if (adLoopActive) adLoopActive = false
                                    else {
                                        adLoopActive = true
                                        if (liveState.activePauseScreenId == null) applyPauseSelection(loadedAds.first().id)
                                    }
                                    showOptionsDialog = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = if (adLoopActive) MegRed else MegYellow, contentColor = if (adLoopActive) MegWhite else MegBlack)
                            ) { Text(if (adLoopActive) "Detener tanda automática" else "Reproducir todas en loop automático", fontWeight = FontWeight.Bold) }
                        }
                        Button(
                            onClick = {
                                adLoopActive = false
                                applyPauseSelection(null)
                                showOptionsDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MegGreen, contentColor = MegBlack)
                        ) { Text("VOLVER EN VIVO (quitar tanda)", fontWeight = FontWeight.Bold) }
                    }

                    items(config.pauseScreens, key = { it.id }) { pause ->
                        val isActive = liveState.activePauseScreenId == pause.id
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isActive) MegElevated else MegBlack, RoundedCornerShape(8.dp))
                                .border(1.dp, if (isActive) MegRed else MegBorder, RoundedCornerShape(8.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(pause.title, color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text(shortUriLabel(pause.imageUri, pause.isVideo), color = MegMuted, fontSize = 10.sp)
                                }
                                Button(
                                    onClick = {
                                        if (isActive) { adLoopActive = false; applyPauseSelection(null) }
                                        else applyPauseSelection(pause.id)
                                        showOptionsDialog = false
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = if (isActive) MegRed else MegYellow, contentColor = if (isActive) MegWhite else MegBlack)
                                ) { Text(if (isActive) "Quitar" else "Mostrar", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        pendingPauseUploadId = pause.id
                                        pauseMediaPicker.launch(arrayOf("image/*", "video/*"))
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp)
                                ) { Text("Añadir imagen / video", color = MegBlue, fontSize = 10.sp) }
                                if (pause.imageUri != null) {
                                    TextButton(
                                        onClick = {
                                            val updated = config.pauseScreens.map {
                                                if (it.id == pause.id) it.copy(imageUri = null, isVideo = false) else it
                                            }
                                            onConfigChange(config.copy(pauseScreens = updated))
                                        }
                                    ) { Text("Quitar archivo", color = MegRed, fontSize = 10.sp) }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showOptionsDialog = false }) { Text("Cerrar", color = MegYellow) }
            }
        )
    }

    if (showRemoteDialog) {
        val localIp = remember { RemoteScoreboardServer.getLocalIpAddress(context) }
        AlertDialog(
            onDismissRequest = { showRemoteDialog = false },
            containerColor = MegSurface,
            title = { Text("Asistente remoto (Eventos / Noticias)", color = MegYellow, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "En la misma red Wi-Fi o hotspot del celular, tu asistente puede abrir:",
                        color = MegWhite,
                        fontSize = 12.sp
                    )
                    Text(
                        "http://$localIp:8080",
                        color = MegBlue,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        "Código de acceso: ${remoteServer.accessCode}",
                        color = MegYellow,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp
                    )
                    Text(
                        "Puede manejar titular, bajada, cola, placa de orador, marquesina, ÚLTIMO MOMENTO, tema visual, micrófono y pausas 1 a 4.",
                        color = MegMuted,
                        fontSize = 11.sp
                    )
                    HorizontalDivider(color = MegBorder)
                    Text(
                        "Para control por internet (4G/5G desde otra ciudad) con Firebase, usá MegCam Web Studio → botón Remoto 4G.",
                        color = MegMuted,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showRemoteDialog = false }) { Text("Listo", color = MegYellow) }
            }
        )
    }

    if (showExitConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showExitConfirmDialog = false },
            containerColor = MegSurface,
            title = { Text("¿Salir del vivo?", color = MegYellow, fontWeight = FontWeight.Bold) },
            text = { Text("Estás transmitiendo o grabando. Si salís se va a detener la emisión.", color = MegWhite) },
            confirmButton = {
                Button(
                    onClick = {
                        showExitConfirmDialog = false
                        onExit()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite)
                ) { Text("Salir igual", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirmDialog = false }) { Text("Seguir transmitiendo", color = MegGreen) }
            }
        )
    }
}

@Composable
private fun GalleryScreen(
    items: List<RecordedMedia>,
    highlightsOnly: Boolean,
    onDelete: (RecordedMedia) -> Unit,
    onShare: (RecordedMedia) -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MegBlack)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = MegWhite) }
            Text(if (highlightsOnly) "Highlights y repeticiones" else "Videos guardados", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MegWhite)
        }
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Todavía no hay archivos guardados.", color = MegMuted)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(items) { media ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MegSurface, RoundedCornerShape(12.dp))
                            .border(1.dp, MegBorder, RoundedCornerShape(12.dp))
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(media.title, color = MegWhite, fontWeight = FontWeight.SemiBold)
                            Text("${media.sportName} · ${media.durationMs / 1000}s", color = MegMuted, fontSize = 12.sp)
                        }
                        IconButton(onClick = { onShare(media) }) {
                            Icon(Icons.Default.Share, contentDescription = "Compartir", tint = MegBlue)
                        }
                        IconButton(onClick = { onDelete(media) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Borrar", tint = MegRed)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    config: MatchConfig,
    rtmpKey: String,
    currentVersion: String,
    updateChecking: Boolean,
    updateStatusText: String?,
    onCheckForUpdates: () -> Unit,
    onConfigChange: (MatchConfig) -> Unit,
    onRtmpKeySave: (String) -> Unit,
    onRtmpKeyClear: () -> Unit,
    onBack: () -> Unit
) {
    var keyDraft by remember { mutableStateOf(rtmpKey) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MegBlack)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = MegWhite) }
            Text("Ajustes", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MegWhite)
        }
        OutlinedTextField(
            value = keyDraft,
            onValueChange = { keyDraft = it },
            label = { Text("Clave RTMP cifrada (AES-256)") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { onRtmpKeySave(keyDraft) },
                colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
            ) { Text("Guardar clave") }
            OutlinedButton(onClick = {
                keyDraft = ""
                onRtmpKeyClear()
            }) { Text("Borrar clave", color = MegRed) }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Silenciar micrófono en tandas", color = MegWhite)
                Text("Restaura el estado del micrófono al volver al vivo", color = MegMuted, fontSize = 12.sp)
            }
            Switch(
                checked = config.muteMicOnAdBreak,
                onCheckedChange = { onConfigChange(config.copy(muteMicOnAdBreak = it)) }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Grabar copia local en el vivo", color = MegWhite)
                Text("Apagado por defecto para no llenar el almacenamiento", color = MegMuted, fontSize = 12.sp)
            }
            Switch(
                checked = config.recordWhileStreaming,
                onCheckedChange = { onConfigChange(config.copy(recordWhileStreaming = it)) }
            )
        }
        Text("Deporte activo: ${config.sport.displayName}", color = MegMuted, fontSize = 13.sp)
        HorizontalDivider(color = MegBorder)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MegSurface, RoundedCornerShape(12.dp))
                .border(1.dp, MegBorder, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Actualización automática", color = MegYellow, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("Versión instalada: v$currentVersion", color = MegWhite, fontSize = 13.sp)
            Text("Creador: Sebastián Ojeda", color = MegMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            if (updateStatusText != null) {
                Text(updateStatusText, color = MegBlue, fontSize = 12.sp)
            }
            Button(
                enabled = !updateChecking,
                onClick = onCheckForUpdates,
                colors = ButtonDefaults.buttonColors(containerColor = MegBlue, contentColor = MegBlack)
            ) {
                Text(if (updateChecking) "Buscando..." else "Buscar actualizaciones", fontWeight = FontWeight.Bold)
            }
        }
    }
}
