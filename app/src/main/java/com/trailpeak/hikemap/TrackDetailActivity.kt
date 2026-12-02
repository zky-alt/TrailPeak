package com.trailpeak.hikemap

import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import java.io.File
import java.util.Locale

class TrackDetailActivity : AppCompatActivity() {

    private lateinit var track: SavedTrack
    private lateinit var tvTitle: TextView
    private lateinit var tvStatsGrid: TextView
    private lateinit var tvChartReadout: TextView
    private lateinit var elevationChart: ElevationChartView
    private lateinit var tvKmSplits: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_track_detail)

        val id = intent.getStringExtra("track_id")
        val loaded = LocalStore.loadTracks(this).firstOrNull { it.id == id }
        if (loaded == null) {
            finish()
            return
        }
        track = loaded

        tvTitle = findViewById(R.id.tvDetailTitle)
        tvStatsGrid = findViewById(R.id.tvStatsGrid)
        tvChartReadout = findViewById(R.id.tvChartReadout)
        elevationChart = findViewById(R.id.elevationChart)
        tvKmSplits = findViewById(R.id.tvKmSplits)

        findViewById<ImageButton>(R.id.btnBackDetail).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnSharePoster).setOnClickListener { sharePoster() }
        findViewById<MaterialButton>(R.id.btnShowOnMap).setOnClickListener {
            TrackRepository.selectedDisplayTrack = track
            finish()
        }
        findViewById<MaterialButton>(R.id.btnStartNav).setOnClickListener {
            TrackRepository.activeNavTrack = track
            TrackRepository.selectedDisplayTrack = track
            Toast.makeText(this, "已开启偏航导航（偏离 60m 震动提醒）", Toast.LENGTH_LONG).show()
            finish()
        }
        findViewById<MaterialButton>(R.id.btnColorStyle).setOnClickListener { showColorDialog() }
        findViewById<MaterialButton>(R.id.btnRenameGroup).setOnClickListener { showRenameDialog() }
        findViewById<MaterialButton>(R.id.btnTrimTrack).setOnClickListener { showTrimDialog() }
        findViewById<MaterialButton>(R.id.btnExportMulti).setOnClickListener { showExportDialog() }
        findViewById<MaterialButton>(R.id.btnDeleteTrack).setOnClickListener {
            LocalStore.deleteTrack(this, track.id)
            Toast.makeText(this, "已删除轨迹", Toast.LENGTH_SHORT).show()
            finish()
        }

        elevationChart.onPointSelected = { _, distKm, altM ->
            tvChartReadout.text = String.format(Locale.US, "第 %.2f 公里 · 海拔 %d m", distKm, altM.toInt())
        }

        renderTrack()
    }

    private fun renderTrack() {
        tvTitle.text = track.name
        val distKm = TrackFormats.distanceMeters(track.points) / 1000.0
        val (gain, loss, maxAlt) = TrackFormats.elevationStats(track.points)
        val hours = (track.durationMs / 3600000.0).coerceAtLeast(0.0001)
        val avgSpd = if (track.durationMs > 0) distKm / hours else 0.0
        val paceMin = if (distKm > 0.01 && track.durationMs > 0) (track.durationMs / 60000.0) / distKm else 0.0

        tvStatsGrid.text = String.format(
            Locale.US,
            "分组：%s\n总里程：%.2f km    轨迹点数：%d\n累计爬升：+%d m    累计下降：-%d m\n最高海拔：%d m    平均速度：%.1f km/h\n平均配速：%.1f min/km",
            track.group, distKm, track.points.size, gain.toInt(), loss.toInt(), maxAlt.toInt(), avgSpd, paceMin
        )

        elevationChart.setTrackPoints(track.points)
        renderKmSplits()
    }

    private fun renderKmSplits() {
        if (track.points.size < 2) {
            tvKmSplits.text = "点数不足，无分段数据"
            return
        }
        val sb = StringBuilder()
        var accM = 0.0
        var kmIdx = 1
        var segStartAlt = track.points.first().altitude
        val res = FloatArray(1)
        for (i in 1 until track.points.size) {
            android.location.Location.distanceBetween(
                track.points[i - 1].latitude, track.points[i - 1].longitude,
                track.points[i].latitude, track.points[i].longitude, res
            )
            accM += res[0]
            if (accM >= kmIdx * 1000.0) {
                val dAlt = (track.points[i].altitude - segStartAlt).toInt()
                val sign = if (dAlt >= 0) "+" else ""
                sb.appendLine(String.format(Locale.US, "第 %02d km   海拔 %4d m   高差 %s%d m", kmIdx, track.points[i].altitude.toInt(), sign, dAlt))
                segStartAlt = track.points[i].altitude
                kmIdx++
            }
        }
        tvKmSplits.text = if (sb.isEmpty()) "不足 1 公里，暂无每公里分段" else sb.toString().trim()
    }

    private fun showColorDialog() {
        val colors = arrayOf("iOS 蓝 #007AFF", "活力绿 #34C759", "登山橙 #FF9500", "警示红 #FF3B30", "极光紫 #AF52DE", "冰川青 #30B0C7")
        val hexes = arrayOf("#007AFF", "#34C759", "#FF9500", "#FF3B30", "#AF52DE", "#30B0C7")
        AlertDialog.Builder(this)
            .setTitle("选择轨迹配色")
            .setItems(colors) { _, w ->
                track = track.copy(colorHex = hexes[w])
                LocalStore.upsertTrack(this, track)
                Toast.makeText(this, "配色已更新", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showRenameDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 8)
        }
        val etName = EditText(this).apply { setText(track.name); hint = "轨迹名称" }
        val etGroup = EditText(this).apply { setText(track.group); hint = "分组名称" }
        box.addView(etName)
        box.addView(etGroup)

        AlertDialog.Builder(this)
            .setTitle("重命名与分组")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                track = track.copy(
                    name = etName.text.toString().trim().ifBlank { track.name },
                    group = etGroup.text.toString().trim().ifBlank { "默认分组" }
                )
                LocalStore.upsertTrack(this, track)
                renderTrack()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showTrimDialog() {
        val totalKm = TrackFormats.distanceMeters(track.points) / 1000.0
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 8)
        }
        val etStart = EditText(this).apply { hint = "起点里程 (km，如 0.5)" }
        val etEnd = EditText(this).apply { hint = "终点里程 (km，最大 ${String.format(Locale.US, "%.2f", totalKm)})" }
        box.addView(etStart)
        box.addView(etEnd)

        AlertDialog.Builder(this)
            .setTitle("按里程裁剪轨迹")
            .setView(box)
            .setPositiveButton("确认裁剪") { _, _ ->
                val sKm = etStart.text.toString().toDoubleOrNull() ?: 0.0
                val eKm = etEnd.text.toString().toDoubleOrNull() ?: totalKm
                val kept = mutableListOf<TrackPoint>()
                var acc = 0.0
                val res = FloatArray(1)
                for (i in track.points.indices) {
                    if (i > 0) {
                        android.location.Location.distanceBetween(
                            track.points[i - 1].latitude, track.points[i - 1].longitude,
                            track.points[i].latitude, track.points[i].longitude, res
                        )
                        acc += res[0] / 1000.0
                    }
                    if (acc in sKm..eKm) kept.add(track.points[i])
                }
                if (kept.size >= 2) {
                    track = track.copy(points = kept)
                    LocalStore.upsertTrack(this, track)
                    renderTrack()
                    Toast.makeText(this, "裁剪完成，保留 ${kept.size} 个点", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showExportDialog() {
        val formats = arrayOf("GPX (.gpx)", "KML (.kml)", "GeoJSON (.geojson)", "CSV (.csv)")
        AlertDialog.Builder(this)
            .setTitle("选择导出格式")
            .setItems(formats) { _, w ->
                val (ext, content) = when (w) {
                    0 -> "gpx" to TrackFormats.exportGpx(track, LocalStore.loadWaypoints(this))
                    1 -> "kml" to TrackFormats.exportKml(track)
                    2 -> "geojson" to TrackFormats.exportGeoJson(track)
                    else -> "csv" to TrackFormats.exportCsv(track)
                }
                val out = File(cacheDir, "TrailPeak_${System.currentTimeMillis()}.$ext")
                out.writeText(content, Charsets.UTF_8)
                shareFile(out, "text/plain", "导出 $ext 轨迹")
            }
            .show()
    }

    private fun sharePoster() {
        val posterFile = ShareCardGenerator.generatePoster(this, track)
        shareFile(posterFile, "image/png", "分享山野轨迹海报")
    }

    private fun shareFile(file: File, mime: String, title: String) {
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, title))
    }
}
