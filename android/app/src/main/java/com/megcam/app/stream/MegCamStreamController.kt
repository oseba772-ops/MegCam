package com.megcam.app.stream

import android.content.ContentValues
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.megcam.app.data.MatchConfig
import com.megcam.app.data.ScoreState
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.gl.render.filters.`object`.ImageObjectFilterRender
import com.pedro.encoder.input.video.CameraHelper
import com.pedro.encoder.utils.gl.TranslateTo
import com.pedro.library.rtmp.RtmpCamera2
import com.pedro.library.view.OpenGlView
import java.io.File
import java.nio.ByteBuffer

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
    private val onHighlightSaved: (File, Long) -> Unit
) : ConnectChecker {

    private var rtmpCamera2: RtmpCamera2? = null
    private var overlayFilter: ImageObjectFilterRender? = null
    private val overlayRenderer = ScoreboardOverlayRenderer(context)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var surfaceReady = false
    private var currentRtmpEndpoint: String? = null
    private var shouldStayLive = false
    private var reconnectAttempt = 0
    private var activeRecordingFile: File? = null
    private var recordingStartMs: Long = 0L
    private var lastOverlayArgs: Triple<MatchConfig, ScoreState, Int>? = null
    private var lastReplaySec: Int? = null
    private var manualRotationOffset: Int = 0
    private var currentZoomRange: Pair<Float, Float> = 1f to 4f

    fun attachPreview(openGlView: OpenGlView) {
        val camera = RtmpCamera2(openGlView, this)
        camera.streamClient.setReTries(8)
        rtmpCamera2 = camera
    }

    fun onSurfaceReady() {
        surfaceReady = true
        runCatching {
            rtmpCamera2?.startPreview(CameraHelper.Facing.BACK)
        }.onFailure {
            runCatching { rtmpCamera2?.startPreview() }
        }
    }

    fun onSurfaceDestroyed() {
        surfaceReady = false
        overlayFilter = null
        runCatching { rtmpCamera2?.stopPreview() }
    }

    fun switchCamera() {
        runCatching { rtmpCamera2?.switchCamera() }
    }

    fun getCurrentRotation(): Int {
        val base = runCatching { CameraHelper.getCameraOrientation(context) }.getOrDefault(0)
        return (base + manualRotationOffset) % 360
    }

    fun rotateCameraAngle(): Int {
        manualRotationOffset = (manualRotationOffset + 90) % 360
        val angle = getCurrentRotation()
        runCatching { rtmpCamera2?.glInterface?.setRotation(angle) }
        return angle
    }

    fun setZoom(zoomLevel: Float) {
        val cam = rtmpCamera2 ?: return
        runCatching {
            val range = cam.zoomRange
            if (range != null) {
                currentZoomRange = range.lower to range.upper
                val normalized = ((zoomLevel - 1f) / 3f).coerceIn(0f, 1f)
                val target = range.lower + normalized * (range.upper - range.lower)
                cam.setZoom(target.coerceIn(range.lower, range.upper))
            }
        }
    }

    fun setAudioMuted(muted: Boolean) {
        val cam = rtmpCamera2 ?: return
        if (muted) cam.disableAudio() else cam.enableAudio()
    }

    fun updateOverlay(
        config: MatchConfig,
        state: ScoreState,
        sponsorIndex: Int,
        replayBannerSeconds: Int? = null
    ) {
        lastOverlayArgs = Triple(config, state, sponsorIndex)
        lastReplaySec = replayBannerSeconds
        val cam = rtmpCamera2 ?: return
        if (!surfaceReady) return // Evita pantalla negra o crash antes de crear la superficie OpenGL
        val bmp = overlayRenderer.renderOverlayBitmap(config, state, sponsorIndex, replayBannerSeconds)
        runCatching {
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
    }

    private fun reapplyOverlay() {
        val args = lastOverlayArgs ?: return
        overlayFilter = null
        updateOverlay(args.first, args.second, args.third, lastReplaySec)
    }

    fun startLiveOrRecord(
        fullRtmpUrl: String?,
        recordLocally: Boolean,
        outputFile: File?
    ): Boolean {
        val cam = rtmpCamera2 ?: return false
        val rotation = getCurrentRotation()
        val audioOk = runCatching { cam.prepareAudio(128 * 1024, 44100, true) }.getOrDefault(false) || cam.prepareAudio()
        val prepared = audioOk && cam.prepareVideo(1280, 720, 30, 2800 * 1024, rotation)
        if (!prepared) {
            onStatusChange(ConnectionStatus.ERROR, "No se pudo preparar cámara o audio")
            return false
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
                return false
            }
        }

        if (!fullRtmpUrl.isNullOrBlank()) {
            currentRtmpEndpoint = fullRtmpUrl
            shouldStayLive = true
            reconnectAttempt = 0
            onStatusChange(ConnectionStatus.CONNECTING, null)
            cam.startStream(fullRtmpUrl)
        } else {
            onStatusChange(ConnectionStatus.IDLE, "Grabando localmente")
        }
        mainHandler.postDelayed({ reapplyOverlay() }, 250L)
        return true
    }

    fun stopAll(): Pair<File?, Long> {
        shouldStayLive = false
        currentRtmpEndpoint = null
        mainHandler.removeCallbacksAndMessages(null)
        val cam = rtmpCamera2
        if (cam != null) {
            if (cam.isStreaming) cam.stopStream()
            if (cam.isRecording) cam.stopRecord()
        }
        val file = activeRecordingFile
        val duration = if (recordingStartMs > 0L) System.currentTimeMillis() - recordingStartMs else 0L
        activeRecordingFile = null
        recordingStartMs = 0L
        onStatusChange(ConnectionStatus.IDLE, null)
        return file to duration
    }

    fun saveHighlightClip(seconds: Int, destinationFile: File): Boolean {
        val source = activeRecordingFile ?: return false
        if (!source.exists()) return false
        val durationMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(1000L)
        val startUs = ((durationMs - seconds * 1000L).coerceAtLeast(0L)) * 1000L
        destinationFile.parentFile?.mkdirs()

        Thread {
            val ok = runCatching {
                trimMp4Segment(source, destinationFile, startUs)
            }.getOrDefault(false)
            if (ok) {
                exportToDeviceGallery(destinationFile)
                mainHandler.post { onHighlightSaved(destinationFile, seconds * 1000L) }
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
        if (!shouldStayLive) return
        reconnectAttempt += 1
        val delayMs = (reconnectAttempt * 2500L).coerceAtMost(15000L)
        onStatusChange(ConnectionStatus.RECONNECTING, "Reintento $reconnectAttempt")
        mainHandler.postDelayed({
            if (shouldStayLive && rtmpCamera2?.isStreaming == false) {
                rtmpCamera2?.startStream(url)
            }
        }, delayMs)
    }

    override fun onConnectionStarted(url: String) {
        mainHandler.post { onStatusChange(ConnectionStatus.CONNECTING, null) }
    }

    override fun onConnectionSuccess() {
        reconnectAttempt = 0
        mainHandler.post {
            onStatusChange(ConnectionStatus.LIVE, null)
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
