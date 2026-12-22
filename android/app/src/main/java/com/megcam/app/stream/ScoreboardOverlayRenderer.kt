package com.megcam.app.stream

import android.content.Context
import android.graphics.*
import android.net.Uri
import com.megcam.app.R
import com.megcam.app.data.MatchConfig
import com.megcam.app.data.ScoreState
import com.megcam.app.data.ScoreboardStyle
import com.megcam.app.data.SportsRules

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
        sponsorIndex: Int
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Si hay una pantalla de pausa activa, cubre el frame completo de transmisión y grabación
        state.activePauseScreenId?.let { activeId ->
            val pause = config.pauseScreens.firstOrNull { it.id == activeId }
            canvas.drawColor(Color.BLACK)
            pause?.imageUri?.let { uriStr ->
                loadBitmap(uriStr)?.let { img ->
                    val dest = Rect(0, 0, width, height)
                    canvas.drawBitmap(img, null, dest, paint)
                }
            }
            paint.color = Color.argb(175, 0, 0, 0)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

            appLogoBitmap?.let { logo ->
                val size = 144f
                val leftLogo = (width - size) / 2f
                val topLogo = height * 0.21f
                canvas.drawBitmap(logo, null, RectF(leftLogo, topLogo, leftLogo + size, topLogo + size), paint)
            }

            paint.color = Color.parseColor("#FFD738")
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 68f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(pause?.title ?: "PAUSA", width / 2f, height * 0.56f, paint)

            paint.color = Color.WHITE
            paint.textSize = 30f
            paint.typeface = Typeface.DEFAULT
            canvas.drawText(pause?.subtitle ?: "", width / 2f, height * 0.64f, paint)

            drawSponsorCorner(canvas, config, sponsorIndex, paint)
            return bitmap
        }

        // Renderizado del marcador según estilo elegido
        val homeScore = SportsRules.formatScore(config.sport, state, true)
        val awayScore = SportsRules.formatScore(config.sport, state, false)
        val periodText = SportsRules.formatPeriod(config.sport, state)
        val timerText = SportsRules.formatTimer(state.timerSeconds)

        val top = when (config.scoreboardStyle) {
            ScoreboardStyle.TRANSMISION -> height - 110f
            else -> 28f
        }
        val left = when (config.scoreboardStyle) {
            ScoreboardStyle.MINIMAL -> 28f
            else -> 40f
        }
        val barWidth = when (config.scoreboardStyle) {
            ScoreboardStyle.MINIMAL -> 460f
            ScoreboardStyle.TRANSMISION -> width - 80f
            else -> 640f
        }
        val barHeight = if (config.scoreboardStyle == ScoreboardStyle.ESTADIO) 82f else 66f

        paint.color = Color.argb(230, 12, 14, 18)
        canvas.drawRoundRect(RectF(left, top, left + barWidth, top + barHeight), 12f, 12f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = Color.parseColor("#262A32")
        canvas.drawRoundRect(RectF(left, top, left + barWidth, top + barHeight), 12f, 12f, paint)
        paint.style = Paint.Style.FILL

        val midY = top + barHeight / 2f + 10f
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

        // Color local y escudo
        paint.color = safeColor(config.home.colorHex, "#58A6D8")
        canvas.drawRect(left + 10f, top + 12f, left + 18f, top + barHeight - 12f, paint)
        config.home.crestUri?.let { uri ->
            loadBitmap(uri)?.let { bmp ->
                canvas.drawBitmap(bmp, null, RectF(left + 26f, top + 12f, left + 68f, top + barHeight - 12f), paint)
            }
        }
        paint.color = Color.WHITE
        paint.textSize = 26f
        canvas.drawText(config.home.shortName.take(4).uppercase(), left + 78f, midY, paint)

        // Puntaje
        paint.color = Color.parseColor("#FFD738")
        paint.textSize = 36f
        paint.textAlign = Paint.Align.CENTER
        val centerX = left + barWidth * 0.44f
        canvas.drawText("$homeScore - $awayScore", centerX, midY + 2f, paint)

        // Visitante
        paint.color = Color.WHITE
        paint.textSize = 26f
        paint.textAlign = Paint.Align.RIGHT
        val awayRight = left + barWidth * 0.72f
        canvas.drawText(config.away.shortName.take(4).uppercase(), awayRight, midY, paint)
        paint.color = safeColor(config.away.colorHex, "#DB3D36")
        canvas.drawRect(awayRight + 10f, top + 12f, awayRight + 18f, top + barHeight - 12f, paint)

        // Período y cronómetro
        paint.color = Color.parseColor("#58A6D8")
        paint.textSize = 18f
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText(periodText.uppercase(), left + barWidth - 18f, top + 27f, paint)
        paint.color = Color.WHITE
        paint.textSize = 24f
        canvas.drawText(timerText, left + barWidth - 18f, top + barHeight - 14f, paint)

        drawSponsorCorner(canvas, config, sponsorIndex, paint)
        return bitmap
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
