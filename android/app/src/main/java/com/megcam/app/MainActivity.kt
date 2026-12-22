package com.megcam.app

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
            onConfigChange = {
                config = it
                prefs.saveMatchConfig(it)
            },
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
            subtitle = "Configurá deporte, equipos, destino y marcador",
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
            title = "Highlights",
            subtitle = "$highlightsCount jugadas destacadas",
            accent = MegGreen,
            icon = Icons.Default.Bolt,
            onClick = onOpenHighlights
        )
        HomeMenuCard(
            title = "Ajustes",
            subtitle = "Clave RTMP cifrada y preferencias",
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
                            Text(
                                sport.displayName,
                                color = if (selected) MegBlack else MegWhite,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                2 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        OutlinedTextField(
                            value = config.home.name,
                            onValueChange = { onConfigChange(config.copy(home = config.home.copy(name = it, shortName = it.take(3).uppercase()))) },
                            label = { Text("Equipo local") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        OutlinedTextField(
                            value = config.away.name,
                            onValueChange = { onConfigChange(config.copy(away = config.away.copy(name = it, shortName = it.take(3).uppercase()))) },
                            label = { Text("Equipo visitante") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        Text("Estilo de marcador", color = MegMuted, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ScoreboardStyle.entries.forEach { style ->
                                FilterChip(
                                    selected = config.scoreboardStyle == style,
                                    onClick = { onConfigChange(config.copy(scoreboardStyle = style)) },
                                    label = { Text(style.displayName.split(" ").first()) }
                                )
                            }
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
                        Text("Duración de highlight", color = MegMuted, fontSize = 13.sp)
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
                        Text("Patrocinadores: ${config.sponsorUris.size}/6 · Pantallas de pausa: 4 configuradas", color = MegMuted, fontSize = 13.sp)
                    }
                }
            }
        }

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
private fun BroadcastScreen(
    config: MatchConfig,
    rtmpKey: String,
    scoreState: ScoreState,
    onScoreStateChange: (ScoreState) -> Unit,
    onMediaSaved: (RecordedMedia) -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    var controlsVisible by remember { mutableStateOf(true) }
    var micMuted by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var isLiveOrRec by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(ConnectionStatus.IDLE) }
    var statusDetail by remember { mutableStateOf<String?>(null) }
    var sponsorIndex by remember { mutableIntStateOf(0) }
    var hasPermissions by remember { mutableStateOf(false) }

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
                        title = "Highlight ${config.home.shortName} vs ${config.away.shortName}",
                        sportName = config.sport.displayName,
                        path = file.absolutePath,
                        isHighlight = true,
                        durationMs = dur,
                        sizeBytes = file.length(),
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
        )
    }

    val remoteServer = remember {
        RemoteScoreboardServer(
            getConfig = { config },
            getState = { scoreState },
            onScoreAction = { team, delta, wicket ->
                onScoreStateChange(SportsRules.applyScore(config.sport, scoreState, team == "home", delta, wicket))
            },
            onPeriodAction = { delta ->
                onScoreStateChange(scoreState.copy(period = (scoreState.period + delta).coerceAtLeast(1)))
            },
            onTimerToggle = { onScoreStateChange(scoreState.copy(timerRunning = !scoreState.timerRunning)) },
            onTimerReset = { onScoreStateChange(scoreState.copy(timerSeconds = config.sport.defaultDurationSeconds, timerRunning = false)) },
            onPauseSelect = { id -> onScoreStateChange(scoreState.copy(activePauseScreenId = id)) }
        )
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        hasPermissions = result[Manifest.permission.CAMERA] == true && result[Manifest.permission.RECORD_AUDIO] == true
    }

    LaunchedEffect(Unit) {
        val perms = buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permLauncher.launch(perms.toTypedArray())
        runCatching { remoteServer.start() }
    }

    DisposableEffect(Unit) {
        onDispose {
            streamController.stopAll()
            streamController.stopPreview()
            runCatching { remoteServer.stop() }
        }
    }

    LaunchedEffect(scoreState.timerRunning) {
        while (scoreState.timerRunning) {
            delay(1000)
            val next = if (config.sport.isCountDown) {
                (scoreState.timerSeconds - 1).coerceAtLeast(0)
            } else scoreState.timerSeconds + 1
            onScoreStateChange(scoreState.copy(timerSeconds = next))
        }
    }

    LaunchedEffect(config, scoreState, sponsorIndex) {
        streamController.updateOverlay(config, scoreState, sponsorIndex)
    }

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
                        streamController.startPreview()
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (controlsVisible) {
            // Barra superior
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onExit) { Text("Salir", color = MegWhite) }
                Text(
                    "${status.label}${statusDetail?.let { " · $it" } ?: ""} · Remoto ${remoteServer.accessCode}",
                    color = if (status == ConnectionStatus.LIVE) MegGreen else MegYellow,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(if (batteryPct >= 0) "$batteryPct%" else "", color = MegWhite, fontSize = 13.sp)
            }

            // Controles inferiores grandes
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onScoreStateChange(SportsRules.applyScore(config.sport, scoreState, true, 1)) },
                    colors = ButtonDefaults.buttonColors(containerColor = MegBlue, contentColor = MegBlack)
                ) { Text("+1 ${config.home.shortName}") }

                Button(
                    onClick = { onScoreStateChange(SportsRules.applyScore(config.sport, scoreState, false, 1)) },
                    colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite)
                ) { Text("+1 ${config.away.shortName}") }

                Button(
                    onClick = { onScoreStateChange(scoreState.copy(timerRunning = !scoreState.timerRunning)) }
                ) { Text(SportsRules.formatTimer(scoreState.timerSeconds)) }

                Button(
                    onClick = {
                        val target = File(context.filesDir, "highlights/hl_${System.currentTimeMillis()}.mp4")
                        streamController.saveHighlightClip(config.highlightSeconds, target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MegGreen, contentColor = MegBlack)
                ) { Text("HL ${config.highlightSeconds}s") }

                IconButton(onClick = {
                    micMuted = !micMuted
                    streamController.setAudioMuted(micMuted)
                }) {
                    Icon(if (micMuted) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = null, tint = if (micMuted) MegRed else MegWhite)
                }

                Spacer(Modifier.weight(1f))

                Button(
                    onClick = {
                        if (!isLiveOrRec) {
                            ContextCompat.startForegroundService(context, Intent(context, BroadcastForegroundService::class.java))
                            val endpoint = if (config.destination == StreamDestination.SOLO_GRABAR || config.rtmpUrl.isBlank()) null
                            else "${config.rtmpUrl.trimEnd('/')}/${rtmpKey}"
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
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLiveOrRec) MegRed else MegYellow,
                        contentColor = if (isLiveOrRec) MegWhite else MegBlack
                    )
                ) { Text(if (isLiveOrRec) "Detener" else "Iniciar", fontWeight = FontWeight.Bold) }
            }
        }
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
            Text(if (highlightsOnly) "Highlights" else "Videos guardados", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MegWhite)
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
        Text("Deporte activo: ${config.sport.displayName}", color = MegMuted, fontSize = 13.sp)
    }
}
