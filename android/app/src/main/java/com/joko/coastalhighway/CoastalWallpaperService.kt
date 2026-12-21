package com.joko.coastalhighway

import android.content.Context
import android.content.SharedPreferences
import android.opengl.GLSurfaceView
import android.service.wallpaper.WallpaperService
import android.view.Choreographer
import android.view.SurfaceHolder
import com.joko.coastalhighway.gl.CoastalRenderer

class CoastalWallpaperService : WallpaperService() {

    companion object {
        @Volatile
        var statsListener: ((fps: Int, worldZ: Int, chunks: Int, hour: Float, height: Float) -> Unit)? = null
    }

    override fun onCreateEngine(): Engine = CoastalEngine()

    inner class CoastalEngine : Engine() {
        private var glView: WallpaperGLSurfaceView? = null
        private var renderer: CoastalRenderer? = null
        private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
        private var isVisibleEngine = false
        private var lastRenderNanos = 0L

        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isVisibleEngine) return
                val r = renderer ?: return
                val cap = r.targetFps
                val intervalNanos = if (cap > 0) 1_000_000_000L / cap else 0L
                if (intervalNanos == 0L || frameTimeNanos - lastRenderNanos >= intervalNanos - 2_000_000L) {
                    lastRenderNanos = frameTimeNanos
                    glView?.requestRender()
                }
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setOffsetNotificationsEnabled(true)

            val defaultFpsIdx = if (isPreview) 2 else 0 // 60 FPS in preview, 30 FPS on home screen (45/60/Uncapped available)
            val r = CoastalRenderer(applicationContext) { fps, worldZ, chunks, hour, height ->
                if (!isPreview) {
                    statsListener?.invoke(fps, worldZ, chunks, hour, height)
                }
            }.apply {
                externalPacing = true
            }
            CoastalSettings.applyTo(this@CoastalWallpaperService, r, defaultFpsIndex = defaultFpsIdx)
            renderer = r

            val view = WallpaperGLSurfaceView(this@CoastalWallpaperService).apply {
                setEGLContextClientVersion(3)
                setEGLConfigChooser(8, 8, 8, 8, 24, 0)
                preserveEGLContextOnPause = true
                setRenderer(r)
                renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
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
            isVisibleEngine = visible
            val view = glView ?: return
            if (visible) {
                renderer?.resetFrameTimer()
                lastRenderNanos = 0L
                view.onResume()
                Choreographer.getInstance().removeFrameCallback(frameCallback)
                Choreographer.getInstance().postFrameCallback(frameCallback)
            } else {
                Choreographer.getInstance().removeFrameCallback(frameCallback)
                view.onPause()
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yPixelOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int,
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yPixelOffsetStep, xPixelOffset, yPixelOffset)
            renderer?.parallaxInput = ((xOffset - 0.5f) * 2f).coerceIn(-1f, 1f)
        }

        override fun onDestroy() {
            isVisibleEngine = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            prefListener?.let {
                CoastalSettings.prefs(this@CoastalWallpaperService).unregisterOnSharedPreferenceChangeListener(it)
            }
            prefListener = null
            glView?.onDestroy()
            glView = null
            renderer?.release()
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
