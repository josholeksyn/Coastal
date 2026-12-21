package com.joko.coastalhighway

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.joko.coastalhighway.gl.CoastalRenderer
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: View
    private lateinit var statsText: TextView
    private lateinit var pauseBtn: Button
    private lateinit var setWallpaperBtn: Button
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: CoastalRenderer
    private var updatingTimeFromRenderer = false
    private var updatingHeightFromRenderer = false
    private var glResumed = false

    private fun isLiveWallpaperActive(): Boolean {
        val wpm = WallpaperManager.getInstance(this)
        val info = wpm.wallpaperInfo ?: return false
        return info.component == ComponentName(this, CoastalWallpaperService::class.java)
    }

    private fun syncWallpaperMode() {
        val active = isLiveWallpaperActive()
        if (active) {
            if (glResumed) {
                glView.onPause()
                glResumed = false
            }
            glView.visibility = View.GONE
            rootContainer.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setWallpaperBtn.visibility = View.GONE
            pauseBtn.visibility = View.GONE
            statsText.text = "Live Wallpaper Active"
        } else {
            rootContainer.setBackgroundColor(0xFF0B1622.toInt())
            glView.visibility = View.VISIBLE
            renderer.resetFrameTimer()
            if (!glResumed) {
                glView.onResume()
                glResumed = true
            }
            setWallpaperBtn.visibility = View.VISIBLE
            pauseBtn.visibility = View.VISIBLE
        }
    }

    private fun formatHour(hour: Float): String {
        val h = ((hour % 24f) + 24f) % 24f
        val hh = h.toInt()
        val mm = ((h - hh) * 60f).toInt().coerceIn(0, 59)
        return String.format(Locale.US, "%02d:%02d", hh, mm)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val prefs = CoastalSettings.prefs(this)
        rootContainer = findViewById(R.id.rootContainer)
        statsText = findViewById(R.id.statsText)
        val controlsPanel = findViewById<LinearLayout>(R.id.controlsPanel)
        val toggleHudBtn = findViewById<Button>(R.id.toggleHudBtn)
        val timeModeSpinner = findViewById<Spinner>(R.id.timeModeSpinner)
        val sunSpinner = findViewById<Spinner>(R.id.sunSpinner)
        val timeLabel = findViewById<TextView>(R.id.timeLabel)
        val timeSeek = findViewById<SeekBar>(R.id.timeSeek)
        val weatherSpinner = findViewById<Spinner>(R.id.weatherSpinner)
        val homesCheck = findViewById<CheckBox>(R.id.homesCheck)
        val hillsSpinner = findViewById<Spinner>(R.id.hillsSpinner)
        val roadSpinner = findViewById<Spinner>(R.id.roadSpinner)
        val safeRoadsCheck = findViewById<CheckBox>(R.id.safeRoadsCheck)
        val fpsSpinner = findViewById<Spinner>(R.id.fpsSpinner)
        val speedLabel = findViewById<TextView>(R.id.speedLabel)
        val speedSeek = findViewById<SeekBar>(R.id.speedSeek)
        val driveModeCheck = findViewById<CheckBox>(R.id.driveModeCheck)
        val heightLabel = findViewById<TextView>(R.id.heightLabel)
        val heightSeek = findViewById<SeekBar>(R.id.heightSeek)
        val autoHeightCheck = findViewById<CheckBox>(R.id.autoHeightCheck)
        val scaleLabel = findViewById<TextView>(R.id.scaleLabel)
        val scaleSeek = findViewById<SeekBar>(R.id.scaleSeek)
        val drawDistLabel = findViewById<TextView>(R.id.drawDistLabel)
        val drawDistSeek = findViewById<SeekBar>(R.id.drawDistSeek)
        pauseBtn = findViewById(R.id.pauseBtn)
        setWallpaperBtn = findViewById(R.id.setWallpaperBtn)

        glView = findViewById(R.id.glSurfaceView)
        glView.setEGLContextClientVersion(3)
        glView.setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        renderer = CoastalRenderer(applicationContext) { fps, worldZ, chunks, hour, height ->
            runOnUiThread {
                statsText.text = "$fps FPS | Z: ${worldZ}m | Chunks: $chunks"
                if (renderer.timeMode != CoastalSettings.TIME_MODE_MANUAL) {
                    updatingTimeFromRenderer = true
                    timeLabel.text = "Time ${formatHour(hour)}"
                    timeSeek.progress = (hour * 4f).toInt().coerceIn(0, 95)
                    updatingTimeFromRenderer = false
                }
                if (renderer.autoHeight && !renderer.driveMode) {
                    updatingHeightFromRenderer = true
                    val hi = height.toInt().coerceIn(10, 95)
                    heightLabel.text = "Height: $hi"
                    heightSeek.progress = (hi - 10).coerceIn(0, 80)
                    updatingHeightFromRenderer = false
                }
            }
        }
        CoastalSettings.applyTo(this, renderer, defaultFpsIndex = 2) // 60 FPS default in preview
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

        glView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    val nx = (event.x / v.width.coerceAtLeast(1)) * 2f - 1f
                    renderer.parallaxInput = nx.coerceIn(-1f, 1f)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    renderer.parallaxInput = 0f
                }
            }
            true
        }

        toggleHudBtn.setOnClickListener {
            val showing = controlsPanel.visibility == View.VISIBLE
            controlsPanel.visibility = if (showing) View.GONE else View.VISIBLE
            toggleHudBtn.text = if (showing) "Show" else "Hide"
        }

        timeModeSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            CoastalSettings.TIME_MODE_LABELS,
        )
        val initMode = prefs.getInt(CoastalSettings.KEY_TIME_MODE, CoastalSettings.TIME_MODE_DEVICE).coerceIn(0, 2)
        timeModeSpinner.setSelection(initMode)
        timeModeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                renderer.timeMode = pos
                prefs.edit().putInt(CoastalSettings.KEY_TIME_MODE, pos).apply()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        sunSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            CoastalSettings.SUN_LABELS,
        )
        sunSpinner.setSelection(prefs.getInt(CoastalSettings.KEY_SUN_OVER_WATER, CoastalSettings.SUN_BOTH).coerceIn(0, 2))
        sunSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                renderer.sunOverWater = pos
                prefs.edit().putInt(CoastalSettings.KEY_SUN_OVER_WATER, pos).apply()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val initHour = prefs.getFloat(CoastalSettings.KEY_TIME_HOURS, 12f)
        timeSeek.progress = (initHour * 4f).toInt().coerceIn(0, 95)
        timeLabel.text = "Time ${formatHour(initHour)}"

        timeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (updatingTimeFromRenderer) return
                val hour = progress / 4f
                renderer.timeOfDayHours = hour
                timeLabel.text = "Time ${formatHour(hour)}"
                if (fromUser && renderer.timeMode != CoastalSettings.TIME_MODE_MANUAL) {
                    renderer.timeMode = CoastalSettings.TIME_MODE_MANUAL
                    timeModeSpinner.setSelection(CoastalSettings.TIME_MODE_MANUAL)
                    prefs.edit().putInt(CoastalSettings.KEY_TIME_MODE, CoastalSettings.TIME_MODE_MANUAL).apply()
                }
                prefs.edit().putFloat(CoastalSettings.KEY_TIME_HOURS, hour).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        weatherSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            CoastalSettings.WEATHER_LABELS,
        )
        weatherSpinner.setSelection(prefs.getInt(CoastalSettings.KEY_WEATHER_MODE, CoastalSettings.WEATHER_AUTO).coerceIn(0, CoastalSettings.WEATHER_LABELS.lastIndex))
        weatherSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                renderer.weatherMode = pos
                prefs.edit().putInt(CoastalSettings.KEY_WEATHER_MODE, pos).apply()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        hillsSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            CoastalSettings.HILLS_LABELS,
        )
        hillsSpinner.setSelection(prefs.getInt(CoastalSettings.KEY_HILLS, 0).coerceIn(0, CoastalSettings.HILLS_VALUES.lastIndex))
        hillsSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                renderer.steepness = CoastalSettings.HILLS_VALUES[pos]
                prefs.edit().putInt(CoastalSettings.KEY_HILLS, pos).apply()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        fpsSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            CoastalSettings.FPS_LABELS,
        )
        fpsSpinner.setSelection(prefs.getInt(CoastalSettings.KEY_FPS_CAP, 2).coerceIn(0, CoastalSettings.FPS_VALUES.lastIndex))
        fpsSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                renderer.targetFps = CoastalSettings.FPS_VALUES[pos]
                prefs.edit().putInt(CoastalSettings.KEY_FPS_CAP, pos).apply()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val initSpeed = prefs.getInt(CoastalSettings.KEY_SPEED, 5).coerceIn(0, 60)
        speedSeek.progress = initSpeed
        speedLabel.text = "Speed: $initSpeed"
        speedSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                renderer.speed = progress.toFloat()
                speedLabel.text = "Speed: $progress"
                prefs.edit().putInt(CoastalSettings.KEY_SPEED, progress).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val initHeight = prefs.getInt(CoastalSettings.KEY_HEIGHT, 90).coerceIn(10, 90)
        heightSeek.progress = initHeight - 10
        heightLabel.text = "Height: $initHeight"
        heightSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (updatingHeightFromRenderer) return
                val h = 10 + progress
                renderer.heightOffset = h.toFloat()
                heightLabel.text = "Height: $h"
                if (fromUser && autoHeightCheck.isChecked) {
                    autoHeightCheck.isChecked = false
                    renderer.autoHeight = false
                    prefs.edit().putBoolean(CoastalSettings.KEY_AUTO_HEIGHT, false).apply()
                }
                prefs.edit().putInt(CoastalSettings.KEY_HEIGHT, h).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        autoHeightCheck.isChecked = prefs.getBoolean(CoastalSettings.KEY_AUTO_HEIGHT, false)
        autoHeightCheck.setOnCheckedChangeListener { _, isChecked ->
            renderer.autoHeight = isChecked
            prefs.edit().putBoolean(CoastalSettings.KEY_AUTO_HEIGHT, isChecked).apply()
        }

        fun updateDriveUiState(driving: Boolean) {
            speedSeek.isEnabled = !driving
            heightSeek.isEnabled = !driving
            autoHeightCheck.isEnabled = !driving
            val alpha = if (driving) 0.42f else 1.0f
            speedSeek.alpha = alpha
            heightSeek.alpha = alpha
            autoHeightCheck.alpha = alpha
            if (driving) {
                speedLabel.text = "Speed: Car"
                heightLabel.text = "Height: Car"
                if (roadSpinner.selectedItemPosition == CoastalSettings.ROAD_OFF) {
                    roadSpinner.setSelection(CoastalSettings.ROAD_ALWAYS)
                    renderer.roadMode = CoastalSettings.ROAD_ALWAYS
                    prefs.edit().putInt(CoastalSettings.KEY_ROAD_MODE, CoastalSettings.ROAD_ALWAYS).apply()
                }
            } else {
                speedLabel.text = "Speed: ${speedSeek.progress}"
                heightLabel.text = "Height: ${10 + heightSeek.progress}"
            }
        }

        val initDrive = prefs.getBoolean(CoastalSettings.KEY_DRIVE_MODE, false)
        driveModeCheck.isChecked = initDrive
        driveModeCheck.setOnCheckedChangeListener { _, isChecked ->
            renderer.driveMode = isChecked
            prefs.edit().putBoolean(CoastalSettings.KEY_DRIVE_MODE, isChecked).apply()
            updateDriveUiState(isChecked)
        }

        homesCheck.isChecked = prefs.getBoolean(CoastalSettings.KEY_INCLUDE_HOUSES, true)
        homesCheck.setOnCheckedChangeListener { _, isChecked ->
            renderer.includeHouses = isChecked
            prefs.edit().putBoolean(CoastalSettings.KEY_INCLUDE_HOUSES, isChecked).apply()
        }

        val initScalePct = prefs.getInt(CoastalSettings.KEY_RENDER_SCALE, 75).coerceIn(50, 100)
        scaleSeek.progress = ((initScalePct - 50) / 5).coerceIn(0, 10)
        scaleLabel.text = "Size: $initScalePct%"
        scaleSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 50 + progress * 5
                renderer.renderScale = pct / 100f
                scaleLabel.text = "Size: $pct%"
                prefs.edit().putInt(CoastalSettings.KEY_RENDER_SCALE, pct).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val initDrawChunks = prefs.getInt(CoastalSettings.KEY_DRAW_CHUNKS, CoastalSettings.DEFAULT_DRAW_CHUNKS)
            .coerceIn(CoastalSettings.MIN_DRAW_CHUNKS, CoastalSettings.MAX_DRAW_CHUNKS)
        drawDistSeek.max = CoastalSettings.MAX_DRAW_CHUNKS - CoastalSettings.MIN_DRAW_CHUNKS
        drawDistSeek.progress = initDrawChunks - CoastalSettings.MIN_DRAW_CHUNKS
        drawDistLabel.text = "Draw: ${initDrawChunks * 120}m"
        drawDistSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val chunks = CoastalSettings.MIN_DRAW_CHUNKS + progress
                renderer.drawChunks = chunks
                drawDistLabel.text = "Draw: ${chunks * 120}m"
                prefs.edit().putInt(CoastalSettings.KEY_DRAW_CHUNKS, chunks).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        roadSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            CoastalSettings.ROAD_LABELS,
        )
        val initRoad = prefs.getInt(CoastalSettings.KEY_ROAD_MODE, CoastalSettings.ROAD_VARYING).coerceIn(0, 2)
        val effectiveInitRoad = if (initDrive && initRoad == CoastalSettings.ROAD_OFF) CoastalSettings.ROAD_ALWAYS else initRoad
        roadSpinner.setSelection(effectiveInitRoad)
        safeRoadsCheck.isEnabled = initDrive || effectiveInitRoad != CoastalSettings.ROAD_OFF
        safeRoadsCheck.alpha = if (safeRoadsCheck.isEnabled) 1f else 0.45f
        safeRoadsCheck.isChecked = prefs.getBoolean(CoastalSettings.KEY_SAFE_ROADS, false)
        safeRoadsCheck.setOnCheckedChangeListener { _, isChecked ->
            renderer.safeRoads = isChecked
            prefs.edit().putBoolean(CoastalSettings.KEY_SAFE_ROADS, isChecked).apply()
        }
        roadSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val effectivePos = if (renderer.driveMode && pos == CoastalSettings.ROAD_OFF) {
                    roadSpinner.setSelection(CoastalSettings.ROAD_ALWAYS)
                    CoastalSettings.ROAD_ALWAYS
                } else {
                    pos
                }
                renderer.roadMode = effectivePos
                safeRoadsCheck.isEnabled = renderer.driveMode || effectivePos != CoastalSettings.ROAD_OFF
                safeRoadsCheck.alpha = if (safeRoadsCheck.isEnabled) 1f else 0.45f
                prefs.edit().putInt(CoastalSettings.KEY_ROAD_MODE, effectivePos).apply()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        updateDriveUiState(initDrive)

        pauseBtn.setOnClickListener {
            renderer.isPaused = !renderer.isPaused
            pauseBtn.text = if (renderer.isPaused) "Play" else "Pause"
        }

        setWallpaperBtn.setOnClickListener {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, CoastalWallpaperService::class.java),
                )
            }
            try {
                startActivity(intent)
            } catch (_: Exception) {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        CoastalWallpaperService.statsListener = { fps, worldZ, chunks, _, _ ->
            runOnUiThread {
                if (isLiveWallpaperActive()) {
                    statsText.text = "$fps FPS | Z: ${worldZ}m | Chunks: $chunks (Live)"
                }
            }
        }
        syncWallpaperMode()
    }

    override fun onPause() {
        CoastalWallpaperService.statsListener = null
        if (glResumed) {
            glView.onPause()
            glResumed = false
        }
        super.onPause()
    }

    override fun onDestroy() {
        renderer.release()
        super.onDestroy()
    }
}
