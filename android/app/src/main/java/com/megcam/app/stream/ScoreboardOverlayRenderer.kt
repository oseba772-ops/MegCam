package com.megcam.app.stream

import android.content.Context
import android.graphics.*
import android.net.Uri
import com.megcam.app.R
import com.megcam.app.data.*

class ScoreboardOverlayRenderer(private val context: Context) {
    private val width = 1280
    private val height = 720
    private val bitmapCache = mutableMapOf<String, Bitmap?>()
    private val appLogoBitmap: Bitmap? by lazy {
        runCatching { BitmapFactory.decodeResource(context.resources, R.drawable.megcam_logo) }.getOrNull()
    }

    fun renderOverlayBitmap(
        config: MatchConfig,
        state: ScoreState,
        sponsorIndex: Int,
        replayBannerSeconds: Int? = null
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Transición animada "REPETICIÓN" incrustada en el video transmitido y grabado
        if (replayBannerSeconds != null) {
            drawReplayBanner(canvas, replayBannerSeconds, paint)
            return bitmap
        }

        // Si hay una pantalla de pausa / tanda publicitaria activa
        state.activePauseScreenId?.let { activeId ->
            val pause = config.pauseScreens.firstOrNull { it.id == activeId }
            canvas.drawColor(Color.BLACK)
            pause?.imageUri?.let { uriStr ->
                loadBitmap(uriStr)?.let { img ->
                    canvas.drawBitmap(img, null, Rect(0, 0, width, height), paint)
                }
            }
            paint.color = if (pause?.imageUri != null) Color.argb(110, 0, 0, 0) else Color.argb(175, 0, 0, 0)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

            if (pause?.imageUri == null) {
                appLogoBitmap?.let { logo ->
                    val size = 144f
                    val leftLogo = (width - size) / 2f
                    val topLogo = height * 0.21f
                    canvas.drawBitmap(logo, null, RectF(leftLogo, topLogo, leftLogo + size, topLogo + size), paint)
                }
            }

            paint.color = Color.parseColor("#FFD738")
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = if (pause?.imageUri != null) 46f else 68f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val titleY = if (pause?.imageUri != null) height * 0.86f else height * 0.56f
            canvas.drawText(pause?.title ?: "PAUSA", width / 2f, titleY, paint)

            paint.color = Color.WHITE
            paint.textSize = 26f
            paint.typeface = Typeface.DEFAULT
            canvas.drawText(pause?.subtitle ?: "", width / 2f, titleY + 46f, paint)

            drawSponsorCorner(canvas, config, sponsorIndex, paint)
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
        return bitmap
    }

    private fun drawReplayBanner(canvas: Canvas, seconds: Int, paint: Paint) {
        canvas.drawColor(Color.argb(235, 5, 6, 8))
        paint.color = Color.parseColor("#FFD738")
        canvas.drawRect(0f, height * 0.30f, width.toFloat(), height * 0.30f + 8f, paint)
        paint.color = Color.parseColor("#58A6D8")
        canvas.drawRect(0f, height * 0.70f - 8f, width.toFloat(), height * 0.70f, paint)

        appLogoBitmap?.let { logo ->
            val size = 128f
            canvas.drawBitmap(logo, null, RectF(width * 0.22f, height * 0.5f - size / 2f, width * 0.22f + size, height * 0.5f + size / 2f), paint)
        }

        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 96f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("REPETICIÓN", width * 0.57f, height * 0.50f, paint)

        paint.color = Color.parseColor("#FFD738")
        paint.textSize = 32f
        canvas.drawText("ÚLTIMOS $seconds SEGUNDOS", width * 0.57f, height * 0.60f, paint)
    }

    // Estilo TV europeo para fútbol (1T/2T + reloj + equipos con color + caja blanca de goles)
    private fun drawFootballTvBar(canvas: Canvas, config: MatchConfig, state: ScoreState, paint: Paint) {
        val x = 32f
        val y = 26f
        val h = 58f
        val halfW = 54f
        val clockW = if (state.addedTimeMinutes > 0 && config.sport == SportType.FUTBOL) 136f else 98f
        val teamW = 136f
        val scoreW = 104f
        val totalW = halfW + clockW + teamW + scoreW + teamW

        paint.color = Color.argb(242, 10, 12, 16)
        canvas.drawRoundRect(RectF(x, y, x + totalW, y + h), 8f, 8f, paint)

        // Período
        paint.color = Color.parseColor("#FFD738")
        canvas.drawRect(x, y, x + halfW, y + h, paint)
        paint.color = Color.BLACK
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 22f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val pText = if (config.sport == SportType.HOCKEY) "Q${state.period}" else "${state.period}T"
        canvas.drawText(pText, x + halfW / 2f, y + h / 2f + 8f, paint)

        // Reloj
        val clkX = x + halfW
        paint.color = Color.parseColor("#171A21")
        canvas.drawRect(clkX, y, clkX + clockW, y + h, paint)
        paint.color = Color.WHITE
        paint.textSize = 22f
        val clkLabel = SportsRules.formatTimer(state.timerSeconds) +
            if (state.addedTimeMinutes > 0 && config.sport == SportType.FUTBOL) " +${state.addedTimeMinutes}'" else ""
        canvas.drawText(clkLabel, clkX + clockW / 2f, y + h / 2f + 8f, paint)

        // Local
        val homeX = clkX + clockW
        paint.color = safeColor(config.home.colorHex, "#58A6D8")
        canvas.drawRect(homeX, y + h - 7f, homeX + teamW, y + h, paint)
        config.home.crestUri?.let { uri ->
            loadBitmap(uri)?.let { bmp ->
                canvas.drawBitmap(bmp, null, RectF(homeX + 8f, y + 8f, homeX + 44f, y + h - 12f), paint)
            }
        }
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.RIGHT
        paint.textSize = 24f
        canvas.drawText(config.home.shortName.take(4).uppercase(), homeX + teamW - 12f, y + h / 2f + 8f, paint)

        // Goles en bloque blanco de alto contraste
        val scX = homeX + teamW
        paint.color = Color.WHITE
        canvas.drawRect(scX, y, scX + scoreW, y + h, paint)
        paint.color = Color.BLACK
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 28f
        val hStr = SportsRules.formatScore(config.sport, state, true)
        val aStr = SportsRules.formatScore(config.sport, state, false)
        canvas.drawText("$hStr-$aStr", scX + scoreW / 2f, y + h / 2f + 10f, paint)

        // Visitante
        val awayX = scX + scoreW
        paint.color = safeColor(config.away.colorHex, "#DB3D36")
        canvas.drawRect(awayX, y + h - 7f, awayX + teamW, y + h, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 24f
        canvas.drawText(config.away.shortName.take(4).uppercase(), awayX + 12f, y + h / 2f + 8f, paint)
        config.away.crestUri?.let { uri ->
            loadBitmap(uri)?.let { bmp ->
                canvas.drawBitmap(bmp, null, RectF(awayX + teamW - 44f, y + 8f, awayX + teamW - 8f, y + h - 12f), paint)
            }
        }
    }

    private fun drawBasketballTvBar(canvas: Canvas, config: MatchConfig, state: ScoreState, paint: Paint) {
        val x = 32f
        val y = 26f
        val w = 590f
        val h = 64f
        paint.color = Color.argb(242, 10, 12, 16)
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), 8f, 8f, paint)

        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.color = safeColor(config.home.colorHex, "#58A6D8")
        canvas.drawRect(x + 8f, y + 8f, x + 15f, y + h - 8f, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 24f
        canvas.drawText(config.home.shortName.take(4).uppercase(), x + 26f, y + 28f, paint)
        paint.color = Color.parseColor("#FFD738")
        paint.textAlign = Paint.Align.RIGHT
        paint.textSize = 32f
        canvas.drawText(state.homeScore.toString(), x + 195f, y + 43f, paint)

        paint.color = Color.parseColor("#171A21")
        canvas.drawRect(x + 210f, y + 4f, x + 380f, y + h - 4f, paint)
        paint.color = Color.parseColor("#58A6D8")
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 16f
        canvas.drawText("Q${state.period}", x + 258f, y + 22f, paint)
        paint.color = Color.WHITE
        paint.textSize = 20f
        canvas.drawText(SportsRules.formatTimer(state.timerSeconds), x + 258f, y + 46f, paint)

        paint.color = if (state.shotClockSeconds <= 5) Color.parseColor("#DB3D36") else Color.parseColor("#FFD738")
        canvas.drawRoundRect(RectF(x + 322f, y + 10f, x + 370f, y + h - 10f), 6f, 6f, paint)
        paint.color = if (state.shotClockSeconds <= 5) Color.WHITE else Color.BLACK
        paint.textSize = 22f
        canvas.drawText("%02d".format(state.shotClockSeconds), x + 346f, y + 41f, paint)

        paint.color = Color.parseColor("#FFD738")
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 32f
        canvas.drawText(state.awayScore.toString(), x + 395f, y + 43f, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.RIGHT
        paint.textSize = 24f
        canvas.drawText(config.away.shortName.take(4).uppercase(), x + w - 26f, y + 28f, paint)
        paint.color = safeColor(config.away.colorHex, "#DB3D36")
        canvas.drawRect(x + w - 15f, y + 8f, x + w - 8f, y + h - 8f, paint)
    }

    private fun drawRacketOrSetTvBar(canvas: Canvas, config: MatchConfig, state: ScoreState, paint: Paint) {
        val x = 32f
        val y = 26f
        val rowH = 38f
        val headerH = 22f
        val nameW = 208f
        val colW = 54f
        val hasGames = config.sport == SportType.TENIS || config.sport == SportType.PADEL
        val w = nameW + colW * (if (hasGames) 3 else 2)
        val h = headerH + rowH * 2

        paint.color = Color.argb(242, 10, 12, 16)
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), 8f, 8f, paint)

        paint.textSize = 12f
        paint.color = Color.LTGRAY
        paint.textAlign = Paint.Align.LEFT
        canvas.drawText("${config.sport.displayName.uppercase()} · SET ${state.period}", x + 12f, y + 16f, paint)

        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val rows = listOf(
            Triple(config.home.name.take(12).uppercase(), config.home.colorHex, Triple(state.homeSets, state.homeGames, SportsRules.formatScore(config.sport, state, true))),
            Triple(config.away.name.take(12).uppercase(), config.away.colorHex, Triple(state.awaySets, state.awayGames, SportsRules.formatScore(config.sport, state, false)))
        )

        rows.forEachIndexed { idx, (label, colorHex, nums) ->
            val ry = y + headerH + idx * rowH
            paint.color = safeColor(colorHex, if (idx == 0) "#58A6D8" else "#DB3D36")
            canvas.drawRect(x, ry, x + 6f, ry + rowH, paint)
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.LEFT
            paint.textSize = 19f
            canvas.drawText(label, x + 16f, ry + 26f, paint)

            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(nums.first.toString(), x + nameW + colW * 0.5f, ry + 26f, paint)
            if (hasGames) {
                paint.color = Color.parseColor("#58A6D8")
                canvas.drawText(nums.second.toString(), x + nameW + colW * 1.5f, ry + 26f, paint)
                paint.color = Color.parseColor("#FFD738")
                canvas.drawRect(x + nameW + colW * 2, ry + 1f, x + w - 1f, ry + rowH - 1f, paint)
                paint.color = Color.BLACK
                canvas.drawText(nums.third, x + nameW + colW * 2.5f, ry + 26f, paint)
            } else {
                paint.color = Color.parseColor("#FFD738")
                canvas.drawRect(x + nameW + colW, ry + 1f, x + w - 1f, ry + rowH - 1f, paint)
                paint.color = Color.BLACK
                canvas.drawText(nums.third, x + nameW + colW * 1.5f, ry + 26f, paint)
            }
        }
    }

    private fun drawSponsorCorner(canvas: Canvas, config: MatchConfig, index: Int, paint: Paint) {
        if (config.sponsorUris.isEmpty()) return
        val uri = config.sponsorUris[index % config.sponsorUris.size]
        val logo = loadBitmap(uri) ?: return
        val box = RectF(width - 178f, 24f, width - 28f, 108f)
        paint.color = Color.argb(190, 0, 0, 0)
        canvas.drawRoundRect(box, 10f, 10f, paint)
        canvas.drawBitmap(logo, null, RectF(box.left + 8f, box.top + 8f, box.right - 8f, box.bottom - 8f), paint)
    }

    private fun loadBitmap(uriString: String): Bitmap? {
        if (bitmapCache.containsKey(uriString)) return bitmapCache[uriString]
        val decoded = runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
        bitmapCache[uriString] = decoded
        return decoded
    }

    private fun safeColor(hex: String, fallback: String): Int =
        runCatching { Color.parseColor(hex) }.getOrElse { Color.parseColor(fallback) }
}
