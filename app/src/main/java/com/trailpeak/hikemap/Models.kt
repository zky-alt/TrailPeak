package com.trailpeak.hikemap

data class TrackPoint(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double = 0.0,
    val timestampMs: Long = System.currentTimeMillis()
)

data class HikeWaypoint(
    val id: String,
    val name: String,
    val category: String,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double = 0.0,
    val note: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

data class ParsedGpx(
    val name: String,
    val trackPoints: List<TrackPoint>,
    val waypoints: List<HikeWaypoint>
)
