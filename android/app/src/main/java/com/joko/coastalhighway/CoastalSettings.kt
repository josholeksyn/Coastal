package com.joko.coastalhighway

import android.content.Context
import android.content.SharedPreferences
import com.joko.coastalhighway.gl.CoastalRenderer

object CoastalSettings {
    const val PREFS_NAME = "coastal_prefs"
    const val KEY_TIME_MODE = "time_mode"
    const val KEY_TIME_HOURS = "time_hours"
    const val KEY_WEATHER_MODE = "weather_mode"
    const val KEY_FOG = "is_foggy"
    const val KEY_HILLS = "hills_index"
    const val KEY_SPEED = "speed"
    const val KEY_HEIGHT = "height"
    const val KEY_AUTO_HEIGHT = "auto_height"
    const val KEY_ROAD = "include_road"
    const val KEY_FPS_CAP = "fps_cap_index"

    const val TIME_MODE_DEVICE = 0
    const val TIME_MODE_CYCLE = 1
    const val TIME_MODE_MANUAL = 2
    val TIME_MODE_LABELS = listOf("Device Clock", "24h Cycle", "Manual")

    const val WEATHER_AUTO = 0
    const val WEATHER_CLEAR = 1
    const val WEATHER_PARTLY_CLOUDY = 2
    const val WEATHER_OVERCAST = 3
    const val WEATHER_STORMY = 4
    val WEATHER_LABELS = listOf("Auto (Varying)", "Clear", "Partly Cloudy", "Overcast", "Stormy")

    val HILLS_VALUES = floatArrayOf(-1f, 0.02f, 0.15f, 0.5f, 0.9f)
    val HILLS_LABELS = listOf("Auto (Varying)", "Smooth Coast", "Gentle Bluffs", "Moderate", "Steep Cliffs")

    // 0 = 30 FPS, 1 = 60 FPS, 2 = Uncapped (0)
    val FPS_VALUES = intArrayOf(30, 60, 0)
    val FPS_LABELS = listOf("30 FPS", "60 FPS", "Uncapped")

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun applyTo(context: Context, renderer: CoastalRenderer, defaultFpsIndex: Int = 1) {
        val p = prefs(context)
        val hillsIdx = p.getInt(KEY_HILLS, 0).coerceIn(0, HILLS_VALUES.lastIndex)
        val fpsIdx = p.getInt(KEY_FPS_CAP, defaultFpsIndex).coerceIn(0, FPS_VALUES.lastIndex)
        renderer.timeMode = p.getInt(KEY_TIME_MODE, TIME_MODE_DEVICE).coerceIn(0, 2)
        renderer.timeOfDayHours = p.getFloat(KEY_TIME_HOURS, 12f)
        renderer.weatherMode = p.getInt(KEY_WEATHER_MODE, WEATHER_AUTO).coerceIn(0, 4)
        renderer.isFoggy = p.getBoolean(KEY_FOG, false)
        renderer.steepness = HILLS_VALUES[hillsIdx]
        renderer.speed = p.getInt(KEY_SPEED, 5).toFloat()
        renderer.heightOffset = p.getInt(KEY_HEIGHT, 90).toFloat()
        renderer.autoHeight = p.getBoolean(KEY_AUTO_HEIGHT, false)
        renderer.includeRoad = p.getBoolean(KEY_ROAD, true)
        renderer.targetFps = FPS_VALUES[fpsIdx]
    }
}
