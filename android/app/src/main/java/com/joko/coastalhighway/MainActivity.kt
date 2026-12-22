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

open class MainActivity : AppCompatActivity() {

    protected open fun isLaunchedFromPicker(): Boolean = false

    companion object {
        const val EXTRA_PROMPT_LOCATION = "extra_prompt_location"
        private const val REQ_LOCATION = 1001
    }

    private lateinit var rootContainer: View
    private lateinit var weatherSpinner: Spinner
    private lateinit var sunTimesLabel: TextView
    private lateinit var sunLocationStatus: TextView
    private lateinit var liveWeatherLabel: TextView
    private lateinit var liveWeatherStatus: TextView
    private lateinit var locationPromptBanner: View
    private lateinit var wallpaperWarningBanner: TextView
    private lateinit var controlsScroll: android.widget.ScrollView
    private lateinit var subpageHeader: View
    private lateinit var subpageTitle: TextView
    private lateinit var pageHome: View
    private lateinit var pageSkyWeather: View
    private lateinit var pageRoadLand: View
    private lateinit var pagePerfQuality: View
    private lateinit var pageAbout: View
    private var currentSubpage: View? = null
    private lateinit var statsText: TextView
    private lateinit var pauseBtn: Button
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: CoastalRenderer
    private var updatingTimeFromRenderer = false
    private var updatingHeightFromRenderer = false
    private var updatingFromPerfPreset = false
    private var glResumed = false

    private fun isLiveWallpaperActive(): Boolean {
        val wpm = WallpaperManager.getInstance(this)
        val info = wpm.wallpaperInfo ?: return false
        return info.component == ComponentName(this, CoastalWallpaperService::class.java)
    }

    private fun syncWallpaperMode() {
        val active = isLiveWallpaperActive()
        val fromPicker = isLaunchedFromPicker()
        if (active) {
            if (glResumed) {
                glView.onPause()
                glResumed = false
            }
            glView.visibility = View.GONE
            rootContainer.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            wallpaperWarningBanner.visibility = View.GONE
            pauseBtn.visibility = View.GONE
            statsText.text = "Coastra Pro Live Wallpaper"
        } else {
            rootContainer.setBackgroundColor(0xFF0B1622.toInt())
            wallpaperWarningBanner.visibility = if (fromPicker) View.GONE else View.VISIBLE
            glView.visibility = View.VISIBLE
            renderer.resetFrameTimer()
            if (!glResumed) {
                glView.onResume()
                glResumed = true
            }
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
        locationPromptBanner = findViewById(R.id.locationPromptBanner)
        val locationPromptText = findViewById<View>(R.id.locationPromptText)
        val locationPromptDismiss = findViewById<View>(R.id.locationPromptDismiss)
        wallpaperWarningBanner = findViewById(R.id.wallpaperWarningBanner)
        controlsScroll = findViewById(R.id.controlsScroll)
        subpageHeader = findViewById(R.id.subpageHeader)
        subpageTitle = findViewById(R.id.subpageTitle)
        val backToHomeBtn = findViewById<Button>(R.id.backToHomeBtn)
        pageHome = findViewById(R.id.pageHome)
        pageSkyWeather = findViewById(R.id.pageSkyWeather)
        pageRoadLand = findViewById(R.id.pageRoadLand)
        pagePerfQuality = findViewById(R.id.pagePerfQuality)
        pageAbout = findViewById(R.id.pageAbout)
        statsText = findViewById(R.id.statsText)
        val toggleHudBtn = findViewById<Button>(R.id.toggleHudBtn)

        fun showPage(page: View, title: String? = null) {
            pageHome.visibility = if (page === pageHome) View.VISIBLE else View.GONE
            pageSkyWeather.visibility = if (page === pageSkyWeather) View.VISIBLE else View.GONE
            pageRoadLand.visibility = if (page === pageRoadLand) View.VISIBLE else View.GONE
            pagePerfQuality.visibility = if (page === pagePerfQuality) View.VISIBLE else View.GONE
            pageAbout.visibility = if (page === pageAbout) View.VISIBLE else View.GONE
            currentSubpage = if (page === pageHome) null else page
            if (title == null) {
                subpageHeader.visibility = View.GONE
            } else {
                subpageTitle.text = title
                subpageHeader.visibility = View.VISIBLE
            }
            controlsScroll.layoutParams = controlsScroll.layoutParams.apply {
                height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            }
            controlsScroll.scrollTo(0, 0)
        }

        findViewById<View>(R.id.navSkyWeather).setOnClickListener { showPage(pageSkyWeather, "SKY & WEATHER") }
        findViewById<View>(R.id.navRoadLand).setOnClickListener { showPage(pageRoadLand, "ROAD & LAND") }
        findViewById<View>(R.id.navPerfQuality).setOnClickListener { showPage(pagePerfQuality, "PERFORMANCE & QUALITY") }
        findViewById<View>(R.id.navAbout).setOnClickListener { showPage(pageAbout, "ABOUT") }
        backToHomeBtn.setOnClickListener { showPage(pageHome, null) }

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentSubpage != null) {
                    showPage(pageHome, null)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        val timeModeSpinner = findViewById<Spinner>(R.id.timeModeSpinner)
        val sunSpinner = findViewById<Spinner>(R.id.sunSpinner)
        val timeLabel = findViewById<TextView>(R.id.timeLabel)
        val timeSeek = findViewById<SeekBar>(R.id.timeSeek)
        weatherSpinner = findViewById<Spinner>(R.id.weatherSpinner)
        val sunLocationCard = findViewById<View>(R.id.sunLocationCard)
        sunTimesLabel = findViewById(R.id.sunTimesLabel)
        sunLocationStatus = findViewById(R.id.sunLocationStatus)
        val liveWeatherCard = findViewById<View>(R.id.liveWeatherCard)
        liveWeatherLabel = findViewById(R.id.liveWeatherLabel)
        liveWeatherStatus = findViewById(R.id.liveWeatherStatus)
        val homesCheck = findViewById<CheckBox>(R.id.homesCheck)
        val hillsSpinner = findViewById<Spinner>(R.id.hillsSpinner)
        val roadSpinner = findViewById<Spinner>(R.id.roadSpinner)
        val safeRoadsCheck = findViewById<CheckBox>(R.id.safeRoadsCheck)
        val perfPresetLabel = findViewById<TextView>(R.id.perfPresetLabel)
        val perfPresetSeek = findViewById<SeekBar>(R.id.perfPresetSeek)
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
        val resetDefaultsBtn = findViewById<Button>(R.id.resetDefaultsBtn)
        val moreJokoBtn = findViewById<Button>(R.id.moreJokoBtn)
        val privacyBtn = findViewById<Button>(R.id.privacyBtn)
        val termsBtn = findViewById<Button>(R.id.termsBtn)
        pauseBtn = findViewById(R.id.pauseBtn)

        // Measure home page cleanly; cap sub-page height at ~58% so the coastline stays framed above
        val maxScrollH = (resources.displayMetrics.heightPixels * 0.58f).toInt().coerceAtLeast(360)
        controlsScroll.layoutParams = controlsScroll.layoutParams.apply {
            height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        }
        controlsScroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (controlsScroll.height > maxScrollH) {
                controlsScroll.layoutParams = controlsScroll.layoutParams.apply { height = maxScrollH }
            }
        }

        glView = findViewById(R.id.glSurfaceView)
        glView.setEGLContextClientVersion(3)
        glView.setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        renderer = CoastalRenderer(applicationContext) { fps, _, _, hour, height ->
            runOnUiThread {
                statsText.text = "Coastra Pro Live Wallpaper | $fps FPS"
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
        CoastalSettings.applyTo(this, renderer, defaultFpsIndex = CoastalSettings.DEFAULT_FPS_INDEX) // Balanced (45 FPS) default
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
            val showing = controlsScroll.visibility == View.VISIBLE
            controlsScroll.visibility = if (showing) View.GONE else View.VISIBLE
            if (showing) {
                subpageHeader.visibility = View.GONE
            } else if (currentSubpage != null) {
                subpageHeader.visibility = View.VISIBLE
            }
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
        weatherSpinner.setSelection(
            prefs.getInt(CoastalSettings.KEY_WEATHER_MODE, CoastalSettings.defaultWeatherMode(this))
                .coerceIn(0, CoastalSettings.WEATHER_LABELS.lastIndex)
        )
        weatherSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                renderer.weatherMode = pos
                prefs.edit().putInt(CoastalSettings.KEY_WEATHER_MODE, pos).apply()
                if (pos == CoastalSettings.WEATHER_LIVE) {
                    refreshLiveWeatherCard(force = false)
                } else {
                    refreshLiveWeatherCard(force = false)
                }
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

        fun syncPerfPresetLabel() {
            val fpsIdx = fpsSpinner.selectedItemPosition
            val scalePct = 50 + scaleSeek.progress * 5
            val chunks = CoastalSettings.MIN_DRAW_CHUNKS + drawDistSeek.progress
            val match = CoastalSettings.PERF_PRESETS.indexOfFirst {
                it.fpsIndex == fpsIdx && it.renderScalePct == scalePct && it.drawChunks == chunks
            }
            if (match >= 0) {
                updatingFromPerfPreset = true
                perfPresetSeek.progress = match
                perfPresetLabel.text = CoastalSettings.PERF_PRESETS[match].label
                updatingFromPerfPreset = false
            } else {
                perfPresetLabel.text = "Custom"
            }
        }

        fpsSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            CoastalSettings.FPS_LABELS,
        )
        fpsSpinner.setSelection(prefs.getInt(CoastalSettings.KEY_FPS_CAP, CoastalSettings.DEFAULT_FPS_INDEX).coerceIn(0, CoastalSettings.FPS_VALUES.lastIndex))
        fpsSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                renderer.targetFps = CoastalSettings.FPS_VALUES[pos]
                prefs.edit().putInt(CoastalSettings.KEY_FPS_CAP, pos).apply()
                if (!updatingFromPerfPreset) syncPerfPresetLabel()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val initSpeed = prefs.getInt(CoastalSettings.KEY_SPEED, CoastalSettings.DEFAULT_SPEED).coerceIn(0, 60)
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

        val initHeight = prefs.getInt(CoastalSettings.KEY_HEIGHT, CoastalSettings.DEFAULT_HEIGHT).coerceIn(10, 90)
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

        autoHeightCheck.isChecked = prefs.getBoolean(CoastalSettings.KEY_AUTO_HEIGHT, true)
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

        val initScalePct = prefs.getInt(CoastalSettings.KEY_RENDER_SCALE, CoastalSettings.DEFAULT_RENDER_SCALE_PCT).coerceIn(50, 100)
        scaleSeek.progress = ((initScalePct - 50) / 5).coerceIn(0, 10)
        scaleLabel.text = "Size: $initScalePct%"
        scaleSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 50 + progress * 5
                renderer.renderScale = pct / 100f
                scaleLabel.text = "Size: $pct%"
                prefs.edit().putInt(CoastalSettings.KEY_RENDER_SCALE, pct).apply()
                if (!updatingFromPerfPreset) syncPerfPresetLabel()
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
                if (!updatingFromPerfPreset) syncPerfPresetLabel()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        perfPresetSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingFromPerfPreset) return
                val preset = CoastalSettings.PERF_PRESETS[progress.coerceIn(0, CoastalSettings.PERF_PRESETS.lastIndex)]
                updatingFromPerfPreset = true
                perfPresetLabel.text = preset.label
                fpsSpinner.setSelection(preset.fpsIndex)
                renderer.targetFps = CoastalSettings.FPS_VALUES[preset.fpsIndex]
                scaleSeek.progress = ((preset.renderScalePct - 50) / 5).coerceIn(0, 10)
                renderer.renderScale = preset.renderScalePct / 100f
                scaleLabel.text = "Size: ${preset.renderScalePct}%"
                drawDistSeek.progress = (preset.drawChunks - CoastalSettings.MIN_DRAW_CHUNKS)
                    .coerceIn(0, CoastalSettings.MAX_DRAW_CHUNKS - CoastalSettings.MIN_DRAW_CHUNKS)
                renderer.drawChunks = preset.drawChunks
                drawDistLabel.text = "Draw: ${preset.drawChunks * 120}m"
                prefs.edit()
                    .putInt(CoastalSettings.KEY_PERF_PRESET, progress)
                    .putInt(CoastalSettings.KEY_FPS_CAP, preset.fpsIndex)
                    .putInt(CoastalSettings.KEY_RENDER_SCALE, preset.renderScalePct)
                    .putInt(CoastalSettings.KEY_DRAW_CHUNKS, preset.drawChunks)
                    .apply()
                updatingFromPerfPreset = false
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        syncPerfPresetLabel()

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

        val launchWallpaperPicker = {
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
        wallpaperWarningBanner.setOnClickListener { launchWallpaperPicker() }

        resetDefaultsBtn.setOnClickListener {
            android.app.AlertDialog.Builder(this)
                .setTitle("Reset Defaults")
                .setMessage("Reset all Coastra Pro Live Wallpaper settings back to their default values?")
                .setPositiveButton("Reset") { _, _ ->
                    CoastalSettings.resetDefaults(this)
                    CoastalSettings.applyTo(this, renderer, defaultFpsIndex = CoastalSettings.DEFAULT_FPS_INDEX)
                    // Relaunch without savedInstanceState so Android doesn't restore stale CheckBox/SeekBar/Spinner states
                    val restart = Intent(this, javaClass).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    }
                    finish()
                    startActivity(restart)
                    overridePendingTransition(0, 0)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        moreJokoBtn.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://play.google.com/store/apps/developer?id=Joko+Interactive"),
                    )
                )
            } catch (_: Exception) {
            }
        }

        privacyBtn.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://joko-interactive.github.io/coastra/privacy-policy.html"),
                    )
                )
            } catch (_: Exception) {
            }
        }

        termsBtn.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://joko-interactive.github.io/coastra/terms-of-service.html"),
                    )
                )
            } catch (_: Exception) {
            }
        }

        locationPromptText.setOnClickListener {
            requestCoarseLocationPermission()
        }
        locationPromptDismiss.setOnClickListener {
            CoastalSettings.prefs(this).edit().putBoolean("location_banner_dismissed", true).apply()
            syncLocationPromptBanner()
        }
        syncLocationPromptBanner()

        sunLocationCard.setOnClickListener {
            requestCoarseLocationPermission()
        }
        liveWeatherCard.setOnClickListener {
            refreshLiveWeatherCard(force = true)
        }
        refreshSunTimesCard()
        refreshLiveWeatherCard(force = false)

        if (intent?.getBooleanExtra(EXTRA_PROMPT_LOCATION, false) == true) {
            showPage(pageSkyWeather, "SKY & WEATHER")
            requestCoarseLocationPermission()
        }
    }

    private fun syncLocationPromptBanner() {
        val hasLoc = com.joko.coastalhighway.location.LocationHelper.hasCoarseLocationPermission(this)
        val dismissed = CoastalSettings.prefs(this).getBoolean("location_banner_dismissed", false)
        locationPromptBanner.visibility = if (!hasLoc && !dismissed) View.VISIBLE else View.GONE
    }

    private fun requestCoarseLocationPermission() {
        if (com.joko.coastalhighway.location.LocationHelper.hasCoarseLocationPermission(this)) {
            refreshSunTimesCard()
            syncLocationPromptBanner()
            return
        }
        androidx.core.app.ActivityCompat.requestPermissions(
            this,
            arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION),
            REQ_LOCATION,
        )
    }

    private fun refreshSunTimesCard() {
        val coords = com.joko.coastalhighway.location.LocationHelper.getBestCoords(this)
        val sun = com.joko.coastalhighway.math.SolarCalculator.calculate(coords.latitude, coords.longitude)
        sunTimesLabel.text = "Sunrise ${formatHour(sun.sunriseHour)} · Sunset ${formatHour(sun.sunsetHour)}"
        sunLocationStatus.text = if (coords.isRealLocation) {
            "Using device coarse location"
        } else {
            "Timezone estimate — tap to allow location"
        }
    }

    private fun refreshLiveWeatherCard(force: Boolean) {
        if (force || renderer.weatherMode == CoastalSettings.WEATHER_LIVE) {
            liveWeatherStatus.text = "Refreshing from Open-Meteo…"
            com.joko.coastalhighway.weather.OpenMeteoWeatherManager.refreshIfNeeded(this, force = force) {
                runOnUiThread { updateLiveWeatherUi() }
            }
        }
        updateLiveWeatherUi()
    }

    private fun updateLiveWeatherUi() {
        val st = com.joko.coastalhighway.weather.OpenMeteoWeatherManager.getStatus(this)
        val tempStr = st.tempC?.let {
            val f = (it * 9f / 5f + 32f).toInt()
            " · ${f}°F"
        } ?: ""
        liveWeatherLabel.text = "Open-Meteo: ${st.label}$tempStr"
        liveWeatherStatus.text = when {
            st.isFetching -> "Fetching latest conditions…"
            st.lastError != null -> "Error: ${st.lastError} — tap to retry"
            st.updatedMs > 0L -> {
                val mins = ((System.currentTimeMillis() - st.updatedMs) / 60_000L).coerceAtLeast(0L)
                val age = if (mins == 0L) "just now" else "${mins}m ago"
                "Updated $age · tap to refresh"
            }
            else -> "Tap to fetch latest conditions"
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION) {
            if (com.joko.coastalhighway.location.LocationHelper.hasCoarseLocationPermission(this)) {
                // Automatically switch to Live Weather once location permission is granted
                renderer.weatherMode = CoastalSettings.WEATHER_LIVE
                CoastalSettings.prefs(this).edit()
                    .putInt(CoastalSettings.KEY_WEATHER_MODE, CoastalSettings.WEATHER_LIVE)
                    .apply()
                weatherSpinner.setSelection(CoastalSettings.WEATHER_LIVE)
                refreshLiveWeatherCard(force = true)
            }
            refreshSunTimesCard()
            syncLocationPromptBanner()
        }
    }

    override fun onResume() {
        super.onResume()
        CoastalWallpaperService.statsListener = { fps, _, _, _, _ ->
            runOnUiThread {
                if (isLiveWallpaperActive()) {
                    statsText.text = "Coastra Pro Live Wallpaper | $fps FPS"
                }
            }
        }
        syncWallpaperMode()
        syncLocationPromptBanner()
        refreshSunTimesCard()
        if (com.joko.coastalhighway.location.LocationHelper.hasCoarseLocationPermission(this) &&
            !CoastalSettings.prefs(this).contains(CoastalSettings.KEY_WEATHER_MODE)
        ) {
            renderer.weatherMode = CoastalSettings.WEATHER_LIVE
            weatherSpinner.setSelection(CoastalSettings.WEATHER_LIVE)
            refreshLiveWeatherCard(force = true)
        }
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
