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

    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: CoastalRenderer
    private var updatingTimeFromRenderer = false
    private var updatingHeightFromRenderer = false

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
        val statsText = findViewById<TextView>(R.id.statsText)
        val controlsPanel = findViewById<LinearLayout>(R.id.controlsPanel)
        val toggleHudBtn = findViewById<Button>(R.id.toggleHudBtn)
        val timeModeSpinner = findViewById<Spinner>(R.id.timeModeSpinner)
        val timeLabel = findViewById<TextView>(R.id.timeLabel)
        val timeSeek = findViewById<SeekBar>(R.id.timeSeek)
        val weatherSpinner = findViewById<Spinner>(R.id.weatherSpinner)
        val hillsSpinner = findViewById<Spinner>(R.id.hillsSpinner)
        val fpsSpinner = findViewById<Spinner>(R.id.fpsSpinner)
        val speedLabel = findViewById<TextView>(R.id.speedLabel)
        val speedSeek = findViewById<SeekBar>(R.id.speedSeek)
        val heightLabel = findViewById<TextView>(R.id.heightLabel)
        val heightSeek = findViewById<SeekBar>(R.id.heightSeek)
        val autoHeightCheck = findViewById<CheckBox>(R.id.autoHeightCheck)
        val roadCheck = findViewById<CheckBox>(R.id.roadCheck)
        val fogCheck = findViewById<CheckBox>(R.id.fogCheck)
        val pauseBtn = findViewById<Button>(R.id.pauseBtn)
        val setWallpaperBtn = findViewById<Button>(R.id.setWallpaperBtn)

        glView = findViewById(R.id.glSurfaceView)
        glView.setEGLContextClientVersion(3)
        renderer = CoastalRenderer { fps, worldZ, chunks, hour, height ->
            runOnUiThread {
                statsText.text = "$fps FPS | Z: ${worldZ}m | Chunks: $chunks"
                if (renderer.timeMode != CoastalSettings.TIME_MODE_MANUAL) {
                    updatingTimeFromRenderer = true
                    timeLabel.text = "Time ${formatHour(hour)}"
                    timeSeek.progress = (hour * 4f).toInt().coerceIn(0, 95)
                    updatingTimeFromRenderer = false
                }
                if (renderer.autoHeight) {
                    updatingHeightFromRenderer = true
                    val hi = height.toInt().coerceIn(10, 95)
                    heightLabel.text = "Height: $hi"
                    heightSeek.progress = (hi - 10).coerceIn(0, 80)
                    updatingHeightFromRenderer = false
                }
            }
        }
        CoastalSettings.applyTo(this, renderer, defaultFpsIndex = 1) // 60 FPS default in preview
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
        weatherSpinner.setSelection(prefs.getInt(CoastalSettings.KEY_WEATHER_MODE, CoastalSettings.WEATHER_AUTO).coerceIn(0, 4))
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
        fpsSpinner.setSelection(prefs.getInt(CoastalSettings.KEY_FPS_CAP, 0).coerceIn(0, CoastalSettings.FPS_VALUES.lastIndex))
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

        roadCheck.isChecked = prefs.getBoolean(CoastalSettings.KEY_ROAD, true)
        roadCheck.setOnCheckedChangeListener { _, isChecked ->
            renderer.includeRoad = isChecked
            prefs.edit().putBoolean(CoastalSettings.KEY_ROAD, isChecked).apply()
        }

        fogCheck.isChecked = prefs.getBoolean(CoastalSettings.KEY_FOG, false)
        fogCheck.setOnCheckedChangeListener { _, isChecked ->
            renderer.isFoggy = isChecked
            prefs.edit().putBoolean(CoastalSettings.KEY_FOG, isChecked).apply()
        }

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
        renderer.resetFrameTimer()
        glView.onResume()
    }

    override fun onPause() {
        glView.onPause()
        super.onPause()
    }
}
