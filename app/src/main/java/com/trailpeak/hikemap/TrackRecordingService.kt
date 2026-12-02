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
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class TrackRecordingService : Service(), LocationListener, SensorEventListener {

    companion object {
        const val ACTION_START = "com.trailpeak.hikemap.ACTION_START"
        const val ACTION_PAUSE = "com.trailpeak.hikemap.ACTION_PAUSE"
        const val ACTION_RESUME = "com.trailpeak.hikemap.ACTION_RESUME"
        const val ACTION_STOP_SAVE = "com.trailpeak.hikemap.ACTION_STOP_SAVE"
        const val ACTION_DISCARD = "com.trailpeak.hikemap.ACTION_DISCARD"

        private const val CHANNEL_ID = "trailpeak_tracking_v2"
        private const val NOTIFICATION_ID = 2001
    }

    private lateinit var locationManager: LocationManager
    private lateinit var sensorManager: SensorManager
    private var pressureSensor: Sensor? = null

    private var lastSavedLocation: Location? = null
    private var baroCalibrationOffset: Double? = null
    private var lastRawBaroAlt: Double? = null
    private var lastOffTrackVibrateMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        pressureSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                TrackRepository.startNew()
                lastSavedLocation = null
                baroCalibrationOffset = null
                startForegroundCompat(buildNotification("正在记录山野轨迹..."))
                startLocationAndSensors()
            }
            ACTION_PAUSE -> {
                TrackRepository.pause()
                stopLocationAndSensors()
                updateNotification("记录已暂停（点击通知栏继续或结束）")
            }
            ACTION_RESUME -> {
                TrackRepository.resume()
                startLocationAndSensors()
                updateNotification("继续记录山野轨迹...")
            }
            ACTION_STOP_SAVE -> {
                stopLocationAndSensors()
                val (pts, elapsed) = TrackRepository.stopAndSnapshot()
                if (pts.size >= 2) {
                    val tag = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())
                    val track = SavedTrack(
                        id = UUID.randomUUID().toString(),
                        name = "徒步记录 $tag",
                        group = "户外徒步",
                        durationMs = elapsed,
                        points = pts
                    )
                    LocalStore.upsertTrack(this, track)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_DISCARD -> {
                stopLocationAndSensors()
                TrackRepository.stopAndSnapshot()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationAndSensors() {
        val prefs = getSharedPreferences("trailpeak_prefs", Context.MODE_PRIVATE)
        val useBaro = prefs.getBoolean("use_barometer", true) && pressureSensor != null
        TrackRepository.usingBarometer = useBaro
        if (useBaro) {
            sensorManager.registerListener(this, pressureSensor, SensorManager.SENSOR_DELAY_NORMAL)
        }
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2500L, 2f, this)
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10000L, 12f, this)
            }
        } catch (_: SecurityException) {
        }
    }

    private fun stopLocationAndSensors() {
        try {
            locationManager.removeUpdates(this)
            sensorManager.unregisterListener(this)
        } catch (_: Exception) {
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_PRESSURE) {
            val pressureHpa = event.values[0]
            val rawAlt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, pressureHpa).toDouble()
            lastRawBaroAlt = rawAlt
            val offset = baroCalibrationOffset
            TrackRepository.latestBaroAltitude = if (offset != null) rawAlt + offset else rawAlt
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onLocationChanged(location: Location) {
        val prefs = getSharedPreferences("trailpeak_prefs", Context.MODE_PRIVATE)
        val accThreshold = prefs.getInt("accuracy_threshold", 35).toFloat()
        val offTrackThreshold = prefs.getInt("off_track_meters", 60).toDouble()

        TrackRepository.latestLat = location.latitude
        TrackRepository.latestLon = location.longitude
        if (location.hasAltitude()) {
            TrackRepository.latestGpsAltitude = location.altitude
            if (baroCalibrationOffset == null && location.accuracy <= 20f && lastRawBaroAlt != null) {
                baroCalibrationOffset = location.altitude - lastRawBaroAlt!!
                TrackRepository.latestBaroAltitude = location.altitude
            }
        }
        TrackRepository.latestAccuracy = location.accuracy
        TrackRepository.latestSpeedKmh = location.speed * 3.6

        TrackRepository.activeNavTrack?.let { nav ->
            if (nav.points.isNotEmpty()) {
                val (dist, _) = TrackFormats.minDistanceToTrackMeters(location.latitude, location.longitude, nav.points)
                if (dist > offTrackThreshold && System.currentTimeMillis() - lastOffTrackVibrateMs > 15000L) {
                    lastOffTrackVibrateMs = System.currentTimeMillis()
                    vibrateAlert()
                }
            }
        }

        if (TrackRepository.state != TrackRepository.State.RECORDING) return
        if (location.accuracy > accThreshold) return

        val prev = lastSavedLocation
        if (prev != null) {
            val dist = prev.distanceTo(location)
            val dtSec = ((location.time - prev.time).coerceAtLeast(1000L)) / 1000.0
            val impliedSpeed = dist / dtSec
            if (dist < 3.0f || impliedSpeed > 35.0) return
        }

        lastSavedLocation = location
        val bestAlt = TrackRepository.bestAltitude() ?: (if (location.hasAltitude()) location.altitude else 0.0)
        TrackRepository.recordedPoints.add(
            TrackPoint(
                latitude = location.latitude,
                longitude = location.longitude,
                altitude = bestAlt,
                speedMps = location.speed,
                timestampMs = location.time.takeIf { it > 0 } ?: System.currentTimeMillis()
            )
        )

        val distKm = TrackFormats.distanceMeters(TrackRepository.recordedPoints) / 1000.0
        updateNotification(String.format(Locale.US, "里程 %.2f km · 海拔 %d m", distKm, bestAlt.toInt()))
    }

    @Suppress("DEPRECATION")
    private fun vibrateAlert() {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 350, 150, 350), -1))
        } else {
            vibrator.vibrate(longArrayOf(0, 350, 150, 350), -1)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "山野轨迹记录", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleAction = if (TrackRepository.state == TrackRepository.State.PAUSED) ACTION_RESUME else ACTION_PAUSE
        val toggleLabel = if (TrackRepository.state == TrackRepository.State.PAUSED) "继续" else "暂停"

        val togglePi = PendingIntent.getService(
            this, 1, Intent(this, TrackRecordingService::class.java).apply { action = toggleAction },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 2, Intent(this, TrackRecordingService::class.java).apply { action = ACTION_STOP_SAVE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("山野轨迹")
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_launcher_mountain)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, toggleLabel, togglePi)
            .addAction(0, "结束保存", stopPi)
            .build()
    }

    private fun updateNotification(content: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(content))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopLocationAndSensors()
        super.onDestroy()
    }
}
