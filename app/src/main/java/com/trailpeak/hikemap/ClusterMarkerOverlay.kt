package com.trailpeak.hikemap

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.view.MotionEvent
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import kotlin.math.hypot

data class ClusterItem(
    val title: String,
    val snippet: String,
    val geoPoint: GeoPoint,
    val isPhoto: Boolean
)

/**
 * iOS 液态玻璃风格地图气泡聚合层：
 * 缩放拉远时自动将邻近的路点与照片聚合成半透明数字气泡；点击气泡自动放大展开，点击单点弹出详情。
 */
class ClusterMarkerOverlay(
    private val onSingleTapItem: (ClusterItem) -> Unit
) : Overlay() {

    private var items: List<ClusterItem> = emptyList()
    private val renderedClusters = mutableListOf<RenderedCluster>()

    private data class RenderedCluster(
        val screenX: Float,
        val screenY: Float,
        val radius: Float,
        val members: List<ClusterItem>
    )

    private val bubbleFillPhoto = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6AF52DE")
        style = Paint.Style.FILL
    }
    private val bubbleFillWaypoint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6FF9500")
        style = Paint.Style.FILL
    }
    private val bubbleFillCluster = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6007AFF")
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4.5f
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 30f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    fun setItems(newItems: List<ClusterItem>) {
        items = newItems
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || items.isEmpty()) return
        renderedClusters.clear()

        val proj = mapView.projection
        val clusterRadiusPx = 92f
        val pt = Point()

        val groups = mutableListOf<MutableList<Pair<Point, ClusterItem>>>()
        for (item in items) {
            proj.toPixels(item.geoPoint, pt)
            val screenPt = Point(pt.x, pt.y)
            var matched = false
            for (g in groups) {
                val anchor = g.first().first
                if (hypot((screenPt.x - anchor.x).toDouble(), (screenPt.y - anchor.y).toDouble()) <= clusterRadiusPx) {
                    g.add(Pair(screenPt, item))
                    matched = true
                    break
                }
            }
            if (!matched) {
                groups.add(mutableListOf(Pair(screenPt, item)))
            }
        }

        for (g in groups) {
            val avgX = g.map { it.first.x }.average().toFloat()
            val avgY = g.map { it.first.y }.average().toFloat()
            val count = g.size
            val r = if (count > 1) 34f else 22f
            val fill = when {
                count > 1 -> bubbleFillCluster
                g.first().second.isPhoto -> bubbleFillPhoto
                else -> bubbleFillWaypoint
            }
            canvas.drawCircle(avgX, avgY, r, fill)
            canvas.drawCircle(avgX, avgY, r, ringPaint)

            val label = if (count > 1) count.toString() else if (g.first().second.isPhoto) "图" else "点"
            val textY = avgY - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(label, avgX, textY, textPaint)

            renderedClusters.add(RenderedCluster(avgX, avgY, r + 16f, g.map { it.second }))
        }
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        for (c in renderedClusters) {
            if (hypot((e.x - c.screenX).toDouble(), (e.y - c.screenY).toDouble()) <= c.radius) {
                if (c.members.size > 1) {
                    mapView.controller.animateTo(c.members.first().geoPoint)
                    mapView.controller.setZoom((mapView.zoomLevelDouble + 2.0).coerceAtMost(18.0))
                } else {
                    onSingleTapItem(c.members.first())
                }
                return true
            }
        }
        return false
    }
}
