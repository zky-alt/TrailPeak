package com.trailpeak.hikemap

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import btools.routingapp.IBRouterService
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.floor

enum class BRouterProfile(val displayName: String, val profileId: String) {
    HIKING("徒步 (Hiking)", "hiking-beta"),
    TREKKING("爬山/越野 (Trekking)", "trekking"),
    MTB("山地车 (MTB)", "mtb-zosse"),
    CYCLING("公路骑行 (Fastbike)", "fastbike")
}

/**
 * BRouter 路线规划引擎：
 * 1. 优先通过官方 AIDL (btools.routingapp.IBRouterService) 调用本机离线 BRouter 服务；
 * 2. 若未安装 BRouter App 或离线区块缺失，自动回退至 brouter.de 在线算路接口；
 * 3. 内置 5°×5° 九宫格 .rd5 路由区块管理与断点续传下载器。
 */
object BRouterEngine {

    fun segmentsDir(context: Context): File = File(context.filesDir, "brouter_segments4").apply { mkdirs() }

    fun segmentNameFor(lat: Double, lon: Double): String {
        val lonBase = (floor(lon / 5.0) * 5).toInt()
        val latBase = (floor(lat / 5.0) * 5).toInt()
        val ew = if (lonBase >= 0) "E" else "W"
        val ns = if (latBase >= 0) "N" else "S"
        return "${ew}${kotlin.math.abs(lonBase)}_${ns}${kotlin.math.abs(latBase)}.rd5"
    }

    fun nineGridSegments(centerLat: Double, centerLon: Double): List<String> {
        val list = mutableListOf<String>()
        for (dLat in -5..5 step 5) {
            for (dLon in -5..5 step 5) {
                list.add(segmentNameFor(centerLat + dLat, centerLon + dLon))
            }
        }
        return list.distinct()
    }

    fun downloadSegment(context: Context, segName: String, onProgress: (Int) -> Unit): Result<File> {
        return try {
            val dest = File(segmentsDir(context), segName)
            val tmp = File(segmentsDir(context), "$segName.part")
            val existing = if (tmp.exists()) tmp.length() else 0L

            val conn = (URL("https://brouter.de/brouter/segments4/$segName").openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
            }
            val code = conn.responseCode
            val total = conn.contentLengthLong + if (code == 206) existing else 0L
            val append = (code == 206)

            conn.inputStream.use { inp ->
                java.io.FileOutputStream(tmp, append).use { out ->
                    val buf = ByteArray(16384)
                    var copied = if (append) existing else 0L
                    var read: Int
                    while (inp.read(buf).also { read = it } != -1) {
                        out.write(buf, 0, read)
                        copied += read
                        if (total > 0) onProgress(((copied * 100) / total).toInt().coerceIn(0, 100))
                    }
                }
            }
            if (dest.exists()) dest.delete()
            tmp.renameTo(dest)
            Result.success(dest)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun computeRoute(
        context: Context,
        waypointsWgs: List<TrackPoint>,
        profile: BRouterProfile
    ): Result<List<TrackPoint>> {
        if (waypointsWgs.size < 2) return Result.failure(IllegalArgumentException("至少需要起点和终点"))

        val lonlats = waypointsWgs.joinToString("|") {
            String.format(Locale.US, "%.6f,%.6f", it.longitude, it.latitude)
        }

        // 1. Try local offline BRouter Android Service via AIDL
        val offlineGpx = tryOfflineAidl(context, lonlats, profile.profileId)
        if (offlineGpx != null && offlineGpx.contains("<gpx")) {
            val parsed = TrackFormats.importGpx(ByteArrayInputStream(offlineGpx.toByteArray()), "BRouter")
            if (parsed.trackPoints.size >= 2) {
                return Result.success(DemElevationEngine.enrichTrackWithDem(context, parsed.trackPoints))
            }
        }

        // 2. Fallback to BRouter online routing API
        return try {
            val urlStr = "https://brouter.de/brouter?lonlats=$lonlats&profile=${profile.profileId}&alternativeidx=0&format=gpx"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 20000
                setRequestProperty("User-Agent", "TrailPeak-Android/3.0")
            }
            if (conn.responseCode != 200) {
                return Result.failure(RuntimeException("BRouter 算路服务返回 HTTP ${conn.responseCode}"))
            }
            val gpxText = conn.inputStream.bufferedReader().readText()
            val parsed = TrackFormats.importGpx(ByteArrayInputStream(gpxText.toByteArray()), "BRouter")
            if (parsed.trackPoints.size >= 2) {
                Result.success(DemElevationEngine.enrichTrackWithDem(context, parsed.trackPoints))
            } else {
                Result.failure(RuntimeException("未生成有效山路轨迹，可检查起终点是否在道路附近"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun tryOfflineAidl(context: Context, lonlats: String, profileId: String): String? {
        val latch = CountDownLatch(1)
        var service: IBRouterService? = null
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = IBRouterService.Stub.asInterface(binder)
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }
        return try {
            val intent = Intent().setClassName("btools.routingapp", "btools.routingapp.BRouterService")
            val bound = context.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            if (!bound) return null
            latch.await(2500, TimeUnit.MILLISECONDS)
            val svc = service ?: return null
            val bundle = Bundle().apply {
                putString("lonlats", lonlats)
                putString("profile", profileId)
                putString("trackFormat", "gpx")
            }
            svc.getTrackFromParams(bundle)
        } catch (_: Exception) {
            null
        } finally {
            try { context.unbindService(conn) } catch (_: Exception) {}
        }
    }
}
