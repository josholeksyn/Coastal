package com.joko.coastalhighway.weather

import android.content.Context
import android.util.Log
import com.joko.coastalhighway.CoastalSettings
import com.joko.coastalhighway.location.LocationHelper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight, keyless Open-Meteo live weather fetcher & cache.
 * Refreshes at most every 30 minutes on a background thread and maps WMO weather codes
 * directly to CoastalSettings.WEATHER_* modes.
 */
object OpenMeteoWeatherManager {
    private const val TAG = "CoastalWeather"
    private const val PREFS = "coastal_live_weather"
    private const val KEY_MODE = "weather_mode"
    private const val KEY_LABEL = "weather_label"
    private const val KEY_TEMP_C = "temp_c"
    private const val KEY_UPDATED_MS = "updated_ms"
    private const val KEY_ERROR = "last_error"

    private const val REFRESH_INTERVAL_MS = 30L * 60L * 1000L // 30 minutes
    private val executor = Executors.newSingleThreadExecutor()
    private val fetching = AtomicBoolean(false)

    data class LiveStatus(
        val mappedMode: Int,
        val label: String,
        val tempC: Float?,
        val updatedMs: Long,
        val lastError: String?,
        val isFetching: Boolean,
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getCachedWeatherMode(context: Context): Int =
        prefs(context).getInt(KEY_MODE, CoastalSettings.WEATHER_CLEAR)

    fun getStatus(context: Context): LiveStatus {
        val p = prefs(context)
        val hasTemp = p.contains(KEY_TEMP_C)
        return LiveStatus(
            mappedMode = p.getInt(KEY_MODE, CoastalSettings.WEATHER_CLEAR),
            label = p.getString(KEY_LABEL, "Not fetched yet") ?: "Not fetched yet",
            tempC = if (hasTemp) p.getFloat(KEY_TEMP_C, 0f) else null,
            updatedMs = p.getLong(KEY_UPDATED_MS, 0L),
            lastError = p.getString(KEY_ERROR, null),
            isFetching = fetching.get(),
        )
    }

    fun refreshIfNeeded(
        context: Context,
        force: Boolean = false,
        onComplete: (() -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        val p = prefs(appCtx)
        val now = System.currentTimeMillis()
        val last = p.getLong(KEY_UPDATED_MS, 0L)
        if (!force && last > 0L && now - last < REFRESH_INTERVAL_MS) {
            onComplete?.invoke()
            return
        }
        if (!fetching.compareAndSet(false, true)) return

        executor.execute {
            try {
                val coords = LocationHelper.getBestCoords(appCtx)
                val urlStr = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code,cloud_cover",
                    coords.latitude,
                    coords.longitude,
                )
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("User-Agent", "CoastalHighwayLiveWallpaper/1.0")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                val current = json.getJSONObject("current")
                val wmoCode = current.optInt("weather_code", 0)
                val tempC = current.optDouble("temperature_2m", Double.NaN)
                val cloudCover = current.optInt("cloud_cover", 0)
                val (mapped, label) = mapWmoCode(wmoCode, cloudCover)

                val ed = p.edit()
                    .putInt(KEY_MODE, mapped)
                    .putString(KEY_LABEL, label)
                    .putLong(KEY_UPDATED_MS, System.currentTimeMillis())
                    .remove(KEY_ERROR)
                if (!tempC.isNaN()) ed.putFloat(KEY_TEMP_C, tempC.toFloat())
                ed.apply()
                Log.i(TAG, "Open-Meteo updated: wmo=$wmoCode cloud=$cloudCover -> $label ($mapped)")
            } catch (e: Exception) {
                Log.w(TAG, "Open-Meteo fetch failed: ${e.message}")
                p.edit().putString(KEY_ERROR, e.message ?: "Network error").apply()
            } finally {
                fetching.set(false)
                onComplete?.invoke()
            }
        }
    }

    private fun mapWmoCode(wmoCode: Int, cloudCoverPct: Int): Pair<Int, String> = when (wmoCode) {
        0 -> if (cloudCoverPct >= 35) {
            CoastalSettings.WEATHER_PARTLY_CLOUDY to "Partly Cloudy"
        } else {
            CoastalSettings.WEATHER_CLEAR to "Clear"
        }
        1, 2 -> CoastalSettings.WEATHER_PARTLY_CLOUDY to "Partly Cloudy"
        3 -> CoastalSettings.WEATHER_OVERCAST to "Overcast"
        45, 48 -> CoastalSettings.WEATHER_FOGGY to "Foggy"
        51, 53, 55, 56, 57 -> CoastalSettings.WEATHER_STORMY to "Drizzle / Rain"
        61, 63, 65, 66, 67, 80, 81, 82 -> CoastalSettings.WEATHER_STORMY to "Rain"
        71, 77, 85 -> CoastalSettings.WEATHER_LIGHT_SNOW to "Light Snow"
        73, 75, 86 -> CoastalSettings.WEATHER_HEAVY_SNOW to "Heavy Snow"
        95, 96, 99 -> CoastalSettings.WEATHER_STORMY to "Thunderstorm"
        else -> CoastalSettings.WEATHER_PARTLY_CLOUDY to "Partly Cloudy"
    }
}
