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
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.mapsforge.MapsForgeTileProvider
import org.osmdroid.mapsforge.MapsForgeTileSource
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.modules.ArchiveFileFactory
import org.osmdroid.tileprovider.modules.OfflineTileProvider
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.ScaleBarOverlay
import org.osmdroid.views.overlay.TilesOverlay
import org.osmdroid.views.overlay.compass.CompassOverlay
import org.osmdroid.views.overlay.compass.InternalCompassOrientationProvider
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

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
    private var clusterOverlay: ClusterMarkerOverlay? = null
    private var liveTrackLine: Polyline? = null
    private val displayTrackLines = mutableListOf<Polyline>()

    private var isMeasureMode = false
    private var selectedBRouterProfile = BRouterProfile.HIKING
    private val measurePointsWgs = mutableListOf<TrackPoint>()
    private var measureLine: Polyline? = null

    private var currentLayer = MapLayerType.AMAP_SATELLITE
    private var currentOverlay = OverlayLayerType.NONE
    private var useDmsFormat = false
    private var followLocation = true
    private var headingUpMode = false
    private var activeOfflinePackPath: String? = null

    private val waypoints = mutableListOf<HikeWaypoint>()
    private val geoPhotos = mutableListOf<GeoPhoto>()

    private lateinit var locationManager: LocationManager
    private var hasCenteredOnce = false
    private val prefs by lazy { getSharedPreferences("trailpeak_prefs", Context.MODE_PRIVATE) }
    private val uiHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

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

        AndroidGraphicFactory.createInstance(application)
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
        if (activeOfflinePackPath != null) {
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

        // Two-finger rotation gesture support
        mapView.overlays.add(RotationGestureOverlay(mapView).apply { isEnabled = true })

        val eventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                if (isMeasureMode) {
                    val (wLat, wLon) = CoordTransform.fromMapGeoPoint(p, isCurrentMapGcj02())
                    val demAlt = DemElevationEngine.getElevation(this@MainActivity, wLat, wLon) ?: 0.0
                    measurePointsWgs.add(TrackPoint(wLat, wLon, demAlt))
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

        clusterOverlay = ClusterMarkerOverlay { item ->
            AlertDialog.Builder(this)
                .setTitle(item.title)
                .setMessage(item.snippet)
                .setPositiveButton("确定", null)
                .show()
        }
        mapView.overlays.add(clusterOverlay)
    }

    private fun applyBaseLayer(layer: MapLayerType) {
        val token = prefs.getString("tianditu_token", "").orEmpty()
        if (layer.requiresTiandituToken && token.isBlank()) {
            Toast.makeText(this, "请先在设置中填写天地图 Token", Toast.LENGTH_LONG).show()
            return
        }
        activeOfflinePackPath = null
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
        findViewById<ImageButton>(R.id.btnMyLocation).setOnLongClickListener {
            headingUpMode = !headingUpMode
            if (!headingUpMode) mapView.mapOrientation = 0f
            Toast.makeText(this, if (headingUpMode) "已开启地图随航向旋转" else "已恢复正北朝上", Toast.LENGTH_SHORT).show()
            true
        }
        findViewById<ImageButton>(R.id.btnMeasure).setOnClickListener { showMeasureOrBRouterMenu() }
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

    private fun showMeasureOrBRouterMenu() {
        if (!isMeasureMode) {
            isMeasureMode = true
            measurePointsWgs.clear()
            tvNavBanner.visibility = View.VISIBLE
            tvNavBanner.text = "规划/测距模式：点击地图打点，再点尺子可调用 BRouter 算路或保存"
            return
        }

        val options = arrayOf(
            "BRouter 自动沿山路规划（${selectedBRouterProfile.displayName}）",
            "切换 BRouter 运动画像（徒步/爬山/山地车/骑行）",
            "下载 BRouter 九宫格离线路由数据 (.rd5)",
            "直接将连点存为路线",
            "退出测距/规划模式"
        )
        AlertDialog.Builder(this)
            .setTitle("路线规划与测距工具")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> runBRouterPlanning()
                    1 -> chooseBRouterProfile()
                    2 -> showBRouterNineGridDialog()
                    3 -> saveManualMeasureAsTrack()
                    4 -> {
                        isMeasureMode = false
                        clearMeasure()
                    }
                }
            }
            .show()
    }

    private fun chooseBRouterProfile() {
        val profiles = BRouterProfile.values()
        AlertDialog.Builder(this)
            .setTitle("选择 BRouter 算路画像")
            .setSingleChoiceItems(profiles.map { it.displayName }.toTypedArray(), profiles.indexOf(selectedBRouterProfile)) { d, w ->
                selectedBRouterProfile = profiles[w]
                Toast.makeText(this, "已切换为：${selectedBRouterProfile.displayName}", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .show()
    }

    private fun runBRouterPlanning() {
        if (measurePointsWgs.size < 2) {
            Toast.makeText(this, "请先在地图上点击至少 2 个点（起点和终点）", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "正在调用 BRouter 计算山路路线...", Toast.LENGTH_SHORT).show()
        val ptsCopy = measurePointsWgs.toList()
        ioExecutor.execute {
            val result = BRouterEngine.computeRoute(this, ptsCopy, selectedBRouterProfile)
            runOnUiThread {
                result.onSuccess { routePts ->
                    val distKm = TrackFormats.distanceMeters(routePts) / 1000.0
                    val (gain, _, _) = TrackFormats.elevationStats(routePts)
                    val saved = SavedTrack(
                        id = UUID.randomUUID().toString(),
                        name = "BRouter ${selectedBRouterProfile.displayName.substringBefore(" ")} ${SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())}",
                        group = "路线规划",
                        colorHex = "#34C759",
                        points = routePts
                    )
                    LocalStore.upsertTrack(this, saved)
                    TrackRepository.selectedDisplayTrack = saved
                    TrackRepository.activeNavTrack = saved
                    isMeasureMode = false
                    clearMeasure()
                    redrawAllGeometries()
                    zoomToTrack(saved)
                    Toast.makeText(
                        this,
                        String.format(Locale.US, "BRouter 规划完成：%.2f km，爬升 +%dm（已开启偏航导航）", distKm, gain.toInt()),
                        Toast.LENGTH_LONG
                    ).show()
                }.onFailure { err ->
                    Toast.makeText(this, "BRouter 算路失败：${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showBRouterNineGridDialog() {
        val center = mapView.mapCenter as GeoPoint
        val (wLat, wLon) = CoordTransform.fromMapGeoPoint(center, isCurrentMapGcj02())
        val grid = BRouterEngine.nineGridSegments(wLat, wLon)
        val existing = BRouterEngine.segmentsDir(this).list()?.toSet() ?: emptySet()
        val labels = grid.map { seg -> if (seg in existing) "$seg (已下载)" else seg }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("BRouter 九宫格离线区块 (.rd5)")
            .setItems(labels) { _, which ->
                val seg = grid[which]
                Toast.makeText(this, "开始下载 $seg（支持断点续传）...", Toast.LENGTH_SHORT).show()
                ioExecutor.execute {
                    val res = BRouterEngine.downloadSegment(this, seg) {}
                    runOnUiThread {
                        res.onSuccess { Toast.makeText(this, "区块 $seg 下载完成", Toast.LENGTH_LONG).show() }
                            .onFailure { Toast.makeText(this, "下载失败：${it.message}", Toast.LENGTH_LONG).show() }
                    }
                }
            }
            .setPositiveButton("一键下载九宫格") { _, _ ->
                Toast.makeText(this, "后台依次下载 ${grid.size} 个 .rd5 区块...", Toast.LENGTH_LONG).show()
                ioExecutor.execute {
                    var ok = 0
                    for (seg in grid) {
                        if (BRouterEngine.downloadSegment(this, seg) {}.isSuccess) ok++
                    }
                    runOnUiThread { Toast.makeText(this, "九宫格区块下载完成：$ok/${grid.size}", Toast.LENGTH_LONG).show() }
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun saveManualMeasureAsTrack() {
        if (measurePointsWgs.size >= 2) {
            val enriched = DemElevationEngine.enrichTrackWithDem(this, measurePointsWgs)
            val t = SavedTrack(
                id = UUID.randomUUID().toString(),
                name = "手动规划 ${SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())}",
                group = "路线规划",
                colorHex = "#34C759",
                points = enriched
            )
            LocalStore.upsertTrack(this, t)
            Toast.makeText(this, "已保存到轨迹库", Toast.LENGTH_SHORT).show()
        }
        isMeasureMode = false
        clearMeasure()
    }

    private fun confirmFinishOrDiscard() {
        AlertDialog.Builder(this)
            .setTitle("结束本次记录")
            .setMessage("选择「保存」将写入轨迹库；选择「丢弃」将清除本次记录。")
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
        tvNavBanner.text = String.format(Locale.US, "已选 %d 点 · 直线 %.2f km（点尺子可调用 BRouter 算路）", measurePointsWgs.size, distKm)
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
        val demCount = DemElevationEngine.listHgtFiles(this).size

        AlertDialog.Builder(this)
            .setTitle("离线地图与本地 DEM")
            .setMessage(
                "当前底图：${currentLayer.displayName}\n" +
                    "缓存级别：Z$minZ ~ Z$maxZ（约 $count 张瓦片）\n" +
                    "已导入本地 DEM (.hgt)：$demCount 个\n\n" +
                    "点击右侧「导入」按钮可加载：.map (Mapsforge 矢量离线图)、.mbtiles、.hgt (SRTM 高程) 以及 .fit/.gpx/.kml/.kmz/.geojson/.tcx。"
            )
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
        val lower = name.lowercase(Locale.US)

        // 1. Mapsforge .map offline vector map
        if (lower.endsWith(".map")) {
            try {
                val mapDir = File(filesDir, "mapsforge").apply { mkdirs() }
                val dest = File(mapDir, "vector_${System.currentTimeMillis()}.map")
                contentResolver.openInputStream(uri)?.use { inp -> dest.outputStream().use { inp.copyTo(it) } }
                MapsForgeTileSource.createInstance(application)
                val mfSource = MapsForgeTileSource.createFromFiles(arrayOf(dest))
                val mfProvider = MapsForgeTileProvider(SimpleRegisterReceiver(this), mfSource, null)
                mapView.tileProvider = mfProvider
                activeOfflinePackPath = dest.absolutePath
                mapView.invalidate()
                Toast.makeText(this, "已加载 Mapsforge 离线矢量地图！", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Mapsforge 加载失败：${e.message}", Toast.LENGTH_LONG).show()
            }
            return
        }

        // 2. SRTM .hgt DEM elevation file
        if (lower.endsWith(".hgt")) {
            try {
                val fileName = name.substringAfterLast('/')
                val dest = File(DemElevationEngine.demDir(this), fileName)
                contentResolver.openInputStream(uri)?.use { inp -> dest.outputStream().use { inp.copyTo(it) } }
                Toast.makeText(this, "已导入本地 DEM 高程文件：$fileName", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "DEM 导入失败：${e.message}", Toast.LENGTH_LONG).show()
            }
            return
        }

        // 3. MBTiles offline tile archive
        if (lower.endsWith(".mbtiles")) {
            try {
                val mbtDir = File(filesDir, "mbtiles").apply { mkdirs() }
                val dest = File(mbtDir, "offline_${System.currentTimeMillis()}.mbtiles")
                contentResolver.openInputStream(uri)?.use { inp -> dest.outputStream().use { inp.copyTo(it) } }
                val archive = ArchiveFileFactory.getArchiveFile(dest)
                if (archive != null) {
                    val offlineProvider = OfflineTileProvider(SimpleRegisterReceiver(this), arrayOf(dest))
                    mapView.tileProvider = offlineProvider
                    activeOfflinePackPath = dest.absolutePath
                    mapView.invalidate()
                    Toast.makeText(this, "已加载 MBTiles 离线包：${dest.name}", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "MBTiles 加载失败：${e.message}", Toast.LENGTH_LONG).show()
            }
            return
        }

        // 4. Tracks: GPX / KML / KMZ / GeoJSON / TCX / FIT
        try {
            val parsed = contentResolver.openInputStream(uri)?.use { TrackFormats.importAuto(name, it) }
            if (parsed == null || parsed.trackPoints.isEmpty()) {
                Toast.makeText(this, "未解析到有效轨迹（支持 GPX/KML/KMZ/GeoJSON/TCX/FIT/MAP/MBTiles/HGT）", Toast.LENGTH_LONG).show()
                return
            }
            val saved = SavedTrack(
                id = UUID.randomUUID().toString(),
                name = parsed.name,
                group = "导入轨迹",
                colorHex = "#007AFF",
                points = DemElevationEngine.enrichTrackWithDem(this, parsed.trackPoints)
            )
            LocalStore.upsertTrack(this, saved)
            if (parsed.waypoints.isNotEmpty()) {
                waypoints.addAll(parsed.waypoints)
                LocalStore.saveWaypoints(this, waypoints)
            }
            TrackRepository.selectedDisplayTrack = saved
            redrawAllGeometries()
            zoomToTrack(saved)
            Toast.makeText(this, "已导入「${saved.name}」（${saved.points.size}点）并存入轨迹库", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "导入失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveGeoPhotoFromUri(uri: Uri) {
        val center = mapView.mapCenter as GeoPoint
        val (cLat, cLon) = CoordTransform.fromMapGeoPoint(center, isCurrentMapGcj02())
        val lat = TrackRepository.latestLat ?: cLat
        val lon = TrackRepository.latestLon ?: cLon
        val alt = DemElevationEngine.getElevation(this, lat, lon) ?: TrackRepository.bestAltitude() ?: 0.0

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
                    Toast.makeText(this, "照片已标记在地图上（拉远自动聚合）", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "保存照片失败：${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAddWaypointDialog(wgsLat: Double, wgsLon: Double) {
        val demAlt = DemElevationEngine.getElevation(this, wgsLat, wgsLon)
        val slope = DemElevationEngine.getSlopeDegrees(this, wgsLat, wgsLon)
        val alt = demAlt ?: TrackRepository.bestAltitude() ?: 0.0
        val slopeInfo = slope?.let { String.format(Locale.US, " · 坡度 %.1f°", it) } ?: ""

        val categories = arrayOf("水源", "营地", "岔路口", "垭口/山顶", "补给点", "危险点")
        var selected = categories[0]
        val etName = EditText(this).apply { hint = "路点名称" }

        AlertDialog.Builder(this)
            .setTitle("添加路点（海拔 ${alt.toInt()}m$slopeInfo）")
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
        waypoints.clear()
        waypoints.addAll(LocalStore.loadWaypoints(this))
        geoPhotos.clear()
        geoPhotos.addAll(LocalStore.loadPhotos(this))

        val gcj = isCurrentMapGcj02()
        val items = mutableListOf<ClusterItem>()
        for (wp in waypoints) {
            items.add(
                ClusterItem(
                    title = "[${wp.category}] ${wp.name}",
                    snippet = "海拔 ${wp.altitude.toInt()}m · ${String.format(Locale.US, "%.5f, %.5f", wp.latitude, wp.longitude)}",
                    geoPoint = CoordTransform.toDisplayGeoPoint(wp.latitude, wp.longitude, wp.altitude, gcj),
                    isPhoto = false
                )
            )
        }
        for (ph in geoPhotos) {
            items.add(
                ClusterItem(
                    title = "地理照片",
                    snippet = "${ph.note.ifBlank { "无备注" }}\n海拔 ${ph.altitude.toInt()}m · ${String.format(Locale.US, "%.5f, %.5f", ph.latitude, ph.longitude)}",
                    geoPoint = CoordTransform.toDisplayGeoPoint(ph.latitude, ph.longitude, ph.altitude, gcj),
                    isPhoto = true
                )
            )
        }
        clusterOverlay?.setItems(items)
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

        if (headingUpMode && location.hasBearing() && location.speed > 0.5f) {
            mapView.mapOrientation = -location.bearing
        }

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
        val slope = DemElevationEngine.getSlopeDegrees(this, lat, lon)?.let { String.format(Locale.US, " · 坡度%.0f°", it) } ?: ""
        val acc = TrackRepository.latestAccuracy?.let { " ±${it.toInt()}m" } ?: ""
        tvCoordChip.text = "$str$acc$slope"
    }

    private fun refreshHudAndOverlays() {
        val lat = TrackRepository.latestLat
        val lon = TrackRepository.latestLon
        val demAlt = if (lat != null && lon != null) DemElevationEngine.getElevation(this, lat, lon) else null
        val alt = TrackRepository.bestAltitude() ?: demAlt
        tvAltitude.text = if (alt != null) "${alt.toInt()} m" else "-- m"
        tvAltSource.text = when {
            TrackRepository.usingBarometer && TrackRepository.latestBaroAltitude != null -> "气压海拔"
            demAlt != null -> "DEM海拔"
            else -> "GPS海拔"
        }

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
        ioExecutor.shutdown()
        super.onDestroy()
    }
}
