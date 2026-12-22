package com.lovedrive.auto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

class SpeedHudHelper(private val context: Context) {

    companion object {
        private const val STALE_MS = 10_000L

        fun hasLocationPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private var locationManager: LocationManager? = null
    private var isListening = false

    @Volatile
    private var lastSpeedKmh: Int? = null

    @Volatile
    private var lastFixTimeMs: Long = 0L

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (location.hasSpeed()) {
                val rawKmh = (location.speed * 3.6f).roundToInt()
                lastSpeedKmh = if (rawKmh < 2) 0 else rawKmh.coerceIn(0, 260)
                lastFixTimeMs = System.currentTimeMillis()
            }
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {
            lastSpeedKmh = null
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (isListening) return
        if (!hasLocationPermission(context)) {
            lastSpeedKmh = null
            return
        }
        try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            locationManager = lm
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1000L,
                    0f,
                    listener,
                    Looper.getMainLooper()
                )
                isListening = true
            }
        } catch (_: Exception) {
            isListening = false
        }
    }

    fun stop() {
        if (!isListening) return
        try {
            locationManager?.removeUpdates(listener)
        } catch (_: Exception) {
        }
        isListening = false
    }

    fun getCurrentSpeedKmh(): Int? {
        val speed = lastSpeedKmh ?: return null
        if (System.currentTimeMillis() - lastFixTimeMs > STALE_MS) return null
        return speed
    }
}
