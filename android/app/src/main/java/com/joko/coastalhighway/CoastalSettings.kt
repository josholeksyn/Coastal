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
    const val KEY_ROAD_MODE = "road_mode"
    const val KEY_FPS_CAP = "fps_cap_index"
    const val KEY_SUN_OVER_WATER = "sun_over_water"
    const val KEY_RENDER_SCALE = "render_scale_pct"
    const val KEY_DRAW_CHUNKS = "draw_chunks"
    const val KEY_DRIVE_MODE = "drive_mode"
    const val KEY_SAFE_ROADS = "safe_roads"
    const val KEY_INCLUDE_HOUSES = "include_houses"
    const val KEY_PERF_PRESET = "perf_preset"

    // 4-tick overall Performance & Quality presets: 0 = Performance, 1 = Balanced, 2 = High, 3 = Quality
    data class PerfPreset(val label: String, val fpsIndex: Int, val renderScalePct: Int, val drawChunks: Int)
    val PERF_PRESETS = listOf(
        PerfPreset("Performance", fpsIndex = 0, renderScalePct = 60, drawChunks = 10), // 30 FPS, 60%, 1200m
        PerfPreset("Balanced", fpsIndex = 1, renderScalePct = 70, drawChunks = 13),    // 45 FPS, 70%, 1560m
        PerfPreset("High", fpsIndex = 2, renderScalePct = 80, drawChunks = 15),        // 60 FPS, 80%, 1800m
        PerfPreset("Quality", fpsIndex = 3, renderScalePct = 100, drawChunks = 18),    // Uncapped, 100%, 2160m
    )

    const val MIN_DRAW_CHUNKS = 8
    const val MAX_DRAW_CHUNKS = 18
    const val DEFAULT_DRAW_CHUNKS = 14

    const val SUN_BOTH = 0
    const val SUN_SUNRISE = 1
    const val SUN_SUNSET = 2
    val SUN_LABELS = listOf("Sun: Both", "Sun: Sunrise", "Sun: Sunset")

    const val ROAD_ALWAYS = 0
    const val ROAD_VARYING = 1
    const val ROAD_OFF = 2
    val ROAD_LABELS = listOf("Road: Always", "Road: Varying", "Road: Off")

    const val TIME_MODE_DEVICE = 0
    const val TIME_MODE_CYCLE = 1
    const val TIME_MODE_MANUAL = 2
    val TIME_MODE_LABELS = listOf("Device Clock", "24h Cycle", "Manual")

    const val WEATHER_AUTO = 0
    const val WEATHER_CLEAR = 1
    const val WEATHER_PARTLY_CLOUDY = 2
    const val WEATHER_OVERCAST = 3
    const val WEATHER_FOGGY = 4
    const val WEATHER_STORMY = 5
    const val WEATHER_LIGHT_SNOW = 6
    const val WEATHER_HEAVY_SNOW = 7
    val WEATHER_LABELS = listOf(
        "Auto (Varying)",
        "Clear",
        "Partly Cloudy",
        "Overcast",
        "Foggy",
        "Stormy",
        "Light Snow",
        "Heavy Snow",
    )

    val HILLS_VALUES = floatArrayOf(-1f, 0.02f, 0.15f, 0.5f, 0.9f)
    val HILLS_LABELS = listOf("Auto (Varying)", "Smooth Coast", "Gentle Bluffs", "Moderate", "Steep Cliffs")

    // 0 = 30 FPS, 1 = 45 FPS, 2 = 60 FPS, 3 = Uncapped (0)
    val FPS_VALUES = intArrayOf(30, 45, 60, 0)
    val FPS_LABELS = listOf("30 FPS", "45 FPS", "60 FPS", "Uncapped")

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun applyTo(context: Context, renderer: CoastalRenderer, defaultFpsIndex: Int = 2) {
        val p = prefs(context)
        val hillsIdx = p.getInt(KEY_HILLS, 0).coerceIn(0, HILLS_VALUES.lastIndex)
        val fpsIdx = p.getInt(KEY_FPS_CAP, defaultFpsIndex).coerceIn(0, FPS_VALUES.lastIndex)
        renderer.timeMode = p.getInt(KEY_TIME_MODE, TIME_MODE_DEVICE).coerceIn(0, 2)
        renderer.timeOfDayHours = p.getFloat(KEY_TIME_HOURS, 12f)
        renderer.weatherMode = p.getInt(KEY_WEATHER_MODE, WEATHER_AUTO).coerceIn(0, WEATHER_LABELS.lastIndex)
        renderer.steepness = HILLS_VALUES[hillsIdx]
        renderer.speed = p.getInt(KEY_SPEED, 5).toFloat()
        renderer.heightOffset = p.getInt(KEY_HEIGHT, 90).toFloat()
        renderer.autoHeight = p.getBoolean(KEY_AUTO_HEIGHT, false)
        val driveMode = p.getBoolean(KEY_DRIVE_MODE, false)
        renderer.driveMode = driveMode
        renderer.safeRoads = p.getBoolean(KEY_SAFE_ROADS, false)
        renderer.includeHouses = p.getBoolean(KEY_INCLUDE_HOUSES, true)
        val rawRoadMode = p.getInt(KEY_ROAD_MODE, ROAD_VARYING).coerceIn(0, 2)
        renderer.roadMode = if (driveMode && rawRoadMode == ROAD_OFF) ROAD_ALWAYS else rawRoadMode
        renderer.sunOverWater = p.getInt(KEY_SUN_OVER_WATER, SUN_BOTH).coerceIn(0, 2)
        renderer.renderScale = p.getInt(KEY_RENDER_SCALE, 75).coerceIn(50, 100) / 100f
        renderer.drawChunks = p.getInt(KEY_DRAW_CHUNKS, DEFAULT_DRAW_CHUNKS).coerceIn(MIN_DRAW_CHUNKS, MAX_DRAW_CHUNKS)
        renderer.targetFps = FPS_VALUES[fpsIdx]
    }

    fun resetDefaults(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
