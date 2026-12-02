package com.trailpeak.hikemap

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class MonthlyBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var bars: List<Pair<String, Double>> = emptyList()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34C759")
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8E8E93")
        textSize = 24f
        textAlign = Paint.Align.CENTER
    }

    fun setData(monthlyKm: List<Pair<String, Double>>) {
        bars = monthlyKm
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bars.isEmpty()) return
        val maxVal = bars.maxOf { it.second }.coerceAtLeast(1.0)
        val step = width.toFloat() / bars.size
        val bottomY = height - 34f
        val maxBarH = bottomY - 24f

        bars.forEachIndexed { idx, (label, km) ->
            val cx = step * idx + step / 2f
            val bw = (step * 0.48f).coerceAtMost(44f)
            val bh = ((km / maxVal) * maxBarH).toFloat().coerceAtLeast(6f)
            val rect = RectF(cx - bw / 2f, bottomY - bh, cx + bw / 2f, bottomY)
            canvas.drawRoundRect(rect, 10f, 10f, barPaint)
            canvas.drawText(label, cx, height - 8f, labelPaint)
        }
    }
}
