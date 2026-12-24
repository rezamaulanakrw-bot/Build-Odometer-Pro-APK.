package com.ojol.odometerpro

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.location.Location
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*

class OdometerService : Service() {

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastValidLocation: Location? = null
    private var lastLocationTimeMs: Long = 0L

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        private const val TRACKING_CHANNEL_ID = "odometer_tracking_channel"
        private const val ALERT_CHANNEL_ID = "odometer_oil_alert_channel"
        private const val TRACKING_NOTIF_ID = 1001
        private const val ALERT_NOTIF_ID = 2002
    }

    override fun onCreate() {
        super.onCreate()
        OdometerRepository.init(this)
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OdometerPro::GpsWakeLock")

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                for (location in result.locations) {
                    processLocation(location)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startTracking()
            ACTION_STOP -> stopTracking()
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startTracking() {
        lastValidLocation = null
        lastLocationTimeMs = 0L
        OdometerRepository.setTracking(this, true)

        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(16 * 60 * 60 * 1000L) // Maksimal 16 jam per sesi
        }

        createNotificationChannels()
        startForeground(TRACKING_NOTIF_ID, buildTrackingNotification())

        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2500L)
            .setMinUpdateIntervalMillis(1500L)
            .setMinUpdateDistanceMeters(3f)
            .setWaitForAccurateLocation(true)
            .build()

        fusedLocationClient.requestLocationUpdates(
            locationRequest,
            locationCallback,
            Looper.getMainLooper()
        )
    }

    private fun stopTracking() {
        OdometerRepository.setTracking(this, false)
        fusedLocationClient.removeLocationUpdates(locationCallback)
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun processLocation(location: Location) {
        // 1. Tolak sinyal GPS buruk (> 18 meter)
        if (!location.hasAccuracy() || location.accuracy > 18f) return

        val speedMps = if (location.hasSpeed()) location.speed else 0f
        OdometerRepository.updateTelemetry(speedMps, location.accuracy)

        val prev = lastValidLocation
        val now = System.currentTimeMillis()

        if (prev != null && lastLocationTimeMs > 0L) {
            val distanceMeters = prev.distanceTo(location).toDouble()
            val dtSeconds = (now - lastLocationTimeMs) / 1000.0

            if (dtSeconds > 0.5) {
                val calculatedSpeed = distanceMeters / dtSeconds

                // 2. Anti-Drift Filter:
                // Abaikan gerakan < 3.5m atau kecepatan < 0.8 m/s (~2.8 km/jam) saat motor berhenti
                // Abaikan lompatan sinyal GPS > 45 m/s (~162 km/jam)
                val isMoving = speedMps >= 0.8f || calculatedSpeed >= 1.1
                val isRealistic = calculatedSpeed <= 45.0 && distanceMeters <= 250.0

                if (distanceMeters >= 3.5 && isMoving && isRealistic) {
                    OdometerRepository.addDistance(this, distanceMeters, speedMps, location.accuracy)
                    updateTrackingNotification()
                    evaluateOilThreshold()
                    lastValidLocation = location
                    lastLocationTimeMs = now
                } else if (!isMoving) {
                    // Perbarui anchor waktu saat diam agar kalkulasi berikutnya akurat
                    lastLocationTimeMs = now
                }
            }
        } else {
            lastValidLocation = location
            lastLocationTimeMs = now
        }
    }

    private fun evaluateOilThreshold() {
        val currentState = OdometerRepository.state.value
        val currentOilKm = currentState.oilMeters / 1000.0

        if (currentOilKm >= currentState.targetOilKm && !currentState.oilAlertTriggered) {
            OdometerRepository.markOilAlertTriggered(this)
            sendOilAlertNotification(currentOilKm, currentState.targetOilKm)
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val trackingChannel = NotificationChannel(
                TRACKING_CHANNEL_ID,
                "Status GPS Odometer",
                NotificationManager.IMPORTANCE_LOW
            )
            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Peringatan Ganti Oli",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 700, 250, 700, 250, 700)
            }
            manager.createNotificationChannel(trackingChannel)
            manager.createNotificationChannel(alertChannel)
        }
    }

    private fun buildTrackingNotification(): Notification {
        val st = OdometerRepository.state.value
        val oilKm = st.oilMeters / 1000.0
        val dailyKm = st.dailyMeters / 1000.0

        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, OdometerService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, TRACKING_CHANNEL_ID)
            .setContentTitle(String.format("Oli: %.2f / %d km", oilKm, st.targetOilKm))
            .setContentText(String.format("Trip Hari Ini: %.2f km • GPS Aktif", dailyKm))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Matikan (OFF)", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateTrackingNotification() {
        getSystemService(NotificationManager::class.java).notify(TRACKING_NOTIF_ID, buildTrackingNotification())
    }

    private fun sendOilAlertNotification(currentKm: Double, targetKm: Int) {
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val notif = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setContentTitle("⚠️ WAKTUNYA GANTI OLI MESIN!")
            .setContentText(String.format("Jarak oli tembus %.1f km (Batas %d km).", currentKm, targetKm))
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSound(sound)
            .setVibrate(longArrayOf(0, 700, 250, 700, 250, 700))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()

        getSystemService(NotificationManager::class.java).notify(ALERT_NOTIF_ID, notif)
    }

    override fun onDestroy() {
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

