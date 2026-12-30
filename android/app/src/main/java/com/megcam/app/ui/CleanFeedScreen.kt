package com.megcam.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.view.SurfaceHolder
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.megcam.app.data.CleanFeedConfig
import com.megcam.app.data.CleanFeedTab
import com.megcam.app.stream.CleanFeedController
import com.megcam.app.stream.ConnectionStatus
import com.megcam.app.ui.theme.*
import com.pedro.encoder.utils.gl.AspectRatioMode
import com.pedro.library.view.OpenGlView
import kotlinx.coroutines.delay
import java.io.File

private fun buildVmixCallUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
    return "https://www.vmixcall.com/call.aspx?k=$trimmed"
}

private fun buildZoomUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("zoommtg://")) return trimmed
    val digits = trimmed.replace(Regex("[^0-9]"), "")
    return if (digits.isNotEmpty()) "https://zoom.us/j/$digits" else "https://zoom.us/join"
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CleanFeedScreen(
    config: CleanFeedConfig,
    srtPassphrase: String,
    onConfigChange: (CleanFeedConfig) -> Unit,
    onSrtPassphraseChange: (String) -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    var status by remember { mutableStateOf(ConnectionStatus.IDLE) }
    var statusDetail by remember { mutableStateOf<String?>(null) }
    var micMuted by remember { mutableStateOf(false) }
    var zoomLevel by remember { mutableFloatStateOf(1f) }
    var rotationDeg by remember { mutableIntStateOf(0) }
    var isStreaming by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var activeVmixUrl by remember { mutableStateOf("") }
    var showExitConfirm by remember { mutableStateOf(false) }
    var passDraft by remember { mutableStateOf(srtPassphrase) }
    var portDraft by remember { mutableStateOf(config.srtPort.toString()) }
    var noticeText by remember { mutableStateOf<String?>(null) }

    var hasPermissions by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        hasPermissions = res[Manifest.permission.CAMERA] == true && res[Manifest.permission.RECORD_AUDIO] == true
    }

    val controller = remember {
        CleanFeedController(
            context = context,
            onStatusChange = { st, detail ->
                status = st
                statusDetail = detail
                isStreaming = st == ConnectionStatus.LIVE || st == ConnectionStatus.CONNECTING || st == ConnectionStatus.RECONNECTING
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
    }

    LaunchedEffect(configuration.orientation, configuration.screenWidthDp, configuration.screenHeightDp) {
        delay(120)
        controller.syncDisplayRotation()
    }

    LaunchedEffect(noticeText) {
        if (noticeText != null) {
            delay(3000)
            noticeText = null
        }
    }

    BackHandler {
        when {
            showExitConfirm -> showExitConfirm = false
            isFullscreen -> isFullscreen = false
            activeVmixUrl.isNotEmpty() -> activeVmixUrl = ""
            isStreaming || isRecording -> showExitConfirm = true
            else -> onExit()
        }
    }

    DisposableEffect(Unit) {
        onDispose { controller.dispose() }
    }

    val isLandscapeReady = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Pantalla embebida de vMix Call a pantalla completa (con User-Agent de escritorio para mejor calidad)
    if (activeVmixUrl.isNotEmpty()) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                        // Forzar User-Agent de escritorio para evitar el límite móvil de 360p/480p en vMix Call
                        settings.userAgentString =
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                        webViewClient = WebViewClient()
                        webChromeClient = object : WebChromeClient() {
                            override fun onPermissionRequest(request: PermissionRequest) {
                                request.grant(request.resources)
                            }
                        }
                        loadUrl(activeVmixUrl)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            Button(
                onClick = { activeVmixUrl = "" },
                colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite),
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).height(36.dp)
            ) {
                Text("Salir de llamada", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MegBlack)
            .padding(if (isFullscreen) 0.dp else 10.dp)
    ) {
        if (!isFullscreen) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(
                        onClick = { if (isStreaming || isRecording) showExitConfirm = true else onExit() },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = MegWhite)
                    }
                    Column {
                        Text("SEÑAL LIMPIA · vMix", color = MegYellow, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                        Text(
                            statusDetail ?: "Solo cámara y audio (sin gráficos ni banners)",
                            color = if (status == ConnectionStatus.LIVE) MegGreen else if (status == ConnectionStatus.ERROR) MegRed else MegMuted,
                            fontSize = 10.sp
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CleanFeedTab.entries.forEach { tab ->
                        val selected = config.activeTab == tab
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) MegYellow else MegSurface)
                                .border(1.dp, if (selected) MegYellow else MegBorder, RoundedCornerShape(8.dp))
                                .clickable { onConfigChange(config.copy(activeTab = tab)) }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(tab.displayName, color = if (selected) MegBlack else MegWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        when (config.activeTab) {
            CleanFeedTab.SRT -> {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Izquierda: Vista previa 16:9 limpia (cero overlays)
                    Box(
                        modifier = Modifier
                            .weight(if (isFullscreen) 1f else 0.56f)
                            .fillMaxHeight()
                            .background(Color.Black, RoundedCornerShape(if (isFullscreen) 0.dp else 12.dp))
                            .border(if (isFullscreen) 0.dp else 1.dp, if (isFullscreen) Color.Transparent else MegBorder, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (hasPermissions && isLandscapeReady) {
                            AndroidView(
                                factory = { ctx ->
                                    OpenGlView(ctx).also { view ->
                                        view.setAspectRatioMode(AspectRatioMode.Adjust)
                                        controller.attachPreview(view)
                                        view.holder.addCallback(object : SurfaceHolder.Callback {
                                            override fun surfaceCreated(holder: SurfaceHolder) {
                                                controller.onSurfaceReady()
                                            }
                                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
                                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                                controller.onSurfaceDestroyed()
                                            }
                                        })
                                    }
                                },
                                modifier = Modifier.aspectRatio(16f / 9f, matchHeightConstraintsFirst = true)
                            )
                        } else if (hasPermissions) {
                            Text("Fijando horizontal…", color = MegYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Button(
                                onClick = { permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) },
                                colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
                            ) { Text("Permitir cámara y micrófono") }
                        }

                        // Badge estado arriba izquierda
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(10.dp)
                                .background(
                                    when (status) {
                                        ConnectionStatus.LIVE -> MegGreen
                                        ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING -> MegYellow
                                        ConnectionStatus.ERROR -> MegRed
                                        ConnectionStatus.IDLE -> Color.Black.copy(alpha = 0.7f)
                                    },
                                    RoundedCornerShape(6.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                if (status == ConnectionStatus.LIVE) "SRT EN VIVO · ${controller.getActiveResolutionLabel()}" else status.label.uppercase(),
                                color = if (status == ConnectionStatus.LIVE || status == ConnectionStatus.CONNECTING || status == ConnectionStatus.RECONNECTING) MegBlack else MegWhite,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        IconButton(
                            onClick = { isFullscreen = !isFullscreen },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                                .size(38.dp)
                                .background(Color.Black.copy(alpha = 0.72f), CircleShape)
                                .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                        ) {
                            Icon(
                                if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                contentDescription = "Pantalla completa",
                                tint = MegYellow
                            )
                        }

                        // Barra de controles inferior sobre el video
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(10.dp)
                                .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    micMuted = !micMuted
                                    controller.setAudioMuted(micMuted)
                                },
                                modifier = Modifier.size(34.dp).background(if (micMuted) MegRed else MegElevated, CircleShape)
                            ) {
                                Icon(if (micMuted) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = "Mic", tint = MegWhite, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { controller.switchCamera() },
                                modifier = Modifier.size(34.dp).background(MegElevated, CircleShape)
                            ) {
                                Icon(Icons.Default.Cameraswitch, contentDescription = "Cambiar cámara", tint = MegWhite, modifier = Modifier.size(18.dp))
                            }
                            TextButton(
                                onClick = {
                                    rotationDeg = controller.rotateCameraAngle()
                                    noticeText = "Ángulo: $rotationDeg°"
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp)
                            ) {
                                Text("${rotationDeg}°", color = MegYellow, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = zoomLevel,
                                onValueChange = {
                                    zoomLevel = it
                                    controller.setZoom(it)
                                },
                                valueRange = 1f..4f,
                                modifier = Modifier.weight(1f).height(24.dp),
                                colors = SliderDefaults.colors(thumbColor = MegYellow, activeTrackColor = MegYellow)
                            )
                            Text("${"%.1f".format(zoomLevel)}x", color = MegYellow, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Derecha: Configuración SRT de máxima calidad y estabilidad
                    if (!isFullscreen) {
                        Column(
                            modifier = Modifier
                                .weight(0.44f)
                                .fillMaxHeight()
                                .background(MegSurface, RoundedCornerShape(12.dp))
                                .border(1.dp, MegBorder, RoundedCornerShape(12.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("ENLACE SRT CALLER → vMix", color = MegYellow, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = config.srtHost,
                                    onValueChange = { onConfigChange(config.copy(srtHost = it)) },
                                    label = { Text("IP o dominio de vMix", fontSize = 11.sp) },
                                    placeholder = { Text("Ej: 190.12.34.56", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1.7f)
                                )
                                OutlinedTextField(
                                    value = portDraft,
                                    onValueChange = { v ->
                                        val clean = v.filter { it.isDigit() }.take(5)
                                        portDraft = clean
                                        clean.toIntOrNull()?.let { p -> onConfigChange(config.copy(srtPort = p)) }
                                    },
                                    label = { Text("Puerto", fontSize = 11.sp) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(0.9f)
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = config.srtStreamId,
                                    onValueChange = { onConfigChange(config.copy(srtStreamId = it)) },
                                    label = { Text("Stream ID (opc.)", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = passDraft,
                                    onValueChange = {
                                        passDraft = it
                                        onSrtPassphraseChange(it)
                                    },
                                    label = { Text("Passphrase (opc.)", fontSize = 11.sp) },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            // Selector de calidad / bitrate sin bajones inesperados
                            Text("CALIDAD: ${if (config.prefer1080p) "1080p" else "720p"} · ${config.bitrateKbps / 1000f} Mbps · ${config.fps} fps", color = MegWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    Triple("1080p HQ", true, 8500),
                                    Triple("1080p Pro", true, 12000),
                                    Triple("1080p Est.", true, 6000),
                                    Triple("720p 4G", false, 4500)
                                ).forEach { (label, p1080, br) ->
                                    val sel = config.prefer1080p == p1080 && config.bitrateKbps == br
                                    FilterChip(
                                        selected = sel,
                                        onClick = { onConfigChange(config.copy(prefer1080p = p1080, bitrateKbps = br)) },
                                        label = { Text(label, fontSize = 9.sp) }
                                    )
                                }
                            }

                            // Buffer de latencia SRT (recupera paquetes perdidos en 4G/5G)
                            Text("BUFFER SRT (estabilidad): ${config.srtLatencyMs} ms", color = MegBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Slider(
                                value = config.srtLatencyMs.toFloat(),
                                onValueChange = { onConfigChange(config.copy(srtLatencyMs = (it.toInt() / 50) * 50)) },
                                valueRange = 200f..2000f,
                                colors = SliderDefaults.colors(thumbColor = MegBlue, activeTrackColor = MegBlue)
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (isStreaming) {
                                            controller.stopSrtStream()
                                            isStreaming = false
                                        } else {
                                            controller.startSrtStream(config, passDraft)
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isStreaming) MegRed else MegGreen,
                                        contentColor = if (isStreaming) MegWhite else MegBlack
                                    ),
                                    modifier = Modifier.weight(1f).height(44.dp)
                                ) {
                                    Icon(if (isStreaming) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isStreaming) "DETENER SEÑAL" else "INICIAR SRT", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (isRecording) {
                                            controller.stopLocalRecording()
                                            isRecording = false
                                            noticeText = "Grabación local detenida"
                                        } else {
                                            val dir = File(context.filesDir, "videos").apply { mkdirs() }
                                            val out = File(dir, "MegCam_Clean_${System.currentTimeMillis()}.mp4")
                                            if (controller.startLocalRecording(out, config)) {
                                                isRecording = true
                                                noticeText = "Grabando copia limpia"
                                            }
                                        }
                                    },
                                    modifier = Modifier.height(44.dp)
                                ) {
                                    Text(if (isRecording) "● REC" else "Solo señal", color = if (isRecording) MegRed else MegMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            Text(
                                "En vMix: Add Input → Stream / SRT → Type: SRT (Listener) → Port: ${config.srtPort} → Latency: ${config.srtLatencyMs} ms. Si están en redes distintas sin puerto abierto, usen Tailscale o ZeroTier.",
                                color = MegMuted,
                                fontSize = 10.sp
                            )
                            if (noticeText != null) {
                                Text(noticeText!!, color = MegYellow, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            CleanFeedTab.VMIX_CALL -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MegSurface, RoundedCornerShape(14.dp))
                        .border(1.dp, MegBorder, RoundedCornerShape(14.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("vMix Call (sin abrir puertos + retorno de audio)", color = MegYellow, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Pegá el enlace completo de vMix Call o solo la contraseña de 8 dígitos. MegCam abre la llamada con perfil de escritorio para evitar el recorte de calidad móvil.",
                        color = MegMuted,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = config.vmixCallInput,
                        onValueChange = { onConfigChange(config.copy(vmixCallInput = it)) },
                        label = { Text("Enlace o código de 8 dígitos de vMix Call") },
                        placeholder = { Text("Ej: 12345678 o https://www.vmixcall.com/...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                val url = buildVmixCallUrl(config.vmixCallInput)
                                if (url.isNotEmpty()) {
                                    if (!hasPermissions) {
                                        permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                                    } else {
                                        activeVmixUrl = url
                                    }
                                }
                            },
                            enabled = config.vmixCallInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack),
                            modifier = Modifier.height(46.dp)
                        ) {
                            Icon(Icons.Default.VideoCall, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Conectar dentro de MegCam", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                val url = buildVmixCallUrl(config.vmixCallInput)
                                if (url.isNotEmpty()) {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                }
                            },
                            enabled = config.vmixCallInput.isNotBlank(),
                            modifier = Modifier.height(46.dp)
                        ) {
                            Text("Abrir en Chrome", color = MegBlue, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        "Consejo: si el estudio exige máxima calidad 1080p sin bajones de WebRTC, usen la pestaña SRT (vMix).",
                        color = MegMuted,
                        fontSize = 11.sp
                    )
                }
            }

            CleanFeedTab.ZOOM -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MegSurface, RoundedCornerShape(14.dp))
                        .border(1.dp, MegBorder, RoundedCornerShape(14.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Zoom (acceso rápido para enviar al estudio)", color = MegBlue, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Pegá el enlace de invitación o el ID numérico de la reunión Zoom. Se abrirá directamente en la app oficial de Zoom (o navegador) sin sobrecargar MegCam.",
                        color = MegMuted,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = config.zoomInput,
                        onValueChange = { onConfigChange(config.copy(zoomInput = it)) },
                        label = { Text("Enlace o ID de reunión Zoom") },
                        placeholder = { Text("Ej: 812 3456 7890 o https://zoom.us/j/...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            val url = buildZoomUrl(config.zoomInput)
                            if (url.isNotEmpty()) {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            }
                        },
                        enabled = config.zoomInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = MegBlue, contentColor = MegBlack),
                        modifier = Modifier.height(46.dp)
                    ) {
                        Icon(Icons.Default.Groups, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Abrir reunión en Zoom", fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "Para ingresar Zoom a vMix: en la PC del estudio activar la entrada NDI / plugin de Zoom de vMix o captura de ventana.",
                        color = MegMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            containerColor = MegSurface,
            title = { Text("¿Detener señal limpia?", color = MegYellow, fontWeight = FontWeight.Bold) },
            text = { Text("Hay una transmisión o grabación activa. Si salís se va a cortar el envío hacia vMix.", color = MegWhite) },
            confirmButton = {
                Button(
                    onClick = {
                        showExitConfirm = false
                        onExit()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite)
                ) { Text("Salir igual", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirm = false }) { Text("Seguir enviando", color = MegGreen) }
            }
        )
    }
}
