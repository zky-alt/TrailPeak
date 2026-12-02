package com.trailpeak.hikemap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

object ShareCardGenerator {

    fun generatePoster(context: Context, track: SavedTrack): File {
        val w = 1080
        val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                Color.parseColor("#0B132B"), Color.parseColor("#1C2541"),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 58f
            isFakeBoldText = true
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AEAEB2")
            textSize = 32f
        }
        c.drawText("山野轨迹 · TrailPeak", 72f, 110f, subPaint)
        c.drawText(track.name, 72f, 185f, titlePaint)

        val cardRect = RectF(64f, 240f, w - 64f, 880f)
        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#22FFFFFF")
        }
        c.drawRoundRect(cardRect, 44f, 44f, glassPaint)

        if (track.points.size >= 2) {
            val minLat = track.points.minOf { it.latitude }
            val maxLat = track.points.maxOf { it.latitude }.coerceAtLeast(minLat + 0.0005)
            val minLon = track.points.minOf { it.longitude }
            val maxLon = track.points.maxOf { it.longitude }.coerceAtLeast(minLon + 0.0005)

            val pad = 70f
            val boxW = cardRect.width() - pad * 2
            val boxH = cardRect.height() - pad * 2
            val path = Path()
            track.points.forEachIndexed { idx, pt ->
                val x = cardRect.left + pad + ((pt.longitude - minLon) / (maxLon - minLon)).toFloat() * boxW
                val y = cardRect.bottom - pad - ((pt.latitude - minLat) / (maxLat - minLat)).toFloat() * boxH
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#34C759")
                strokeWidth = 12f
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            c.drawPath(path, trackPaint)
        }

        val distKm = TrackFormats.distanceMeters(track.points) / 1000.0
        val (gain, loss, maxAlt) = TrackFormats.elevationStats(track.points)
        val hrs = track.durationMs / 3600000.0

        val statRect = RectF(64f, 920f, w - 64f, 1260f)
        c.drawRoundRect(statRect, 44f, 44f, glassPaint)

        val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 54f
            isFakeBoldText = true
        }
        c.drawText(String.format(Locale.US, "%.2f km", distKm), 110f, 1030f, numPaint)
        c.drawText("总里程", 110f, 1080f, subPaint)

        c.drawText("+${gain.toInt()} m", 580f, 1030f, numPaint)
        c.drawText("累计爬升", 580f, 1080f, subPaint)

        c.drawText("${maxAlt.toInt()} m", 110f, 1185f, numPaint)
        c.drawText("最高海拔", 110f, 1230f, subPaint)

        c.drawText(String.format(Locale.US, "%.1f h / -%dm", hrs, loss.toInt()), 580f, 1185f, numPaint)
        c.drawText("用时 / 累计下降", 580f, 1230f, subPaint)

        val outFile = File(context.cacheDir, "TrailPeak_Share_${System.currentTimeMillis()}.png")
        FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        return outFile
    }
}
