package com.megcam.app.stream

import android.content.ContentValues
import android.content.Context
import android.graphics.SurfaceTexture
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
    private val onHighlightError: (String) -> Unit = {}
) : ConnectChecker {

    private var rtmpCamera2: RtmpCamera2? = null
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
    private var activeWidth: Int = 1280
    private var activeHeight: Int = 720
    private var currentZoomRange: Pair<Float, Float> = 1f to 4f

    fun getActiveResolutionLabel(): String = if (maxOf(activeWidth, activeHeight) >= 1920) "1080p HQ" else "720p HD"

    fun attachPreview(openGlView: OpenGlView) {
        if (rtmpCamera2 != null || isDisposed) return
        runCatching {
            val camera = RtmpCamera2(openGlView, this)
            camera.streamClient.setReTries(10)
            rtmpCamera2 = camera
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
        if (has1080p) return 1920 to 1080

        val has720p = list.any {
            (it.width == 1280 && it.height == 720) || (it.width == 720 && it.height == 1280)
        }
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
        // Pequeña espera para asegurar que el contexto EGL de OpenGlView terminó de inicializarse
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
        releaseVideoPausePlayer()
        mainHandler.removeCallbacksAndMessages(null)
        val cam = rtmpCamera2 ?: return
        runCatching {
            if (!cam.isStreaming && !cam.isRecording && cam.isOnPreview) {
                cam.stopPreview()
            }
        }
    }

    fun dispose() {
        isDisposed = true
        shouldStayLive = false
        currentRtmpEndpoint = null
        surfaceReady = false
        overlayFilter = null
        activeVideoPauseUri = null
        releaseVideoPausePlayer()
        mainHandler.removeCallbacksAndMessages(null)
        val cam = rtmpCamera2
        rtmpCamera2 = null
        if (cam != null) {
            runCatching { if (cam.isStreaming) cam.stopStream() }
            runCatching { if (cam.isRecording) cam.stopRecord() }
            runCatching { if (cam.isOnPreview) cam.stopPreview() }
        }
        activeRecordingFile = null
        recordingStartMs = 0L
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
     * Pasar 0° directamente a setRotation() gira la imagen 90° (vertical) en el preview y en YouTube.
     */
    private fun getGlRotation(): Int {
        val base = getBaseLandscapeRotation()
        val glBase = if (base == 0) 270 else (base - 90 + 360) % 360
        return (glBase + manualRotationOffset) % 360
    }

    fun getCurrentRotation(): Int {
        return ((manualRotationOffset % 360) + 360) % 360
    }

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
                currentZoomRange = range.lower to range.upper
                val normalized = ((lastZoomLevel - 1f) / 3f).coerceIn(0f, 1f)
                val target = range.lower + normalized * (range.upper - range.lower)
                cam.setZoom(target.coerceIn(range.lower, range.upper))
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

    private fun startMediaPlayerOnSurface(surfaceTexture: SurfaceTexture, videoUriString: String) {
        mainHandler.post {
            if (isDisposed || !surfaceReady || activeVideoPauseUri != videoUriString) return@post
            runCatching { pauseMediaPlayer?.release() }
            runCatching { pauseSurface?.release() }
            val surface = Surface(surfaceTexture)
            pauseSurface = surface
            runCatching {
                val mp = MediaPlayer().apply {
                    setSurface(surface)
                    isLooping = true
                    setVolume(0f, 0f)
                    setOnPreparedListener { player ->
                        if (!isDisposed && activeVideoPauseUri == videoUriString) {
                            player.isLooping = true
                            player.start()
                        }
                    }
                    setOnErrorListener { _, _, _ -> true }
                    if (videoUriString.startsWith("/")) {
                        setDataSource(videoUriString)
                    } else {
                        setDataSource(context, Uri.parse(videoUriString))
                    }
                    prepareAsync()
                }
                pauseMediaPlayer = mp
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
                startMediaPlayerOnSurface(surfaceTexture, videoUriString)
            }.also { sf ->
                sf.setScale(100f, 100f)
                sf.setPosition(TranslateTo.CENTER)
            }
            videoPauseFilter = filter
            cam.glInterface.setFilter(filter)
        }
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
        val cam = rtmpCamera2 ?: return
        if (!surfaceReady || isDisposed) return
        // Solo subir el filtro OpenGL cuando la vista previa o el stream ya están activos (evita crash EGL)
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
        // Audio estándar TV / YouTube Live: 48 kHz, 192 kbps estéreo AAC con respaldo automático
        val audioOk = runCatching { cam.prepareAudio(192 * 1024, 48000, true) }.getOrDefault(false) ||
            runCatching { cam.prepareAudio(128 * 1024, 44100, true) }.getOrDefault(false) ||
            runCatching { cam.prepareAudio() }.getOrDefault(false)
        if (!audioOk) return false

        // Forzar siempre 0° o 180° en prepareVideo para que el stream RTMP hacia YouTube sea 100% horizontal 16:9
        val encoderRotation = getBaseLandscapeRotation()

        // Máxima calidad TV / YouTube Live: 1080p @ 30fps hasta 8.5 Mbps (keyframe cada 2s)
        val profiles = buildList {
            if (maxOf(activeWidth, activeHeight) >= 1920) {
                add(Triple(1920, 1080, 8500 * 1024))
                add(Triple(1920, 1080, 7000 * 1024))
                add(Triple(1920, 1080, 5500 * 1024))
            }
            add(Triple(1280, 720, 4500 * 1024))
            add(Triple(1280, 720, 3500 * 1024))
        }

        for ((w, h, bitrate) in profiles) {
            val landscapeW = maxOf(w, h)
            val landscapeH = minOf(w, h)
            val ok = runCatching {
                cam.prepareVideo(landscapeW, landscapeH, 30, bitrate, 2, encoderRotation)
            }.getOrDefault(false)
            if (ok) {
                activeWidth = landscapeW
                activeHeight = landscapeH
                runCatching {
                    cam.glInterface.setEncoderSize(landscapeW, landscapeH)
                    cam.glInterface.setRotation(getGlRotation())
                }
                return true
            }
        }
        return false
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

            if (recordLocally && outputFile != null) {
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
            onStatusChange(ConnectionStatus.ERROR, "Error al iniciar: ${err.javaClass.simpleName}")
            false
        }
    }

    fun stopAll(): Pair<File?, Long> {
        shouldStayLive = false
        currentRtmpEndpoint = null
        mainHandler.removeCallbacksAndMessages(null)
        val cam = rtmpCamera2
        if (cam != null) {
            runCatching { if (cam.isStreaming) cam.stopStream() }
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

    fun saveHighlightClip(seconds: Int, destinationFile: File): Boolean {
        val source = activeRecordingFile ?: return false
        if (!source.exists() || source.length() < 1024L) return false
        val durationMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(1000L)
        val startUs = ((durationMs - seconds * 1000L).coerceAtLeast(0L)) * 1000L
        destinationFile.parentFile?.mkdirs()

        Thread {
            val result = runCatching {
                trimMp4Segment(source, destinationFile, startUs)
            }
            if (result.getOrDefault(false)) {
                exportToDeviceGallery(destinationFile)
                mainHandler.post { onHighlightSaved(destinationFile, seconds * 1000L) }
            } else {
                runCatching { if (destinationFile.exists()) destinationFile.delete() }
                mainHandler.post {
                    onHighlightError("Android no puede recortar un MP4 abierto en vivo. Al detener la grabación el video completo se guarda en Movies/MegCam.")
                }
            }
        }.start()
        return true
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

    private fun trimMp4Segment(input: File, output: File, startUs: Long): Boolean {
        val extractor = MediaExtractor()
        extractor.setDataSource(input.absolutePath)
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val trackMap = mutableMapOf<Int, Int>()
        var maxBufferSize = 256 * 1024

        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                extractor.selectTrack(i)
                trackMap[i] = muxer.addTrack(format)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxBufferSize = maxOf(maxBufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
            }
        }
        if (trackMap.isEmpty()) {
            extractor.release()
            muxer.release()
            return false
        }
        muxer.start()
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val buffer = ByteBuffer.allocate(maxBufferSize)
        val info = android.media.MediaCodec.BufferInfo()
        while (true) {
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) break
            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = extractor.sampleTime
            info.flags = extractor.sampleFlags
            val trackIndex = trackMap[extractor.sampleTrackIndex] ?: continue
            muxer.writeSampleData(trackIndex, buffer, info)
            extractor.advance()
        }
        muxer.stop()
        muxer.release()
        extractor.release()
        return true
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
            onStatusChange(ConnectionStatus.LIVE, getActiveResolutionLabel())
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
