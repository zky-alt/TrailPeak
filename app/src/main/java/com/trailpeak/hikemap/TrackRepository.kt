package com.trailpeak.hikemap

import java.util.concurrent.CopyOnWriteArrayList

object TrackRepository {
    enum class State { IDLE, RECORDING, PAUSED }

    @Volatile var state: State = State.IDLE
    val recordedPoints = CopyOnWriteArrayList<TrackPoint>()

    @Volatile var startTimeMs: Long = 0L
    @Volatile var accumulatedElapsedMs: Long = 0L
    @Volatile var lastResumeTimeMs: Long = 0L

    @Volatile var latestLat: Double? = null
    @Volatile var latestLon: Double? = null
    @Volatile var latestGpsAltitude: Double? = null
    @Volatile var latestBaroAltitude: Double? = null
    @Volatile var latestAccuracy: Float? = null
    @Volatile var latestSpeedKmh: Double = 0.0
    @Volatile var usingBarometer: Boolean = false

    @Volatile var activeNavTrack: SavedTrack? = null
    @Volatile var selectedDisplayTrack: SavedTrack? = null

    fun bestAltitude(): Double? {
        return if (usingBarometer && latestBaroAltitude != null) {
            latestBaroAltitude
        } else {
            latestGpsAltitude
        }
    }

    fun currentElapsedMs(): Long = when (state) {
        State.IDLE -> 0L
        State.PAUSED -> accumulatedElapsedMs
        State.RECORDING -> accumulatedElapsedMs + (System.currentTimeMillis() - lastResumeTimeMs)
    }

    fun startNew() {
        recordedPoints.clear()
        startTimeMs = System.currentTimeMillis()
        accumulatedElapsedMs = 0L
        lastResumeTimeMs = startTimeMs
        state = State.RECORDING
    }

    fun pause() {
        if (state == State.RECORDING) {
            accumulatedElapsedMs += System.currentTimeMillis() - lastResumeTimeMs
            state = State.PAUSED
        }
    }

    fun resume() {
        if (state == State.PAUSED) {
            lastResumeTimeMs = System.currentTimeMillis()
            state = State.RECORDING
        }
    }

    fun stopAndSnapshot(): Pair<List<TrackPoint>, Long> {
        val elapsed = currentElapsedMs()
        val pts = recordedPoints.toList()
        recordedPoints.clear()
        accumulatedElapsedMs = 0L
        startTimeMs = 0L
        state = State.IDLE
        return Pair(pts, elapsed)
    }
}
