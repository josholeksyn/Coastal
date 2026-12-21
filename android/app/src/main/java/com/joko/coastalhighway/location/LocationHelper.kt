package com.joko.coastalhighway.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import java.util.TimeZone

object LocationHelper {
    private const val PREFS_LOC = "coastal_location"
    private const val KEY_LAT = "lat"
    private const val KEY_LON = "lon"
    private const val KEY_HAS_REAL_LOC = "has_real_loc"

    data class Coords(
        val latitude: Double,
        val longitude: Double,
        val isRealLocation: Boolean,
    )

    fun hasCoarseLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * Returns cached/live device coarse coordinates if permitted, otherwise falls back
     * to a timezone-meridian estimate at mid-latitude (~37.5°N).
     */
    fun getBestCoords(context: Context): Coords {
        val prefs = context.getSharedPreferences(PREFS_LOC, Context.MODE_PRIVATE)
        if (hasCoarseLocationPermission(context)) {
            refreshFromSystem(context)?.let { loc ->
                prefs.edit()
                    .putFloat(KEY_LAT, loc.latitude.toFloat())
                    .putFloat(KEY_LON, loc.longitude.toFloat())
                    .putBoolean(KEY_HAS_REAL_LOC, true)
                    .apply()
                return Coords(loc.latitude, loc.longitude, isRealLocation = true)
            }
        }
        if (prefs.getBoolean(KEY_HAS_REAL_LOC, false)) {
            return Coords(
                prefs.getFloat(KEY_LAT, 36.2704f).toDouble(),
                prefs.getFloat(KEY_LON, -121.8081f).toDouble(),
                isRealLocation = true,
            )
        }
        // Fallback: approximate longitude from device timezone offset
        val tzHours = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 3_600_000.0
        return Coords(
            latitude = 37.5,
            longitude = tzHours * 15.0,
            isRealLocation = false,
        )
    }

    @SuppressLint("MissingPermission")
    fun refreshFromSystem(context: Context): Location? {
        if (!hasCoarseLocationPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            LocationManager.GPS_PROVIDER,
        )
        var best: Location? = null
        for (p in providers) {
            val loc = try {
                lm.getLastKnownLocation(p)
            } catch (_: SecurityException) {
                null
            } catch (_: Exception) {
                null
            }
            if (loc != null && (best == null || loc.time > best.time)) {
                best = loc
            }
        }
        return best
    }
}
