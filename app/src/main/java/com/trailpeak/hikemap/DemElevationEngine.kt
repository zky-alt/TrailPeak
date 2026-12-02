package com.trailpeak.hikemap

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.toDegrees

/**
 * 本地 SRTM .hgt (1弧秒 3601x3601 / 3弧秒 1201x1201) 离线高程与坡度引擎。
 * 将 .hgt 文件导入到 app/files/dem/ 目录后，支持完全离线查询任意点海拔、坡度并修正轨迹高程。
 */
object DemElevationEngine {

    fun demDir(context: Context): File = File(context.filesDir, "dem").apply { mkdirs() }

    fun listHgtFiles(context: Context): List<File> {
        return demDir(context).listFiles { f -> f.isFile && f.name.lowercase(Locale.US).endsWith(".hgt") }
            ?.sortedBy { it.name } ?: emptyList()
    }

    fun tileNameFor(lat: Double, lon: Double): String {
        val latFloor = floor(lat).toInt()
        val lonFloor = floor(lon).toInt()
        val ns = if (latFloor >= 0) "N" else "S"
        val ew = if (lonFloor >= 0) "E" else "W"
        return String.format(Locale.US, "%s%02d%s%03d.hgt", ns, kotlin.math.abs(latFloor), ew, kotlin.math.abs(lonFloor))
    }

    fun getElevation(context: Context, lat: Double, lon: Double): Double? {
        val file = File(demDir(context), tileNameFor(lat, lon))
        if (!file.exists()) return null

        val size = file.length()
        val dim = when (size) {
            3601L * 3601L * 2L -> 3601
            1201L * 1201L * 2L -> 1201
            else -> return null
        }

        val latFrac = lat - floor(lat)
        val lonFrac = lon - floor(lon)
        val rowF = (1.0 - latFrac) * (dim - 1)
        val colF = lonFrac * (dim - 1)

        val r0 = floor(rowF).toInt().coerceIn(0, dim - 2)
        val c0 = floor(colF).toInt().coerceIn(0, dim - 2)
        val dr = rowF - r0
        val dc = colF - c0

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val h00 = readSample(raf, dim, r0, c0) ?: return null
                val h01 = readSample(raf, dim, r0, c0 + 1) ?: h00
                val h10 = readSample(raf, dim, r0 + 1, c0) ?: h00
                val h11 = readSample(raf, dim, r0 + 1, c0 + 1) ?: h00
                val top = h00 * (1.0 - dc) + h01 * dc
                val bot = h10 * (1.0 - dc) + h11 * dc
                top * (1.0 - dr) + bot * dr
            }
        } catch (_: Exception) {
            null
        }
    }

    fun getSlopeDegrees(context: Context, lat: Double, lon: Double): Double? {
        val d = 0.0003 // ~33m offset
        val hN = getElevation(context, lat + d, lon) ?: return null
        val hS = getElevation(context, lat - d, lon) ?: return null
        val hE = getElevation(context, lat, lon + d) ?: return null
        val hW = getElevation(context, lat, lon - d) ?: return null

        val dy = 2.0 * d * 111320.0
        val dx = 2.0 * d * 111320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.1)
        val dzdy = (hN - hS) / dy
        val dzdx = (hE - hW) / dx
        return toDegrees(atan(hypot(dzdx, dzdy)))
    }

    fun enrichTrackWithDem(context: Context, points: List<TrackPoint>): List<TrackPoint> {
        if (listHgtFiles(context).isEmpty()) return points
        return points.map { p ->
            val demAlt = getElevation(context, p.latitude, p.longitude)
            if (demAlt != null) p.copy(altitude = demAlt) else p
        }
    }

    private fun readSample(raf: RandomAccessFile, dim: Int, row: Int, col: Int): Double? {
        val offset = ((row.toLong() * dim.toLong()) + col.toLong()) * 2L
        raf.seek(offset)
        val b1 = raf.read()
        val b2 = raf.read()
        if (b1 < 0 || b2 < 0) return null
        val signed = ((b1 shl 8) or b2).toShort().toInt()
        if (signed == -32768) return null // SRTM void value
        return signed.toDouble()
    }
}
