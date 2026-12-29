package com.megcam.app.stream

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.megcam.app.R
import com.megcam.app.data.*
import java.io.File

class ScoreboardOverlayRenderer(private val context: Context) {
    private val width = 1280
    private val height = 720
    private var outputWidth = 1920
    private var outputHeight = 1080
    private val bitmapCache = mutableMapOf<String, Bitmap>()
    private val appLogoBitmap: Bitmap? by lazy {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        runCatching { BitmapFactory.decodeResource(context.resources, R.drawable.megcam_logo, opts) }.getOrNull()
    }

    private fun allocateSafeOverlayBitmap(): Bitmap {
        val am = context.getSystemService(android.app.ActivityManager::class.java)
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
        config: MatchConfig,
        state: ScoreState,
        sponsorIndex: Int,
        replayBannerSeconds: Int? = null
    ): Bitmap {
        val bitmap = allocateSafeOverlayBitmap()
        val canvas = Canvas(bitmap)
        canvas.save()
        canvas.scale(outputWidth.toFloat() / width.toFloat(), outputHeight.toFloat() / height.toFloat())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

        // Transición animada "REPETICIÓN" incrustada en el video transmitido y grabado
        if (replayBannerSeconds != null) {
            drawReplayBanner(canvas, replayBannerSeconds, paint)
            canvas.restore()
            return bitmap
        }

        // Publicidad / Tanda: TAPA TODA la pantalla limpia (sin marcador, sin sponsor ni textos encima si hay imagen/video)
        state.activePauseScreenId?.let { activeId ->
            val pause = config.pauseScreens.firstOrNull { it.id == activeId }
            canvas.drawColor(Color.BLACK)
            val mediaBmp = pause?.imageUri?.let { uriStr ->
                loadMediaBitmap(uriStr, pause.isVideo, maxDim = 1920)
            }
            if (mediaBmp != null) {
                drawSmoothCover(canvas, mediaBmp, 0f, 0f, width.toFloat(), height.toFloat(), paint)
            } else {
                appLogoBitmap?.let { logo ->
                    val size = 156f
                    val leftLogo = (width - size) / 2f
                    val topLogo = height * 0.2f
                    drawSmoothContained(canvas, logo, RectF(leftLogo, topLogo, leftLogo + size, topLogo + size), paint)
                }
                paint.color = Color.parseColor("#FFD738")
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = 72f
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                canvas.drawText(pause?.title ?: "TANDA PUBLICITARIA", width / 2f, height * 0.56f, paint)

                paint.color = Color.WHITE
                paint.textSize = 28f
                paint.typeface = Typeface.DEFAULT
                canvas.drawText(pause?.subtitle ?: "Volvemos en instantes", width / 2f, height * 0.64f, paint)
            }
            canvas.restore()
            return bitmap
        }

        if (config.scoreboardStyle == ScoreboardStyle.TV_AUTO) {
            when (config.sport) {
                SportType.TENIS, SportType.PADEL, SportType.VOLEY, SportType.VOLEY_PLAYA,
                SportType.BADMINTON, SportType.SQUASH, SportType.BILLAR ->
                    drawRacketOrSetTvBar(canvas, config, state, paint)
                SportType.BASQUET ->
                    drawBasketballTvBar(canvas, config, state, paint)
                else ->
                    drawFootballTvBar(canvas, config, state, paint)
            }
        } else {
            drawFootballTvBar(canvas, config, state, paint)
        }

        drawSponsorCorner(canvas, config, sponsorIndex, paint)

        if (config.bannerTextEnabled && config.bannerText.isNotBlank()) {
            drawInfoTextBanner(canvas, config.bannerText.trim(), config.sponsorUris.isNotEmpty(), paint)
        }

        canvas.restore()
        return bitmap
    }

    private fun drawInfoTextBanner(canvas: Canvas, text: String, hasSponsor: Boolean, paint: Paint) {
        val h = 46f
        val x = if (hasSponsor) 246f else 28f
        val y = height - h - 22f
        val w = width - x - 28f

        paint.color = Color.argb(230, 0, 0, 0)
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), 8f, 8f, paint)
        paint.color = Color.parseColor("#FFD738")
        canvas.drawRect(x, y + 6f, x + 6f, y + h - 6f, paint)

        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = fitTextSize(paint, text.uppercase(), w - 36f, 24f, 14f)
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(text.uppercase(), x + 18f, y + h / 2f + 8f, paint)
    }

    private fun drawReplayBanner(canvas: Canvas, seconds: Int, paint: Paint) {
        canvas.drawColor(Color.argb(235, 5, 6, 8))
        paint.color = Color.parseColor("#FFD738")
        canvas.drawRect(0f, height * 0.30f, width.toFloat(), height * 0.30f + 8f, paint)
        paint.color = Color.parseColor("#58A6D8")
        canvas.drawRect(0f, height * 0.70f - 8f, width.toFloat(), height * 0.70f, paint)

        appLogoBitmap?.let { logo ->
            val size = 140f
            drawSmoothContained(
                canvas,
                logo,
                RectF(width * 0.21f, height * 0.5f - size / 2f, width * 0.21f + size, height * 0.5f + size / 2f),
                paint
            )
        }

        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 98f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("REPETICIÓN", width * 0.57f, height * 0.50f, paint)

        paint.color = Color.parseColor("#FFD738")
        paint.textSize = 34f
        canvas.drawText("ÚLTIMOS $seconds SEGUNDOS", width * 0.57f, height * 0.60f, paint)
    }

    // Estilo TV europeo en alta nitidez para fútbol (escudos grandes + nombres legibles + minutos extra destacados)
    private fun drawFootballTvBar(canvas: Canvas, config: MatchConfig, state: ScoreState, paint: Paint) {
        val x = 28f
        val y = 24f
        val h = 68f
        val halfW = 56f
        val showAdded = state.addedTimeMinutes > 0 &&
            (config.sport == SportType.FUTBOL || config.sport == SportType.FUTSAL || config.sport == SportType.HANDBALL || config.sport == SportType.RUGBY)
        val clockW = if (showAdded) 164f else 110f
        val crestSize = 48f
        val teamW = 194f
        val scoreW = 116f
        val totalW = halfW + clockW + teamW + scoreW + teamW

        paint.color = Color.argb(245, 10, 12, 16)
        canvas.drawRoundRect(RectF(x, y, x + totalW, y + h), 10f, 10f, paint)

        // Período
        paint.color = Color.parseColor("#FFD738")
        canvas.drawRect(x, y, x + halfW, y + h, paint)
        paint.color = Color.BLACK
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 26f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val pText = if (config.sport == SportType.HOCKEY) "Q${state.period}" else "${state.period}T"
        canvas.drawText(pText, x + halfW / 2f, y + h / 2f + 9f, paint)

        // Reloj (+ minutos extra)
        val clkX = x + halfW
        paint.color = Color.parseColor("#171A21")
        canvas.drawRect(clkX, y, clkX + clockW, y + h, paint)
        paint.color = Color.WHITE
        paint.textSize = 25f
        canvas.drawText(SportsRules.formatTimer(state.timerSeconds), clkX + (if (showAdded) 54f else clockW / 2f), y + h / 2f + 9f, paint)
        if (showAdded) {
            paint.color = Color.parseColor("#6AAC6F")
            canvas.drawRoundRect(RectF(clkX + 104f, y + 14f, clkX + 156f, y + h - 14f), 6f, 6f, paint)
            paint.color = Color.BLACK
            paint.textSize = 21f
            canvas.drawText("+${state.addedTimeMinutes}'", clkX + 130f, y + h / 2f + 7f, paint)
        }

        // Local
        val homeX = clkX + clockW
        paint.color = safeColor(config.home.colorHex, "#58A6D8")
        canvas.drawRect(homeX, y + h - 7f, homeX + teamW, y + h, paint)
        val homeCrest = config.home.crestUri?.let { loadMediaBitmap(it, false, maxDim = 512) }
        if (homeCrest != null) {
            paint.color = Color.argb(30, 255, 255, 255)
            canvas.drawRoundRect(RectF(homeX + 10f, y + 8f, homeX + 10f + crestSize, y + 8f + crestSize - 4f), 8f, 8f, paint)
            drawSmoothContained(canvas, homeCrest, RectF(homeX + 13f, y + 11f, homeX + 7f + crestSize, y + 5f + crestSize - 4f), paint)
        }
        val homeLabel = config.home.shortName.ifBlank { config.home.name.take(4) }.take(8).uppercase()
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.RIGHT
        paint.textSize = fitTextSize(paint, homeLabel, teamW - (if (homeCrest != null) crestSize + 28f else 24f), 30f, 18f)
        canvas.drawText(homeLabel, homeX + teamW - 14f, y + h / 2f + 9f, paint)

        // Bloque central de goles de alto contraste
        val scX = homeX + teamW
        paint.color = Color.WHITE
        canvas.drawRect(scX, y, scX + scoreW, y + h, paint)
        paint.color = Color.BLACK
        paint.textAlign = Paint.Align.CENTER
        val scoreTxt = "${SportsRules.formatScore(config.sport, state, true)}-${SportsRules.formatScore(config.sport, state, false)}"
        paint.textSize = fitTextSize(paint, scoreTxt, scoreW - 14f, 36f, 22f)
        canvas.drawText(scoreTxt, scX + scoreW / 2f, y + h / 2f + 12f, paint)

        // Visitante
        val awayX = scX + scoreW
        paint.color = safeColor(config.away.colorHex, "#DB3D36")
        canvas.drawRect(awayX, y + h - 7f, awayX + teamW, y + h, paint)
        val awayCrest = config.away.crestUri?.let { loadMediaBitmap(it, false, maxDim = 512) }
        val awayLabel = config.away.shortName.ifBlank { config.away.name.take(4) }.take(8).uppercase()
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = fitTextSize(paint, awayLabel, teamW - (if (awayCrest != null) crestSize + 28f else 24f), 30f, 18f)
        canvas.drawText(awayLabel, awayX + 14f, y + h / 2f + 9f, paint)
        if (awayCrest != null) {
            paint.color = Color.argb(30, 255, 255, 255)
            canvas.drawRoundRect(RectF(awayX + teamW - crestSize - 10f, y + 8f, awayX + teamW - 10f, y + 8f + crestSize - 4f), 8f, 8f, paint)
            drawSmoothContained(canvas, awayCrest, RectF(awayX + teamW - crestSize - 7f, y + 11f, awayX + teamW - 13f, y + 5f + crestSize - 4f), paint)
        }
    }

    private fun drawBasketballTvBar(canvas: Canvas, config: MatchConfig, state: ScoreState, paint: Paint) {
        val x = 28f
        val y = 24f
        val w = 640f
        val h = 70f
        paint.color = Color.argb(245, 10, 12, 16)
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), 10f, 10f, paint)

        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.color = safeColor(config.home.colorHex, "#58A6D8")
        canvas.drawRect(x + 8f, y + 8f, x + 15f, y + h - 8f, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 27f
        canvas.drawText(config.home.shortName.take(6).uppercase(), x + 26f, y + 32f, paint)
        paint.color = Color.parseColor("#FFD738")
        paint.textAlign = Paint.Align.RIGHT
        paint.textSize = 35f
        canvas.drawText(state.homeScore.toString(), x + 215f, y + 47f, paint)

        paint.color = Color.parseColor("#171A21")
        canvas.drawRect(x + 230f, y + 4f, x + 410f, y + h - 4f, paint)
        paint.color = Color.parseColor("#58A6D8")
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 18f
        canvas.drawText("Q${state.period}", x + 280f, y + 24f, paint)
        paint.color = Color.WHITE
        paint.textSize = 22f
        canvas.drawText(SportsRules.formatTimer(state.timerSeconds), x + 280f, y + 50f, paint)

        paint.color = if (state.shotClockSeconds <= 5) Color.parseColor("#DB3D36") else Color.parseColor("#FFD738")
        canvas.drawRoundRect(RectF(x + 344f, y + 10f, x + 398f, y + h - 10f), 6f, 6f, paint)
        paint.color = if (state.shotClockSeconds <= 5) Color.WHITE else Color.BLACK
        paint.textSize = 24f
        canvas.drawText("%02d".format(state.shotClockSeconds), x + 371f, y + 44f, paint)

        paint.color = Color.parseColor("#FFD738")
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 35f
        canvas.drawText(state.awayScore.toString(), x + 425f, y + 47f, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.RIGHT
        paint.textSize = 27f
        canvas.drawText(config.away.shortName.take(6).uppercase(), x + w - 26f, y + 32f, paint)
        paint.color = safeColor(config.away.colorHex, "#DB3D36")
        canvas.drawRect(x + w - 15f, y + 8f, x + w - 8f, y + h - 8f, paint)
    }

    private fun drawRacketOrSetTvBar(canvas: Canvas, config: MatchConfig, state: ScoreState, paint: Paint) {
        val x = 28f
        val y = 24f
        val rowH = 42f
        val headerH = 24f
        val nameW = 240f
        val colW = 60f
        val hasGames = config.sport == SportType.TENIS || config.sport == SportType.PADEL
        val w = nameW + colW * (if (hasGames) 3 else 2)
        val h = headerH + rowH * 2

        paint.color = Color.argb(245, 10, 12, 16)
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), 10f, 10f, paint)

        paint.textSize = 13f
        paint.color = Color.LTGRAY
        paint.textAlign = Paint.Align.LEFT
        canvas.drawText("${config.sport.displayName.uppercase()} · SET ${state.period}", x + 14f, y + 17f, paint)

        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val rows = listOf(
            Triple(config.home.name.take(14).uppercase(), config.home.colorHex, Triple(state.homeSets, state.homeGames, SportsRules.formatScore(config.sport, state, true))),
            Triple(config.away.name.take(14).uppercase(), config.away.colorHex, Triple(state.awaySets, state.awayGames, SportsRules.formatScore(config.sport, state, false)))
        )

        rows.forEachIndexed { idx, (label, colorHex, nums) ->
            val ry = y + headerH + idx * rowH
            paint.color = safeColor(colorHex, if (idx == 0) "#58A6D8" else "#DB3D36")
            canvas.drawRect(x, ry, x + 6f, ry + rowH, paint)
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.LEFT
            paint.textSize = 22f
            canvas.drawText(label, x + 16f, ry + 29f, paint)

            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(nums.first.toString(), x + nameW + colW * 0.5f, ry + 29f, paint)
            if (hasGames) {
                paint.color = Color.parseColor("#58A6D8")
                canvas.drawText(nums.second.toString(), x + nameW + colW * 1.5f, ry + 29f, paint)
                paint.color = Color.parseColor("#FFD738")
                canvas.drawRect(x + nameW + colW * 2, ry + 1f, x + w - 1f, ry + rowH - 1f, paint)
                paint.color = Color.BLACK
                canvas.drawText(nums.third, x + nameW + colW * 2.5f, ry + 29f, paint)
            } else {
                paint.color = Color.parseColor("#FFD738")
                canvas.drawRect(x + nameW + colW, ry + 1f, x + w - 1f, ry + rowH - 1f, paint)
                paint.color = Color.BLACK
                canvas.drawText(nums.third, x + nameW + colW * 1.5f, ry + 29f, paint)
            }
        }
    }

    // Sponsor abajo a la izquierda SIN fondo oscuro ni bordes
    private fun drawSponsorCorner(canvas: Canvas, config: MatchConfig, index: Int, paint: Paint) {
        if (config.sponsorUris.isEmpty()) return
        val uri = config.sponsorUris[index % config.sponsorUris.size]
        val logo = loadMediaBitmap(uri, false, maxDim = 512) ?: return
        val dst = RectF(26f, height - 118f, 226f, height - 18f)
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

    private fun decodeDownsampledFile(path: String, maxDim: Int): Bitmap? {
        val file = File(path)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(path, opts)
    }

    private fun decodeDownsampledUri(uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
    }

    private fun loadMediaBitmap(uriString: String, isVideo: Boolean, maxDim: Int = 1024): Bitmap? {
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
                    uriString.startsWith("/") -> decodeDownsampledFile(uriString, maxDim)
                    uriString.startsWith("file://") -> decodeDownsampledFile(File(Uri.parse(uriString).path ?: "").absolutePath, maxDim)
                    else -> decodeDownsampledUri(Uri.parse(uriString), maxDim)
                }
            }.getOrNull()
        }
        // Nunca cachear null: permite reintentar cuando el archivo/permiso esté disponible
        if (decoded != null) {
            bitmapCache[cacheKey] = decoded
        }
        return decoded
    }

    private fun safeColor(hex: String, fallback: String): Int =
        runCatching { Color.parseColor(hex) }.getOrElse { Color.parseColor(fallback) }
}
