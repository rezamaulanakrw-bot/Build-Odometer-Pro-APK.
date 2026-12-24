package com.ojol.odometerpro

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ojol.odometerpro.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        if (fineGranted) {
            requestBackgroundLocationIfNeeded()
        } else {
            Toast.makeText(this, "Izin lokasi presisi wajib diaktifkan", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OdometerRepository.init(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupListeners()
        observeState()
        checkAndRequestPermissions()
        promptIgnoreBatteryOptimization()
    }

    private fun setupListeners() {
        binding.btnToggle.setOnClickListener {
            if (!hasFineLocation()) {
                checkAndRequestPermissions()
                return@setOnClickListener
            }

            val isTracking = OdometerRepository.state.value.isTracking
            val intent = Intent(this, OdometerService::class.java).apply {
                action = if (isTracking) OdometerService.ACTION_STOP else OdometerService.ACTION_START
            }

            if (isTracking) {
                startService(intent)
            } else {
                ContextCompat.startForegroundService(this, intent)
            }
        }

        binding.btnResetDaily.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Reset Trip Harian?")
                .setMessage("Reset jarak hari ini ke 0.00 km? (Total jarak oli tidak akan berubah)")
                .setPositiveButton("Reset") { _, _ ->
                    OdometerRepository.resetDailyTrip(this)
                }
                .setNegativeButton("Batal", null)
                .show()
        }

        binding.btnSetTarget.setOnClickListener {
            val labels = arrayOf(
                "1.500 km (Oli 10W-30 / Semi-Sintetik)",
                "2.000 km (Standar Harian Ojol)",
                "2.500 km (Full Synthetic 10W-40)",
                "3.000 km (Maksimal Full Synthetic)"
            )
            val values = intArrayOf(1500, 2000, 2500, 3000)

            AlertDialog.Builder(this)
                .setTitle("Atur Batas Ganti Oli")
                .setItems(labels) { _, index ->
                    OdometerRepository.setTargetOilKm(this, values[index])
                    Toast.makeText(this, "Target diatur: ${values[index]} km", Toast.LENGTH_SHORT).show()
                }
                .show()
        }

        binding.btnResetOil.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Reset Odometer Oli?")
                .setMessage("Konfirmasi Anda baru saja ganti oli mesin dan ingin mengulang hitungan ke 0.00 km.")
                .setPositiveButton("Ya, Oli Baru") { _, _ ->
                    OdometerRepository.resetOilOdometer(this)
                    Toast.makeText(this, "Odometer oli diulang dari 0 km", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Batal", null)
                .show()
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                OdometerRepository.state.collect { state ->
                    val oilKm = state.oilMeters / 1000.0
                    val dailyKm = state.dailyMeters / 1000.0
                    val remainingKm = state.targetOilKm - oilKm
                    val progressPct = ((oilKm / state.targetOilKm) * 100).toInt().coerceIn(0, 100)

                    binding.tvOilDistance.text = String.format("%.2f km", oilKm)
                    binding.tvDailyTrip.text = String.format("%.2f km", dailyKm)
                    binding.tvSpeedAcc.text = String.format("%.0f km/j • ±%.0fm", state.currentSpeedKmh, state.accuracyMeters)
                    binding.progressOil.progress = progressPct

                    if (remainingKm <= 0) {
                        binding.tvOilDistance.setTextColor(Color.parseColor("#FF5252"))
                        binding.progressOil.progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FF5252"))
                        binding.tvOilTargetInfo.text = String.format("⚠️ MELEWATI BATAS! Target: %d km", state.targetOilKm)
                        binding.tvOilTargetInfo.setTextColor(Color.parseColor("#FF5252"))
                    } else {
                        binding.tvOilDistance.setTextColor(Color.parseColor("#00E676"))
                        binding.progressOil.progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#00E676"))
                        binding.tvOilTargetInfo.text = String.format("Target: %d km • Sisa: %.1f km", state.targetOilKm, remainingKm)
                        binding.tvOilTargetInfo.setTextColor(Color.parseColor("#FFD54F"))
                    }

                    if (state.isTracking) {
                        binding.tvGpsStatus.text = "AKTIF (ON)"
                        binding.tvGpsStatus.setTextColor(Color.parseColor("#00E676"))
                        binding.btnToggle.text = "BERHENTI NARIK (OFF)"
                        binding.btnToggle.setBackgroundColor(Color.parseColor("#D50000"))
                    } else {
                        binding.tvGpsStatus.text = "STANDBY (OFF)"
                        binding.tvGpsStatus.setTextColor(Color.parseColor("#FF5252"))
                        binding.btnToggle.text = "MULAI NARIK (ON)"
                        binding.btnToggle.setBackgroundColor(Color.parseColor("#00C853"))
                    }
                }
            }
        }
    }

    private fun hasFineLocation(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun checkAndRequestPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun requestBackgroundLocationIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bgGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (!bgGranted) {
                AlertDialog.Builder(this)
                    .setTitle("Izin Lokasi Latar Belakang")
                    .setMessage("Pilih 'Izinkan sepanjang waktu' agar kilometer tetap terhitung saat Anda membuka aplikasi Maxim.")
                    .setPositiveButton("Buka Pengaturan") { _, _ ->
                        permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
                    }
                    .setNegativeButton("Nanti", null)
                    .show()
            }
        }
    }

    private fun promptIgnoreBatteryOptimization() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            runCatching { startActivity(intent) }
        }
    }
}

