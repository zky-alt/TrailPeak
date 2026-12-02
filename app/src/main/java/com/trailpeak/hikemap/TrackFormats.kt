package com.trailpeak.hikemap

import android.location.Location
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipInputStream

object TrackFormats {

    private fun isoFormat(): SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

    fun importAuto(fileName: String, inputStream: InputStream): ParsedImport {
        val lower = fileName.lowercase(Locale.US)
        return when {
            lower.endsWith(".kmz") -> importKmz(inputStream)
            lower.endsWith(".kml") -> importKml(inputStream, fileName)
            lower.endsWith(".geojson") || lower.endsWith(".json") -> importGeoJson(inputStream, fileName)
            lower.endsWith(".tcx") -> importTcx(inputStream, fileName)
            lower.endsWith(".fit") -> FitParser.parse(inputStream, fileName)
            else -> importGpx(inputStream, fileName)
        }
    }

    fun importGpx(inputStream: InputStream, fallbackName: String = "导入轨迹"): ParsedImport {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(inputStream, "UTF-8")

        val points = mutableListOf<TrackPoint>()
        val waypoints = mutableListOf<HikeWaypoint>()
        var trackName = fallbackName.substringBeforeLast('.')

        var eventType = parser.eventType
        var tag = ""
        var inPt = false
        var inWpt = false
        var lat = 0.0
        var lon = 0.0
        var ele = 0.0
        var wName = "航点"
        var wDesc = ""

        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name.lowercase(Locale.US)
                    if (tag == "trkpt" || tag == "rtept") {
                        inPt = true
                        lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: 0.0
                        lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: 0.0
                        ele = 0.0
                    } else if (tag == "wpt") {
                        inWpt = true
                        lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: 0.0
                        lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: 0.0
                        ele = 0.0
                        wName = "航点"
                        wDesc = ""
                    }
                }
                XmlPullParser.TEXT -> {
                    val txt = parser.text?.trim().orEmpty()
                    if (txt.isNotEmpty()) {
                        when {
                            inPt && tag == "ele" -> ele = txt.toDoubleOrNull() ?: 0.0
                            inWpt && tag == "ele" -> ele = txt.toDoubleOrNull() ?: 0.0
                            inWpt && tag == "name" -> wName = txt
                            inWpt && tag == "desc" -> wDesc = txt
                            !inPt && !inWpt && tag == "name" -> trackName = txt
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val endTag = parser.name.lowercase(Locale.US)
                    if ((endTag == "trkpt" || endTag == "rtept") && inPt) {
                        points.add(TrackPoint(lat, lon, ele))
                        inPt = false
                    } else if (endTag == "wpt" && inWpt) {
                        waypoints.add(HikeWaypoint(UUID.randomUUID().toString(), wName, "导入路点", lat, lon, ele, wDesc))
                        inWpt = false
                    }
                    tag = ""
                }
            }
            eventType = parser.next()
        }
        return ParsedImport(trackName, points, waypoints)
    }

    private fun importKmz(inputStream: InputStream): ParsedImport {
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name.lowercase(Locale.US).endsWith(".kml")) {
                    val bytes = zis.readBytes()
                    return importKml(ByteArrayInputStream(bytes), entry.name)
                }
                entry = zis.nextEntry
            }
        }
        return ParsedImport("KMZ 轨迹", emptyList(), emptyList())
    }

    fun importKml(inputStream: InputStream, fallbackName: String = "KML 轨迹"): ParsedImport {
        val text = inputStream.bufferedReader().readText()
        val points = mutableListOf<TrackPoint>()
        val coordRegex = Regex("<coordinates>([\\s\\S]*?)</coordinates>", RegexOption.IGNORE_CASE)
        for (m in coordRegex.findAll(text)) {
            val tokens = m.groupValues[1].trim().split(Regex("\\s+"))
            for (tok in tokens) {
                val parts = tok.split(",")
                if (parts.size >= 2) {
                    val lon = parts[0].toDoubleOrNull() ?: continue
                    val lat = parts[1].toDoubleOrNull() ?: continue
                    val alt = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
                    points.add(TrackPoint(lat, lon, alt))
                }
            }
        }
        return ParsedImport(fallbackName.substringBeforeLast('.'), points, emptyList())
    }

    fun importGeoJson(inputStream: InputStream, fallbackName: String = "GeoJSON 轨迹"): ParsedImport {
        val text = inputStream.bufferedReader().readText()
        val root = JSONObject(text)
        val points = mutableListOf<TrackPoint>()

        fun extractCoords(arr: JSONArray) {
            if (arr.length() == 0) return
            val first = arr.opt(0)
            if (first is Number && arr.length() >= 2) {
                val lon = arr.optDouble(0)
                val lat = arr.optDouble(1)
                val alt = if (arr.length() >= 3) arr.optDouble(2, 0.0) else 0.0
                points.add(TrackPoint(lat, lon, alt))
            } else {
                for (i in 0 until arr.length()) {
                    arr.optJSONArray(i)?.let { extractCoords(it) }
                }
            }
        }

        val features = root.optJSONArray("features")
        if (features != null) {
            for (i in 0 until features.length()) {
                val geom = features.optJSONObject(i)?.optJSONObject("geometry")
                geom?.optJSONArray("coordinates")?.let { extractCoords(it) }
            }
        } else {
            root.optJSONArray("coordinates")?.let { extractCoords(it) }
        }
        return ParsedImport(fallbackName.substringBeforeLast('.'), points, emptyList())
    }

    fun importTcx(inputStream: InputStream, fallbackName: String = "TCX 轨迹"): ParsedImport {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(inputStream, "UTF-8")
        val points = mutableListOf<TrackPoint>()
        var eventType = parser.eventType
        var tag = ""
        var lat: Double? = null
        var lon: Double? = null
        var alt = 0.0

        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> tag = parser.name.lowercase(Locale.US)
                XmlPullParser.TEXT -> {
                    val txt = parser.text?.trim().orEmpty()
                    when (tag) {
                        "latitudedegrees" -> lat = txt.toDoubleOrNull()
                        "longitudedegrees" -> lon = txt.toDoubleOrNull()
                        "altitudemeters" -> alt = txt.toDoubleOrNull() ?: 0.0
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("Trackpoint", ignoreCase = true)) {
                        if (lat != null && lon != null) {
                            points.add(TrackPoint(lat!!, lon!!, alt))
                        }
                        lat = null
                        lon = null
                        alt = 0.0
                    }
                    tag = ""
                }
            }
            eventType = parser.next()
        }
        return ParsedImport(fallbackName.substringBeforeLast('.'), points, emptyList())
    }

    fun exportGpx(track: SavedTrack, waypoints: List<HikeWaypoint> = emptyList()): String {
        val fmt = isoFormat()
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="TrailPeak 2.0" xmlns="http://www.topografix.com/GPX/1/1">""")
        sb.appendLine("  <metadata><name>${esc(track.name)}</name><time>${fmt.format(Date(track.createdAtMs))}</time></metadata>")
        for (w in waypoints) {
            sb.appendLine("""  <wpt lat="${w.latitude}" lon="${w.longitude}"><ele>${w.altitude}</ele><name>${esc(w.name)}</name><type>${esc(w.category)}</type></wpt>""")
        }
        sb.appendLine("  <trk><name>${esc(track.name)}</name><trkseg>")
        for (p in track.points) {
            sb.appendLine("""    <trkpt lat="${p.latitude}" lon="${p.longitude}"><ele>${String.format(Locale.US, "%.1f", p.altitude)}</ele><time>${fmt.format(Date(p.timestampMs))}</time></trkpt>""")
        }
        sb.appendLine("  </trkseg></trk></gpx>")
        return sb.toString()
    }

    fun exportKml(track: SavedTrack): String {
        val coords = track.points.joinToString("\n") { "${it.longitude},${it.latitude},${String.format(Locale.US, "%.1f", it.altitude)}" }
        return """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2">
  <Document>
    <name>${esc(track.name)}</name>
    <Placemark>
      <name>${esc(track.name)}</name>
      <LineString><altitudeMode>clampToGround</altitudeMode><coordinates>
$coords
      </coordinates></LineString>
    </Placemark>
  </Document>
</kml>"""
    }

    fun exportGeoJson(track: SavedTrack): String {
        val coords = JSONArray()
        for (p in track.points) {
            coords.put(JSONArray().put(p.longitude).put(p.latitude).put(p.altitude))
        }
        val feature = JSONObject()
            .put("type", "Feature")
            .put("properties", JSONObject().put("name", track.name).put("group", track.group))
            .put("geometry", JSONObject().put("type", "LineString").put("coordinates", coords))
        return JSONObject()
            .put("type", "FeatureCollection")
            .put("features", JSONArray().put(feature))
            .toString(2)
    }

    fun exportCsv(track: SavedTrack): String {
        val sb = StringBuilder("index,latitude_wgs84,longitude_wgs84,altitude_m,speed_mps,timestamp_ms\n")
        track.points.forEachIndexed { idx, p ->
            sb.appendLine("$idx,${p.latitude},${p.longitude},${String.format(Locale.US, "%.1f", p.altitude)},${p.speedMps},${p.timestampMs}")
        }
        return sb.toString()
    }

    fun distanceMeters(points: List<TrackPoint>): Double {
        if (points.size < 2) return 0.0
        var sum = 0.0
        val res = FloatArray(1)
        for (i in 1 until points.size) {
            Location.distanceBetween(
                points[i - 1].latitude, points[i - 1].longitude,
                points[i].latitude, points[i].longitude,
                res
            )
            sum += res[0]
        }
        return sum
    }

    fun elevationStats(points: List<TrackPoint>): Triple<Double, Double, Double> {
        if (points.isEmpty()) return Triple(0.0, 0.0, 0.0)
        var gain = 0.0
        var loss = 0.0
        var maxAlt = points.first().altitude
        var anchor = points.first().altitude
        for (p in points) {
            if (p.altitude > maxAlt) maxAlt = p.altitude
            val diff = p.altitude - anchor
            if (diff >= 2.5) {
                gain += diff
                anchor = p.altitude
            } else if (diff <= -2.5) {
                loss += -diff
                anchor = p.altitude
            }
        }
        return Triple(gain, loss, maxAlt)
    }

    fun minDistanceToTrackMeters(lat: Double, lon: Double, track: List<TrackPoint>): Pair<Double, Int> {
        var minDist = Double.MAX_VALUE
        var minIdx = 0
        val res = FloatArray(1)
        for (i in track.indices) {
            Location.distanceBetween(lat, lon, track[i].latitude, track[i].longitude, res)
            if (res[0] < minDist) {
                minDist = res[0].toDouble()
                minIdx = i
            }
        }
        return Pair(minDist, minIdx)
    }

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
