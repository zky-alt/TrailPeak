package com.trailpeak.hikemap

import java.util.concurrent.CopyOnWriteArrayList

/**
 * 内存级实时轨迹状态仓库，供前台 Activity 与后台定位 Service 共享。
 */
object TrackRepository {
    enum class State { IDLE, RECORDING, PAUSED }

    @Volatile
    var state: State = State.IDLE

    val recordedPoints = CopyOnWriteArrayList<TrackPoint>()

    @Volatile
    var startTimeMs: Long = 0L

    @Volatile
    var accumulatedElapsedMs: Long = 0L

    @Volatile
    var lastResumeTimeMs: Long = 0L

    @Volatile
    var latestAltitude: Double? = null

    @Volatile
    var latestAccuracy: Float? = null

    @Volatile
    var latestSpeedKmh: Double = 0.0

    @Volatile
    var latestLat: Double? = null

    @Volatile
    var latestLon: Double? = null

    fun currentElapsedMs(): Long {
        return when (state) {
            State.IDLE -> 0L
            State.PAUSED -> accumulatedElapsedMs
            State.RECORDING -> accumulatedElapsedMs + (System.currentTimeMillis() - lastResumeTimeMs)
        }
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

    fun stopAndReset(): List<TrackPoint> {
        val snapshot = recordedPoints.toList()
        recordedPoints.clear()
        accumulatedElapsedMs = 0L
        startTimeMs = 0L
        state = State.IDLE
        return snapshot
    }
}
