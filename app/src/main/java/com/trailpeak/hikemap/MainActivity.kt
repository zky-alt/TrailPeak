package com.trailpeak.hikemap

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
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
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.modules.ArchiveFileFactory
import org.osmdroid.tileprovider.modules.OfflineTileProvider
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.ScaleBarOverlay
import org.osmdroid.views.overlay.TilesOverlay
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
    private lateinit var tvAltSource: TextView
    private lateinit var tvDistance: TextView
    private lateinit var tvAscent: TextView
    private lateinit var tvDuration: TextView
    private lateinit var tvNavBanner: TextView
    private lateinit var tvCoordChip: TextView
    private lateinit var btnRecordMain: MaterialButton
    private lateinit var btnPause: MaterialButton
    private lateinit var btnFinish: MaterialButton

    private var myLocationOverlay: MyLocationNewOverlay? = null
    private var secondTilesOverlay: TilesOverlay? = null
    private var liveTrackLine: Polyline? = null
    private val displayTrackLines = mutableListOf<Polyline>()
    private val waypointMarkers = mutableListOf<Marker>()
    private val photoMarkers = mutableListOf<Marker>()

    private var isMeasureMode = false
    private val measurePointsWgs = mutableListOf<TrackPoint>()
    private var measureLine: Polyline? = null

    private var currentLayer = MapLayerType.AMAP_SATELLITE
    private var currentOverlay = OverlayLayerType.NONE
    private var useDmsFormat = false
    private var followLocation = true
    private var activeMbtilesPath: String? = null

    private val waypoints = mutableListOf<HikeWaypoint>()
    private val geoPhotos = mutableListOf<GeoPhoto>()

    private lateinit var locationManager: LocationManager
    private var hasCenteredOnce = false
    private val prefs by lazy { getSharedPreferences("trailpeak_prefs", Context.MODE_PRIVATE) }
    private val uiHandler = Handler(Looper.getMainLooper())

    private val uiRefreshRunnable = object : Runnable {
        override fun run() {
            refreshHudAndOverlays()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            enableLocationFeatures()
        }
    }

    private val importFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> uri?.let { handleImportUri(it) } }

    private val pickPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> uri?.let { saveGeoPhotoFromUri(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedTheme()
        super.onCreate(savedInstanceState)

        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName

        setContentView(R.layout.activity_main)

        bindViews()
        setupMap()
        bindControls()
        reloadMarkers()

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        requestNeededPermissions()
    }

    private fun applySavedTheme() {
        val mode = prefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    private fun bindViews() {
        mapView = findViewById(R.id.mapView)
        tvAltitude = findViewById(R.id.tvAltitude)
        tvAltSource = findViewById(R.id.tvAltSource)
        tvDistance = findViewById(R.id.tvDistance)
        tvAscent = findViewById(R.id.tvAscent)
        tvDuration = findViewById(R.id.tvDuration)
        tvNavBanner = findViewById(R.id.tvNavBanner)
        tvCoordChip = findViewById(R.id.tvCoordChip)
        btnRecordMain = findViewById(R.id.btnRecordMain)
        btnPause = findViewById(R.id.btnPause)
        btnFinish = findViewById(R.id.btnFinish)
    }

    private fun isCurrentMapGcj02(): Boolean {
        if (activeMbtilesPath != null) {
            return prefs.getBoolean("mbtiles_gcj02", false)
        }
        return currentLayer.isGcj02
    }

    private fun setupMap() {
        val savedLayer = prefs.getString("layer", MapLayerType.AMAP_SATELLITE.name)
        currentLayer = runCatching { MapLayerType.valueOf(savedLayer ?: "") }
            .getOrDefault(MapLayerType.AMAP_SATELLITE)

        mapView.setMultiTouchControls(true)
        mapView.setBuiltInZoomControls(false)
        mapView.setUseDataConnection(true)
        applyBaseLayer(currentLayer)

        mapView.controller.setZoom(13.0)
        mapView.controller.setCenter(CoordTransform.toDisplayGeoPoint(30.1333, 118.1667, 0.0, isCurrentMapGcj02()))

        val eventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                if (isMeasureMode) {
                    val (wLat, wLon) = CoordTransform.fromMapGeoPoint(p, isCurrentMapGcj02())
                    measurePointsWgs.add(TrackPoint(wLat, wLon, 0.0))
                    redrawMeasureLine()
                    return true
                }
                return false
            }

            override fun longPressHelper(p: GeoPoint): Boolean {
                val (wLat, wLon) = CoordTransform.fromMapGeoPoint(p, isCurrentMapGcj02())
                showAddWaypointDialog(wLat, wLon)
                return true
            }
        })
        mapView.overlays.add(eventsOverlay)

        mapView.overlays.add(ScaleBarOverlay(mapView).apply {
            setAlignBottom(true)
            setScaleBarOffset(28, 230)
        })

        mapView.overlays.add(CompassOverlay(this, InternalCompassOrientationProvider(this), mapView).apply {
            enableCompass()
            setCompassCenter(46f, 195f)
        })

        liveTrackLine = Polyline(mapView).apply {
            outlinePaint.color = Color.parseColor("#FF3B30")
            outlinePaint.strokeWidth = 10f
        }
        mapView.overlays.add(liveTrackLine)
    }

    private fun applyBaseLayer(layer: MapLayerType) {
        val token = prefs.getString("tianditu_token", "").orEmpty()
        if (layer.requiresTiandituToken && token.isBlank()) {
            Toast.makeText(this, "请先在设置中填写天地图 Token", Toast.LENGTH_LONG).show()
            return
        }
        activeMbtilesPath = null
        currentLayer = layer
        prefs.edit().putString("layer", layer.name).apply()
        mapView.setTileSource(MapTileSources.createBaseSource(layer, token))
        redrawAllGeometries()
    }

    private fun applyOverlayLayer(type: OverlayLayerType) {
        secondTilesOverlay?.let { mapView.overlays.remove(it) }
        secondTilesOverlay = null
        currentOverlay = type

        val src = MapTileSources.createOverlaySource(type)
        if (src != null) {
            val provider = MapTileProviderBasic(applicationContext, src)
            secondTilesOverlay = TilesOverlay(provider, applicationContext).apply {
                loadingBackgroundColor = Color.TRANSPARENT
            }
            mapView.overlays.add(0, secondTilesOverlay)
        }
        mapView.invalidate()
    }

    private fun bindControls() {
        findViewById<ImageButton>(R.id.btnLayers).setOnClickListener { showLayerSheetDialog() }
        findViewById<ImageButton>(R.id.btnMyLocation).setOnClickListener {
            followLocation = true
            centerOnUser()
        }
        findViewById<ImageButton>(R.id.btnMeasure).setOnClickListener { toggleMeasureMode() }
        findViewById<ImageButton>(R.id.btnPhoto).setOnClickListener {
            pickPhotoLauncher.launch(arrayOf("image/*"))
        }
        findViewById<ImageButton>(R.id.btnImport).setOnClickListener {
            importFileLauncher.launch(arrayOf("*/*"))
        }
        findViewById<ImageButton>(R.id.btnOffline).setOnClickListener { showOfflineDialog() }
        findViewById<ImageButton>(R.id.btnSos).setOnClickListener { sendEmergencySms() }
        findViewById<ImageButton>(R.id.btnTracks).setOnClickListener {
            startActivity(Intent(this, TrackListActivity::class.java))
        }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        tvCoordChip.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("coord", tvCoordChip.text.toString()))
            Toast.makeText(this, "已复制坐标：${tvCoordChip.text}", Toast.LENGTH_SHORT).show()
        }
        tvCoordChip.setOnLongClickListener {
            useDmsFormat = !useDmsFormat
            updateCoordChip()
            Toast.makeText(this, if (useDmsFormat) "已切换为度分秒 (DMS)" else "已切换为十进制度 (DD)", Toast.LENGTH_SHORT).show()
            true
        }

        btnRecordMain.setOnClickListener {
            if (!hasLocationPermission()) {
                requestNeededPermissions()
                return@setOnClickListener
            }
            when (TrackRepository.state) {
                TrackRepository.State.IDLE -> sendServiceAction(TrackRecordingService.ACTION_START)
                TrackRepository.State.PAUSED -> sendServiceAction(TrackRecordingService.ACTION_RESUME)
                TrackRepository.State.RECORDING -> {
                    Toast.makeText(this, "长按此键或点击「暂停」可暂停记录", Toast.LENGTH_SHORT).show()
                }
            }
            refreshHudAndOverlays()
        }
        btnRecordMain.setOnLongClickListener {
            if (TrackRepository.state == TrackRepository.State.RECORDING) {
                sendServiceAction(TrackRecordingService.ACTION_PAUSE)
                refreshHudAndOverlays()
                true
            } else false
        }
        btnPause.setOnClickListener {
            when (TrackRepository.state) {
                TrackRepository.State.RECORDING -> sendServiceAction(TrackRecordingService.ACTION_PAUSE)
                TrackRepository.State.PAUSED -> sendServiceAction(TrackRecordingService.ACTION_RESUME)
                else -> {}
            }
            refreshHudAndOverlays()
        }
        btnFinish.setOnClickListener { confirmFinishOrDiscard() }
    }

    private fun confirmFinishOrDiscard() {
        AlertDialog.Builder(this)
            .setTitle("结束本次记录")
            .setMessage("选择「保存」将写入轨迹库并支持导出分享；选择「丢弃」将清除本次记录。")
            .setPositiveButton("保存轨迹") { _, _ ->
                sendServiceAction(TrackRecordingService.ACTION_STOP_SAVE)
                liveTrackLine?.setPoints(emptyList())
                mapView.invalidate()
                Toast.makeText(this, "轨迹已保存至轨迹库", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("丢弃记录") { _, _ ->
                sendServiceAction(TrackRecordingService.ACTION_DISCARD)
                liveTrackLine?.setPoints(emptyList())
                mapView.invalidate()
                Toast.makeText(this, "已丢弃本次记录", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("取消", null)
            .show()
    }

    private fun toggleMeasureMode() {
        isMeasureMode = !isMeasureMode
        if (isMeasureMode) {
            measurePointsWgs.clear()
            tvNavBanner.visibility = View.VISIBLE
            tvNavBanner.text = "测距/规划模式：点击地图连点算距离（再次点击尺子按钮保存或退出）"
        } else {
            if (measurePointsWgs.size >= 2) {
                AlertDialog.Builder(this)
                    .setTitle("退出测距模式")
                    .setMessage("是否将当前规划的 ${String.format(Locale.US, "%.2f", TrackFormats.distanceMeters(measurePointsWgs) / 1000.0)} km 路线保存到轨迹库？")
                    .setPositiveButton("存为路线") { _, _ ->
                        val t = SavedTrack(
                            id = UUID.randomUUID().toString(),
                            name = "规划路线 ${SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())}",
                            group = "路线规划",
                            colorHex = "#34C759",
                            points = measurePointsWgs.toList()
                        )
                        LocalStore.upsertTrack(this, t)
                        Toast.makeText(this, "已保存到轨迹库", Toast.LENGTH_SHORT).show()
                        clearMeasure()
                    }
                    .setNegativeButton("直接退出") { _, _ -> clearMeasure() }
                    .show()
            } else {
                clearMeasure()
            }
        }
    }

    private fun clearMeasure() {
        measurePointsWgs.clear()
        measureLine?.let { mapView.overlays.remove(it) }
        measureLine = null
        tvNavBanner.visibility = View.GONE
        mapView.invalidate()
    }

    private fun redrawMeasureLine() {
        measureLine?.let { mapView.overlays.remove(it) }
        val gcj = isCurrentMapGcj02()
        measureLine = Polyline(mapView).apply {
            outlinePaint.color = Color.parseColor("#FF9500")
            outlinePaint.strokeWidth = 8f
            setPoints(measurePointsWgs.map { CoordTransform.toDisplayGeoPoint(it.latitude, it.longitude, 0.0, gcj) })
        }
        mapView.overlays.add(measureLine)
        val distKm = TrackFormats.distanceMeters(measurePointsWgs) / 1000.0
        tvNavBanner.visibility = View.VISIBLE
        tvNavBanner.text = String.format(Locale.US, "测距：%d 个点 · 总长 %.2f km", measurePointsWgs.size, distKm)
        mapView.invalidate()
    }

    private fun showLayerSheetDialog() {
        val baseTypes = MapLayerType.values()
        val baseNames = baseTypes.map { it.displayName }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("切换底图（自动处理火星坐标）")
            .setSingleChoiceItems(baseNames, baseTypes.indexOf(currentLayer)) { d, which ->
                applyBaseLayer(baseTypes[which])
                d.dismiss()
            }
            .setNeutralButton("叠加图层") { _, _ -> showOverlayDialog() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showOverlayDialog() {
        val types = OverlayLayerType.values()
        val names = types.map { it.displayName }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择叠加图层")
            .setSingleChoiceItems(names, types.indexOf(currentOverlay)) { d, which ->
                applyOverlayLayer(types[which])
                d.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showOfflineDialog() {
        val box = mapView.boundingBox
        val minZ = maxOf(10, mapView.zoomLevelDouble.toInt())
        val maxZ = minOf(16, minZ + 3)
        val cm = CacheManager(mapView)
        val count = cm.possibleTilesInArea(box, minZ, maxZ)

        AlertDialog.Builder(this)
            .setTitle("离线地图缓存")
            .setMessage("当前底图：${currentLayer.displayName}\n下载级别：Z$minZ ~ Z$maxZ\n预计瓦片：约 $count 张\n\n支持导入 .mbtiles 离线包（点击右侧导入按钮选择）。")
            .setPositiveButton("下载当前视野") { _, _ ->
                Toast.makeText(this, "开始下载离线瓦片（约 $count 张）...", Toast.LENGTH_SHORT).show()
                cm.downloadAreaAsync(this, box, minZ, maxZ, object : CacheManager.CacheManagerCallback {
                    override fun onTaskComplete() {
                        runOnUiThread { Toast.makeText(this@MainActivity, "离线地图下载完成！", Toast.LENGTH_LONG).show() }
                    }
                    override fun updateProgress(p: Int, cur: Int, min: Int, max: Int) {}
                    override fun downloadStarted() {}
                    override fun setPossibleTilesInArea(t: Int) {}
                    override fun onTaskFailed(errors: Int) {
                        runOnUiThread { Toast.makeText(this@MainActivity, "下载完成（失败 $errors 张）", Toast.LENGTH_LONG).show() }
                    }
                })
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun handleImportUri(uri: Uri) {
        val name = uri.lastPathSegment ?: "import.gpx"
        if (name.lowercase(Locale.US).endsWith(".mbtiles")) {
            try {
                val mbtDir = File(filesDir, "mbtiles").apply { mkdirs() }
                val dest = File(mbtDir, "offline_${System.currentTimeMillis()}.mbtiles")
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                }
                val archive = ArchiveFileFactory.getArchiveFile(dest)
                if (archive != null) {
                    val offlineProvider = OfflineTileProvider(SimpleRegisterReceiver(this), arrayOf(dest))
                    mapView.tileProvider = offlineProvider
                    activeMbtilesPath = dest.absolutePath
                    mapView.invalidate()
                    Toast.makeText(this, "已加载 MBTiles 离线包：${dest.name}", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "MBTiles 加载失败：${e.message}", Toast.LENGTH_LONG).show()
            }
            return
        }

        try {
            val parsed = contentResolver.openInputStream(uri)?.use { TrackFormats.importAuto(name, it) }
            if (parsed == null || parsed.trackPoints.isEmpty()) {
                Toast.makeText(this, "未解析到有效轨迹点（支持 GPX/KML/KMZ/GeoJSON/TCX/MBTiles）", Toast.LENGTH_LONG).show()
                return
            }
            val saved = SavedTrack(
                id = UUID.randomUUID().toString(),
                name = parsed.name,
                group = "导入轨迹",
                colorHex = "#007AFF",
                points = parsed.trackPoints
            )
            LocalStore.upsertTrack(this, saved)
            if (parsed.waypoints.isNotEmpty()) {
                waypoints.addAll(parsed.waypoints)
                LocalStore.saveWaypoints(this, waypoints)
            }
            TrackRepository.selectedDisplayTrack = saved
            redrawAllGeometries()
            zoomToTrack(saved)
            Toast.makeText(this, "已导入「${saved.name}」并存入轨迹库", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "导入失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveGeoPhotoFromUri(uri: Uri) {
        val center = mapView.mapCenter as GeoPoint
        val (cLat, cLon) = CoordTransform.fromMapGeoPoint(center, isCurrentMapGcj02())
        val lat = TrackRepository.latestLat ?: cLat
        val lon = TrackRepository.latestLon ?: cLon
        val alt = TrackRepository.bestAltitude() ?: 0.0

        val etNote = EditText(this).apply { hint = "照片备注（如：垭口风景/水源位置）" }
        AlertDialog.Builder(this)
            .setTitle("添加地图照片打点")
            .setView(etNote)
            .setPositiveButton("保存") { _, _ ->
                try {
                    val photoDir = File(filesDir, "photos").apply { mkdirs() }
                    val out = File(photoDir, "photo_${System.currentTimeMillis()}.jpg")
                    contentResolver.openInputStream(uri)?.use { inp -> out.outputStream().use { inp.copyTo(it) } }
                    val gp = GeoPhoto(UUID.randomUUID().toString(), out.absolutePath, lat, lon, alt, etNote.text.toString().trim())
                    geoPhotos.add(gp)
                    LocalStore.savePhotos(this, geoPhotos)
                    reloadMarkers()
                    Toast.makeText(this, "照片已标记在地图上", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "保存照片失败：${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAddWaypointDialog(wgsLat: Double, wgsLon: Double) {
        val alt = TrackRepository.bestAltitude() ?: 0.0
        val categories = arrayOf("水源", "营地", "岔路口", "垭口/山顶", "补给点", "危险点")
        var selected = categories[0]
        val etName = EditText(this).apply { hint = "路点名称" }

        AlertDialog.Builder(this)
            .setTitle("添加户外路点 (WGS-84)")
            .setSingleChoiceItems(categories, 0) { _, w -> selected = categories[w] }
            .setView(etName)
            .setPositiveButton("保存") { _, _ ->
                val wp = HikeWaypoint(
                    id = UUID.randomUUID().toString(),
                    name = etName.text.toString().trim().ifBlank { selected },
                    category = selected,
                    latitude = wgsLat,
                    longitude = wgsLon,
                    altitude = alt
                )
                waypoints.add(wp)
                LocalStore.saveWaypoints(this, waypoints)
                reloadMarkers()
                Toast.makeText(this, "已保存路点：${wp.name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun sendEmergencySms() {
        val phone = prefs.getString("emergency_phone", "").orEmpty()
        val lat = TrackRepository.latestLat
        val lon = TrackRepository.latestLon
        val alt = TrackRepository.bestAltitude()?.toInt() ?: 0
        val coordText = if (lat != null && lon != null) {
            "WGS-84: ${String.format(Locale.US, "%.6f, %.6f", lat, lon)} (${CoordTransform.formatDms(lat, lon)})，海拔约 ${alt}m"
        } else {
            "暂未获取 GPS 定位"
        }
        val body = "【山野轨迹紧急求助】我在户外需要帮助，当前位置：$coordText"
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).apply {
            putExtra("sms_body", body)
        }
        startActivity(intent)
    }

    private fun reloadMarkers() {
        waypointMarkers.forEach { mapView.overlays.remove(it) }
        photoMarkers.forEach { mapView.overlays.remove(it) }
        waypointMarkers.clear()
        photoMarkers.clear()

        waypoints.clear()
        waypoints.addAll(LocalStore.loadWaypoints(this))
        geoPhotos.clear()
        geoPhotos.addAll(LocalStore.loadPhotos(this))

        val gcj = isCurrentMapGcj02()
        for (wp in waypoints) {
            val m = Marker(mapView).apply {
                position = CoordTransform.toDisplayGeoPoint(wp.latitude, wp.longitude, wp.altitude, gcj)
                title = "[${wp.category}] ${wp.name}"
                snippet = "海拔 ${wp.altitude.toInt()}m · ${String.format(Locale.US, "%.5f, %.5f", wp.latitude, wp.longitude)}"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_waypoint)
            }
            waypointMarkers.add(m)
            mapView.overlays.add(m)
        }

        for (ph in geoPhotos) {
            val m = Marker(mapView).apply {
                position = CoordTransform.toDisplayGeoPoint(ph.latitude, ph.longitude, ph.altitude, gcj)
                title = "照片打点"
                snippet = ph.note.ifBlank { "海拔 ${ph.altitude.toInt()}m" }
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_photo_pin)
            }
            photoMarkers.add(m)
            mapView.overlays.add(m)
        }
        mapView.invalidate()
    }

    private fun redrawAllGeometries() {
        reloadMarkers()
        displayTrackLines.forEach { mapView.overlays.remove(it) }
        displayTrackLines.clear()

        val gcj = isCurrentMapGcj02()
        val trackToDraw = TrackRepository.activeNavTrack ?: TrackRepository.selectedDisplayTrack
        if (trackToDraw != null && trackToDraw.points.size >= 2) {
            val poly = Polyline(mapView).apply {
                outlinePaint.color = runCatching { Color.parseColor(trackToDraw.colorHex) }.getOrDefault(Color.parseColor("#007AFF"))
                outlinePaint.strokeWidth = 9f
                setPoints(trackToDraw.points.map { CoordTransform.toDisplayGeoPoint(it.latitude, it.longitude, it.altitude, gcj) })
            }
            displayTrackLines.add(poly)
            mapView.overlays.add(poly)
        }
        mapView.invalidate()
    }

    private fun zoomToTrack(track: SavedTrack) {
        if (track.points.size < 2) return
        val gcj = isCurrentMapGcj02()
        val box = BoundingBox.fromGeoPointsSafe(
            track.points.map { CoordTransform.toDisplayGeoPoint(it.latitude, it.longitude, it.altitude, gcj) }
        )
        mapView.zoomToBoundingBox(box, true, 90)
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
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) enableLocationFeatures() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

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
            val last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            last?.let { onLocationChanged(it) }
        } catch (_: SecurityException) {
        }
    }

    override fun onLocationChanged(location: Location) {
        TrackRepository.latestLat = location.latitude
        TrackRepository.latestLon = location.longitude
        if (location.hasAltitude()) TrackRepository.latestGpsAltitude = location.altitude
        TrackRepository.latestAccuracy = location.accuracy
        TrackRepository.latestSpeedKmh = location.speed * 3.6

        if (!hasCenteredOnce && followLocation) {
            hasCenteredOnce = true
            centerOnUser()
        }
        updateCoordChip()
    }

    private fun centerOnUser() {
        val lat = TrackRepository.latestLat
        val lon = TrackRepository.latestLon
        if (lat != null && lon != null) {
            mapView.controller.animateTo(CoordTransform.toDisplayGeoPoint(lat, lon, 0.0, isCurrentMapGcj02()))
            if (mapView.zoomLevelDouble < 15.0) mapView.controller.setZoom(15.5)
        } else {
            Toast.makeText(this, "正在搜索 GPS 卫星...", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateCoordChip() {
        val lat = TrackRepository.latestLat
        val lon = TrackRepository.latestLon
        if (lat == null || lon == null) {
            tvCoordChip.text = "${currentLayer.displayName.substringBefore(" ")} · 等待定位"
            return
        }
        val str = if (useDmsFormat) CoordTransform.formatDms(lat, lon)
        else String.format(Locale.US, "%.5f, %.5f", lat, lon)
        val acc = TrackRepository.latestAccuracy?.let { " ±${it.toInt()}m" } ?: ""
        tvCoordChip.text = "$str$acc"
    }

    private fun refreshHudAndOverlays() {
        val alt = TrackRepository.bestAltitude()
        tvAltitude.text = if (alt != null) "${alt.toInt()} m" else "-- m"
        tvAltSource.text = if (TrackRepository.usingBarometer && TrackRepository.latestBaroAltitude != null) "气压海拔" else "GPS海拔"

        val pts = TrackRepository.recordedPoints.toList()
        val distKm = TrackFormats.distanceMeters(pts) / 1000.0
        val (gain, _, _) = TrackFormats.elevationStats(pts)
        tvDistance.text = String.format(Locale.US, "%.2f km", distKm)
        tvAscent.text = "+${gain.toInt()} m"

        val sec = TrackRepository.currentElapsedMs() / 1000
        tvDuration.text = String.format(Locale.US, "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)

        if (pts.isNotEmpty()) {
            val gcj = isCurrentMapGcj02()
            liveTrackLine?.setPoints(pts.map { CoordTransform.toDisplayGeoPoint(it.latitude, it.longitude, it.altitude, gcj) })
            mapView.invalidate()
        }

        val nav = TrackRepository.activeNavTrack
        if (!isMeasureMode && nav != null && nav.points.isNotEmpty()) {
            val lat = TrackRepository.latestLat
            val lon = TrackRepository.latestLon
            if (lat != null && lon != null) {
                val (offDist, nearestIdx) = TrackFormats.minDistanceToTrackMeters(lat, lon, nav.points)
                val remKm = TrackFormats.distanceMeters(nav.points.subList(nearestIdx, nav.points.size)) / 1000.0
                val threshold = prefs.getInt("off_track_meters", 60)
                tvNavBanner.visibility = View.VISIBLE
                tvNavBanner.text = if (offDist > threshold) {
                    String.format(Locale.US, "⚠ 已偏离路线 %.0f m！剩余 %.2f km", offDist, remKm)
                } else {
                    String.format(Locale.US, "导航中：剩余 %.2f km（偏离 %.0f m）", remKm, offDist)
                }
            }
        }

        when (TrackRepository.state) {
            TrackRepository.State.IDLE -> {
                btnRecordMain.text = "开始记录"
                btnRecordMain.setBackgroundColor(ContextCompat.getColor(this, R.color.ios_green))
                btnPause.visibility = View.GONE
                btnFinish.visibility = View.GONE
            }
            TrackRepository.State.RECORDING -> {
                btnRecordMain.text = "记录中..."
                btnRecordMain.setBackgroundColor(ContextCompat.getColor(this, R.color.ios_blue))
                btnPause.visibility = View.VISIBLE
                btnPause.text = "暂停"
                btnFinish.visibility = View.VISIBLE
            }
            TrackRepository.State.PAUSED -> {
                btnRecordMain.text = "继续记录"
                btnRecordMain.setBackgroundColor(ContextCompat.getColor(this, R.color.ios_green))
                btnPause.visibility = View.VISIBLE
                btnPause.text = "已暂停"
                btnFinish.visibility = View.VISIBLE
            }
        }
        updateCoordChip()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        redrawAllGeometries()
        TrackRepository.selectedDisplayTrack?.let { zoomToTrack(it) }
        uiHandler.post(uiRefreshRunnable)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(uiRefreshRunnable)
        mapView.onPause()
    }

    override fun onDestroy() {
        try { locationManager.removeUpdates(this) } catch (_: Exception) {}
        super.onDestroy()
    }
}
