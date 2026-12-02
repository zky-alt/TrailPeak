package com.trailpeak.hikemap

import android.location.Location
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

object GpxUtils {

    private val isoFormat: SimpleDateFormat
        get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

    fun parseGpx(inputStream: InputStream): ParsedGpx {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(inputStream, "UTF-8")

        val trackPoints = mutableListOf<TrackPoint>()
        val waypoints = mutableListOf<HikeWaypoint>()
        var trackName = "导入轨迹"

        var eventType = parser.eventType
        var currentTag = ""
        var inTrkPt = false
        var inWpt = false
        var lat = 0.0
        var lon = 0.0
        var ele = 0.0
        var wptName = "航点"
        var wptDesc = ""

        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name.lowercase(Locale.US)
                    when (currentTag) {
                        "trkpt", "rtept" -> {
                            inTrkPt = true
                            lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: 0.0
                            lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: 0.0
                            ele = 0.0
                        }
                        "wpt" -> {
                            inWpt = true
                            lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: 0.0
                            lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: 0.0
                            ele = 0.0
                            wptName = "航点"
                            wptDesc = ""
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        when {
                            inTrkPt && currentTag == "ele" -> ele = text.toDoubleOrNull() ?: 0.0
                            inWpt && currentTag == "ele" -> ele = text.toDoubleOrNull() ?: 0.0
                            inWpt && currentTag == "name" -> wptName = text
                            inWpt && currentTag == "desc" -> wptDesc = text
                            !inTrkPt && !inWpt && currentTag == "name" -> trackName = text
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase(Locale.US)) {
                        "trkpt", "rtept" -> {
                            if (inTrkPt) {
                                trackPoints.add(TrackPoint(lat, lon, ele))
                                inTrkPt = false
                            }
                        }
                        "wpt" -> {
                            if (inWpt) {
                                waypoints.add(
                                    HikeWaypoint(
                                        id = UUID.randomUUID().toString(),
                                        name = wptName,
                                        category = "导入航点",
                                        latitude = lat,
                                        longitude = lon,
                                        altitude = ele,
                                        note = wptDesc
                                    )
                                )
                                inWpt = false
                            }
                        }
                    }
                    currentTag = ""
                }
            }
            eventType = parser.next()
        }

        return ParsedGpx(trackName, trackPoints, waypoints)
    }

    fun exportGpx(
        trackName: String,
        trackPoints: List<TrackPoint>,
        waypoints: List<HikeWaypoint>
    ): String {
        val sb = StringBuilder()
        val fmt = isoFormat
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="TrailPeak Android" xmlns="http://www.topografix.com/GPX/1/1">""")
        sb.appendLine("  <metadata>")
        sb.appendLine("    <name>${escapeXml(trackName)}</name>")
        sb.appendLine("    <time>${fmt.format(Date())}</time>")
        sb.appendLine("  </metadata>")

        for (wpt in waypoints) {
            sb.appendLine("""  <wpt lat="${wpt.latitude}" lon="${wpt.longitude}">""")
            sb.appendLine("    <ele>${String.format(Locale.US, "%.1f", wpt.altitude)}</ele>")
            sb.appendLine("    <name>${escapeXml(wpt.name)}</name>")
            sb.appendLine("    <type>${escapeXml(wpt.category)}</type>")
            if (wpt.note.isNotBlank()) {
                sb.appendLine("    <desc>${escapeXml(wpt.note)}</desc>")
            }
            sb.appendLine("  </wpt>")
        }

        sb.appendLine("  <trk>")
        sb.appendLine("    <name>${escapeXml(trackName)}</name>")
        sb.appendLine("    <trkseg>")
        for (pt in trackPoints) {
            sb.appendLine("""      <trkpt lat="${pt.latitude}" lon="${pt.longitude}">""")
            sb.appendLine("        <ele>${String.format(Locale.US, "%.1f", pt.altitude)}</ele>")
            sb.appendLine("        <time>${fmt.format(Date(pt.timestampMs))}</time>")
            sb.appendLine("      </trkpt>")
        }
        sb.appendLine("    </trkseg>")
        sb.appendLine("  </trk>")
        sb.appendLine("</gpx>")
        return sb.toString()
    }

    fun computeDistanceMeters(points: List<TrackPoint>): Double {
        if (points.size < 2) return 0.0
        var total = 0.0
        val result = FloatArray(1)
        for (i in 1 until points.size) {
            Location.distanceBetween(
                points[i - 1].latitude, points[i - 1].longitude,
                points[i].latitude, points[i].longitude,
                result
            )
            total += result[0]
        }
        return total
    }

    fun computeElevationGainMeters(points: List<TrackPoint>): Double {
        if (points.size < 2) return 0.0
        var gain = 0.0
        var lastEle = points.first().altitude
        for (i in 1 until points.size) {
            val diff = points[i].altitude - lastEle
            if (diff >= 3.0) { // 3m threshold to filter GPS altitude jitter
                gain += diff
                lastEle = points[i].altitude
            } else if (diff <= -3.0) {
                lastEle = points[i].altitude
            }
        }
        return gain
    }

    private fun escapeXml(input: String): String {
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
