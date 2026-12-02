package com.trailpeak.hikemap

import org.osmdroid.util.GeoPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object CoordTransform {
    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323

    fun outOfChina(lat: Double, lon: Double): Boolean {
        return lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271
    }

    fun wgs84ToGcj02(lat: Double, lon: Double): Pair<Double, Double> {
        if (outOfChina(lat, lon)) return Pair(lat, lon)
        var dLat = transformLat(lon - 105.0, lat - 35.0)
        var dLon = transformLon(lon - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
        dLon = (dLon * 180.0) / (A / sqrtMagic * cos(radLat) * PI)
        return Pair(lat + dLat, lon + dLon)
    }

    fun gcj02ToWgs84(lat: Double, lon: Double): Pair<Double, Double> {
        if (outOfChina(lat, lon)) return Pair(lat, lon)
        val (gLat, gLon) = wgs84ToGcj02(lat, lon)
        return Pair(lat * 2 - gLat, lon * 2 - gLon)
    }

    fun toDisplayGeoPoint(wgsLat: Double, wgsLon: Double, alt: Double, useGcj02: Boolean): GeoPoint {
        return if (useGcj02) {
            val (gLat, gLon) = wgs84ToGcj02(wgsLat, wgsLon)
            GeoPoint(gLat, gLon, alt)
        } else {
            GeoPoint(wgsLat, wgsLon, alt)
        }
    }

    fun fromMapGeoPoint(mapPt: GeoPoint, useGcj02: Boolean): Pair<Double, Double> {
        return if (useGcj02) {
            gcj02ToWgs84(mapPt.latitude, mapPt.longitude)
        } else {
            Pair(mapPt.latitude, mapPt.longitude)
        }
    }

    fun formatDms(lat: Double, lon: Double): String {
        return "${toDms(lat, "N", "S")} ${toDms(lon, "E", "W")}"
    }

    private fun toDms(value: Double, pos: String, neg: String): String {
        val hemi = if (value >= 0) pos else neg
        val absVal = abs(value)
        val deg = absVal.toInt()
        val minFull = (absVal - deg) * 60.0
        val min = minFull.toInt()
        val sec = (minFull - min) * 60.0
        return String.format("%d°%02d'%04.1f\"%s", deg, min, sec, hemi)
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLon(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}
