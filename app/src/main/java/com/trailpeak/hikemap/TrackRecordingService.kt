package com.trailpeak.hikemap

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class TrackRecordingService : Service(), LocationListener {

    companion object {
        const val ACTION_START = "com.trailpeak.hikemap.ACTION_START"
        const val ACTION_PAUSE = "com.trailpeak.hikemap.ACTION_PAUSE"
        const val ACTION_RESUME = "com.trailpeak.hikemap.ACTION_RESUME"
        const val ACTION_STOP = "com.trailpeak.hikemap.ACTION_STOP"
        private const val CHANNEL_ID = "trailpeak_tracking_channel"
        private const val NOTIFICATION_ID = 1001
    }

    private lateinit var locationManager: LocationManager
    private var lastSavedLocation: Location? = null

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                TrackRepository.startNew()
                lastSavedLocation = null
                startForegroundCompat(buildNotification("正在记录徒步轨迹..."))
                startLocationUpdates()
            }
            ACTION_PAUSE -> {
                TrackRepository.pause()
                stopLocationUpdates()
                updateNotification("轨迹记录已暂停")
            }
            ACTION_RESUME -> {
                TrackRepository.resume()
                startLocationUpdates()
                updateNotification("正在记录徒步轨迹...")
            }
            ACTION_STOP -> {
                stopLocationUpdates()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    3000L, // 3 seconds
                    3f,    // 3 meters
                    this
                )
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    10000L,
                    15f,
                    this
                )
            }
        } catch (_: SecurityException) {
            // Permission handled in Activity
        }
    }

    private fun stopLocationUpdates() {
        try {
            locationManager.removeUpdates(this)
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        TrackRepository.latestLat = location.latitude
        TrackRepository.latestLon = location.longitude
        TrackRepository.latestAltitude = if (location.hasAltitude()) location.altitude else TrackRepository.latestAltitude
        TrackRepository.latestAccuracy = location.accuracy
        TrackRepository.latestSpeedKmh = location.speed * 3.6

        if (TrackRepository.state != TrackRepository.State.RECORDING) return
        if (location.accuracy > 50f) return // Discard low-accuracy drift

        val prev = lastSavedLocation
        if (prev != null && prev.distanceTo(location) < 3f) return

        lastSavedLocation = location
        TrackRepository.recordedPoints.add(
            TrackPoint(
                latitude = location.latitude,
                longitude = location.longitude,
                altitude = if (location.hasAltitude()) location.altitude else 0.0,
                timestampMs = location.time.takeIf { it > 0 } ?: System.currentTimeMillis()
            )
        )

        val distKm = GpxUtils.computeDistanceMeters(TrackRepository.recordedPoints) / 1000.0
        val altStr = TrackRepository.latestAltitude?.let { "${it.toInt()}m" } ?: "--"
        updateNotification(String.format("里程 %.2f km | 海拔 %s", distKm, altStr))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "户外轨迹记录",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持后台 GPS 持续记录登山与徒步轨迹"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("山野轨迹")
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_launcher_mountain)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(content: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(content))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopLocationUpdates()
        super.onDestroy()
    }
}
