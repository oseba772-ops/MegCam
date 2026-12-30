package com.megcam.app.stream

import android.content.ContentValues
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Surface
import com.megcam.app.data.MatchConfig
import com.megcam.app.data.NewsConfig
import com.megcam.app.data.NewsLiveState
import com.megcam.app.data.ScoreState
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.gl.render.filters.`object`.ImageObjectFilterRender
import com.pedro.encoder.input.gl.render.filters.`object`.SurfaceFilterRender
import com.pedro.encoder.input.video.CameraHelper
import com.pedro.encoder.utils.gl.TranslateTo
import com.pedro.library.rtmp.RtmpCamera2
import com.pedro.library.view.OpenGlView
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

enum class ConnectionStatus(val label: String) {
    IDLE("Listo"),
    CONNECTING("Conectando"),
    LIVE("En vivo"),
    RECONNECTING("Reconectando"),
    ERROR("Sin conexión")
}

class MegCamStreamController(
    private val context: Context,
    private val onStatusChange: (ConnectionStatus, String?) -> Unit,
    private val onHighlightSaved: (File, Long) -> Unit,
    private val onHighlightError: (String) -> Unit = {},
    private val onFullRecordingReady: (File, Long) -> Unit = { _, _ -> }
) : ConnectChecker {

    private var rtmpCamera2: RtmpCamera2? = null
    private var attachedView: OpenGlView? = null
    private var overlayFilter: ImageObjectFilterRender? = null
    private var videoPauseFilter: SurfaceFilterRender? = null
    private var pauseMediaPlayer: MediaPlayer? = null
    private var pauseSurface: Surface? = null
    private var activeVideoPauseUri: String? = null
    private val overlayRenderer = ScoreboardOverlayRenderer(context)
    private val newsOverlayRenderer = NewsOverlayRenderer(context)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var surfaceReady = false
    private var isDisposed = false
    private var isSessionActive = false
    private var previewRetryAttempt = 0
    private var currentRtmpEndpoint: String? = null
    private var shouldStayLive = false
    private var reconnectAttempt = 0
    private var activeRecordingFile: File? = null
    private var recordingStartMs: Long = 0L
    private var lastOverlayArgs: Triple<MatchConfig, ScoreState, Int>? = null
    private var lastReplaySec: Int? = null
    private var lastNewsOverlayArgs: NewsOverlayArgs? = null
    private var manualRotationOffset: Int = 0
    private var currentFacing: CameraHelper.Facing = CameraHelper.Facing.BACK
    private var lastZoomLevel: Float = 1f
    private var currentZoomRange: Pair<Float, Float> = 1f to 4f

    // Perfil de calidad Full HD 16:9 configurable (misma calidad que señal limpia / entrevista)
    private var prefer1080p: Boolean = true
    private var preferredBitrateKbps: Int = 8500
    private var preferredFps: Int = 30
    private var activeWidth: Int = 1920
    private var activeHeight: Int = 1080
    private var activeFps: Int = 30
    private var activeBitrateKbps: Int = 8500

    // Buffer circular DVR para Repeticiones Instantáneas (segmentos MP4 cerrados de 5s)
    private var replayBufferEnabled: Boolean = false
    private var keepAllSegmentsForMatch: Boolean = false
    private var matchOutputFile: File? = null
    private var matchRecordingStartMs: Long = 0L
    private var matchStartSegmentIndex: Int = 0
    private val segmentDurationMs = 5_000L
    private val maxRingSegments = 5
    private val segmentLock = Any()
    private val completedSegments = ArrayList<File>()
    private var currentSegmentFile: File? = null
    private var currentSegmentStartMs: Long = 0L
    private var segmentCounter: Int = 0
    private var segmentRotationBusy: Boolean = false
    private var segmentRotateRunnable: Runnable? = null

    // Estado de reproducción de repetición EN VIVO
    private var isReplayPlaying: Boolean = false
    private var replayFinishedCallback: (() -> Unit)? = null
    private var replayStartPendingRunnable: Runnable? = null

    private val replayDir: File
        get() = File(context.cacheDir, "replay_ring").apply { mkdirs() }

    fun setReplayBufferEnabled(enabled: Boolean) {
        replayBufferEnabled = enabled
    }

    fun configureVideoQuality(prefer1080p: Boolean, bitrateKbps: Int, fps: Int) {
        this.prefer1080p = prefer1080p
        this.preferredBitrateKbps = bitrateKbps.coerceIn(2500, 14000)
        this.preferredFps = if (fps == 60) 60 else 30
    }

    fun getActiveResolutionLabel(): String {
        val res = if (maxOf(activeWidth, activeHeight) >= 1920) "1080p" else "720p"
        return "$res ${activeFps}fps"
    }

    fun attachPreview(openGlView: OpenGlView) {
        if (isDisposed) return
        val existing = rtmpCamera2
        if (existing != null && attachedView === openGlView) return
        if (existing != null) {
            if (runCatching { existing.isStreaming || existing.isRecording }.getOrDefault(false)) {
                runCatching {
                    existing.replaceView(openGlView)
                    attachedView = openGlView
                    return
                }
            }
            mainHandler.removeCallbacksAndMessages(null)
            runCatching { if (existing.isOnPreview) existing.stopPreview() }
            rtmpCamera2 = null
            attachedView = null
            overlayFilter = null
        }
        runCatching {
            val camera = RtmpCamera2(openGlView, this)
            camera.streamClient.setReTries(10)
            rtmpCamera2 = camera
            attachedView = openGlView
        }.onFailure { err ->
            onStatusChange(ConnectionStatus.ERROR, "Error iniciando cámara: ${err.javaClass.simpleName}")
        }
    }

    private fun chooseBestPreviewSize(cam: RtmpCamera2): Pair<Int, Int> {
        val list = runCatching {
            if (currentFacing == CameraHelper.Facing.FRONT) cam.resolutionsFront else cam.resolutionsBack
        }.getOrNull().orEmpty()

        // Priorizar siempre 16:9 exacto para evitar que la imagen se vea ancha o estirada en TV/YouTube
        val has1080p = list.any {
            (it.width == 1920 && it.height == 1080) || (it.width == 1080 && it.height == 1920)
        }
        val has720p = list.any {
            (it.width == 1280 && it.height == 720) || (it.width == 720 && it.height == 1280)
        }

        if (prefer1080p && has1080p) return 1920 to 1080
        if (has720p && !prefer1080p) return 1280 to 720
        if (has1080p) return 1920 to 1080
        if (has720p) return 1280 to 720

        val best16x9 = list
            .map { maxOf(it.width, it.height) to minOf(it.width, it.height) }
            .filter { (w, h) -> w >= 640 && h >= 360 && abs((w.toFloat() / h.toFloat()) - (16f / 9f)) < 0.08f }
            .maxByOrNull { (w, h) -> w * h }
        if (best16x9 != null) return best16x9

        val firstLandscape = list
            .map { maxOf(it.width, it.height) to minOf(it.width, it.height) }
            .firstOrNull { (w, h) -> w >= 640 && h >= 360 }
        return firstLandscape ?: (1280 to 720)
    }

    fun onSurfaceReady() {
        if (isDisposed) return
        surfaceReady = true
        previewRetryAttempt = 0
        mainHandler.postDelayed({ startPreviewSafely() }, 150L)
    }

    private fun startPreviewSafely() {
        if (isDisposed || !surfaceReady) return
        val cam = rtmpCamera2 ?: return
        if (runCatching { cam.isOnPreview }.getOrDefault(false)) {
            syncDisplayRotation()
            reapplyOverlay()
            return
        }

        val (rawW, rawH) = chooseBestPreviewSize(cam)
        val w = maxOf(rawW, rawH)
        val h = minOf(rawW, rawH)
        activeWidth = w
        activeHeight = h
        val baseRotation = getBaseLandscapeRotation()

        runCatching {
            cam.glInterface.setEncoderSize(w, h)
            cam.glInterface.setRotation(getGlRotation())
        }

        val started = runCatching {
            cam.startPreview(currentFacing, w, h, baseRotation)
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
                    if (previewRetryAttempt >= 4) {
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
                    reapplyOverlay()
                }
            }, 300L)
        } else if (previewRetryAttempt < 4) {
            previewRetryAttempt += 1
            mainHandler.postDelayed({ startPreviewSafely() }, 400L)
        }
    }

    private fun releaseVideoPausePlayer() {
        runCatching { pauseMediaPlayer?.stop() }
        runCatching { pauseMediaPlayer?.reset() }
        runCatching { pauseMediaPlayer?.release() }
        pauseMediaPlayer = null
        runCatching { pauseSurface?.release() }
        pauseSurface = null
        videoPauseFilter = null
    }

    fun onSurfaceDestroyed() {
        surfaceReady = false
        overlayFilter = null
        isReplayPlaying = false
        releaseVideoPausePlayer()
        replayStartPendingRunnable?.let { mainHandler.removeCallbacks(it) }
        replayStartPendingRunnable = null
        val cam = rtmpCamera2 ?: return
        runCatching {
            if (!cam.isStreaming && !cam.isRecording) {
                if (cam.isOnPreview) cam.stopPreview()
                attachedView = null
                rtmpCamera2 = null
            }
        }
    }

    fun dispose() {
        isDisposed = true
        isSessionActive = false
        shouldStayLive = false
        currentRtmpEndpoint = null
        surfaceReady = false
        overlayFilter = null
        activeVideoPauseUri = null
        isReplayPlaying = false
        replayFinishedCallback = null
        cancelSegmentRotation()
        replayStartPendingRunnable?.let { mainHandler.removeCallbacks(it) }
        replayStartPendingRunnable = null
        releaseVideoPausePlayer()
        mainHandler.removeCallbacksAndMessages(null)
        val cam = rtmpCamera2
        rtmpCamera2 = null
        attachedView = null
        if (cam != null) {
            runCatching { if (cam.isStreaming) cam.stopStream() }
            runCatching { if (cam.isRecording) cam.stopRecord() }
            runCatching { if (cam.isOnPreview) cam.stopPreview() }
        }
        activeRecordingFile = null
        recordingStartMs = 0L
        clearAllRingSegments()
    }

    fun switchCamera() {
        val cam = rtmpCamera2 ?: return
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
                    reapplyOverlay()
                }
            }, 250L)
        }
    }

    /**
     * Rotación base del sensor para el encoder en horizontal fija (landscape).
     * NUNCA devuelve 90° ni 270°, porque RootEncoder (VideoEncoder) intercambia width/height
     * a vertical (1080x1920 / 720x1280) cuando recibe 90° o 270° y YouTube cambia el vivo a vertical.
     */
    private fun getBaseLandscapeRotation(): Int {
        val sensor = runCatching { CameraHelper.getCameraOrientation(context) }.getOrDefault(0)
        return if (sensor == 180) 180 else 0
    }

    /**
     * Fórmula interna exacta de RootEncoder (Camera2Base.java):
     * glInterface.setRotation(rotation == 0 ? 270 : rotation - 90)
     */
    private fun getGlRotation(): Int {
        val base = getBaseLandscapeRotation()
        val glBase = if (base == 0) 270 else (base - 90 + 360) % 360
        return (glBase + manualRotationOffset) % 360
    }

    fun getCurrentRotation(): Int = ((manualRotationOffset % 360) + 360) % 360

    fun syncDisplayRotation() {
        val cam = rtmpCamera2 ?: return
        if (!surfaceReady || isDisposed) return
        if (!runCatching { cam.isOnPreview || cam.isStreaming }.getOrDefault(false)) return
        val w = maxOf(activeWidth, activeHeight)
        val h = minOf(activeWidth, activeHeight)
        runCatching {
            cam.glInterface.setEncoderSize(w, h)
            cam.glInterface.setRotation(getGlRotation())
        }
    }

    fun rotateCameraAngle(): Int {
        manualRotationOffset = (manualRotationOffset + 90) % 360
        syncDisplayRotation()
        return getCurrentRotation()
    }

    fun setZoom(zoomLevel: Float) {
        lastZoomLevel = zoomLevel.coerceIn(1f, 4f)
        val cam = rtmpCamera2 ?: return
        if (!runCatching { cam.isOnPreview || cam.isStreaming }.getOrDefault(false)) return
        runCatching {
            val range = cam.zoomRange
            if (range != null) {
                // En Android 11+ range.lower suele ser 0.5x/0.6x (ultra gran angular que hace ver la imagen ancha/deformada).
                // Forzamos 1.0f como mínimo real para usar el lente principal en proporción natural.
                val minNormal = maxOf(range.lower, 1f)
                val maxNormal = range.upper.coerceAtLeast(minNormal)
                currentZoomRange = minNormal to maxNormal
                val target = lastZoomLevel.coerceIn(minNormal, maxNormal)
                cam.setZoom(target)
            }
        }
    }

    fun setAudioMuted(muted: Boolean) {
        val cam = rtmpCamera2 ?: return
        runCatching {
            if (muted) cam.disableAudio() else cam.enableAudio()
        }
    }

    private data class NewsOverlayArgs(
        val config: NewsConfig,
        val state: NewsLiveState,
        val sponsorIndex: Int,
        val tickerOffsetPx: Float
    )

    private fun startMediaPlayerOnSurface(
        surfaceTexture: SurfaceTexture,
        videoUriString: String,
        looping: Boolean,
        onComplete: (() -> Unit)? = null
    ) {
        mainHandler.post {
            if (isDisposed || !surfaceReady || activeVideoPauseUri != videoUriString) return@post
            runCatching { pauseMediaPlayer?.release() }
            runCatching { pauseSurface?.release() }
            val surface = Surface(surfaceTexture)
            pauseSurface = surface
            runCatching {
                val mp = MediaPlayer().apply {
                    setSurface(surface)
                    isLooping = looping
                    // Silenciamos el audio del video de tanda/repetición para mantener limpia la voz del relator en vivo
                    setVolume(0f, 0f)
                    setOnPreparedListener { player ->
                        if (!isDisposed && activeVideoPauseUri == videoUriString) {
                            player.isLooping = looping
                            player.start()
                        }
                    }
                    setOnCompletionListener {
                        if (!looping && onComplete != null) {
                            mainHandler.post { onComplete() }
                        }
                    }
                    setOnErrorListener { _, _, _ ->
                        if (!looping && onComplete != null) {
                            mainHandler.post { onComplete() }
                        }
                        true
                    }
                    if (videoUriString.startsWith("/")) {
                        setDataSource(videoUriString)
                    } else {
                        setDataSource(context, Uri.parse(videoUriString))
                    }
                    prepareAsync()
                }
                pauseMediaPlayer = mp
            }.onFailure {
                if (!looping && onComplete != null) {
                    mainHandler.post { onComplete() }
                }
            }
        }
    }

    /**
     * Renderiza un video MP4/WebM de pausa/tanda directamente dentro del pipeline OpenGL
     * de RootEncoder para que salga EN VIVO hacia YouTube/RTMP y en la grabación MP4.
     */
    private fun showVideoPauseInStream(cam: RtmpCamera2, videoUriString: String) {
        if (videoUriString.startsWith("/") && !File(videoUriString).exists()) {
            clearVideoPauseInStream()
            return
        }
        if (activeVideoPauseUri == videoUriString && videoPauseFilter != null) return

        releaseVideoPausePlayer()
        overlayFilter = null
        activeVideoPauseUri = videoUriString

        runCatching {
            val filter = SurfaceFilterRender { surfaceTexture ->
                startMediaPlayerOnSurface(surfaceTexture, videoUriString, looping = true)
            }.also { sf ->
                sf.setScale(100f, 100f)
                sf.setPosition(TranslateTo.CENTER)
            }
            videoPauseFilter = filter
            cam.glInterface.setFilter(filter)
        }
    }

    /**
     * Reproduce un clip MP4 de REPETICIÓN al instante dentro del pipeline OpenGL
     * para que salga EN VIVO en YouTube/RTMP y vuelva automáticamente al partido al terminar.
     */
    private fun playReplayVideoInStream(clipFile: File, onFinished: () -> Unit) {
        val cam = rtmpCamera2
        if (cam == null || !surfaceReady || isDisposed || !clipFile.exists() || clipFile.length() < 4096L) {
            onFinished()
            return
        }
        isReplayPlaying = true
        replayFinishedCallback = onFinished
        releaseVideoPausePlayer()
        overlayFilter = null
        val path = clipFile.absolutePath
        activeVideoPauseUri = path

        val started = runCatching {
            val filter = SurfaceFilterRender { surfaceTexture ->
                startMediaPlayerOnSurface(
                    surfaceTexture = surfaceTexture,
                    videoUriString = path,
                    looping = false,
                    onComplete = { stopLiveReplay() }
                )
            }.also { sf ->
                sf.setScale(100f, 100f)
                sf.setPosition(TranslateTo.CENTER)
            }
            videoPauseFilter = filter
            cam.glInterface.setFilter(filter)
            true
        }.getOrDefault(false)

        if (!started) {
            stopLiveReplay()
        }
    }

    fun isLiveReplayPlaying(): Boolean = isReplayPlaying

    fun stopLiveReplay() {
        replayStartPendingRunnable?.let { mainHandler.removeCallbacks(it) }
        replayStartPendingRunnable = null
        val wasPlaying = isReplayPlaying
        isReplayPlaying = false
        val cb = replayFinishedCallback
        replayFinishedCallback = null

        if (wasPlaying) {
            activeVideoPauseUri = null
            releaseVideoPausePlayer()
            overlayFilter = null
            reapplyOverlay()
            // Reanudar buffer de repeticiones si no está grabando partido completo
            if (isSessionActive && replayBufferEnabled && !keepAllSegmentsForMatch) {
                val cam = rtmpCamera2
                if (cam != null && !runCatching { cam.isRecording }.getOrDefault(false)) {
                    startNextSegment(cam)
                    scheduleNextRotation()
                }
            }
        }
        cb?.invoke()
    }

    private fun clearVideoPauseInStream() {
        if (activeVideoPauseUri == null && videoPauseFilter == null) return
        activeVideoPauseUri = null
        releaseVideoPausePlayer()
        overlayFilter = null
    }

    private fun pushOverlayBitmap(cam: RtmpCamera2, bmp: android.graphics.Bitmap) {
        val current = overlayFilter
        if (current == null) {
            val created = ImageObjectFilterRender().also { filter ->
                filter.setImage(bmp)
                filter.setScale(100f, 100f)
                filter.setPosition(TranslateTo.CENTER)
            }
            overlayFilter = created
            cam.glInterface.setFilter(created)
        } else {
            current.setImage(bmp)
        }
    }

    fun updateOverlay(
        config: MatchConfig,
        state: ScoreState,
        sponsorIndex: Int,
        replayBannerSeconds: Int? = null
    ) {
        lastNewsOverlayArgs = null
        lastOverlayArgs = Triple(config, state, sponsorIndex)
        lastReplaySec = replayBannerSeconds
        // Mientras se reproduce una repetición en vivo, no pisamos el filtro de video con el marcador
        if (isReplayPlaying) return
        val cam = rtmpCamera2 ?: return
        if (!surfaceReady || isDisposed) return
        if (!runCatching { cam.isOnPreview || cam.isStreaming }.getOrDefault(false)) return

        val activePause = if (replayBannerSeconds == null) {
            config.pauseScreens.firstOrNull { it.id == state.activePauseScreenId }
        } else null
        if (activePause != null && activePause.isVideo && !activePause.imageUri.isNullOrBlank()) {
            showVideoPauseInStream(cam, activePause.imageUri)
            return
        }
        clearVideoPauseInStream()

        runCatching {
            val bmp = overlayRenderer.renderOverlayBitmap(config, state, sponsorIndex, replayBannerSeconds)
            pushOverlayBitmap(cam, bmp)
        }
    }

    fun updateNewsOverlay(
        config: NewsConfig,
        state: NewsLiveState,
        sponsorIndex: Int,
        tickerOffsetPx: Float
    ) {
        lastOverlayArgs = null
        lastReplaySec = null
        lastNewsOverlayArgs = NewsOverlayArgs(config, state, sponsorIndex, tickerOffsetPx)
        if (isReplayPlaying) return
        val cam = rtmpCamera2 ?: return
        if (!surfaceReady || isDisposed) return
        if (!runCatching { cam.isOnPreview || cam.isStreaming }.getOrDefault(false)) return

        val activePause = config.pauseScreens.firstOrNull { it.id == state.activePauseScreenId }
        if (activePause != null && activePause.isVideo && !activePause.imageUri.isNullOrBlank()) {
            showVideoPauseInStream(cam, activePause.imageUri)
            return
        }
        clearVideoPauseInStream()

        runCatching {
            val bmp = newsOverlayRenderer.renderOverlayBitmap(config, state, sponsorIndex, tickerOffsetPx)
            pushOverlayBitmap(cam, bmp)
        }
    }

    private fun reapplyOverlay() {
        if (isReplayPlaying) return
        val sportsArgs = lastOverlayArgs
        val newsArgs = lastNewsOverlayArgs
        val pendingVideoUri = activeVideoPauseUri
        releaseVideoPausePlayer()
        overlayFilter = null
        activeVideoPauseUri = null
        val cam = rtmpCamera2
        if (pendingVideoUri != null && cam != null && surfaceReady && !isDisposed &&
            runCatching { cam.isOnPreview || cam.isStreaming }.getOrDefault(false)
        ) {
            showVideoPauseInStream(cam, pendingVideoUri)
            return
        }
        if (sportsArgs != null) {
            updateOverlay(sportsArgs.first, sportsArgs.second, sportsArgs.third, lastReplaySec)
        } else if (newsArgs != null) {
            updateNewsOverlay(newsArgs.config, newsArgs.state, newsArgs.sponsorIndex, newsArgs.tickerOffsetPx)
        }
    }

    private fun prepareBestBroadcastProfile(cam: RtmpCamera2): Boolean {
        // Audio estándar TV / broadcast: 48 kHz, 192 kbps estéreo sin cancelación ni supresión que degrade la voz/cancha
        val audioOk = runCatching { cam.prepareAudio(192 * 1000, 48000, true, false, false) }.getOrDefault(false) ||
            runCatching { cam.prepareAudio(192 * 1024, 48000, true) }.getOrDefault(false) ||
            runCatching { cam.prepareAudio(128 * 1024, 44100, true) }.getOrDefault(false) ||
            runCatching { cam.prepareAudio() }.getOrDefault(false)
        if (!audioOk) return false

        // Forzar siempre 0° o 180° en prepareVideo para que el stream RTMP hacia YouTube sea 100% horizontal 16:9
        val encoderRotation = getBaseLandscapeRotation()
        val (bestW, bestH) = chooseBestPreviewSize(cam)
        val w = maxOf(bestW, bestH)
        val h = minOf(bestW, bestH)
        val targetFps = preferredFps
        val targetBr = preferredBitrateKbps

        // Escalera Full HD 16:9 (idéntica al perfil de alta calidad de señal limpia / entrevista)
        val profiles = buildList {
            add(Triple(w, h, targetFps to targetBr))
            if (targetFps == 60) add(Triple(w, h, 30 to targetBr))
            if (w >= 1920) {
                add(Triple(1920, 1080, 30 to 10000))
                add(Triple(1920, 1080, 30 to 8500))
                add(Triple(1920, 1080, 30 to 7000))
                add(Triple(1920, 1080, 30 to 5500))
            }
            add(Triple(1280, 720, 30 to 4500))
            add(Triple(1280, 720, 30 to 3500))
        }

        for ((pw, ph, fpsBr) in profiles) {
            val (fps, brKbps) = fpsBr
            val landscapeW = maxOf(pw, ph)
            val landscapeH = minOf(pw, ph)
            // Keyframe cada 1s: menor latencia y cortes exactos en repeticiones instantáneas
            val ok = runCatching {
                cam.prepareVideo(landscapeW, landscapeH, fps, brKbps * 1000, 1, encoderRotation)
            }.getOrDefault(false)
            if (ok) {
                activeWidth = landscapeW
                activeHeight = landscapeH
                activeFps = fps
                activeBitrateKbps = brKbps
                runCatching {
                    cam.glInterface.setEncoderSize(landscapeW, landscapeH)
                    cam.glInterface.setRotation(getGlRotation())
                }
                return true
            }
        }
        return false
    }

    // ---------- Gestión de segmentos DVR (buffer circular de repeticiones) ----------

    private fun clearAllRingSegments() {
        val toDelete: List<File>
        synchronized(segmentLock) {
            toDelete = ArrayList(completedSegments)
            completedSegments.clear()
        }
        currentSegmentFile?.let { runCatching { it.delete() } }
        currentSegmentFile = null
        toDelete.forEach { runCatching { it.delete() } }
        runCatching { replayDir.listFiles()?.forEach { it.delete() } }
    }

    private fun cancelSegmentRotation() {
        segmentRotateRunnable?.let { mainHandler.removeCallbacks(it) }
        segmentRotateRunnable = null
    }

    private fun scheduleNextRotation() {
        cancelSegmentRotation()
        if (!isSessionActive || !replayBufferEnabled || isDisposed) return
        val runnable = Runnable {
            rotateSegmentNow(onComplete = {
                scheduleNextRotation()
            })
        }
        segmentRotateRunnable = runnable
        mainHandler.postDelayed(runnable, segmentDurationMs)
    }

    private fun startNextSegment(cam: RtmpCamera2): Boolean {
        if (isDisposed || !isSessionActive) return false
        if (runCatching { cam.isRecording }.getOrDefault(false)) return true
        val file = File(replayDir, "seg_${System.currentTimeMillis()}_${segmentCounter++}.mp4")
        return runCatching {
            replayDir.mkdirs()
            cam.startRecord(file.absolutePath)
            currentSegmentFile = file
            currentSegmentStartMs = System.currentTimeMillis()
            true
        }.getOrDefault(false)
    }

    private fun finalizeCurrentSegmentAndAdd(cam: RtmpCamera2, afterClosed: () -> Unit) {
        val closing = currentSegmentFile
        currentSegmentFile = null
        val elapsedMs = if (currentSegmentStartMs > 0L) System.currentTimeMillis() - currentSegmentStartMs else 0L
        currentSegmentStartMs = 0L

        if (runCatching { cam.isRecording }.getOrDefault(false)) {
            runCatching { cam.stopRecord() }
        }

        // Dar margen mínimo para que el átomo moov del MP4 quede completamente escrito en disco
        mainHandler.postDelayed({
            if (closing != null && closing.exists() && closing.length() > 4096L && elapsedMs >= 600L) {
                var evicted: File? = null
                synchronized(segmentLock) {
                    completedSegments.add(closing)
                    if (!keepAllSegmentsForMatch && completedSegments.size > maxRingSegments) {
                        evicted = completedSegments.removeAt(0)
                    }
                }
                evicted?.let { runCatching { it.delete() } }
            } else {
                closing?.let { runCatching { it.delete() } }
            }
            afterClosed()
        }, 120L)
    }

    private fun rotateSegmentNow(onComplete: (() -> Unit)? = null) {
        val cam = rtmpCamera2 ?: return
        if (!isSessionActive || isDisposed || segmentRotationBusy) {
            onComplete?.invoke()
            return
        }
        // Si se está reproduciendo una repetición en vivo y no grabamos el partido completo, no gastamos I/O
        if (isReplayPlaying && !keepAllSegmentsForMatch) {
            onComplete?.invoke()
            return
        }
        segmentRotationBusy = true
        finalizeCurrentSegmentAndAdd(cam) {
            segmentRotationBusy = false
            if (isSessionActive && !isDisposed && (!isReplayPlaying || keepAllSegmentsForMatch)) {
                startNextSegment(cam)
            }
            onComplete?.invoke()
        }
    }

    fun startLiveOrRecord(
        fullRtmpUrl: String?,
        recordLocally: Boolean,
        outputFile: File?
    ): Boolean {
        val cam = rtmpCamera2 ?: return false
        return runCatching {
            val prepared = prepareBestBroadcastProfile(cam)
            if (!prepared) {
                onStatusChange(ConnectionStatus.ERROR, "No se pudo preparar cámara o audio")
                return@runCatching false
            }

            isSessionActive = true
            isReplayPlaying = false
            cancelSegmentRotation()

            if (replayBufferEnabled) {
                clearAllRingSegments()
                keepAllSegmentsForMatch = recordLocally && outputFile != null
                matchOutputFile = if (keepAllSegmentsForMatch) outputFile else null
                matchRecordingStartMs = if (keepAllSegmentsForMatch) System.currentTimeMillis() else 0L
                matchStartSegmentIndex = 0
                activeRecordingFile = matchOutputFile
                recordingStartMs = matchRecordingStartMs
                if (!startNextSegment(cam) && keepAllSegmentsForMatch) {
                    isSessionActive = false
                    onStatusChange(ConnectionStatus.ERROR, "No se pudo iniciar grabación MP4")
                    return@runCatching false
                }
                scheduleNextRotation()
            } else if (recordLocally && outputFile != null) {
                outputFile.parentFile?.mkdirs()
                activeRecordingFile = outputFile
                recordingStartMs = System.currentTimeMillis()
                val started = runCatching {
                    cam.startRecord(outputFile.absolutePath)
                    true
                }.getOrElse {
                    onStatusChange(ConnectionStatus.ERROR, "No se pudo iniciar grabación MP4")
                    false
                }
                if (!started) {
                    isSessionActive = false
                    activeRecordingFile = null
                    recordingStartMs = 0L
                    return@runCatching false
                }
            }

            if (!fullRtmpUrl.isNullOrBlank()) {
                currentRtmpEndpoint = fullRtmpUrl
                shouldStayLive = true
                reconnectAttempt = 0
                onStatusChange(ConnectionStatus.CONNECTING, getActiveResolutionLabel())
                cam.startStream(fullRtmpUrl)
            } else {
                onStatusChange(ConnectionStatus.IDLE, "Grabando ${getActiveResolutionLabel()}")
            }
            mainHandler.postDelayed({
                if (!isDisposed) {
                    syncDisplayRotation()
                    reapplyOverlay()
                }
            }, 300L)
            true
        }.getOrElse { err ->
            isSessionActive = false
            onStatusChange(ConnectionStatus.ERROR, "Error al iniciar: ${err.javaClass.simpleName}")
            false
        }
    }

    fun stopAll(): Pair<File?, Long> {
        isSessionActive = false
        shouldStayLive = false
        currentRtmpEndpoint = null
        cancelSegmentRotation()
        if (isReplayPlaying) {
            isReplayPlaying = false
            replayFinishedCallback = null
            activeVideoPauseUri = null
            releaseVideoPausePlayer()
        }
        replayStartPendingRunnable?.let { mainHandler.removeCallbacks(it) }
        replayStartPendingRunnable = null

        val cam = rtmpCamera2
        if (cam != null) {
            runCatching { if (cam.isStreaming) cam.stopStream() }
        }

        if (replayBufferEnabled) {
            val shouldExport = keepAllSegmentsForMatch && matchOutputFile != null
            val targetFile = matchOutputFile
            val duration = if (matchRecordingStartMs > 0L) System.currentTimeMillis() - matchRecordingStartMs else 0L
            val startIdx = matchStartSegmentIndex
            val closing = currentSegmentFile
            currentSegmentFile = null
            currentSegmentStartMs = 0L
            keepAllSegmentsForMatch = false
            matchOutputFile = null
            matchRecordingStartMs = 0L
            activeRecordingFile = null
            recordingStartMs = 0L

            if (cam != null) {
                runCatching { if (cam.isRecording) cam.stopRecord() }
            }

            val snapshot: List<File>
            synchronized(segmentLock) {
                val base = if (startIdx in 0..completedSegments.size) {
                    completedSegments.subList(startIdx, completedSegments.size).toList()
                } else {
                    completedSegments.toList()
                }
                snapshot = if (closing != null) base + closing else base
                completedSegments.clear()
            }

            if (shouldExport && targetFile != null) {
                Thread {
                    runCatching { Thread.sleep(200L) }
                    val valid = snapshot.filter { it.exists() && it.length() > 4096L }
                    targetFile.parentFile?.mkdirs()
                    val merged = if (valid.isNotEmpty()) mergeMp4Segments(valid, targetFile) else false
                    snapshot.forEach { runCatching { it.delete() } }
                    if (merged && targetFile.exists() && targetFile.length() > 0L) {
                        exportToDeviceGallery(targetFile)
                        mainHandler.post { onFullRecordingReady(targetFile, duration) }
                    } else {
                        runCatching { if (targetFile.exists()) targetFile.delete() }
                    }
                }.start()
            } else {
                Thread {
                    runCatching { Thread.sleep(150L) }
                    snapshot.forEach { runCatching { it.delete() } }
                }.start()
            }

            onStatusChange(ConnectionStatus.IDLE, null)
            return null to 0L
        }

        if (cam != null) {
            runCatching { if (cam.isRecording) cam.stopRecord() }
        }
        val file = activeRecordingFile
        val duration = if (recordingStartMs > 0L) System.currentTimeMillis() - recordingStartMs else 0L
        activeRecordingFile = null
        recordingStartMs = 0L
        if (file != null && file.exists() && file.length() > 0L) {
            Thread {
                runCatching { Thread.sleep(250L) }
                exportToDeviceGallery(file)
            }.start()
        }
        onStatusChange(ConnectionStatus.IDLE, null)
        return file to duration
    }

    fun isRecordingActive(): Boolean = runCatching { rtmpCamera2?.isRecording == true }.getOrDefault(false)

    fun startLocalRecording(outputFile: File): Boolean {
        val cam = rtmpCamera2 ?: return false
        if (replayBufferEnabled && isSessionActive) {
            keepAllSegmentsForMatch = true
            matchOutputFile = outputFile
            matchRecordingStartMs = System.currentTimeMillis()
            synchronized(segmentLock) {
                matchStartSegmentIndex = completedSegments.size
            }
            activeRecordingFile = outputFile
            recordingStartMs = matchRecordingStartMs
            return true
        }
        if (runCatching { cam.isRecording }.getOrDefault(false)) return true
        return runCatching {
            if (!cam.isStreaming) {
                if (!prepareBestBroadcastProfile(cam)) return@runCatching false
            }
            outputFile.parentFile?.mkdirs()
            activeRecordingFile = outputFile
            recordingStartMs = System.currentTimeMillis()
            cam.startRecord(outputFile.absolutePath)
            true
        }.getOrElse {
            activeRecordingFile = null
            recordingStartMs = 0L
            false
        }
    }

    fun stopLocalRecording(): Pair<File?, Long> {
        if (replayBufferEnabled && isSessionActive) {
            val targetFile = matchOutputFile
            val duration = if (matchRecordingStartMs > 0L) System.currentTimeMillis() - matchRecordingStartMs else 0L
            val startIdx = matchStartSegmentIndex
            keepAllSegmentsForMatch = false
            matchOutputFile = null
            matchRecordingStartMs = 0L
            activeRecordingFile = null
            recordingStartMs = 0L

            val cam = rtmpCamera2
            if (cam != null && targetFile != null) {
                cancelSegmentRotation()
                finalizeCurrentSegmentAndAdd(cam) {
                    val snapshot: List<File>
                    synchronized(segmentLock) {
                        snapshot = if (startIdx in 0..completedSegments.size) {
                            completedSegments.subList(startIdx, completedSegments.size).toList()
                        } else emptyList()
                        // Mantener solo los últimos 5 segmentos para seguir teniendo repeticiones instantáneas
                        while (completedSegments.size > maxRingSegments) {
                            val removed = completedSegments.removeAt(0)
                            if (removed !in snapshot) runCatching { removed.delete() }
                        }
                    }
                    if (isSessionActive && !isDisposed) {
                        startNextSegment(cam)
                        scheduleNextRotation()
                    }
                    Thread {
                        val valid = snapshot.filter { it.exists() && it.length() > 4096L }
                        targetFile.parentFile?.mkdirs()
                        val merged = if (valid.isNotEmpty()) mergeMp4Segments(valid, targetFile) else false
                        if (merged && targetFile.exists() && targetFile.length() > 0L) {
                            exportToDeviceGallery(targetFile)
                            mainHandler.post { onFullRecordingReady(targetFile, duration) }
                        }
                    }.start()
                }
            }
            return null to 0L
        }

        val cam = rtmpCamera2
        if (cam != null) {
            runCatching { if (cam.isRecording) cam.stopRecord() }
        }
        val file = activeRecordingFile
        val duration = if (recordingStartMs > 0L) System.currentTimeMillis() - recordingStartMs else 0L
        activeRecordingFile = null
        recordingStartMs = 0L
        if (file != null && file.exists() && file.length() > 0L) {
            Thread {
                runCatching { Thread.sleep(250L) }
                exportToDeviceGallery(file)
            }.start()
        }
        return file to duration
    }

    /**
     * Genera la repetición instantánea de los últimos `seconds` (5/10/15s) a partir de segmentos
     * MP4 CERRADOS del buffer DVR, la guarda en Highlights + Movies/MegCam y la REPRODUCE EN VIVO
     * automáticamente en la transmisión (sin error de MP4 abierto).
     */
    fun triggerInstantReplay(
        seconds: Int,
        destinationFile: File,
        onReplayStarted: () -> Unit,
        onReplayFinished: () -> Unit
    ): Boolean {
        val cam = rtmpCamera2
        if (cam == null || !isSessionActive) {
            onHighlightError("Tocá Comienzo para iniciar el vivo antes de pasar una repetición.")
            return false
        }
        if (isReplayPlaying) {
            stopLiveReplay()
        }

        val requestStartMs = System.currentTimeMillis()
        cancelSegmentRotation()
        segmentRotationBusy = true

        finalizeCurrentSegmentAndAdd(cam) {
            segmentRotationBusy = false

            // Tomar copia segura de los últimos segmentos necesarios (5s = 1, 10s = 2, 15s = 3)
            val neededCount = ((seconds + 4) / 5).coerceIn(1, 3)
            val selectedSegments: List<File>
            synchronized(segmentLock) {
                val available = completedSegments.filter { it.exists() && it.length() > 4096L }
                // Si el último segmento es muy corto, intentamos sumar 1 extra para no quedar cortos
                val takeCount = (neededCount + 1).coerceAtMost(available.size)
                selectedSegments = if (available.isNotEmpty()) {
                    val candidate = available.takeLast(takeCount)
                    if (candidate.size > neededCount) candidate.takeLast(neededCount) else candidate
                } else emptyList()
            }

            // Si estamos grabando el partido completo, seguimos grabando inmediatamente
            if (isSessionActive && !isDisposed && keepAllSegmentsForMatch) {
                startNextSegment(cam)
                scheduleNextRotation()
            }

            if (selectedSegments.isEmpty()) {
                if (isSessionActive && !isDisposed && !keepAllSegmentsForMatch) {
                    startNextSegment(cam)
                    scheduleNextRotation()
                }
                onHighlightError("Esperá al menos 2 segundos en vivo para tener video de repetición.")
                onReplayFinished()
                return@finalizeCurrentSegmentAndAdd
            }

            destinationFile.parentFile?.mkdirs()
            Thread {
                val mergedOk = runCatching {
                    mergeMp4Segments(selectedSegments, destinationFile)
                }.getOrDefault(false)

                if (mergedOk && destinationFile.exists() && destinationFile.length() > 8192L) {
                    exportToDeviceGallery(destinationFile)
                    val durMs = (selectedSegments.size * segmentDurationMs).coerceAtLeast(seconds * 1000L)
                    mainHandler.post {
                        onHighlightSaved(destinationFile, durMs)
                        // Dejar ver brevemente la placa "REPETICIÓN" (~650ms) antes de lanzar el video en vivo
                        val elapsed = System.currentTimeMillis() - requestStartMs
                        val waitMs = (650L - elapsed).coerceAtLeast(0L)
                        val startRunnable = Runnable {
                            replayStartPendingRunnable = null
                            if (!isDisposed && surfaceReady) {
                                onReplayStarted()
                                playReplayVideoInStream(destinationFile, onReplayFinished)
                            } else {
                                onReplayFinished()
                            }
                        }
                        replayStartPendingRunnable = startRunnable
                        mainHandler.postDelayed(startRunnable, waitMs)
                    }
                } else {
                    runCatching { if (destinationFile.exists()) destinationFile.delete() }
                    mainHandler.post {
                        if (isSessionActive && !isDisposed && !keepAllSegmentsForMatch) {
                            startNextSegment(cam)
                            scheduleNextRotation()
                        }
                        onHighlightError("Esperá un momento más en vivo y volvé a tocar REPETICIÓN.")
                        onReplayFinished()
                    }
                }
            }.start()
        }
        return true
    }

    /**
     * Compatibilidad con llamadas previas (delega en triggerInstantReplay sin cortar el flujo).
     */
    fun saveHighlightClip(seconds: Int, destinationFile: File): Boolean {
        return triggerInstantReplay(
            seconds = seconds,
            destinationFile = destinationFile,
            onReplayStarted = {},
            onReplayFinished = {}
        )
    }

    private fun exportToDeviceGallery(mp4File: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, mp4File.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/MegCam")
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return
            resolver.openOutputStream(uri)?.use { out ->
                mp4File.inputStream().use { inp -> inp.copyTo(out) }
            }
        }
    }

    /**
     * Une múltiples segmentos MP4 cerrados (mismo codec/resolución) sin recomprimir,
     * manteniendo timestamps estrictamente crecientes para evitar cualquier error de muxer/player.
     */
    private fun mergeMp4Segments(inputs: List<File>, output: File): Boolean {
        if (inputs.isEmpty()) return false
        if (inputs.size == 1) {
            return runCatching {
                inputs.first().copyTo(output, overwrite = true)
                output.exists() && output.length() > 4096L
            }.getOrDefault(false)
        }

        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var videoMuxTrack = -1
        var audioMuxTrack = -1
        var maxBufferSize = 512 * 1024
        var lastVideoPtsUs = -1L
        var lastAudioPtsUs = -1L
        var segmentBaseOffsetUs = 0L
        var totalSamples = 0

        try {
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            for (file in inputs) {
                if (!file.exists() || file.length() < 4096L) continue
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(file.absolutePath)
                    var srcVideoTrack = -1
                    var srcAudioTrack = -1
                    var videoFormat: MediaFormat? = null
                    var audioFormat: MediaFormat? = null

                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                        if (mime.startsWith("video/") && srcVideoTrack == -1) {
                            srcVideoTrack = i
                            videoFormat = fmt
                        } else if (mime.startsWith("audio/") && srcAudioTrack == -1) {
                            srcAudioTrack = i
                            audioFormat = fmt
                        }
                        if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                            maxBufferSize = maxOf(maxBufferSize, fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                        }
                    }

                    if (!muxerStarted) {
                        if (videoFormat == null) continue
                        videoMuxTrack = muxer.addTrack(videoFormat)
                        if (audioFormat != null) {
                            audioMuxTrack = runCatching { muxer.addTrack(audioFormat) }.getOrDefault(-1)
                        }
                        muxer.start()
                        muxerStarted = true
                    }

                    if (srcVideoTrack != -1) extractor.selectTrack(srcVideoTrack)
                    if (srcAudioTrack != -1 && audioMuxTrack != -1) extractor.selectTrack(srcAudioTrack)

                    val buffer = ByteBuffer.allocate(maxBufferSize)
                    val info = MediaCodec.BufferInfo()
                    var segFirstPtsUs = -1L
                    var segMaxPtsUs = 0L

                    while (true) {
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) break
                        val srcTrack = extractor.sampleTrackIndex
                        val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                        if (segFirstPtsUs == -1L) segFirstPtsUs = rawPts
                        val relPts = (rawPts - segFirstPtsUs).coerceAtLeast(0L)
                        var adjPts = segmentBaseOffsetUs + relPts

                        val dstTrack = when {
                            srcTrack == srcVideoTrack && videoMuxTrack != -1 -> {
                                if (adjPts <= lastVideoPtsUs) adjPts = lastVideoPtsUs + 1000L
                                lastVideoPtsUs = adjPts
                                videoMuxTrack
                            }
                            srcTrack == srcAudioTrack && audioMuxTrack != -1 -> {
                                if (adjPts <= lastAudioPtsUs) adjPts = lastAudioPtsUs + 1000L
                                lastAudioPtsUs = adjPts
                                audioMuxTrack
                            }
                            else -> -1
                        }

                        if (dstTrack != -1) {
                            info.offset = 0
                            info.size = sampleSize
                            info.presentationTimeUs = adjPts
                            info.flags = extractor.sampleFlags
                            muxer.writeSampleData(dstTrack, buffer, info)
                            totalSamples += 1
                            if (relPts > segMaxPtsUs) segMaxPtsUs = relPts
                        }
                        extractor.advance()
                    }
                    segmentBaseOffsetUs = maxOf(
                        segmentBaseOffsetUs + segMaxPtsUs + 33_333L,
                        maxOf(lastVideoPtsUs, lastAudioPtsUs) + 33_333L
                    )
                } finally {
                    runCatching { extractor.release() }
                }
            }

            return muxerStarted && totalSamples > 0
        } catch (_: Exception) {
            return false
        } finally {
            if (muxer != null) {
                if (muxerStarted) {
                    runCatching { muxer.stop() }
                }
                runCatching { muxer.release() }
            }
        }
    }

    private fun scheduleReconnect() {
        val url = currentRtmpEndpoint ?: return
        if (!shouldStayLive || isDisposed) return
        reconnectAttempt += 1
        val delayMs = (reconnectAttempt * 2500L).coerceAtMost(15000L)
        onStatusChange(ConnectionStatus.RECONNECTING, "Reintento $reconnectAttempt")
        mainHandler.postDelayed({
            if (shouldStayLive && !isDisposed && runCatching { rtmpCamera2?.isStreaming == false }.getOrDefault(false)) {
                runCatching { rtmpCamera2?.startStream(url) }
            }
        }, delayMs)
    }

    override fun onConnectionStarted(url: String) {
        mainHandler.post { onStatusChange(ConnectionStatus.CONNECTING, getActiveResolutionLabel()) }
    }

    override fun onConnectionSuccess() {
        reconnectAttempt = 0
        mainHandler.post {
            onStatusChange(ConnectionStatus.LIVE, "${getActiveResolutionLabel()} · ${activeBitrateKbps / 1000f} Mbps")
            syncDisplayRotation()
            reapplyOverlay()
        }
    }

    override fun onConnectionFailed(reason: String) {
        mainHandler.post {
            onStatusChange(ConnectionStatus.ERROR, "Error de conexión")
            scheduleReconnect()
        }
    }

    override fun onNewBitrate(bitrate: Long) {}

    override fun onDisconnect() {
        mainHandler.post {
            if (shouldStayLive) scheduleReconnect()
            else onStatusChange(ConnectionStatus.IDLE, null)
        }
    }

    override fun onAuthError() {
        shouldStayLive = false
        mainHandler.post { onStatusChange(ConnectionStatus.ERROR, "Clave RTMP rechazada") }
    }

    override fun onAuthSuccess() {}
}
