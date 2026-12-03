package com.eclipse.awakening

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.max

/**
 * Foreground service for continuous GPS run tracking.
 *
 * JavaScript bridge exposed by MainActivity:
 * AndroidRun.startGpsTracking()
 * AndroidRun.stopGpsTracking()
 * AndroidRun.getRunData()
 *
 * The service must be declared with android:foregroundServiceType="location"
 * and the manifest must include FOREGROUND_SERVICE and (Android 14+) 
 * FOREGROUND_SERVICE_LOCATION permissions.
 */
class StepCounterService : Service(), LocationListener {
    companion object {
        const val ACTION_START_GPS = "com.eclipse.awakening.START_GPS"
        const val ACTION_STOP_GPS = "com.eclipse.awakening.STOP_GPS"
        const val PREFS_NAME = "eclipse_run_tracking"
        private const val CHANNEL_ID = "eclipse_run_tracking"
        private const val NOTIFICATION_ID = 2401
        private const val MIN_DISTANCE_METERS = 3f
        private const val MIN_ACCURACY_METERS = 35f
    }

    private lateinit var locationManager: LocationManager
    private var lastLocation: Location? = null
    private var distanceMeters = 0f
    private var gpsPoints = 0
    private var startElapsedRealtime = 0L
    private var isTracking = false

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_GPS -> stopTracking()
            ACTION_START_GPS -> startTracking()
            else -> {
                // Service may be recreated by Android. Do not silently restart a run.
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startTracking() {
        if (isTracking) return

        val fine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!fine && !coarse) {
            stopSelf()
            return
        }

        distanceMeters = 0f
        gpsPoints = 0
        lastLocation = null
        startElapsedRealtime = SystemClock.elapsedRealtime()
        isTracking = true
        saveState()

        startForeground(NOTIFICATION_ID, buildNotification())

        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) && fine) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    2000L,
                    1f,
                    this
                )
            } else {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    4000L,
                    3f,
                    this
                )
            }
        } catch (_: SecurityException) {
            isTracking = false
            saveState()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } catch (_: IllegalArgumentException) {
            isTracking = false
            saveState()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onLocationChanged(location: Location) {
        if (!isTracking) return
        if (location.hasAccuracy() && location.accuracy > MIN_ACCURACY_METERS) return

        val previous = lastLocation
        if (previous != null) {
            val segment = previous.distanceTo(location)
            // Ignore GPS jumps and stationary jitter.
            if (segment >= MIN_DISTANCE_METERS && segment <= 100f) {
                distanceMeters += segment
            }
        }

        lastLocation = Location(location)
        gpsPoints += 1
        saveState()
        updateNotification()
    }

    private fun saveState() {
        val elapsed = if (isTracking) {
            max(0L, (SystemClock.elapsedRealtime() - startElapsedRealtime) / 1000L)
        } else {
            0L
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putBoolean("gps_running", isTracking)
            .putFloat("distance_meters", distanceMeters)
            .putLong("duration_seconds", elapsed)
            .putInt("gps_points", gpsPoints)
            .apply()
    }

    private fun stopTracking() {
        if (isTracking) {
            try {
                locationManager.removeUpdates(this)
            } catch (_: SecurityException) {
            }
            isTracking = false
            saveState()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "달리기 GPS 측정",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "앱이 백그라운드에 있어도 달리기 거리를 측정합니다."
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )

        val km = distanceMeters / 1000f
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("ECLIPSE · 달리기 측정 중")
            .setContentText(String.format("%.2f km 측정 중 · 앱을 닫아도 계속 기록됩니다", km))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onProviderEnabled(provider: String) {}

    override fun onProviderDisabled(provider: String) {}

    @Deprecated("Deprecated in Android API 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (isTracking) {
            try {
                locationManager.removeUpdates(this)
            } catch (_: SecurityException) {
            }
            isTracking = false
            saveState()
        }
        super.onDestroy()
    }
}
