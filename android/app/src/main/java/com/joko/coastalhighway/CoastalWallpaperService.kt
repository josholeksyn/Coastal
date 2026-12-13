package com.joko.coastalhighway

import android.content.Context
import android.content.SharedPreferences
import android.opengl.GLSurfaceView
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import com.joko.coastalhighway.gl.CoastalRenderer

class CoastalWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = CoastalEngine()

    inner class CoastalEngine : Engine() {
        private var glView: WallpaperGLSurfaceView? = null
        private var renderer: CoastalRenderer? = null
        private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setOffsetNotificationsEnabled(true)

            val defaultFpsIdx = if (isPreview) 1 else 0 // 60 FPS in preview, 30 FPS on home screen
            val r = CoastalRenderer { _, _, _, _, _ -> }
            CoastalSettings.applyTo(this@CoastalWallpaperService, r, defaultFpsIndex = defaultFpsIdx)
            renderer = r

            val view = WallpaperGLSurfaceView(this@CoastalWallpaperService).apply {
                setEGLContextClientVersion(3)
                preserveEGLContextOnPause = true
                setRenderer(r)
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            }
            glView = view

            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                CoastalSettings.applyTo(this@CoastalWallpaperService, r, defaultFpsIndex = defaultFpsIdx)
            }
            CoastalSettings.prefs(this@CoastalWallpaperService).registerOnSharedPreferenceChangeListener(listener)
            prefListener = listener
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            val view = glView ?: return
            if (visible) {
                renderer?.resetFrameTimer()
                view.onResume()
            } else {
                view.onPause()
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int,
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)
            // Map home-screen swipe [0..1] to [-1..1] lateral parallax
            renderer?.parallaxInput = ((xOffset - 0.5f) * 2f).coerceIn(-1f, 1f)
        }

        override fun onDestroy() {
            prefListener?.let {
                CoastalSettings.prefs(this@CoastalWallpaperService).unregisterOnSharedPreferenceChangeListener(it)
            }
            prefListener = null
            glView?.onDestroy()
            glView = null
            renderer = null
            super.onDestroy()
        }

        private inner class WallpaperGLSurfaceView(context: Context) : GLSurfaceView(context) {
            override fun getHolder(): SurfaceHolder = this@CoastalEngine.surfaceHolder

            fun onDestroy() {
                super.onDetachedFromWindow()
            }
        }
    }
}
