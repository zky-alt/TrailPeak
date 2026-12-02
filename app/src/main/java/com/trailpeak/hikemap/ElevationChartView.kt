package com.trailpeak.hikemap

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

class ElevationChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var points: List<TrackPoint> = emptyList()
    private var cumDistKm: List<Double> = emptyList()
    private var selectedIndex: Int = -1
    var onPointSelected: ((index: Int, distKm: Double, altM: Double) -> Unit)? = null

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#007AFF")
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    private val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF9500")
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#338E8E93")
        strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8E8E93")
        textSize = 26f
    }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF3B30")
        strokeWidth = 3f
    }

    fun setTrackPoints(pts: List<TrackPoint>) {
        points = pts
        val dists = mutableListOf<Double>()
        var acc = 0.0
        val res = FloatArray(1)
        for (i in pts.indices) {
            if (i > 0) {
                android.location.Location.distanceBetween(
                    pts[i - 1].latitude, pts[i - 1].longitude,
                    pts[i].latitude, pts[i].longitude, res
                )
                acc += res[0] / 1000.0
            }
            dists.add(acc)
        }
        cumDistKm = dists
        selectedIndex = -1
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (points.size < 2) {
            canvas.drawText("暂无足够的海拔数据", 24f, height / 2f, textPaint)
            return
        }

        val padL = 16f
        val padR = 16f
        val padT = 24f
        val padB = 34f
        val w = width - padL - padR
        val h = height - padT - padB

        val minAlt = points.minOf { it.altitude }
        val maxAlt = (points.maxOf { it.altitude }).coerceAtLeast(minAlt + 10.0)
        val maxSpd = points.maxOf { it.speedMps }.coerceAtLeast(2f)

        for (i in 0..2) {
            val y = padT + h * (i / 2f)
            canvas.drawLine(padL, y, width - padR, y, gridPaint)
        }

        val altPath = Path()
        val fillPath = Path()
        val spdPath = Path()

        points.forEachIndexed { i, p ->
            val x = padL + (i.toFloat() / (points.size - 1)) * w
            val yAlt = padT + h * (1f - ((p.altitude - minAlt) / (maxAlt - minAlt)).toFloat())
            val ySpd = padT + h * (1f - (p.speedMps / maxSpd))
            if (i == 0) {
                altPath.moveTo(x, yAlt)
                fillPath.moveTo(x, padT + h)
                fillPath.lineTo(x, yAlt)
                spdPath.moveTo(x, ySpd)
            } else {
                altPath.lineTo(x, yAlt)
                fillPath.lineTo(x, yAlt)
                spdPath.lineTo(x, ySpd)
            }
        }
        fillPath.lineTo(padL + w, padT + h)
        fillPath.close()

        fillPaint.shader = LinearGradient(
            0f, padT, 0f, padT + h,
            Color.parseColor("#55007AFF"), Color.parseColor("#05007AFF"),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(spdPath, speedPaint)
        canvas.drawPath(altPath, linePaint)

        canvas.drawText("${maxAlt.toInt()}m", padL + 4f, padT + 22f, textPaint)
        canvas.drawText("${minAlt.toInt()}m", padL + 4f, padT + h - 6f, textPaint)

        if (selectedIndex in points.indices) {
            val sx = padL + (selectedIndex.toFloat() / (points.size - 1)) * w
            canvas.drawLine(sx, padT, sx, padT + h, cursorPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.size < 2) return false
        when (event.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val frac = ((event.x - 16f) / (width - 32f)).coerceIn(0f, 1f)
                val idx = (frac * (points.size - 1)).toInt()
                selectedIndex = idx
                onPointSelected?.invoke(idx, cumDistKm.getOrElse(idx) { 0.0 }, points[idx].altitude)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
