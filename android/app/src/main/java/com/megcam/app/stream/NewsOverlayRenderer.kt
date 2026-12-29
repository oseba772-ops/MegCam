package com.megcam.app.stream

import android.app.ActivityManager
import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.megcam.app.R
import com.megcam.app.data.NewsConfig
import com.megcam.app.data.NewsLiveState
import com.megcam.app.data.NewsTheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Renderizador Full HD (1920x1080 con respaldo automático a 1280x720) para transmisiones
 * de Eventos y Noticias: zócalo inferior estilo TV, marquesina deslizante, placa de orador,
 * alerta ÚLTIMO MOMENTO, reloj en vivo, logo de canal, sponsors sin fondo oscuro y tandas limpias.
 */
class NewsOverlayRenderer(private val context: Context) {
    private val logicalW = 1280f
    private val logicalH = 720f
    private var outputWidth = 1920
    private var outputHeight = 1080
    private val bitmapCache = mutableMapOf<String, Bitmap>()
    private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val appLogoBitmap: Bitmap? by lazy {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        runCatching { BitmapFactory.decodeResource(context.resources, R.drawable.megcam_logo, opts) }.getOrNull()
    }

    private fun allocateSafeBitmap(): Bitmap {
        val am = context.getSystemService(ActivityManager::class.java)
        if (am?.isLowRamDevice == true) {
            outputWidth = 1280
            outputHeight = 720
        }
        return try {
            Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            outputWidth = 1280
            outputHeight = 720
            Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
        }
    }

    fun renderOverlayBitmap(
        config: NewsConfig,
        state: NewsLiveState,
        sponsorIndex: Int,
        tickerOffsetPx: Float
    ): Bitmap {
        val bitmap = allocateSafeBitmap()
        val canvas = Canvas(bitmap)
        canvas.save()
        canvas.scale(outputWidth.toFloat() / logicalW, outputHeight.toFloat() / logicalH)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

        // Tanda publicitaria / pausa: tapa TODA la pantalla limpia
        state.activePauseScreenId?.let { activeId ->
            val pause = config.pauseScreens.firstOrNull { it.id == activeId }
            canvas.drawColor(Color.BLACK)
            val mediaBmp = pause?.imageUri?.let { uriStr ->
                loadMediaBitmap(uriStr, pause.isVideo, maxDim = 1920)
            }
            if (mediaBmp != null) {
                drawSmoothCover(canvas, mediaBmp, 0f, 0f, logicalW, logicalH, paint)
            } else {
                appLogoBitmap?.let { logo ->
                    val size = 148f
                    val left = (logicalW - size) / 2f
                    drawSmoothContained(canvas, logo, RectF(left, logicalH * 0.18f, left + size, logicalH * 0.18f + size), paint)
                }
                paint.color = Color.parseColor("#FFD738")
                paint.textAlign = Paint.Align.CENTER
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                paint.textSize = 68f
                canvas.drawText(pause?.title ?: "TANDA PUBLICITARIA", logicalW / 2f, logicalH * 0.56f, paint)
                paint.color = Color.WHITE
                paint.typeface = Typeface.DEFAULT
                paint.textSize = 26f
                canvas.drawText(pause?.subtitle ?: "Volvemos en instantes", logicalW / 2f, logicalH * 0.64f, paint)
            }
            canvas.restore()
            return bitmap
        }

        val primaryColor = if (state.breakingActive) {
            Color.parseColor("#DB3D36")
        } else {
            safeColor(config.theme.primaryHex, "#DB3D36")
        }
        val accentColor = if (state.breakingActive) {
            Color.parseColor("#FFD738")
        } else {
            safeColor(config.theme.accentHex, "#FFD738")
        }

        // Logo flotante del canal (esquina superior izquierda) + ubicación opcional
        drawChannelCorner(canvas, config, primaryColor, paint)

        // Bug superior derecho: EN VIVO + hora digital
        drawLiveClockBug(canvas, paint)

        // Alerta ÚLTIMO MOMENTO en la parte superior central
        if (state.breakingActive) {
            drawBreakingBanner(canvas, paint)
        }

        // Placa de orador / entrevistado (lado izquierdo sobre el zócalo)
        val tickerHeight = if (state.showTicker && state.tickerText.isNotBlank()) 38f else 0f
        val lowerThirdHeight = if (state.showLowerThird && state.headline.isNotBlank()) 86f else 0f
        val baseBottom = logicalH - 14f - tickerHeight

        if (state.showSpeakerCard && state.speakerName.isNotBlank()) {
            val speakerBottom = baseBottom - (if (lowerThirdHeight > 0f) lowerThirdHeight + 12f else 0f)
            drawSpeakerCard(canvas, state.speakerName, state.speakerRole, primaryColor, accentColor, speakerBottom, paint)
        }

        // Patrocinador abajo a la izquierda SIN fondo oscuro
        drawSponsorCorner(canvas, config, sponsorIndex, baseBottom - (if (lowerThirdHeight > 0f) lowerThirdHeight + 10f else 0f), state.showSpeakerCard && state.speakerName.isNotBlank(), paint)

        // Zócalo inferior estilo TV (Noticiero / Corporativo / Urgente / Entrevista)
        if (lowerThirdHeight > 0f) {
            drawLowerThird(canvas, config, state, primaryColor, accentColor, baseBottom, lowerThirdHeight, paint)
        }

        // Marquesina / Ticker continuo en la base
        if (tickerHeight > 0f) {
            drawTicker(canvas, config.theme, state, primaryColor, accentColor, tickerOffsetPx, logicalH - tickerHeight, tickerHeight, paint)
        }

        canvas.restore()
        return bitmap
    }

    private fun drawChannelCorner(canvas: Canvas, config: NewsConfig, primaryColor: Int, paint: Paint) {
        val customLogo = config.channelLogoUri?.let { loadMediaBitmap(it, false, maxDim = 512) }
        val logo = customLogo ?: appLogoBitmap
        var leftX = 28f
        if (logo != null) {
            drawSmoothContained(canvas, logo, RectF(leftX, 22f, leftX + 68f, 90f), paint)
            leftX += 78f
        }
        val channelLabel = config.channelName.trim().ifBlank { "MEG NOTICIAS" }.uppercase()
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 18f
        paint.textAlign = Paint.Align.LEFT
        val pillW = paint.measureText(channelLabel) + 26f
        paint.color = Color.argb(215, 0, 0, 0)
        canvas.drawRoundRect(RectF(leftX, 30f, leftX + pillW, 60f), 6f, 6f, paint)
        paint.color = primaryColor
        canvas.drawRect(leftX, 30f, leftX + 5f, 60f, paint)
        paint.color = Color.WHITE
        canvas.drawText(channelLabel, leftX + 14f, 51f, paint)

        if (config.locationTag.isNotBlank()) {
            val loc = config.locationTag.trim().uppercase()
            paint.textSize = 13f
            val locW = paint.measureText(loc) + 20f
            paint.color = Color.argb(195, 16, 18, 22)
            canvas.drawRoundRect(RectF(leftX, 64f, leftX + locW, 86f), 4f, 4f, paint)
            paint.color = Color.parseColor("#FFD738")
            canvas.drawText(loc, leftX + 10f, 79f, paint)
        }
    }

    private fun drawLiveClockBug(canvas: Canvas, paint: Paint) {
        val w = 186f
        val h = 38f
        val x = logicalW - w - 28f
        val y = 26f

        paint.color = Color.parseColor("#DB3D36")
        canvas.drawRoundRect(RectF(x, y, x + 98f, y + h), 6f, 6f, paint)
        paint.color = Color.WHITE
        canvas.drawCircle(x + 17f, y + h / 2f, 5f, paint)
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 15f
        canvas.drawText("EN VIVO", x + 28f, y + 25f, paint)

        paint.color = Color.argb(235, 10, 12, 16)
        canvas.drawRoundRect(RectF(x + 92f, y, x + w, y + h), 6f, 6f, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 19f
        canvas.drawText(clockFormat.format(Date()), x + 139f, y + 26f, paint)
    }

    private fun drawBreakingBanner(canvas: Canvas, paint: Paint) {
        val w = 360f
        val h = 42f
        val x = (logicalW - w) / 2f
        val y = 26f
        paint.color = Color.parseColor("#DB3D36")
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), 8f, 8f, paint)
        paint.color = Color.parseColor("#FFD738")
        canvas.drawRect(x, y + h - 5f, x + w, y + h, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 21f
        canvas.drawText("ÚLTIMO MOMENTO", x + w / 2f, y + 28f, paint)
    }

    private fun drawSpeakerCard(
        canvas: Canvas,
        name: String,
        role: String,
        primaryColor: Int,
        accentColor: Int,
        bottomY: Float,
        paint: Paint
    ) {
        val hasRole = role.isNotBlank()
        val h = if (hasRole) 64f else 42f
        val y = bottomY - h
        val x = 28f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 24f
        val nameW = paint.measureText(name.trim().uppercase())
        paint.textSize = 15f
        val roleW = if (hasRole) paint.measureText(role.trim()) else 0f
        val w = (maxOf(nameW, roleW) + 52f).coerceIn(240f, 520f)

        paint.color = Color.argb(238, 12, 14, 18)
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), 6f, 6f, paint)
        paint.color = accentColor
        canvas.drawRect(x, y, x + 7f, y + h, paint)
        paint.color = primaryColor
        canvas.drawRect(x, y + h - 3f, x + w, y + h, paint)

        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = fitTextSize(paint, name.trim().uppercase(), w - 32f, 23f, 15f)
        canvas.drawText(name.trim().uppercase(), x + 20f, y + (if (hasRole) 30f else 28f), paint)
        if (hasRole) {
            paint.color = accentColor
            paint.typeface = Typeface.DEFAULT
            paint.textSize = fitTextSize(paint, role.trim(), w - 32f, 15f, 12f)
            canvas.drawText(role.trim(), x + 20f, y + 51f, paint)
        }
    }

    private fun drawLowerThird(
        canvas: Canvas,
        config: NewsConfig,
        state: NewsLiveState,
        primaryColor: Int,
        accentColor: Int,
        bottomY: Float,
        h: Float,
        paint: Paint
    ) {
        val x = 28f
        val y = bottomY - h
        val w = logicalW - 56f
        val badgeW = 148f

        // Caja principal del zócalo
        paint.color = Color.argb(242, 10, 12, 16)
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), 6f, 6f, paint)

        // Etiqueta izquierda del tema
        paint.color = primaryColor
        canvas.drawRoundRect(RectF(x, y, x + badgeW, y + h), 6f, 6f, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val badgeText = if (state.breakingActive) "URGENTE" else config.theme.badgeLabel
        paint.textSize = fitTextSize(paint, badgeText, badgeW - 16f, 21f, 14f)
        canvas.drawText(badgeText, x + badgeW / 2f, y + h / 2f + 7f, paint)

        // Línea de acento inferior
        paint.color = accentColor
        canvas.drawRect(x + badgeW, y + h - 5f, x + w, y + h, paint)

        // Titular principal
        val textX = x + badgeW + 22f
        val maxTextW = w - badgeW - 40f
        val headline = state.headline.trim().uppercase()
        val hasSub = state.subheadline.isNotBlank()

        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = fitTextSize(paint, headline, maxTextW, 34f, 18f)
        canvas.drawText(headline, textX, y + (if (hasSub) 42f else 53f), paint)

        if (hasSub) {
            paint.color = Color.parseColor("#E5E7EB")
            paint.typeface = Typeface.DEFAULT
            paint.textSize = fitTextSize(paint, state.subheadline.trim(), maxTextW, 19f, 13f)
            canvas.drawText(state.subheadline.trim(), textX, y + 69f, paint)
        }
    }

    private fun drawTicker(
        canvas: Canvas,
        theme: NewsTheme,
        state: NewsLiveState,
        primaryColor: Int,
        accentColor: Int,
        offsetPx: Float,
        y: Float,
        h: Float,
        paint: Paint
    ) {
        paint.color = Color.argb(248, 0, 0, 0)
        canvas.drawRect(0f, y, logicalW, y + h, paint)
        paint.color = accentColor
        canvas.drawRect(0f, y, logicalW, y + 2f, paint)

        val badgeW = 148f
        val scrollAreaX = badgeW + 8f
        val scrollText = "${state.tickerText.trim().uppercase()}   •   "
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 18f
        paint.textAlign = Paint.Align.LEFT
        val singleW = paint.measureText(scrollText).coerceAtLeast(240f)
        val wrapped = ((offsetPx % singleW) + singleW) % singleW

        canvas.save()
        canvas.clipRect(scrollAreaX, y, logicalW, y + h)
        paint.color = Color.WHITE
        var drawX = scrollAreaX - wrapped
        while (drawX < logicalW) {
            canvas.drawText(scrollText, drawX, y + 26f, paint)
            drawX += singleW
        }
        canvas.restore()

        // Etiqueta fija izquierda del ticker
        paint.color = if (state.breakingActive) Color.parseColor("#DB3D36") else primaryColor
        canvas.drawRect(0f, y, badgeW, y + h, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 15f
        val lbl = if (state.breakingActive) "AHORA" else theme.badgeLabel
        canvas.drawText(lbl, badgeW / 2f, y + 25f, paint)
    }

    // Patrocinador abajo a la izquierda SIN fondo oscuro
    private fun drawSponsorCorner(
        canvas: Canvas,
        config: NewsConfig,
        index: Int,
        bottomY: Float,
        speakerVisible: Boolean,
        paint: Paint
    ) {
        if (config.sponsorUris.isEmpty()) return
        val uri = config.sponsorUris[index % config.sponsorUris.size]
        val logo = loadMediaBitmap(uri, false, maxDim = 512) ?: return
        val x = if (speakerVisible) logicalW - 210f else 28f
        val dst = RectF(x, bottomY - 92f, x + 182f, bottomY)
        drawSmoothContained(canvas, logo, dst, paint)
    }

    private fun drawSmoothContained(canvas: Canvas, src: Bitmap, dst: RectF, paint: Paint) {
        val ratio = minOf(dst.width() / src.width.toFloat(), dst.height() / src.height.toFloat())
        val dw = src.width * ratio
        val dh = src.height * ratio
        val left = dst.left + (dst.width() - dw) / 2f
        val top = dst.top + (dst.height() - dh) / 2f
        canvas.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), paint)
    }

    private fun drawSmoothCover(canvas: Canvas, src: Bitmap, x: Float, y: Float, w: Float, h: Float, paint: Paint) {
        val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
        val dw = src.width * scale
        val dh = src.height * scale
        val left = x + (w - dw) / 2f
        val top = y + (h - dh) / 2f
        canvas.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), paint)
    }

    private fun fitTextSize(paint: Paint, text: String, maxWidth: Float, start: Float, minSize: Float): Float {
        var size = start
        while (size > minSize) {
            paint.textSize = size
            if (paint.measureText(text) <= maxWidth) return size
            size -= 1f
        }
        return minSize
    }

    private fun calculateInSampleSize(srcW: Int, srcH: Int, maxDim: Int): Int {
        var sample = 1
        val largest = maxOf(srcW, srcH)
        while (largest / sample > maxDim) {
            sample *= 2
        }
        return sample
    }

    private fun loadMediaBitmap(uriString: String, isVideo: Boolean, maxDim: Int): Bitmap? {
        val cacheKey = "${uriString}@$maxDim"
        bitmapCache[cacheKey]?.let { if (!it.isRecycled) return it }
        val decoded = if (isVideo) {
            runCatching {
                val retriever = MediaMetadataRetriever()
                if (uriString.startsWith("/")) {
                    if (!File(uriString).exists()) return null
                    retriever.setDataSource(uriString)
                } else {
                    retriever.setDataSource(context, Uri.parse(uriString))
                }
                val frame = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                retriever.release()
                frame
            }.getOrNull()
        } else {
            runCatching {
                when {
                    uriString.startsWith("/") -> {
                        if (!File(uriString).exists()) return null
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(uriString, bounds)
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                        val opts = BitmapFactory.Options().apply {
                            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
                            inScaled = false
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                        BitmapFactory.decodeFile(uriString, opts)
                    }
                    uriString.startsWith("file://") -> {
                        val path = File(Uri.parse(uriString).path ?: "").absolutePath
                        if (!File(path).exists()) return null
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(path, bounds)
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                        val opts = BitmapFactory.Options().apply {
                            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
                            inScaled = false
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                        BitmapFactory.decodeFile(path, opts)
                    }
                    else -> {
                        val uri = Uri.parse(uriString)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                        val opts = BitmapFactory.Options().apply {
                            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
                            inScaled = false
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    }
                }
            }.getOrNull()
        }
        if (decoded != null) {
            bitmapCache[cacheKey] = decoded
        }
        return decoded
    }

    private fun safeColor(hex: String, fallback: String): Int =
        runCatching { Color.parseColor(hex) }.getOrElse { Color.parseColor(fallback) }
}
