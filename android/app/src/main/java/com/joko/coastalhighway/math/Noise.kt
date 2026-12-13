package com.joko.coastalhighway.math

import kotlin.math.floor
import kotlin.math.sqrt

object Noise {
    fun hash2D(ix: Int, iz: Int, seed: Int = 1337): Float {
        var n = ix * 374761393 + iz * 668265263 + seed * 1442695041
        n = n xor (n ushr 13)
        n *= 1274126177
        n = n xor (n ushr 16)
        return (n.toLong() and 0xFFFFFFFFL).toFloat() / 4294967296f
    }

    private fun fade(t: Float): Float = t * t * t * (t * (t * 6f - 15f) + 10f)

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun valueNoise2D(x: Float, z: Float, seed: Int = 1337): Float {
        val ix = floor(x).toInt()
        val iz = floor(z).toInt()
        val fx = fade(x - ix)
        val fz = fade(z - iz)

        val v00 = hash2D(ix, iz, seed)
        val v10 = hash2D(ix + 1, iz, seed)
        val v01 = hash2D(ix, iz + 1, seed)
        val v11 = hash2D(ix + 1, iz + 1, seed)

        return lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz)
    }

    fun fbm2D(x: Float, z: Float, octaves: Int = 4, seed: Int = 1337, persistence: Float = 0.5f): Float {
        var sum = 0f
        var amp = 0.5f
        var freq = 1f
        var norm = 0f
        for (i in 0 until octaves) {
            sum += amp * valueNoise2D(x * freq, z * freq, seed + i * 101)
            norm += amp
            amp *= persistence
            freq *= 2.03f
        }
        return sum / norm
    }

    fun ridgedFbm2D(x: Float, z: Float, octaves: Int = 4, seed: Int = 4242): Float {
        var sum = 0f
        var amp = 0.5f
        var freq = 1f
        var norm = 0f
        for (i in 0 until octaves) {
            val n = valueNoise2D(x * freq, z * freq, seed + i * 131)
            val d = n * 2f - 1f
            // Smooth-abs ridge eliminates sharp triangular spikes
            val ridge = 1f - sqrt(d * d + 0.025f)
            sum += amp * ridge * ridge
            norm += amp
            amp *= 0.5f
            freq *= 2.07f
        }
        return sum / norm
    }
}
