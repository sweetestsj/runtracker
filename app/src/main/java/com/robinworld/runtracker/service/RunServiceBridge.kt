package com.robinworld.runtracker.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

interface RunServiceBridge {
    fun startTrackingService()
    fun stopTrackingService()
}

@Singleton
class AndroidRunServiceBridge @Inject constructor(
    @ApplicationContext private val context: Context,
) : RunServiceBridge {
    private val appContext = context.applicationContext

    override fun startTrackingService() {
        if (!FusedLocationClientImpl.hasLocationPermission(appContext)) {
            return
        }
        val intent = Intent(appContext, RunTrackingService::class.java).apply {
            action = RunTrackingService.ACTION_START_TRACKING
        }
        runCatching {
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    override fun stopTrackingService() {
        val intent = Intent(appContext, RunTrackingService::class.java).apply {
            action = RunTrackingService.ACTION_STOP_SERVICE
        }
        runCatching {
            appContext.stopService(intent)
        }
    }
}
