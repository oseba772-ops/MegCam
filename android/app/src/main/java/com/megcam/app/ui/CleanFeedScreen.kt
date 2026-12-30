package com.megcam.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.view.SurfaceHolder
import android.view.View
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.text.font.FontFamily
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
import kotlinx.coroutines.launch
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

private fun buildVmixCallUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
    return "https://www.vmixcall.com/call.aspx?k=${Uri.encode(trimmed)}"
}

private fun buildZoomUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("zoommtg://")) return trimmed
    val digits = trimmed.replace(Regex("[^0-9]"), "")
    return if (digits.isNotEmpty()) "https://zoom.us/j/$digits" else "https://zoom.us/join"
}

private fun buildShareableSrtUrl(config: CleanFeedConfig, passphrase: String): String {
    val host = config.srtHost.trim()
        .removePrefix("srt://")
        .substringBefore("/")
        .substringBefore("?")
        .ifEmpty { "IP_DEL_ESTUDIO_VMIX" }
    val port = config.srtPort.coerceIn(1, 65535)
    val latencyUs = config.srtLatencyMs.coerceIn(120, 4000) * 1000
    val params = mutableListOf("mode=caller", "latency=$latencyUs")
    if (config.srtStreamId.isNotBlank()) {
        params.add("streamid=${Uri.encode(config.srtStreamId.trim())}")
    }
    if (passphrase.trim().length >= 10) {
        params.add("passphrase=${Uri.encode(passphrase.trim())}")
    }
    return "srt://$host:$port?${params.joinToString("&")}"
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}

private fun getLocalWifiIpAddress(context: Context): String? {
    return runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces()
        for (intf in interfaces) {
            if (!intf.isUp || intf.isLoopback) continue
            for (addr in intf.inetAddresses) {
                if (!addr.isLoopbackAddress && addr is Inet4Address) {
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                        return@runCatching ip
                    }
                }
            }
        }
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val ipInt = wm?.connectionInfo?.ipAddress ?: 0
        if (ipInt != 0) {
            "${ipInt and 0xff}.${ipInt shr 8 and 0xff}.${ipInt shr 16 and 0xff}.${ipInt shr 24 and 0xff}"
        } else null
    }.getOrNull()
}

private fun buildChromeLikeUserAgent(defaultUa: String, desktopMode: Boolean): String {
    if (desktopMode) {
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
    // Elimina "; wv" y "Version/X.X " para que vMix Call trate al WebView igual que Chrome para Android (WebRTC nativo)
    return defaultUa
        .replace("; wv", "")
        .replace(Regex("Version/\\d+\\.\\d+\\s+"), "")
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
    val scope = rememberCoroutineScope()

    var status by remember { mutableStateOf(ConnectionStatus.IDLE) }
    var statusDetail by remember { mutableStateOf<String?>(null) }
    var micMuted by remember { mutableStateOf(false) }
    var zoomLevel by remember { mutableFloatStateOf(1f) }
    var rotationDeg by remember { mutableIntStateOf(0) }
    var isStreaming by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var activeVmixUrl by remember { mutableStateOf("") }
    var vmixDesktopUa by remember { mutableStateOf(false) }
    var vmixCallSessionKey by remember { mutableIntStateOf(0) }
    var vmixLoadingPct by remember { mutableIntStateOf(0) }
    var vmixErrorMsg by remember { mutableStateOf<String?>(null) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var passDraft by remember { mutableStateOf(srtPassphrase) }
    var portDraft by remember { mutableStateOf(config.srtPort.toString()) }
    var noticeText by remember { mutableStateOf<String?>(null) }

    val phoneIp = remember { getLocalWifiIpAddress(context) }
    val srtShareUrl = remember(config.srtHost, config.srtPort, config.srtLatencyMs, config.srtStreamId, passDraft) {
        buildShareableSrtUrl(config, passDraft)
    }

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

    // Pantalla embebida de vMix Call dentro de MegCam (mismo motor WebRTC/cookies/audio que Chrome para Android)
    if (activeVmixUrl.isNotEmpty()) {
        val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
        val webViewHolder = remember { mutableStateOf<WebView?>(null) }

        DisposableEffect(activeVmixUrl, vmixCallSessionKey, vmixDesktopUa) {
            val prevMode = audioManager.mode
            @Suppress("DEPRECATION")
            val prevSpeaker = audioManager.isSpeakerphoneOn
            runCatching {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
            }
            onDispose {
                webViewHolder.value?.let { wv ->
                    runCatching {
                        wv.stopLoading()
                        wv.loadUrl("about:blank")
                        wv.onPause()
                        wv.destroy()
                    }
                }
                webViewHolder.value = null
                runCatching {
                    audioManager.mode = prevMode
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = prevSpeaker
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            key(vmixCallSessionKey, vmixDesktopUa) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewHolder.value = this
                            setLayerType(View.LAYER_TYPE_HARDWARE, null)

                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)

                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                mediaPlaybackRequiresUserGesture = false
                                javaScriptCanOpenWindowsAutomatically = true
                                allowContentAccess = true
                                allowFileAccess = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                setSupportMultipleWindows(false)
                                cacheMode = WebSettings.LOAD_DEFAULT
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                userAgentString = buildChromeLikeUserAgent(userAgentString, vmixDesktopUa)
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val target = request?.url?.toString() ?: return false
                                    if (target.startsWith("https://") || target.startsWith("http://")) {
                                        return false
                                    }
                                    return true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    vmixLoadingPct = 100
                                    vmixErrorMsg = null
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    super.onReceivedError(view, request, error)
                                    if (request?.isForMainFrame == true) {
                                        vmixErrorMsg = error?.description?.toString() ?: "Error de conexión en vMix Call"
                                    }
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    vmixLoadingPct = newProgress
                                }

                                override fun onPermissionRequest(request: PermissionRequest) {
                                    post {
                                        val allowed = request.resources.filter {
                                            it == PermissionRequest.RESOURCE_VIDEO_CAPTURE ||
                                                it == PermissionRequest.RESOURCE_AUDIO_CAPTURE ||
                                                it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                                        }.toTypedArray()
                                        if (allowed.isNotEmpty()) {
                                            request.grant(allowed)
                                        } else {
                                            request.deny()
                                        }
                                    }
                                }

                                override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                                    super.onPermissionRequestCanceled(request)
                                }
                            }

                            vmixLoadingPct = 10
                            vmixErrorMsg = null
                            loadUrl(activeVmixUrl)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (vmixLoadingPct in 1..99) {
                LinearProgressIndicator(
                    progress = { vmixLoadingPct / 100f },
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(3.dp),
                    color = MegYellow,
                    trackColor = Color.Transparent
                )
            }

            if (vmixErrorMsg != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(MegSurface.copy(alpha = 0.96f), RoundedCornerShape(14.dp))
                        .border(1.dp, MegRed, RoundedCornerShape(14.dp))
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("No se pudo conectar vMix Call", color = MegRed, fontWeight = FontWeight.Bold)
                    Text(vmixErrorMsg!!, color = MegWhite, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                vmixErrorMsg = null
                                vmixCallSessionKey += 1
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MegYellow, contentColor = MegBlack)
                        ) { Text("Reintentar", fontWeight = FontWeight.Bold) }
                        OutlinedButton(onClick = {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(activeVmixUrl))) }
                        }) { Text("Abrir en Chrome", color = MegBlue) }
                    }
                }
            }

            // Barra flotante compacta para controlar vMix Call sin salir de MegCam
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextButton(
                    onClick = {
                        vmixDesktopUa = !vmixDesktopUa
                        vmixErrorMsg = null
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text(
                        if (vmixDesktopUa) "Perfil: PC" else "Perfil: Chrome",
                        color = MegBlue,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = {
                        vmixErrorMsg = null
                        vmixCallSessionKey += 1
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Recargar", tint = MegWhite, modifier = Modifier.size(18.dp))
                }
                Button(
                    onClick = {
                        activeVmixUrl = ""
                        vmixErrorMsg = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MegRed, contentColor = MegWhite),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text("Salir", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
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
                                .clickable {
                                    if (config.activeTab == CleanFeedTab.SRT && tab != CleanFeedTab.SRT) {
                                        controller.releaseCameraForWebCall()
                                    }
                                    onConfigChange(config.copy(activeTab = tab))
                                }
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
                    // Izquierda: Vista previa 16:9 limpia (cero overlays, lente principal 1.0x sin deformación ancha)
                    Box(
                        modifier = Modifier
                            .weight(if (isFullscreen) 1f else 0.52f)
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
                                modifier = Modifier.aspectRatio(16f / 9f)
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

                    // Derecha: Configuración SRT + Link / Puerto listos para copiar en vMix
                    if (!isFullscreen) {
                        Column(
                            modifier = Modifier
                                .weight(0.48f)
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
                                    label = { Text("IP o dominio de la PC con vMix", fontSize = 11.sp) },
                                    placeholder = { Text("Ej: 192.168.1.25 o 190.xx.xx.xx", fontSize = 11.sp) },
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
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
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

                            // Buffer de latencia SRT
                            Text("BUFFER SRT (estabilidad 4G/5G): ${config.srtLatencyMs} ms", color = MegBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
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

                            // Tarjeta con link SRT y puerto listos para copiar y cargar en vMix
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MegBlack, RoundedCornerShape(10.dp))
                                    .border(1.dp, MegBlue.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("DATOS PARA CARGAR EN vMix", color = MegBlue, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                Text(
                                    "1) Add Input → Stream / SRT\n2) Stream Type: SRT (Listener)\n3) Port: ${config.srtPort}  |  Latency: ${config.srtLatencyMs} ms" +
                                        if (passDraft.trim().length >= 10) "\n4) Passphrase: la misma que escribiste arriba" else "",
                                    color = MegWhite,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                )
                                Text(
                                    srtShareUrl,
                                    color = MegYellow,
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            copyToClipboard(context, "SRT URL", srtShareUrl)
                                            noticeText = "Link SRT copiado"
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) { Text("Copiar link SRT", color = MegYellow, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    OutlinedButton(
                                        onClick = {
                                            copyToClipboard(context, "Puerto SRT", config.srtPort.toString())
                                            noticeText = "Puerto ${config.srtPort} copiado"
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) { Text("Copiar puerto (${config.srtPort})", color = MegBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                }
                                if (phoneIp != null) {
                                    Text(
                                        "IP Wi-Fi de este celular: $phoneIp (en datos 4G/5G el celular SIEMPRE llama a vMix; si no tienen puerto UDP abierto en el estudio, usen Tailscale o ZeroTier gratis).",
                                        color = MegMuted,
                                        fontSize = 9.sp,
                                        lineHeight = 13.sp
                                    )
                                } else {
                                    Text(
                                        "En datos 4G/5G las operadoras bloquean puertos entrantes al celular, por eso vMix debe estar en SRT (Listener). Si no tienen puerto UDP abierto en el estudio, usen Tailscale o ZeroTier gratis.",
                                        color = MegMuted,
                                        fontSize = 9.sp,
                                        lineHeight = 13.sp
                                    )
                                }
                            }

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
                    Text("vMix Call integrado en MegCam", color = MegYellow, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Pegá el enlace completo o la clave numérica de 8 dígitos de vMix Call. Ahora corre con motor WebRTC compatible con Chrome para Android, cookies de sesión, audio de llamada y liberación automática de cámara.",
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

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !vmixDesktopUa,
                            onClick = { vmixDesktopUa = false },
                            label = { Text("Perfil Chrome móvil (Recomendado)", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = vmixDesktopUa,
                            onClick = { vmixDesktopUa = true },
                            label = { Text("Perfil Escritorio (PC)", fontSize = 11.sp) }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                val url = buildVmixCallUrl(config.vmixCallInput)
                                if (url.isNotEmpty()) {
                                    if (!hasPermissions) {
                                        permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                                    } else {
                                        scope.launch {
                                            // Liberar Camera2 antes de que WebView abra WebRTC
                                            controller.releaseCameraForWebCall()
                                            delay(220)
                                            vmixErrorMsg = null
                                            vmixCallSessionKey += 1
                                            activeVmixUrl = url
                                        }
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
                            Text("Respaldo Chrome", color = MegBlue, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        "Tip: si al entrar la calidad se ve justa, probá cambiar entre «Perfil Chrome móvil» y «Perfil Escritorio» desde la barra superior dentro de la misma llamada.",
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
