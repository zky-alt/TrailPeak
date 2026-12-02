package com.trailpeak.hikemap

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object WaypointStore {
    private const val FILE_NAME = "waypoints.json"

    fun load(context: Context): MutableList<HikeWaypoint> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(file.readText())
            val list = mutableListOf<HikeWaypoint>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    HikeWaypoint(
                        id = obj.optString("id"),
                        name = obj.optString("name"),
                        category = obj.optString("category", "标记"),
                        latitude = obj.optDouble("latitude"),
                        longitude = obj.optDouble("longitude"),
                        altitude = obj.optDouble("altitude", 0.0),
                        note = obj.optString("note", ""),
                        createdAtMs = obj.optLong("createdAtMs", 0L)
                    )
                )
            }
            list
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun save(context: Context, waypoints: List<HikeWaypoint>) {
        val arr = JSONArray()
        for (w in waypoints) {
            val obj = JSONObject().apply {
                put("id", w.id)
                put("name", w.name)
                put("category", w.category)
                put("latitude", w.latitude)
                put("longitude", w.longitude)
                put("altitude", w.altitude)
                put("note", w.note)
                put("createdAtMs", w.createdAtMs)
            }
            arr.put(obj)
        }
        File(context.filesDir, FILE_NAME).writeText(arr.toString())
    }
}
