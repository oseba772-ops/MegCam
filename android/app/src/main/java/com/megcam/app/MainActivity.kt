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
import android.view.SurfaceHolder
import androidx.activity.ComponentActivity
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
import com.megcam.app.data.*
import com.megcam.app.remote.RemoteScoreboardServer
import com.megcam.app.service.BroadcastForegroundService
import com.megcam.app.stream.ConnectionStatus
import com.megcam.app.stream.MegCamStreamController
import com.megcam.app.ui.theme.*
import com.pedro.library.view.OpenGlView
import kotlinx.coroutines.delay
import java.io.File
import java.util.UUID

sealed class MegCamScreen {
    data object Home : MegCamScreen()
    data class Wizard(val step: Int = 1) : MegCamScreen()
    data object Broadcast : MegCamScreen()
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

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        prefs = SecurePreferences(this)

        setContent {
            MegCamTheme {
                MegCamRootApp(
                    prefs = prefs,
                    onOrientationChange = { landscape ->
                        requestedOrientation = if (landscape) {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        }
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
    var screen by remember { mutableStateOf<MegCamScreen>(MegCamScreen.Home) }
    var config by remember { mutableStateOf(prefs.loadMatchConfig()) }
    var rtmpKey by remember { mutableStateOf(prefs.getRtmpKey()) }
    var recordings by remember { mutableStateOf(prefs.loadRecordings()) }
    var scoreState by remember { mutableStateOf(ScoreState(timerSeconds = config.sport.defaultDurationSeconds)) }

    val updateConfig: (MatchConfig) -> Unit = { updated ->
        config = updated
        prefs.saveMatchConfig(updated)
    }

    LaunchedEffect(screen) {
        onOrientationChange(screen is MegCamScreen.Broadcast)
    }

    when (val current = screen) {
        is MegCamScreen.Home -> HomeScreen(
            recordingsCount = recordings.count { !it.isHighlight },
            highlightsCount = recordings.count { it.isHighlight },
            onNewMatch = {
                scoreState = ScoreState(timerSeconds = config.sport.defaultDurationSeconds)
                screen = MegCamScreen.Wizard(1)
            },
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
}

@Composable
private fun HomeScreen(
    recordingsCount: Int,
    highlightsCount: Int,
    onNewMatch: () -> Unit,
    onOpenVideos: () -> Unit,
    onOpenHighlights: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MegBlack)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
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
                Text("Transmisión y grabación deportiva en vivo", color = MegMuted, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(10.dp))

        HomeMenuCard(
            title = "Nuevo partido",
            subtitle = "Deporte, equipos, destino, patrocinadores y pausas",
            accent = MegYellow,
            icon = Icons.Default.Videocam,
            onClick = onNewMatch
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
    var pendingTarget by remember { mutableStateOf<String?>(null) }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val videoFlag = isVideoUri(context, uri)
        val localPath = copyUriToInternalMedia(context, uri, videoFlag)
        when (val target = pendingTarget) {
            "home_crest" -> onConfigChange(config.copy(home = config.home.copy(crestUri = localPath)))
            "away_crest" -> onConfigChange(config.copy(away = config.away.copy(crestUri = localPath)))
            "sponsor" -> if (config.sponsorUris.size < 6) {
                onConfigChange(config.copy(sponsorUris = config.sponsorUris + localPath))
            }
            else -> if (target != null && target.startsWith("pause_")) {
                val id = target.removePrefix("pause_").toIntOrNull()
                if (id != null) {
                    val updated = config.pauseScreens.map { p ->
                        if (p.id == id) p.copy(imageUri = localPath, isVideo = videoFlag) else p
                    }
                    onConfigChange(config.copy(pauseScreens = updated))
                }
            }
        }
        pendingTarget = null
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
                            Text("Grabar mientras transmite", color = MegWhite)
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
                                Text("Nota: los videos MP4/WebM en pausas de Android nativo se guardan en la configuración; la superposición en OpenGL renderiza PNG/JPG/WebP directamente.", color = MegYellow, fontSize = 10.sp)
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
    var controlsVisible by remember { mutableStateOf(true) }
    var micMuted by remember { mutableStateOf(false) }
    var micBeforeAdBreak by remember { mutableStateOf<Boolean?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var isLiveOrRec by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(ConnectionStatus.IDLE) }
    var statusDetail by remember { mutableStateOf<String?>(null) }
    var sponsorIndex by remember { mutableIntStateOf(0) }
    var surfaceVersion by remember { mutableIntStateOf(0) }
    var replayBannerSeconds by remember { mutableStateOf<Int?>(null) }
    var noticeText by remember { mutableStateOf<String?>(null) }
    var showPauseDialog by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var timerDraftMinutes by remember { mutableStateOf("0") }
    var timerDraftSeconds by remember { mutableStateOf("00") }
    var pendingPauseUploadId by remember { mutableStateOf<Int?>(null) }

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
            }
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
        onScoreStateChange(latestScore.copy(activePauseScreenId = pauseId))
    }

    val triggerReplay: (Int) -> Unit = { sec ->
        replayBannerSeconds = sec
        val target = File(context.filesDir, "highlights/repeticion_${sec}s_${System.currentTimeMillis()}.mp4")
        val started = streamController.saveHighlightClip(sec, target)
        noticeText = if (started) {
            "REPETICIÓN ${sec}s activada y guardando en el dispositivo"
        } else {
            "Iniciá grabación para guardar el archivo de repetición (${sec}s)"
        }
    }

    val pauseMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val slotId = pendingPauseUploadId
        pendingPauseUploadId = null
        if (uri == null || slotId == null) return@rememberLauncherForActivityResult
        val videoFlag = isVideoUri(context, uri)
        val localPath = copyUriToInternalMedia(context, uri, videoFlag)
        val updated = latestConfig.pauseScreens.map { p ->
            if (p.id == slotId) p.copy(imageUri = localPath, isVideo = videoFlag) else p
        }
        onConfigChange(latestConfig.copy(pauseScreens = updated))
        noticeText = "${if (videoFlag) "Video" else "Imagen"} cargada en pausa $slotId"
    }

    val sponsorMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null || latestConfig.sponsorUris.size >= 6) return@rememberLauncherForActivityResult
        val videoFlag = isVideoUri(context, uri)
        val localPath = copyUriToInternalMedia(context, uri, videoFlag)
        onConfigChange(latestConfig.copy(sponsorUris = latestConfig.sponsorUris + localPath))
        noticeText = "Patrocinador agregado (${latestConfig.sponsorUris.size + 1}/6)"
    }

    val remoteServer = remember {
        RemoteScoreboardServer(
            getConfig = { latestConfig },
            getState = { latestScore },
            onScoreAction = { team, delta, wicket ->
                onScoreStateChange(SportsRules.applyScore(latestConfig.sport, latestScore, team == "home", delta, wicket))
            },
            onPeriodAction = { delta ->
                onScoreStateChange(latestScore.copy(period = (latestScore.period + delta).coerceAtLeast(1)))
            },
            onTimerToggle = { onScoreStateChange(latestScore.copy(timerRunning = !latestScore.timerRunning)) },
            onTimerReset = { onScoreStateChange(latestScore.copy(timerSeconds = latestConfig.sport.defaultDurationSeconds, timerRunning = false)) },
            onPauseSelect = { id -> applyPauseSelection(id) }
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

    DisposableEffect(Unit) {
        onDispose {
            streamController.stopAll()
            streamController.onSurfaceDestroyed()
            runCatching { remoteServer.stop() }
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

    LaunchedEffect(config, scoreState, sponsorIndex, replayBannerSeconds, surfaceVersion) {
        streamController.updateOverlay(config, scoreState, sponsorIndex, replayBannerSeconds)
    }

    val actionButtons = remember(config.sport) { SportsRules.actionButtonsFor(config.sport) }
    val activePause = config.pauseScreens.firstOrNull { it.id == scoreState.activePauseScreenId }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MegBlack)
            .clickable { controlsVisible = !controlsVisible }
    ) {
        if (hasPermissions) {
            AndroidView(
                factory = { ctx ->
                    OpenGlView(ctx).also { view ->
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
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Se requieren permisos de cámara y micrófono", color = MegWhite)
                Button(
                    onClick = {
                        permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
                ) { Text("Conceder permisos") }
            }
        }

        if (noticeText != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 54.dp)
                    .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(8.dp))
                    .border(1.dp, MegYellow, RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(noticeText!!, color = MegYellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (!controlsVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                    .border(1.dp, MegBorder, RoundedCornerShape(8.dp))
                    .clickable { controlsVisible = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text("Mostrar controles", color = MegWhite, fontSize = 12.sp)
            }
        }

        if (controlsVisible) {
            // Barra superior: Volver | Estado / Remoto | Botón tres puntos (⋯)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onExit, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("< VOLVER", color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "${status.label}${statusDetail?.let { " · $it" } ?: ""} · Remoto ${remoteServer.accessCode}",
                        color = if (status == ConnectionStatus.LIVE) MegGreen else MegYellow,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (activePause != null) {
                        Text(
                            if (activePause.isAdBreak) "TANDA ACTIVA · MIC OFF" else "PAUSA ${activePause.id}",
                            color = MegRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = { streamController.switchCamera() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Cameraswitch, contentDescription = "Cambiar cámara", tint = MegWhite, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { controlsVisible = false }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.VisibilityOff, contentDescription = "Ocultar controles", tint = MegMuted, modifier = Modifier.size(18.dp))
                    }
                    // Botón de TRES PUNTOS (⋯): Estilo, Pantalla de descanso/tanda con imagen o video, Texto en vivo y Patrocinadores
                    IconButton(
                        onClick = { showPauseDialog = true },
                        modifier = Modifier
                            .size(34.dp)
                            .background(MegElevated, RoundedCornerShape(8.dp))
                            .border(1.dp, MegYellow, RoundedCornerShape(8.dp))
                    ) {
                        Icon(Icons.Default.MoreHoriz, contentDescription = "Opciones", tint = MegYellow, modifier = Modifier.size(20.dp))
                    }
                    if (batteryPct >= 0) {
                        Text("$batteryPct%", color = MegWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Panel lateral de zoom
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 8.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("${"%.1f".format(zoom)}x", color = MegYellow, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                IconButton(
                    onClick = {
                        zoom = (zoom + 0.5f).coerceAtMost(4f)
                        streamController.setZoom(zoom)
                    },
                    modifier = Modifier.size(32.dp)
                ) { Icon(Icons.Default.Add, contentDescription = "Zoom +", tint = MegWhite) }
                IconButton(
                    onClick = {
                        zoom = (zoom - 0.5f).coerceAtLeast(1f)
                        streamController.setZoom(zoom)
                    },
                    modifier = Modifier.size(32.dp)
                ) { Icon(Icons.Default.Remove, contentDescription = "Zoom -", tint = MegWhite) }
            }

            // Controles inferiores grandes: goles/puntos, cronómetro, extras, repeticiones y grabar
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.84f))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Fila 1: Marcador Local | Período + Cronómetro + Extras | Marcador Visitante
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Local
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .background(MegSurface.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                            .border(1.dp, parseColorHex(config.home.colorHex, MegBlue), RoundedCornerShape(8.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Column(Modifier.widthIn(min = 48.dp)) {
                            Text(config.home.shortName, color = MegMuted, fontSize = 10.sp, maxLines = 1)
                            Text(
                                SportsRules.formatScore(config.sport, scoreState, true),
                                color = MegWhite,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            actionButtons.forEach { btn ->
                                Button(
                                    onClick = {
                                        onScoreStateChange(
                                            SportsRules.applyScore(config.sport, latestScore, true, btn.delta, btn.isWicket)
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (btn.delta < 0) MegElevated else parseColorHex(config.home.colorHex, MegBlue),
                                        contentColor = if (btn.delta < 0) MegWhite else MegBlack
                                    )
                                ) { Text(btn.label, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }

                    // Centro: Período y cronómetro editable
                    Row(
                        modifier = Modifier
                            .background(MegSurface.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                            .border(1.dp, MegBorder, RoundedCornerShape(8.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = { onScoreStateChange(latestScore.copy(period = (latestScore.period - 1).coerceAtLeast(1))) },
                            modifier = Modifier.size(28.dp)
                        ) { Text("-", color = MegWhite, fontWeight = FontWeight.Bold) }
                        Text(SportsRules.formatPeriod(config.sport, scoreState), color = MegYellow, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        IconButton(
                            onClick = { onScoreStateChange(latestScore.copy(period = latestScore.period + 1)) },
                            modifier = Modifier.size(28.dp)
                        ) { Text("+", color = MegWhite, fontWeight = FontWeight.Bold) }

                        Button(
                            onClick = { onScoreStateChange(latestScore.copy(timerRunning = !latestScore.timerRunning)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (scoreState.timerRunning) MegGreen else MegElevated,
                                contentColor = if (scoreState.timerRunning) MegBlack else MegWhite
                            )
                        ) {
                            Text(
                                SportsRules.formatTimer(scoreState.timerSeconds),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(
                            onClick = {
                                timerDraftMinutes = (latestScore.timerSeconds / 60).toString()
                                timerDraftSeconds = "%02d".format(latestScore.timerSeconds % 60)
                                showTimerDialog = true
                            },
                            modifier = Modifier.size(28.dp)
                        ) { Icon(Icons.Default.Edit, contentDescription = "Editar reloj", tint = MegMuted, modifier = Modifier.size(16.dp)) }
                    }

                    // Visitante
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .background(MegSurface.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                            .border(1.dp, parseColorHex(config.away.colorHex, MegRed), RoundedCornerShape(8.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Column(Modifier.widthIn(min = 48.dp)) {
                            Text(config.away.shortName, color = MegMuted, fontSize = 10.sp, maxLines = 1)
                            Text(
                                SportsRules.formatScore(config.sport, scoreState, false),
                                color = MegWhite,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            actionButtons.forEach { btn ->
                                Button(
                                    onClick = {
                                        onScoreStateChange(
                                            SportsRules.applyScore(config.sport, latestScore, false, btn.delta, btn.isWicket)
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (btn.delta < 0) MegElevated else parseColorHex(config.away.colorHex, MegRed),
                                        contentColor = MegWhite
                                    )
                                ) { Text(btn.label, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }

                // Fila 2: Extras del deporte | Repeticiones 5/10/15s | Pausa/Tanda | Mic | Iniciar/Detener
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (config.sport == SportType.FUTBOL || config.sport == SportType.FUTSAL || config.sport == SportType.HANDBALL || config.sport == SportType.RUGBY) {
                        OutlinedButton(
                            onClick = { onScoreStateChange(latestScore.copy(addedTimeMinutes = (latestScore.addedTimeMinutes + 1).coerceAtMost(15))) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp)
                        ) { Text("+${scoreState.addedTimeMinutes}' adic.", color = MegYellow, fontSize = 11.sp) }
                    }
                    if (config.sport == SportType.BASQUET) {
                        OutlinedButton(
                            onClick = { onScoreStateChange(latestScore.copy(shotClockSeconds = 24)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp)
                        ) { Text("Pos ${scoreState.shotClockSeconds}s (24)", color = MegYellow, fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = { onScoreStateChange(latestScore.copy(shotClockSeconds = 14)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp)
                        ) { Text("14s", color = MegWhite, fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = { onScoreStateChange(latestScore.copy(homeFouls = latestScore.homeFouls + 1)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp)
                        ) { Text("F.L ${scoreState.homeFouls}", color = MegBlue, fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = { onScoreStateChange(latestScore.copy(awayFouls = latestScore.awayFouls + 1)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp)
                        ) { Text("F.V ${scoreState.awayFouls}", color = MegRed, fontSize = 11.sp) }
                    }
                    if (config.sport == SportType.BEISBOL || config.sport == SportType.SOFTBOL) {
                        OutlinedButton(
                            onClick = { onScoreStateChange(latestScore.copy(isTopInning = !latestScore.isTopInning)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp)
                        ) { Text(if (scoreState.isTopInning) "▲ Alta" else "▼ Baja", color = MegYellow, fontSize = 11.sp) }
                    }

                    // Repeticiones 5s / 10s / 15s
                    listOf(5, 10, 15).forEach { sec ->
                        Button(
                            onClick = { triggerReplay(sec) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MegGreen, contentColor = MegBlack)
                        ) { Text("REP ${sec}s", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    }

                    // Pausas / tandas publicitarias
                    Button(
                        onClick = { showPauseDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (activePause != null) MegRed else MegElevated,
                            contentColor = MegWhite
                        )
                    ) { Text(if (activePause != null) "En pausa" else "Pausa / Tanda", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }

                    // Micrófono
                    IconButton(
                        onClick = {
                            micMuted = !micMuted
                            micBeforeAdBreak = null
                            streamController.setAudioMuted(micMuted)
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            if (micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = "Micrófono",
                            tint = if (micMuted) MegRed else MegWhite
                        )
                    }

                    // Iniciar / Detener
                    Button(
                        onClick = {
                            if (!isLiveOrRec) {
                                ContextCompat.startForegroundService(context, Intent(context, BroadcastForegroundService::class.java))
                                val endpoint = if (config.destination == StreamDestination.SOLO_GRABAR || config.rtmpUrl.isBlank()) null
                                else "${config.rtmpUrl.trimEnd('/')}/$rtmpKey"
                                val outFile = if (config.destination == StreamDestination.SOLO_GRABAR || config.recordWhileStreaming) {
                                    File(context.filesDir, "videos/megcam_${System.currentTimeMillis()}.mp4")
                                } else null
                                isLiveOrRec = streamController.startLiveOrRecord(endpoint, outFile != null, outFile)
                            } else {
                                val (file, dur) = streamController.stopAll()
                                isLiveOrRec = false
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
                        modifier = Modifier.height(36.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isLiveOrRec) MegRed else MegYellow,
                            contentColor = if (isLiveOrRec) MegWhite else MegBlack
                        )
                    ) { Text(if (isLiveOrRec) "Detener" else "Iniciar", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                }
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
                        Button(
                            onClick = {
                                applyPauseSelection(null)
                                showPauseDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MegGreen, contentColor = MegBlack)
                        ) { Text("VOLVER EN VIVO (quitar tanda)", fontWeight = FontWeight.Bold) }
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
                                        applyPauseSelection(if (isActive) null else pause.id)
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
        Text("Deporte activo: ${config.sport.displayName}", color = MegMuted, fontSize = 13.sp)
    }
}
