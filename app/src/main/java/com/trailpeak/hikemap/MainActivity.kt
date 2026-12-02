package com.trailpeak.hikemap

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.ScaleBarOverlay
import org.osmdroid.views.overlay.compass.CompassOverlay
import org.osmdroid.views.overlay.compass.InternalCompassOrientationProvider
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var mapView: MapView
    private lateinit var tvAltitude: TextView
    private lateinit var tvDistance: TextView
    private lateinit var tvAscent: TextView
    private lateinit var tvDuration: TextView
    private lateinit var tvStatusLine: TextView
    private lateinit var btnStartPause: MaterialButton
    private lateinit var btnStopExport: MaterialButton

    private var myLocationOverlay: MyLocationNewOverlay? = null
    private var liveTrackLine: Polyline? = null
    private var importedTrackLine: Polyline? = null
    private val waypointMarkers = mutableListOf<Marker>()
    private val waypoints = mutableListOf<HikeWaypoint>()

    private var currentLayer = MapLayerType.ESRI_SATELLITE
    private lateinit var locationManager: LocationManager
    private var hasCenteredOnce = false

    private val prefs by lazy { getSharedPreferences("trailpeak_prefs", Context.MODE_PRIVATE) }
    private val uiHandler = Handler(Looper.getMainLooper())

    private val uiRefreshRunnable = object : Runnable {
        override fun run() {
            refreshHudAndTrack()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            enableLocationFeatures()
        } else {
            Toast.makeText(this, "需要定位权限才能显示位置和记录轨迹", Toast.LENGTH_LONG).show()
        }
    }

    private val gpxPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { importGpxFromUri(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure osmdroid before inflating MapView
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName

        setContentView(R.layout.activity_main)

        bindViews()
        setupMap()
        loadSavedWaypoints()
        bindControls()

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        requestNeededPermissions()
    }

    private fun bindViews() {
        mapView = findViewById(R.id.mapView)
        tvAltitude = findViewById(R.id.tvAltitude)
        tvDistance = findViewById(R.id.tvDistance)
        tvAscent = findViewById(R.id.tvAscent)
        tvDuration = findViewById(R.id.tvDuration)
        tvStatusLine = findViewById(R.id.tvStatusLine)
        btnStartPause = findViewById(R.id.btnStartPause)
        btnStopExport = findViewById(R.id.btnStopExport)
    }

    private fun setupMap() {
        val savedLayerName = prefs.getString("layer", MapLayerType.ESRI_SATELLITE.name)
        currentLayer = runCatching { MapLayerType.valueOf(savedLayerName ?: "") }
            .getOrDefault(MapLayerType.ESRI_SATELLITE)

        mapView.setMultiTouchControls(true)
        mapView.setBuiltInZoomControls(false)
        applyTileSource(currentLayer)

        // Default center: Huangshan / Eastern China mountain area until GPS lock
        mapView.controller.setZoom(12.0)
        mapView.controller.setCenter(GeoPoint(30.1333, 118.1667))

        val scaleBar = ScaleBarOverlay(mapView).apply {
            setAlignBottom(true)
            setScaleBarOffset(24, 180)
        }
        mapView.overlays.add(scaleBar)

        val compass = CompassOverlay(this, InternalCompassOrientationProvider(this), mapView).apply {
            enableCompass()
            setCompassCenter(42f, 130f)
        }
        mapView.overlays.add(compass)

        liveTrackLine = Polyline(mapView).apply {
            outlinePaint.color = Color.parseColor("#FF3D00")
            outlinePaint.strokeWidth = 9f
        }
        mapView.overlays.add(liveTrackLine)
    }

    private fun applyTileSource(layer: MapLayerType) {
        val token = prefs.getString("tianditu_token", "").orEmpty()
        val customUrl = prefs.getString("custom_xyz", "").orEmpty()
        if (layer.requiresTiandituToken && token.isBlank()) {
            Toast.makeText(this, "请先在设置中填写免费的天地图 Token", Toast.LENGTH_LONG).show()
            showSettingsDialog()
            return
        }
        currentLayer = layer
        prefs.edit().putString("layer", layer.name).apply()
        mapView.setTileSource(MapTileSources.createTileSource(layer, token, customUrl))
        mapView.invalidate()
        updateStatusLine()
    }

    private fun bindControls() {
        findViewById<ImageButton>(R.id.btnLayers).setOnClickListener { showLayerDialog() }
        findViewById<ImageButton>(R.id.btnMyLocation).setOnClickListener { centerOnUser() }
        findViewById<ImageButton>(R.id.btnWaypoint).setOnClickListener { showAddWaypointDialog() }
        findViewById<ImageButton>(R.id.btnImportGpx).setOnClickListener {
            gpxPickerLauncher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "*/*"))
        }
        findViewById<ImageButton>(R.id.btnOfflineDownload).setOnClickListener { showOfflineDownloadDialog() }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener { showSettingsDialog() }

        btnStartPause.setOnClickListener {
            if (!hasLocationPermission()) {
                requestNeededPermissions()
                return@setOnClickListener
            }
            when (TrackRepository.state) {
                TrackRepository.State.IDLE -> sendServiceAction(TrackRecordingService.ACTION_START)
                TrackRepository.State.RECORDING -> sendServiceAction(TrackRecordingService.ACTION_PAUSE)
                TrackRepository.State.PAUSED -> sendServiceAction(TrackRecordingService.ACTION_RESUME)
            }
            refreshHudAndTrack()
        }

        btnStopExport.setOnClickListener {
            confirmStopAndExport()
        }
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, TrackRecordingService::class.java).apply { this.action = action }
        if (action == TrackRecordingService.ACTION_START && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            enableLocationFeatures()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    private fun enableLocationFeatures() {
        if (myLocationOverlay == null) {
            myLocationOverlay = MyLocationNewOverlay(GpsMyLocationProvider(this), mapView).apply {
                enableMyLocation()
            }
            mapView.overlays.add(myLocationOverlay)
        }
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 2f, this)
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 8000L, 10f, this)
            }
            val last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            last?.let { onLocationChanged(it) }
        } catch (_: SecurityException) {
        }
    }

    override fun onLocationChanged(location: Location) {
        TrackRepository.latestLat = location.latitude
        TrackRepository.latestLon = location.longitude
        if (location.hasAltitude()) {
            TrackRepository.latestAltitude = location.altitude
        }
        TrackRepository.latestAccuracy = location.accuracy
        TrackRepository.latestSpeedKmh = location.speed * 3.6

        if (!hasCenteredOnce) {
            hasCenteredOnce = true
            mapView.controller.animateTo(GeoPoint(location.latitude, location.longitude))
            mapView.controller.setZoom(15.0)
        }
        updateStatusLine()
    }

    private fun centerOnUser() {
        val lat = TrackRepository.latestLat
        val lon = TrackRepository.latestLon
        if (lat != null && lon != null) {
            mapView.controller.animateTo(GeoPoint(lat, lon))
            if (mapView.zoomLevelDouble < 15.0) {
                mapView.controller.setZoom(15.5)
            }
        } else {
            Toast.makeText(this, "正在搜索 GPS 卫星信号，请移至室外开阔处", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showLayerDialog() {
        val types = MapLayerType.values()
        val labels = types.map { it.displayName }.toTypedArray()
        val checked = types.indexOf(currentLayer)
        AlertDialog.Builder(this)
            .setTitle("选择户外地图图源")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                applyTileSource(types[which])
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAddWaypointDialog() {
        val lat = TrackRepository.latestLat ?: mapView.mapCenter.latitude
        val lon = TrackRepository.latestLon ?: mapView.mapCenter.longitude
        val alt = TrackRepository.latestAltitude ?: 0.0

        val categories = arrayOf("水源", "营地", "岔路口", "垭口/山顶", "补给点", "危险路段", "其他")
        var selectedCat = categories[0]

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etName = EditText(this).apply { hint = "航点名称（如：小溪取水点）" }
        val etNote = EditText(this).apply { hint = "备注（可选）" }
        container.addView(etName)
        container.addView(etNote)

        AlertDialog.Builder(this)
            .setTitle("标记户外航点 (${String.format(Locale.US, "%.5f, %.5f", lat, lon)})")
            .setSingleChoiceItems(categories, 0) { _, which -> selectedCat = categories[which] }
            .setView(container)
            .setPositiveButton("保存航点") { _, _ ->
                val name = etName.text.toString().trim().ifBlank { selectedCat }
                val wp = HikeWaypoint(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    category = selectedCat,
                    latitude = lat,
                    longitude = lon,
                    altitude = alt,
                    note = etNote.text.toString().trim()
                )
                waypoints.add(wp)
                WaypointStore.save(this, waypoints)
                addWaypointMarker(wp)
                mapView.invalidate()
                Toast.makeText(this, "已标记航点：$name", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun loadSavedWaypoints() {
        waypoints.clear()
        waypoints.addAll(WaypointStore.load(this))
        waypoints.forEach { addWaypointMarker(it) }
    }

    private fun addWaypointMarker(wp: HikeWaypoint) {
        val marker = Marker(mapView).apply {
            position = GeoPoint(wp.latitude, wp.longitude, wp.altitude)
            title = "[${wp.category}] ${wp.name}"
            snippet = "海拔 ${wp.altitude.toInt()}m | ${String.format(Locale.US, "%.5f, %.5f", wp.latitude, wp.longitude)}" +
                if (wp.note.isNotBlank()) "\n${wp.note}" else ""
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_waypoint)
        }
        waypointMarkers.add(marker)
        mapView.overlays.add(marker)
    }

    private fun importGpxFromUri(uri: Uri) {
        try {
            val parsed = contentResolver.openInputStream(uri)?.use { GpxUtils.parseGpx(it) }
            if (parsed == null || parsed.trackPoints.isEmpty()) {
                Toast.makeText(this, "未在 GPX 文件中解析到有效轨迹点", Toast.LENGTH_LONG).show()
                return
            }

            importedTrackLine?.let { mapView.overlays.remove(it) }
            val geoPoints = parsed.trackPoints.map { GeoPoint(it.latitude, it.longitude, it.altitude) }
            importedTrackLine = Polyline(mapView).apply {
                outlinePaint.color = Color.parseColor("#2979FF")
                outlinePaint.strokeWidth = 8f
                setPoints(geoPoints)
            }
            mapView.overlays.add(importedTrackLine)

            parsed.waypoints.forEach { addWaypointMarker(it) }

            val box = BoundingBox.fromGeoPointsSafe(geoPoints)
            mapView.zoomToBoundingBox(box, true, 80)
            mapView.invalidate()

            val distKm = GpxUtils.computeDistanceMeters(parsed.trackPoints) / 1000.0
            val gainM = GpxUtils.computeElevationGainMeters(parsed.trackPoints).toInt()
            Toast.makeText(
                this,
                "已导入「${parsed.name}」：${String.format(Locale.US, "%.2f", distKm)} km，爬升 +${gainM} m",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, "GPX 解析失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showOfflineDownloadDialog() {
        val box = mapView.boundingBox
        val minZoom = maxOf(10, mapView.zoomLevelDouble.toInt())
        val maxZoom = minOf(16, minZoom + 3)

        val cacheManager = CacheManager(mapView)
        val tileCount = cacheManager.possibleTilesInArea(box, minZoom, maxZoom)

        AlertDialog.Builder(this)
            .setTitle("下载当前屏幕离线地图")
            .setMessage(
                "当前图源：${currentLayer.displayName}\n" +
                    "缩放级别：Z$minZoom ~ Z$maxZoom\n" +
                    "预计瓦片数量：约 $tileCount 张\n\n" +
                    "建议在 Wi-Fi 下先缩放至目标山区再下载，进山断网后即可离线查看。"
            )
            .setPositiveButton("开始下载") { _, _ ->
                Toast.makeText(this, "开始后台缓存离线地图（约 $tileCount 张瓦片）...", Toast.LENGTH_SHORT).show()
                cacheManager.downloadAreaAsync(
                    this, box, minZoom, maxZoom,
                    object : CacheManager.CacheManagerCallback {
                        override fun onTaskComplete() {
                            runOnUiThread {
                                Toast.makeText(this@MainActivity, "离线地图缓存完成！", Toast.LENGTH_LONG).show()
                            }
                        }

                        override fun updateProgress(progress: Int, currentZoomLevel: Int, zoomMin: Int, zoomMax: Int) {}
                        override fun downloadStarted() {}
                        override fun setPossibleTilesInArea(total: Int) {}

                        override fun onTaskFailed(errors: Int) {
                            runOnUiThread {
                                Toast.makeText(
                                    this@MainActivity,
                                    "离线缓存结束，有 $errors 张瓦片下载失败",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                )
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showSettingsDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val tvTip = TextView(this).apply {
            text = "1. 天地图 Token（免费申请于 tianditu.gov.cn，用于国内高清卫星/地形图）："
            textSize = 12f
        }
        val etToken = EditText(this).apply {
            hint = "粘贴你的天地图 tk"
            setText(prefs.getString("tianditu_token", ""))
        }
        val tvCustom = TextView(this).apply {
            text = "\n2. 自定义 XYZ 图源模板（需包含 {z} {x} {y}）："
            textSize = 12f
        }
        val etCustom = EditText(this).apply {
            hint = "https://example.com/{z}/{x}/{y}.png"
            setText(prefs.getString("custom_xyz", ""))
        }
        container.addView(tvTip)
        container.addView(etToken)
        container.addView(tvCustom)
        container.addView(etCustom)

        AlertDialog.Builder(this)
            .setTitle("图源与高级设置")
            .setView(container)
            .setPositiveButton("保存") { _, _ ->
                prefs.edit()
                    .putString("tianditu_token", etToken.text.toString().trim())
                    .putString("custom_xyz", etCustom.text.toString().trim())
                    .apply()
                Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("清除导入轨迹") { _, _ ->
                importedTrackLine?.let { mapView.overlays.remove(it) }
                importedTrackLine = null
                mapView.invalidate()
                Toast.makeText(this, "已清除导入的参考轨迹", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmStopAndExport() {
        AlertDialog.Builder(this)
            .setTitle("结束本次徒步记录？")
            .setMessage("结束将生成标准 .gpx 轨迹文件（含已标记航点），并可立即分享保存。")
            .setPositiveButton("结束并导出 GPX") { _, _ ->
                sendServiceAction(TrackRecordingService.ACTION_STOP)
                val points = TrackRepository.stopAndReset()
                liveTrackLine?.setPoints(emptyList())
                mapView.invalidate()
                refreshHudAndTrack()
                exportAndShareGpx(points)
            }
            .setNegativeButton("继续记录", null)
            .show()
    }

    private fun exportAndShareGpx(points: List<TrackPoint>) {
        if (points.isEmpty() && waypoints.isEmpty()) {
            Toast.makeText(this, "当前没有记录到轨迹点", Toast.LENGTH_SHORT).show()
            return
        }
        val timeTag = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val trackName = "山野轨迹_$timeTag"
        val gpxXml = GpxUtils.exportGpx(trackName, points, waypoints)

        val gpxDir = File(filesDir, "gpx").apply { mkdirs() }
        val outFile = File(gpxDir, "TrailPeak_$timeTag.gpx")
        outFile.writeText(gpxXml, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", outFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "导出或分享 GPX 轨迹"))
    }

    private fun refreshHudAndTrack() {
        val alt = TrackRepository.latestAltitude
        tvAltitude.text = if (alt != null) "${alt.toInt()} m" else "-- m"

        val pts = TrackRepository.recordedPoints.toList()
        val distKm = GpxUtils.computeDistanceMeters(pts) / 1000.0
        val gainM = GpxUtils.computeElevationGainMeters(pts).toInt()
        tvDistance.text = String.format(Locale.US, "%.2f km", distKm)
        tvAscent.text = "+${gainM} m"

        val sec = TrackRepository.currentElapsedMs() / 1000
        tvDuration.text = String.format(Locale.US, "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)

        if (pts.isNotEmpty()) {
            liveTrackLine?.setPoints(pts.map { GeoPoint(it.latitude, it.longitude, it.altitude) })
            mapView.invalidate()
        }

        when (TrackRepository.state) {
            TrackRepository.State.IDLE -> {
                btnStartPause.text = "开始记录轨迹"
                btnStartPause.setBackgroundColor(ContextCompat.getColor(this, R.color.trail_primary))
                btnStopExport.visibility = View.GONE
            }
            TrackRepository.State.RECORDING -> {
                btnStartPause.text = "暂停记录"
                btnStartPause.setBackgroundColor(ContextCompat.getColor(this, R.color.pause_amber))
                btnStopExport.visibility = View.VISIBLE
            }
            TrackRepository.State.PAUSED -> {
                btnStartPause.text = "继续记录"
                btnStartPause.setBackgroundColor(ContextCompat.getColor(this, R.color.trail_primary))
                btnStopExport.visibility = View.VISIBLE
            }
        }
        updateStatusLine()
    }

    private fun updateStatusLine() {
        val acc = TrackRepository.latestAccuracy?.let { "精度 ±${it.toInt()}m" } ?: "等待 GPS 定位"
        val spd = String.format(Locale.US, "%.1f km/h", TrackRepository.latestSpeedKmh)
        tvStatusLine.text = "图源：${currentLayer.displayName} | $acc | $spd"
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        uiHandler.post(uiRefreshRunnable)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(uiRefreshRunnable)
        mapView.onPause()
    }

    override fun onDestroy() {
        try {
            locationManager.removeUpdates(this)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
