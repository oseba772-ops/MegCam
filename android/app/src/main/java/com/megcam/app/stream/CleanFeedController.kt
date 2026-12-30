package com.megcam.app.stream

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.megcam.app.data.CleanFeedConfig
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.video.CameraHelper
import com.pedro.library.srt.SrtCamera2
import com.pedro.library.view.OpenGlView
import java.io.File
import kotlin.math.abs

/**
 * Controlador de señal limpia (SOLO cámara y audio, sin zócalos, marcador ni banners)
 * para enviar vía SRT Caller directamente a vMix con la máxima calidad y estabilidad en 4G/5G.
 */
class CleanFeedController(
    private val context: Context,
    private val onStatusChange: (ConnectionStatus, String?) -> Unit
) : ConnectChecker {

    private var srtCamera2: SrtCamera2? = null
    private var attachedView: OpenGlView? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var surfaceReady = false
    private var isDisposed = false
    private var previewRetryAttempt = 0
    private var currentSrtEndpoint: String? = null
    private var shouldStayLive = false
    private var reconnectAttempt = 0
    private var manualRotationOffset = 0
    private var currentFacing: CameraHelper.Facing = CameraHelper.Facing.BACK
    private var lastZoomLevel = 1f
    private var currentZoomRange: Pair<Float, Float> = 1f to 4f
    private var activeWidth = 1920
    private var activeHeight = 1080
    private var activeFps = 30
    private var activeBitrateKbps = 8500
    private var activeConfig: CleanFeedConfig = CleanFeedConfig()
    private var activeRecordingFile: File? = null

    fun getActiveResolutionLabel(): String =
        if (maxOf(activeWidth, activeHeight) >= 1920) "1080p ${activeFps}fps" else "720p ${activeFps}fps"

    fun attachPreview(openGlView: OpenGlView) {
        if (isDisposed) return
        val existing = srtCamera2
        if (existing != null && attachedView === openGlView) return
        if (existing != null) {
            if (runCatching { existing.isStreaming || existing.isRecording }.getOrDefault(false)) {
                runCatching {
                    existing.replaceView(openGlView)
                    attachedView = openGlView
                    return
                }
            }
            // La vista anterior fue destruida (ej: al volver de vMix Call o cambiar de pestaña):
            // liberamos la cámara vieja para vincularla a la nueva superficie OpenGlView.
            mainHandler.removeCallbacksAndMessages(null)
            runCatching { if (existing.isOnPreview) existing.stopPreview() }
            srtCamera2 = null
            attachedView = null
        }
        runCatching {
            val cam = SrtCamera2(openGlView, this)
            cam.streamClient.setReTries(15)
            srtCamera2 = cam
            attachedView = openGlView
        }.onFailure { err ->
            onStatusChange(ConnectionStatus.ERROR, "Error iniciando SRT: ${err.javaClass.simpleName}")
        }
    }

    private fun chooseBest16x9Size(cam: SrtCamera2, prefer1080p: Boolean): Pair<Int, Int> {
        val list = runCatching {
            if (currentFacing == CameraHelper.Facing.FRONT) cam.resolutionsFront else cam.resolutionsBack
        }.getOrNull().orEmpty()

        val has1080p = list.any {
            (it.width == 1920 && it.height == 1080) || (it.width == 1080 && it.height == 1920)
        }
        val has720p = list.any {
            (it.width == 1280 && it.height == 720) || (it.width == 720 && it.height == 1280)
        }
        if (prefer1080p && has1080p) return 1920 to 1080
        if (has720p) return 1280 to 720
        if (has1080p) return 1920 to 1080

        val best16x9 = list
            .map { maxOf(it.width, it.height) to minOf(it.width, it.height) }
            .filter { (w, h) -> w >= 640 && h >= 360 && abs((w.toFloat() / h.toFloat()) - (16f / 9f)) < 0.08f }
            .maxByOrNull { (w, h) -> w * h }
        return best16x9 ?: (1280 to 720)
    }

    private fun getBaseLandscapeRotation(): Int {
        val sensor = runCatching { CameraHelper.getCameraOrientation(context) }.getOrDefault(0)
        return if (sensor == 180) 180 else 0
    }

    private fun getGlRotation(): Int {
        val base = getBaseLandscapeRotation()
        val glBase = if (base == 0) 270 else (base - 90 + 360) % 360
        return (glBase + manualRotationOffset) % 360
    }

    fun getCurrentRotation(): Int = ((manualRotationOffset % 360) + 360) % 360

    fun rotateCameraAngle(): Int {
        manualRotationOffset = (manualRotationOffset + 90) % 360
        syncDisplayRotation()
        return manualRotationOffset
    }

    fun syncDisplayRotation() {
        val cam = srtCamera2 ?: return
        runCatching {
            val w = maxOf(activeWidth, activeHeight)
            val h = minOf(activeWidth, activeHeight)
            cam.glInterface.setEncoderSize(w, h)
            cam.glInterface.setRotation(getGlRotation())
        }
    }

    fun onSurfaceReady() {
        if (isDisposed) return
        surfaceReady = true
        previewRetryAttempt = 0
        // Margen breve para que WebView/WebRTC libere el hardware de cámara antes de reabrir Camera2
        mainHandler.postDelayed({ startPreviewSafely() }, 250L)
    }

    private fun startPreviewSafely() {
        if (isDisposed || !surfaceReady) return
        val cam = srtCamera2 ?: return
        if (runCatching { cam.isOnPreview }.getOrDefault(false)) {
            syncDisplayRotation()
            return
        }

        val (rawW, rawH) = chooseBest16x9Size(cam, activeConfig.prefer1080p)
        val w = maxOf(rawW, rawH)
        val h = minOf(rawW, rawH)
        activeWidth = w
        activeHeight = h
        val baseRot = getBaseLandscapeRotation()

        runCatching {
            cam.glInterface.setEncoderSize(w, h)
            cam.glInterface.setRotation(getGlRotation())
        }

        val started = runCatching {
            cam.startPreview(currentFacing, w, h, baseRot)
            true
        }.getOrElse {
            runCatching {
                cam.startPreview(currentFacing, w, h)
                true
            }.getOrElse {
                runCatching {
                    cam.startPreview(currentFacing)
                    true
                }.getOrElse { err ->
                    if (previewRetryAttempt >= 6) {
                        onStatusChange(ConnectionStatus.ERROR, "Cámara no disponible (${err.javaClass.simpleName})")
                    }
                    false
                }
            }
        }

        if (started) {
            previewRetryAttempt = 0
            mainHandler.postDelayed({
                if (!isDisposed && surfaceReady) {
                    syncDisplayRotation()
                    setZoom(lastZoomLevel)
                }
            }, 300L)
        } else if (previewRetryAttempt < 6) {
            previewRetryAttempt += 1
            mainHandler.postDelayed({ startPreviewSafely() }, 400L)
        }
    }

    fun onSurfaceDestroyed() {
        surfaceReady = false
        mainHandler.removeCallbacksAndMessages(null)
        val cam = srtCamera2 ?: return
        runCatching {
            if (!cam.isStreaming && !cam.isRecording) {
                if (cam.isOnPreview) cam.stopPreview()
                // Soltar referencia a la vista destruida para forzar re-vinculación limpia al volver
                attachedView = null
                srtCamera2 = null
            }
        }
    }

    fun switchCamera() {
        val cam = srtCamera2 ?: return
        runCatching {
            cam.switchCamera()
            currentFacing = if (currentFacing == CameraHelper.Facing.BACK) {
                CameraHelper.Facing.FRONT
            } else {
                CameraHelper.Facing.BACK
            }
            mainHandler.postDelayed({
                if (!isDisposed && surfaceReady) {
                    syncDisplayRotation()
                    setZoom(lastZoomLevel)
                }
            }, 250L)
        }
    }

    fun setZoom(level: Float) {
        lastZoomLevel = level.coerceIn(1f, 4f)
        val cam = srtCamera2 ?: return
        runCatching {
            val range = cam.zoomRange
            if (range != null) {
                // Evita que 1.0x active el lente ultra gran angular (0.5x/0.6x) en Android 11+
                val minNormal = maxOf(range.lower, 1f)
                val maxNormal = range.upper.coerceAtLeast(minNormal)
                currentZoomRange = minNormal to maxNormal
                val target = lastZoomLevel.coerceIn(minNormal, maxNormal)
                cam.setZoom(target)
            }
        }
    }

    /**
     * Libera completamente Camera2 antes de abrir vMix Call en WebView para evitar
     * conflictos de hardware ("cámara en uso").
     */
    fun releaseCameraForWebCall() {
        shouldStayLive = false
        currentSrtEndpoint = null
        surfaceReady = false
        mainHandler.removeCallbacksAndMessages(null)
        val cam = srtCamera2
        srtCamera2 = null
        attachedView = null
        if (cam != null) {
            runCatching { if (cam.isStreaming) cam.stopStream() }
            runCatching { if (cam.isRecording) cam.stopRecord() }
            runCatching { if (cam.isOnPreview) cam.stopPreview() }
        }
    }

    fun setAudioMuted(muted: Boolean) {
        val cam = srtCamera2 ?: return
        runCatching { if (muted) cam.disableAudio() else cam.enableAudio() }
    }

    fun isStreaming(): Boolean = runCatching { srtCamera2?.isStreaming == true }.getOrDefault(false)
    fun isRecording(): Boolean = runCatching { srtCamera2?.isRecording == true }.getOrDefault(false)

    private fun prepareCleanProfile(cam: SrtCamera2, config: CleanFeedConfig): Boolean {
        val baseRot = getBaseLandscapeRotation()
        val (rawW, rawH) = chooseBest16x9Size(cam, config.prefer1080p)
        val w = maxOf(rawW, rawH)
        val h = minOf(rawW, rawH)
        val targetFps = if (config.fps == 60) 60 else 30
        val targetBitrate = config.bitrateKbps.coerceIn(2500, 16000)

        val profiles = buildList {
            add(Triple(w, h, targetFps to targetBitrate))
            if (targetFps == 60) add(Triple(w, h, 30 to targetBitrate))
            if (w >= 1920) add(Triple(1920, 1080, 30 to 7000))
            if (w >= 1920) add(Triple(1920, 1080, 30 to 5500))
            add(Triple(1280, 720, 30 to 4500))
            add(Triple(1280, 720, 30 to 3500))
        }

        val videoOk = profiles.any { (pw, ph, fpsBr) ->
            val (fps, brKbps) = fpsBr
            val ok = runCatching {
                cam.prepareVideo(pw, ph, fps, brKbps * 1000, 2, baseRot)
            }.getOrDefault(false)
            if (ok) {
                activeWidth = pw
                activeHeight = ph
                activeFps = fps
                activeBitrateKbps = brKbps
            }
            ok
        }
        val audioOk = runCatching {
            cam.prepareAudio(192 * 1000, 48000, true, false, false)
        }.getOrElse {
            runCatching { cam.prepareAudio(128 * 1000, 44100, true, false, false) }.getOrDefault(false)
        }
        if (videoOk) syncDisplayRotation()
        return videoOk && audioOk
    }

    private fun applyPassphraseSafely(cam: SrtCamera2, passphrase: String) {
        val clean = passphrase.trim()
        if (clean.length < 10) return
        runCatching {
            val client = cam.streamClient
            val enumClass = Class.forName("com.pedro.srt.srt.packets.control.handshake.EncryptionType")
            val aes128 = enumClass.enumConstants?.firstOrNull { it.toString() == "AES128" } ?: return
            val method = client.javaClass.getMethod("setPassphrase", String::class.java, enumClass)
            method.invoke(client, clean, aes128)
        }
    }

    fun startSrtStream(config: CleanFeedConfig, passphrase: String) {
        val cam = srtCamera2 ?: return onStatusChange(ConnectionStatus.ERROR, "Cámara no inicializada")
        val host = config.srtHost.trim()
        if (host.isEmpty()) {
            onStatusChange(ConnectionStatus.ERROR, "Ingresá la IP o dominio de vMix")
            return
        }
        val port = config.srtPort.coerceIn(1, 65535)
        val latencyMs = config.srtLatencyMs.coerceIn(120, 4000)

        activeConfig = config
        val cleanHost = host.removePrefix("srt://").substringBefore("/").substringBefore("?")
        val params = mutableListOf("latency=$latencyMs")
        if (config.srtStreamId.isNotBlank()) {
            params.add("streamid=${config.srtStreamId.trim()}")
        }
        val url = "srt://$cleanHost:$port?${params.joinToString("&")}"

        val prepared = if (cam.isRecording) true else prepareCleanProfile(cam, config)
        if (!prepared) {
            onStatusChange(ConnectionStatus.ERROR, "No se pudo preparar el codificador 1080p/720p")
            return
        }

        applyPassphraseSafely(cam, passphrase)
        currentSrtEndpoint = url
        shouldStayLive = true
        reconnectAttempt = 0
        onStatusChange(ConnectionStatus.CONNECTING, "Conectando señal limpia SRT…")
        runCatching {
            cam.startStream(url)
        }.onFailure { err ->
            shouldStayLive = false
            onStatusChange(ConnectionStatus.ERROR, "Error SRT: ${err.message ?: err.javaClass.simpleName}")
        }
    }

    fun stopSrtStream() {
        shouldStayLive = false
        currentSrtEndpoint = null
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { if (srtCamera2?.isStreaming == true) srtCamera2?.stopStream() }
        onStatusChange(ConnectionStatus.IDLE, "Señal detenida")
    }

    fun startLocalRecording(outputFile: File, config: CleanFeedConfig): Boolean {
        val cam = srtCamera2 ?: return false
        if (cam.isRecording) return true
        activeConfig = config
        val prepared = if (cam.isStreaming) true else prepareCleanProfile(cam, config)
        if (!prepared) return false
        return runCatching {
            cam.startRecord(outputFile.absolutePath)
            activeRecordingFile = outputFile
            true
        }.getOrDefault(false)
    }

    fun stopLocalRecording(): File? {
        val cam = srtCamera2 ?: return null
        val file = activeRecordingFile
        activeRecordingFile = null
        return runCatching {
            if (cam.isRecording) cam.stopRecord()
            file
        }.getOrNull()
    }

    fun dispose() {
        isDisposed = true
        shouldStayLive = false
        currentSrtEndpoint = null
        surfaceReady = false
        mainHandler.removeCallbacksAndMessages(null)
        val cam = srtCamera2
        srtCamera2 = null
        attachedView = null
        if (cam != null) {
            runCatching { if (cam.isStreaming) cam.stopStream() }
            runCatching { if (cam.isRecording) cam.stopRecord() }
            runCatching { if (cam.isOnPreview) cam.stopPreview() }
        }
    }

    private fun scheduleReconnect() {
        val endpoint = currentSrtEndpoint ?: return
        if (!shouldStayLive || isDisposed) return
        reconnectAttempt += 1
        val delayMs = (reconnectAttempt * 2000L).coerceAtMost(10000L)
        onStatusChange(ConnectionStatus.RECONNECTING, "Reconectando SRT ($reconnectAttempt)…")
        mainHandler.postDelayed({
            if (shouldStayLive && !isDisposed && srtCamera2?.isStreaming == false) {
                runCatching { srtCamera2?.startStream(endpoint) }
            }
        }, delayMs)
    }

    override fun onConnectionStarted(url: String) {
        onStatusChange(ConnectionStatus.CONNECTING, "Negociando enlace SRT…")
    }

    override fun onConnectionSuccess() {
        reconnectAttempt = 0
        mainHandler.post {
            syncDisplayRotation()
            onStatusChange(ConnectionStatus.LIVE, "Señal limpia activa · ${getActiveResolutionLabel()} · ${activeBitrateKbps / 1000f} Mbps")
        }
    }

    override fun onConnectionFailed(reason: String) {
        onStatusChange(ConnectionStatus.ERROR, reason)
        if (shouldStayLive) scheduleReconnect()
    }

    override fun onNewBitrate(bitrate: Long) {}

    override fun onDisconnect() {
        if (shouldStayLive) {
            scheduleReconnect()
        } else {
            onStatusChange(ConnectionStatus.IDLE, null)
        }
    }

    override fun onAuthError() {
        shouldStayLive = false
        onStatusChange(ConnectionStatus.ERROR, "Clave SRT (passphrase) rechazada por vMix")
    }

    override fun onAuthSuccess() {}
}
