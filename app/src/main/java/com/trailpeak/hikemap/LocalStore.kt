package com.trailpeak.hikemap

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object LocalStore {
    private const val TRACKS_FILE = "tracks_v2.json"
    private const val WAYPOINTS_FILE = "waypoints_v2.json"
    private const val PHOTOS_FILE = "photos_v2.json"

    fun loadTracks(context: Context): MutableList<SavedTrack> {
        val file = File(context.filesDir, TRACKS_FILE)
        if (!file.exists()) return mutableListOf()
        return try {
            parseTracksArray(JSONArray(file.readText()))
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveTracks(context: Context, tracks: List<SavedTrack>) {
        File(context.filesDir, TRACKS_FILE).writeText(serializeTracks(tracks).toString())
    }

    fun upsertTrack(context: Context, track: SavedTrack) {
        val list = loadTracks(context)
        val idx = list.indexOfFirst { it.id == track.id }
        if (idx >= 0) list[idx] = track else list.add(0, track)
        saveTracks(context, list)
    }

    fun deleteTrack(context: Context, id: String) {
        val list = loadTracks(context).filterNot { it.id == id }
        saveTracks(context, list)
    }

    fun loadWaypoints(context: Context): MutableList<HikeWaypoint> {
        val file = File(context.filesDir, WAYPOINTS_FILE)
        if (!file.exists()) return mutableListOf()
        return try {
            parseWaypointsArray(JSONArray(file.readText()))
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveWaypoints(context: Context, waypoints: List<HikeWaypoint>) {
        File(context.filesDir, WAYPOINTS_FILE).writeText(serializeWaypoints(waypoints).toString())
    }

    fun loadPhotos(context: Context): MutableList<GeoPhoto> {
        val file = File(context.filesDir, PHOTOS_FILE)
        if (!file.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(file.readText())
            val list = mutableListOf<GeoPhoto>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    GeoPhoto(
                        id = o.optString("id"),
                        filePath = o.optString("filePath"),
                        latitude = o.optDouble("latitude"),
                        longitude = o.optDouble("longitude"),
                        altitude = o.optDouble("altitude", 0.0),
                        note = o.optString("note", ""),
                        createdAtMs = o.optLong("createdAtMs", 0L)
                    )
                )
            }
            list
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun savePhotos(context: Context, photos: List<GeoPhoto>) {
        val arr = JSONArray()
        for (p in photos) {
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("filePath", p.filePath)
                    .put("latitude", p.latitude)
                    .put("longitude", p.longitude)
                    .put("altitude", p.altitude)
                    .put("note", p.note)
                    .put("createdAtMs", p.createdAtMs)
            )
        }
        File(context.filesDir, PHOTOS_FILE).writeText(arr.toString())
    }

    fun exportFullBackupJson(context: Context): String {
        val root = JSONObject()
        root.put("version", 2)
        root.put("exportedAtMs", System.currentTimeMillis())
        root.put("tracks", serializeTracks(loadTracks(context)))
        root.put("waypoints", serializeWaypoints(loadWaypoints(context)))
        return root.toString(2)
    }

    fun restoreFullBackupJson(context: Context, jsonText: String): Pair<Int, Int> {
        val root = JSONObject(jsonText)
        val tracks = root.optJSONArray("tracks")?.let { parseTracksArray(it) } ?: emptyList()
        val waypoints = root.optJSONArray("waypoints")?.let { parseWaypointsArray(it) } ?: emptyList()
        if (tracks.isNotEmpty()) saveTracks(context, tracks)
        if (waypoints.isNotEmpty()) saveWaypoints(context, waypoints)
        return Pair(tracks.size, waypoints.size)
    }

    private fun serializeTracks(tracks: List<SavedTrack>): JSONArray {
        val arr = JSONArray()
        for (t in tracks) {
            val pts = JSONArray()
            for (p in t.points) {
                pts.put(
                    JSONArray()
                        .put(p.latitude)
                        .put(p.longitude)
                        .put(p.altitude)
                        .put(p.speedMps.toDouble())
                        .put(p.timestampMs)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("name", t.name)
                    .put("group", t.group)
                    .put("colorHex", t.colorHex)
                    .put("colorMode", t.colorMode.name)
                    .put("createdAtMs", t.createdAtMs)
                    .put("durationMs", t.durationMs)
                    .put("points", pts)
            )
        }
        return arr
    }

    private fun parseTracksArray(arr: JSONArray): MutableList<SavedTrack> {
        val list = mutableListOf<SavedTrack>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val ptsArr = o.optJSONArray("points") ?: JSONArray()
            val pts = mutableListOf<TrackPoint>()
            for (j in 0 until ptsArr.length()) {
                val p = ptsArr.getJSONArray(j)
                pts.add(
                    TrackPoint(
                        latitude = p.optDouble(0),
                        longitude = p.optDouble(1),
                        altitude = p.optDouble(2, 0.0),
                        speedMps = p.optDouble(3, 0.0).toFloat(),
                        timestampMs = p.optLong(4, 0L)
                    )
                )
            }
            val mode = runCatching { TrackColorMode.valueOf(o.optString("colorMode", "SOLID")) }
                .getOrDefault(TrackColorMode.SOLID)
            list.add(
                SavedTrack(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    group = o.optString("group", "默认分组"),
                    colorHex = o.optString("colorHex", "#007AFF"),
                    colorMode = mode,
                    createdAtMs = o.optLong("createdAtMs", 0L),
                    durationMs = o.optLong("durationMs", 0L),
                    points = pts
                )
            )
        }
        return list
    }

    private fun serializeWaypoints(waypoints: List<HikeWaypoint>): JSONArray {
        val arr = JSONArray()
        for (w in waypoints) {
            arr.put(
                JSONObject()
                    .put("id", w.id)
                    .put("name", w.name)
                    .put("category", w.category)
                    .put("latitude", w.latitude)
                    .put("longitude", w.longitude)
                    .put("altitude", w.altitude)
                    .put("note", w.note)
                    .put("createdAtMs", w.createdAtMs)
            )
        }
        return arr
    }

    private fun parseWaypointsArray(arr: JSONArray): MutableList<HikeWaypoint> {
        val list = mutableListOf<HikeWaypoint>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(
                HikeWaypoint(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    category = o.optString("category", "路点"),
                    latitude = o.optDouble("latitude"),
                    longitude = o.optDouble("longitude"),
                    altitude = o.optDouble("altitude", 0.0),
                    note = o.optString("note", ""),
                    createdAtMs = o.optLong("createdAtMs", 0L)
                )
            )
        }
        return list
    }
}
