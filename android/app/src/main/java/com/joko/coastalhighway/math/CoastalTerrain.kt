package com.joko.coastalhighway.math

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

class TerrainChunkData(
    val positions: FloatArray,
    val normals: FloatArray,
    val ao: FloatArray,
    val indices: IntArray,
)

object CoastalTerrain {
    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = max(0f, min(1f, (x - edge0) / (edge1 - edge0)))
        return t * t * (3f - 2f * t)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun sampleTerrainHeight(
        x: Float,
        z: Float,
        steepnessOverride: Float = -1f,
        includeRoad: Boolean = true,
    ): Float {
        val spline = RoadSpline.evalCoastSpline(z)
        val beachFactor = RoadSpline.evalBeachFactor(z)
        val dx = x - spline.x

        val autoSteepness = 0.5f + 0.5f * sin(z * 0.0022f + 0.5f)
        val steepness = if (steepnessOverride >= 0f) steepnessOverride else autoSteepness

        val warpX = (Noise.fbm2D(x * 0.014f, z * 0.014f, 3, 901) - 0.5f) * 28f
        val warpZ = (Noise.fbm2D(x * 0.014f + 31.7f, z * 0.014f - 17.3f, 3, 902) - 0.5f) * 28f
        val wx = x + warpX
        val wz = z + warpZ

        val ridge = Noise.ridgedFbm2D(wx * 0.008f, wz * 0.008f, 4, 4242)
        val gully = Noise.ridgedFbm2D(wx * 0.024f, wz * 0.024f, 3, 7711)
        val hills = Noise.fbm2D(wx * 0.013f, wz * 0.013f, 4, 2026)
        val detail = Noise.fbm2D(x * 0.075f, z * 0.075f, 3, 1337) - 0.5f

        val benchHeight = spline.y + (hills - 0.5f) * lerp(6.5f, 2.5f, beachFactor) + detail * 1.8f

        val inlandDist = max(0f, -dx - 14f)
        val slopeScale = lerp(0.06f, 0.72f, steepness)
        val ridgeWeight = lerp(0.12f, 0.95f, steepness)
        val rollingHills = hills * lerp(14f, 32f, steepness) * smoothstep(0f, 85f, inlandDist)
        val erosionCut = (1f - gully) * lerp(-2f, -10f, steepness) * smoothstep(12f, 70f, inlandDist)

        val mountainHeight =
            benchHeight +
                inlandDist.pow(1.05f) * slopeScale * (0.45f + ridge * ridgeWeight) +
                rollingHills +
                erosionCut +
                detail * lerp(2.5f, 7.5f, steepness) * smoothstep(0f, 45f, inlandDist)

        // Oceanward: blend between cliff dropoff and wide, gentle sandy beach slope
        val oceanDist = max(0f, dx - 10f)
        val cliffDropWidth = lerp(76f, 40f, steepness)
        val dropWidth = lerp(cliffDropWidth, 115f, beachFactor)
        val cliffDrop = smoothstep(0f, dropWidth, oceanDist)
        val seaFloor = lerp(-12f, -5.5f, beachFactor) + detail * lerp(4f, 1.2f, beachFactor)
        val coveBluffNoise =
            (hills - 0.45f) * 14f * (1f - beachFactor * 0.8f) * smoothstep(4f, 30f, oceanDist) * (1f - smoothstep(35f, 85f, oceanDist))

        var h = benchHeight
        if (dx < -14f) {
            val t = smoothstep(-14f, -42f, dx)
            h = lerp(h, mountainHeight, t)
        } else if (dx > 10f) {
            h = lerp(h, seaFloor, cliffDrop) + coveBluffNoise
        }

        if (includeRoad) {
            val absDx = abs(dx)
            val roadHalfW = 7.0f
            val shoulderBlend = smoothstep(roadHalfW, roadHalfW + 9.0f, absDx)
            val roadbedY = spline.y - 0.70f
            h = lerp(roadbedY, h, shoulderBlend)
        }

        return h
    }

    fun buildTerrainChunkData(
        zStart: Float,
        chunkLength: Float = 120f,
        xMin: Float = -1100f,
        xMax: Float = 200f,
        segX: Int = 62,
        segZ: Int = 40,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
    ): TerrainChunkData {
        val cols = segX + 1
        val rows = segZ + 1
        val vertCount = cols * rows

        val positions = FloatArray(vertCount * 3)
        val normals = FloatArray(vertCount * 3)
        val ao = FloatArray(vertCount)
        val indices = IntArray(segX * segZ * 6)

        // Non-uniform X offsets: dense near the coast/road [-160..+200], stretching to -1100m inland
        val farInlandCols = 14
        val xOffsets = FloatArray(cols)
        for (ix in 0 until cols) {
            xOffsets[ix] = if (ix <= farInlandCols) {
                val u = ix.toFloat() / farInlandCols // 0 at xMin (-1100), 1 at -160
                val eased = 1f - (1f - u) * (1f - u) // denser near -160, wider out to -1100
                lerp(xMin, -160f, eased)
            } else {
                val u = (ix - farInlandCols).toFloat() / (segX - farInlandCols)
                lerp(-160f, xMax, u)
            }
        }

        val stepZ = chunkLength / segZ

        for (iz in 0 until rows) {
            val z = zStart + iz * stepZ
            val center = RoadSpline.evalCoastSpline(z).x
            for (ix in 0 until cols) {
                val x = center + xOffsets[ix]
                val y = sampleTerrainHeight(x, z, steepness, includeRoad)
                val idx = (iz * cols + ix) * 3
                positions[idx] = x
                positions[idx + 1] = y
                positions[idx + 2] = z
            }
        }

        val eps = 1.2f
        val aoSampleDist = 5.5f
        for (i in 0 until vertCount) {
            val x = positions[i * 3]
            val y = positions[i * 3 + 1]
            val z = positions[i * 3 + 2]

            val hL = sampleTerrainHeight(x - eps, z, steepness, includeRoad)
            val hR = sampleTerrainHeight(x + eps, z, steepness, includeRoad)
            val hD = sampleTerrainHeight(x, z - eps, steepness, includeRoad)
            val hU = sampleTerrainHeight(x, z + eps, steepness, includeRoad)

            val nx = hL - hR
            val ny = 2f * eps
            val nz = hD - hU
            val len = hypot(nx, hypot(ny, nz))
            normals[i * 3] = nx / len
            normals[i * 3 + 1] = ny / len
            normals[i * 3 + 2] = nz / len

            val avgAround =
                0.25f *
                    (sampleTerrainHeight(x - aoSampleDist, z, steepness, includeRoad) +
                        sampleTerrainHeight(x + aoSampleDist, z, steepness, includeRoad) +
                        sampleTerrainHeight(x, z - aoSampleDist, steepness, includeRoad) +
                        sampleTerrainHeight(x, z + aoSampleDist, steepness, includeRoad))
            val concavity = max(0f, avgAround - y)
            ao[i] = max(0.45f, min(1f, 1f - concavity * 0.14f))
        }

        var ptr = 0
        for (iz in 0 until segZ) {
            for (ix in 0 until segX) {
                val a = iz * cols + ix
                val b = a + 1
                val c = a + cols
                val d = c + 1
                indices[ptr++] = a
                indices[ptr++] = c
                indices[ptr++] = b
                indices[ptr++] = b
                indices[ptr++] = c
                indices[ptr++] = d
            }
        }

        return TerrainChunkData(positions, normals, ao, indices)
    }
}
