package com.ojol.odometerpro

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            OdometerRepository.init(context)
            if (OdometerRepository.state.value.isTracking) {
                val serviceIntent = Intent(context, OdometerService::class.java).apply {
                    action = OdometerService.ACTION_START
                }
                ContextCompat.startForegroundService(context, serviceIntent)
            }
        }
    }
}

