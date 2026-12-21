package com.joko.coastalhighway.gl

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object FoliageAtlasGenerator {
    private fun hash2(x: Float, y: Float): Float {
        val n = sin(x * 127.1f + y * 311.7f) * 43758.5453f
        return n - floor(n)
    }

    private fun noise2(x: Float, y: Float): Float {
        val ix = floor(x)
        val iy = floor(y)
        val fx = x - ix
        val fy = y - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)
        val a = hash2(ix, iy)
        val b = hash2(ix + 1f, iy)
        val c = hash2(ix, iy + 1f)
        val d = hash2(ix + 1f, iy + 1f)
        return a + (b - a) * ux + (c - a) * uy + (a - b - c + d) * ux * uy
    }

    private fun fbm(x: Float, y: Float, seed: Float): Float {
        var v = 0f
        var amp = 0.5f
        var fx = x + seed
        var fy = y - seed * 0.7f
        for (o in 0 until 3) {
            v += amp * noise2(fx, fy)
            fx *= 2.07f
            fy *= 2.07f
            amp *= 0.5f
        }
        return v
    }

    fun createFoliageAtlasTexture(): Int {
        val size = 512
        val half = 256
        val rgba = FloatArray(size * size * 4)

        for (ty in 0 until 2) {
            for (tx in 0 until 2) {
                val tileId = ty * 2 + tx
                val ox = tx * half
                val oy = ty * half
                val seed = (tileId + 1) * 19.3f

                for (ly in 0 until half) {
                    val v = (ly + 0.5f) / half
                    val ny = (v - 0.5f) * 2f
                    for (lx in 0 until half) {
                        val u = (lx + 0.5f) / half
                        val nx = (u - 0.5f) * 2f
                        val r = hypot(nx, ny)
                        val ang = atan2(ny, nx)

                        val nMacro = fbm(u * 6.5f, v * 6.5f, seed)
                        val nFine = fbm(u * 22.0f, v * 22.0f, seed + 7.1f)
                        val leafStipple = noise2(u * 48.0f + seed, v * 48.0f)

                        val shapeMask: Float
                        val innerShadow: Float
                        val isPine = tileId >= 2

                        if (!isPine) {
                            // Coastal chaparral / scrub leaf-cluster sprite: irregular lobed leafy dome
                            val lobeFreq = if (tileId == 0) 5f else 6f
                            val lobe = 0.14f * sin(ang * lobeFreq + seed) + 0.08f * cos(ang * 9f - seed * 0.5f)
                            val ySquash = if (ny > 0.25f) 1.25f else 0.92f
                            val effR = hypot(nx * 0.94f, (ny + 0.06f) * ySquash)
                            val edge = 0.78f + lobe + (nMacro - 0.5f) * 0.34f + (nFine - 0.5f) * 0.24f
                            shapeMask = if (effR < edge && abs(nx) < 0.95f && abs(ny) < 0.95f) 1f else 0f
                            innerShadow = (0.38f + 0.62f * (effR / 0.85f).coerceIn(0f, 1f)) * (0.72f + 0.28f * (1f - ny).coerceIn(0f, 1f))
                        } else {
                            // Monterey cypress / coastal pine bough: layered horizontal needle tufts & dark inner twigs
                            val layerA = sin(v * 14f + nMacro * 3.5f) * 0.5f + 0.5f
                            val asym = if (tileId == 2) 0.06f * sin(ang * 3f) else -0.08f * cos(ang * 4f)
                            val effR = hypot(nx * 0.90f, (ny + 0.04f) * 1.10f)
                            val needleTooth = (nFine - 0.5f) * 0.36f + (leafStipple - 0.5f) * 0.18f
                            val edge = 0.76f + asym + (nMacro - 0.5f) * 0.30f + needleTooth + layerA * 0.08f
                            shapeMask = if (effR < edge && abs(nx) < 0.95f && abs(ny) < 0.95f) 1f else 0f
                            innerShadow = (0.30f + 0.70f * (effR / 0.82f).coerceIn(0f, 1f)) * (0.65f + 0.35f * layerA)
                        }

                        // Crisp opaque leafy interior with zero soft semi-transparent borders
                        val idx = ((oy + ly) * size + (ox + lx)) * 4
                        if (shapeMask > 0.5f) {
                            val twigDark = if (nFine < 0.28f && r < 0.45f) 0.42f else 1.0f
                            val leafBright = (0.62f + 0.38f * leafStipple) * innerShadow * twigDark
                            val baseR = if (isPine) 0.43f else 0.48f
                            val baseG = if (isPine) 0.48f else 0.50f
                            val baseB = if (isPine) 0.38f else 0.40f
                            rgba[idx] = (baseR * leafBright).coerceIn(0f, 1f)
                            rgba[idx + 1] = (baseG * leafBright).coerceIn(0f, 1f)
                            rgba[idx + 2] = (baseB * leafBright).coerceIn(0f, 1f)
                            rgba[idx + 3] = 1.0f
                        } else {
                            rgba[idx] = 0.18f
                            rgba[idx + 1] = 0.26f
                            rgba[idx + 2] = 0.15f
                            rgba[idx + 3] = 0.0f
                        }
                    }
                }
            }
        }

        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)

        // Upload mipmap chain with alpha-coverage preservation so distant trees don't thin out and vanish
        var curW = size
        var curData = rgba
        var level = 0
        while (curW >= 1) {
            val buf = ByteBuffer.allocateDirect(curW * curW * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until curW * curW * 4) {
                buf.put((curData[i].coerceIn(0f, 1f) * 255f).toInt().toByte())
            }
            buf.position(0)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D,
                level,
                GLES30.GL_SRGB8_ALPHA8,
                curW,
                curW,
                0,
                GLES30.GL_RGBA,
                GLES30.GL_UNSIGNED_BYTE,
                buf,
            )
            if (curW == 1) break

            val nextW = curW / 2
            val nextData = FloatArray(nextW * nextW * 4)
            for (y in 0 until nextW) {
                for (x in 0 until nextW) {
                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f
                    var sumA = 0f
                    var maxA = 0f
                    var wSum = 0f
                    for (dy in 0..1) {
                        for (dx in 0..1) {
                            val sIdx = ((y * 2 + dy) * curW + (x * 2 + dx)) * 4
                            val a = curData[sIdx + 3]
                            val w = a + 0.01f
                            sumR += curData[sIdx] * w
                            sumG += curData[sIdx + 1] * w
                            sumB += curData[sIdx + 2] * w
                            sumA += a
                            if (a > maxA) maxA = a
                            wSum += w
                        }
                    }
                    val dIdx = (y * nextW + x) * 4
                    nextData[dIdx] = sumR / wSum
                    nextData[dIdx + 1] = sumG / wSum
                    nextData[dIdx + 2] = sumB / wSum
                    // Preserve alpha coverage across mip levels
                    val avgA = sumA * 0.25f
                    nextData[dIdx + 3] = max(avgA * 1.22f, maxA * 0.58f).coerceIn(0f, 1f)
                }
            }
            curData = nextData
            curW = nextW
            level++
        }

        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        return texId
    }
}
