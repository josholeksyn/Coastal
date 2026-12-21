package com.joko.coastalhighway.gl

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

object ArchAtlasGenerator {
    data class AtlasTextures(val albedo: Int, val normal: Int, val roughness: Int)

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

    fun createAtlasTextures(): AtlasTextures {
        val w = 512
        val h = 512
        val tileW = 256
        val tileH = 128

        val albedoBuf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        val normalBuf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        val roughBuf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        val heightBuf = FloatArray(w * h)

        fun putPx(x: Int, y: Int, r: Float, g: Float, b: Float, a: Float, rough: Float, hv: Float) {
            val idx = (y * w + x) * 4
            albedoBuf.put(idx, (r.coerceIn(0f, 1f) * 255f).toInt().toByte())
            albedoBuf.put(idx + 1, (g.coerceIn(0f, 1f) * 255f).toInt().toByte())
            albedoBuf.put(idx + 2, (b.coerceIn(0f, 1f) * 255f).toInt().toByte())
            albedoBuf.put(idx + 3, (a.coerceIn(0f, 1f) * 255f).toInt().toByte())

            val rv = (rough.coerceIn(0f, 1f) * 255f).toInt().toByte()
            roughBuf.put(idx, rv)
            roughBuf.put(idx + 1, rv)
            roughBuf.put(idx + 2, rv)
            roughBuf.put(idx + 3, 255.toByte())
            heightBuf[y * w + x] = hv
        }

        for (row in 0 until 4) {
            for (col in 0 until 2) {
                val x0 = col * tileW
                val y0 = row * tileH
                val tileId = row * 2 + col

                for (ly in 0 until tileH) {
                    val v = ly.toFloat() / tileH
                    for (lx in 0 until tileW) {
                        val u = lx.toFloat() / tileW
                        val x = x0 + lx
                        val y = y0 + ly

                        when (tileId) {
                            0 -> {
                                val plankIdx = floor(v * 8f)
                                val plankF = v * 8f - plankIdx
                                val seam = if (plankF > 0.88f) 1f - (1f - plankF) / 0.12f else 0f
                                val plankTone = 0.84f + 0.24f * hash2(plankIdx, 13.7f)
                                val grain = noise2(u * 18f + plankIdx * 3.1f, v * 96f)
                                val valC = (0.78f + grain * 0.22f) * plankTone * (1f - seam * 0.32f)
                                putPx(x, y, valC * 0.96f, valC * 0.90f, valC * 0.84f, 1f, 0.72f + seam * 0.16f, (1f - seam) * 0.8f + grain * 0.2f)
                            }
                            1 -> {
                                val stipple = noise2(u * 42f, v * 28f) * 0.55f + noise2(u * 96f, v * 64f) * 0.45f
                                val valC = 0.88f + (stipple - 0.5f) * 0.12f
                                putPx(x, y, valC, valC * 0.99f, valC * 0.96f, 1f, 0.85f, stipple)
                            }
                            2 -> {
                                val seamPhase = u * 6f
                                val seamF = seamPhase - floor(seamPhase)
                                val rib = max(0f, sin(seamF * PI.toFloat() * 2f)).pow(10f)
                                val granule = noise2(u * 64f, v * 36f) * 0.5f + noise2(u * 128f, v * 72f) * 0.5f
                                val valC = 0.82f + (granule - 0.5f) * 0.16f + rib * 0.12f
                                putPx(x, y, valC, valC, valC, 1f, 0.72f - rib * 0.16f, rib * 0.7f + granule * 0.3f)
                            }
                            3 -> {
                                val border = u < 0.06f || u > 0.94f || v < 0.08f || v > 0.92f
                                val mullionV = abs(u - 0.5f) < 0.028f || abs(u - 0.25f) < 0.016f || abs(u - 0.75f) < 0.016f
                                val mullionH = abs(v - 0.52f) < 0.028f
                                if (border || mullionV || mullionH) {
                                    putPx(x, y, 0.12f, 0.13f, 0.15f, 0f, 0.38f, 0.9f)
                                } else {
                                    val curtain = 0.55f + 0.45f * sin(u * PI.toFloat() * 10f) * (1f - v * 0.5f)
                                    val depthShade = (0.20f + 0.28f * v) * (0.85f + 0.15f * curtain)
                                    putPx(x, y, depthShade * 0.85f, depthShade * 0.95f, depthShade * 1.15f, 1f, 0.08f, 0.1f)
                                }
                            }
                            4 -> {
                                val topRail = v > 0.86f
                                val botRail = v < 0.12f
                                val postPhase = (u * 10f) % 1f
                                val baluster = postPhase < 0.18f || postPhase > 0.82f
                                if (topRail || botRail || baluster) {
                                    val g = noise2(u * 24f, v * 24f)
                                    val valC = 0.26f + g * 0.08f
                                    putPx(x, y, valC * 1.05f, valC * 0.95f, valC * 0.85f, 1f, 0.68f, 0.8f)
                                } else {
                                    putPx(x, y, 0.15f, 0.20f, 0.24f, 0f, 0.10f, 0f)
                                }
                            }
                            5 -> {
                                val blockY = floor(v * 4f)
                                val blockF = v * 4f - blockY
                                val seamH = if (blockF > 0.90f) 1f else 0f
                                val rock = noise2(u * 20f + blockY * 2.7f, v * 14f) * 0.6f + noise2(u * 54f, v * 32f) * 0.4f
                                val valC = (0.68f + rock * 0.28f) * (1f - seamH * 0.22f)
                                putPx(x, y, valC, valC * 0.97f, valC * 0.92f, 1f, 0.86f, rock * (1f - seamH * 0.5f))
                            }
                            6 -> {
                                val stepIdx = floor(v * 6f)
                                val stepF = v * 6f - stepIdx
                                val isTread = stepF > 0.42f
                                val grain = noise2(u * 16f, v * 48f)
                                val valC = if (isTread) 0.76f + grain * 0.16f else 0.34f + grain * 0.10f
                                putPx(x, y, valC * 1.04f, valC * 0.92f, valC * 0.78f, 1f, if (isTread) 0.74f else 0.88f, if (isTread) 0.85f else 0.25f)
                            }
                            else -> {
                                val g = noise2(u * 32f, v * 32f)
                                putPx(x, y, 0.16f + g * 0.04f, 0.17f + g * 0.04f, 0.19f + g * 0.04f, 1f, 0.42f, 0.5f)
                            }
                        }
                    }
                }
            }
        }

        for (y in 0 until h) {
            val ty0 = (y / tileH) * tileH
            val ty1 = ty0 + tileH - 1
            for (x in 0 until w) {
                val tx0 = (x / tileW) * tileW
                val tx1 = tx0 + tileW - 1
                val xm = max(tx0, x - 1)
                val xp = min(tx1, x + 1)
                val ym = max(ty0, y - 1)
                val yp = min(ty1, y + 1)
                val dhdx = (heightBuf[y * w + xp] - heightBuf[y * w + xm]) * 1.6f
                val dhdy = (heightBuf[yp * w + x] - heightBuf[ym * w + x]) * 1.6f
                val len = hypot(dhdx, hypot(dhdy, 1f))
                val nx = -dhdx / len
                val ny = -dhdy / len
                val nz = 1f / len
                val idx = (y * w + x) * 4
                normalBuf.put(idx, ((nx * 0.5f + 0.5f) * 255f).toInt().toByte())
                normalBuf.put(idx + 1, ((ny * 0.5f + 0.5f) * 255f).toInt().toByte())
                normalBuf.put(idx + 2, ((nz * 0.5f + 0.5f) * 255f).toInt().toByte())
                normalBuf.put(idx + 3, 255.toByte())
            }
        }

        albedoBuf.position(0)
        normalBuf.position(0)
        roughBuf.position(0)

        val ids = IntArray(3)
        GLES30.glGenTextures(3, ids, 0)

        fun upload(texId: Int, internalFormat: Int, buf: ByteBuffer) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFormat, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        }

        upload(ids[0], GLES30.GL_SRGB8_ALPHA8, albedoBuf)
        upload(ids[1], GLES30.GL_RGBA8, normalBuf)
        upload(ids[2], GLES30.GL_RGBA8, roughBuf)

        return AtlasTextures(ids[0], ids[1], ids[2])
    }
}
