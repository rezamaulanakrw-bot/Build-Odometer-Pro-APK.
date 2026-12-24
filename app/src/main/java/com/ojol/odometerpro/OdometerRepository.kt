---

### 3. Kode Inti Kotlin (`com.ojol.odometerpro`)

#### `OdometerRepository.kt` (State Management Reaktif & Penyimpanan Persisten)
```kotlin
package com.ojol.odometerpro

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class OdometerState(
    val isTracking: Boolean = false,
    val oilMeters: Double = 0.0,
    val dailyMeters: Double = 0.0,
    val targetOilKm: Int = 1500,
    val currentSpeedKmh: Float = 0f,
    val accuracyMeters: Float = 0f,
    val oilAlertTriggered: Boolean = false
)

object OdometerRepository {
    private const val PREFS_NAME = "odometer_pro_prefs"
    private var initialized = false

    private val _state = MutableStateFlow(OdometerState())
    val state: StateFlow<OdometerState> = _state.asStateFlow()

    fun init(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _state.value = OdometerState(
            isTracking = prefs.getBoolean("is_tracking", false),
            oilMeters = prefs.getFloat("oil_meters", 0f).toDouble(),
            dailyMeters = prefs.getFloat("daily_meters", 0f).toDouble(),
            targetOilKm = prefs.getInt("target_oil_km", 1500),
            oilAlertTriggered = prefs.getBoolean("oil_alert_triggered", false)
        )
        initialized = true
    }

    fun setTracking(context: Context, active: Boolean) {
        init(context)
        _state.update { it.copy(isTracking = active, currentSpeedKmh = if (active) it.currentSpeedKmh else 0f) }
        save(context)
    }

    fun addDistance(context: Context, deltaMeters: Double, speedMps: Float, accuracy: Float) {
        init(context)
        _state.update { current ->
            current.copy(
                oilMeters = current.oilMeters + deltaMeters,
                dailyMeters = current.dailyMeters + deltaMeters,
                currentSpeedKmh = speedMps * 3.6f,
                accuracyMeters = accuracy
            )
        }
        save(context)
    }

    fun updateTelemetry(speedMps: Float, accuracy: Float) {
        _state.update { it.copy(currentSpeedKmh = speedMps * 3.6f, accuracyMeters = accuracy) }
    }

    fun setTargetOilKm(context: Context, targetKm: Int) {
        init(context)
        _state.update { it.copy(targetOilKm = targetKm, oilAlertTriggered = false) }
        save(context)
    }

    fun markOilAlertTriggered(context: Context) {
        init(context)
        _state.update { it.copy(oilAlertTriggered = true) }
        save(context)
    }

    fun resetDailyTrip(context: Context) {
        init(context)
        _state.update { it.copy(dailyMeters = 0.0) }
        save(context)
    }

    fun resetOilOdometer(context: Context) {
        init(context)
        _state.update { it.copy(oilMeters = 0.0, oilAlertTriggered = false) }
        save(context)
    }

    private fun save(context: Context) {
        val current = _state.value
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("is_tracking", current.isTracking)
            .putFloat("oil_meters", current.oilMeters.toFloat())
            .putFloat("daily_meters", current.dailyMeters.toFloat())
            .putInt("target_oil_km", current.targetOilKm)
            .putBoolean("oil_alert_triggered", current.oilAlertTriggered)
            .apply()
    }
}
