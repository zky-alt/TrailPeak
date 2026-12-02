package com.trailpeak.hikemap

data class TrackPoint(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double = 0.0,
    val speedMps: Float = 0f,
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

data class GeoPhoto(
    val id: String,
    val filePath: String,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double = 0.0,
    val note: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

enum class TrackColorMode {
    SOLID, BY_ALTITUDE, BY_SPEED
}

data class SavedTrack(
    val id: String,
    val name: String,
    val group: String = "默认分组",
    val colorHex: String = "#007AFF",
    val colorMode: TrackColorMode = TrackColorMode.SOLID,
    val createdAtMs: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L,
    val points: List<TrackPoint> = emptyList()
)

data class ParsedImport(
    val name: String,
    val trackPoints: List<TrackPoint>,
    val waypoints: List<HikeWaypoint>
)
