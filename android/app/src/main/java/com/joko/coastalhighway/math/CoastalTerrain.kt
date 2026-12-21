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
        varyingRoad: Boolean = false,
    ): Float {
        val spline = RoadSpline.evalCoastSpline(z)
        val beachFactor = RoadSpline.evalBeachFactor(z, steepnessOverride)
        val bridgeFactor = if (includeRoad) RoadSpline.evalBridgeFactor(z, varyingRoad, steepnessOverride) else 0f
        val dxRaw = x - spline.x
        // Organic curved sea-cove recess beneath bridge spans (avoids straight knife-edge headland cuts)
        val coveNoise = Noise.fbm2D(x * 0.014f + 7.1f, z * 0.014f - 3.4f, 2, 3307)
        val dx = dxRaw + bridgeFactor * (36f + (coveNoise - 0.5f) * 24f)

        val autoSteepness = 0.5f + 0.5f * sin(z * 0.0022f + 0.5f)
        val steepness = if (steepnessOverride >= 0f) steepnessOverride else autoSteepness

        val warpX = (Noise.fbm2D(x * 0.008f, z * 0.008f, 3, 901) - 0.5f) * 44f
        val warpZ = (Noise.fbm2D(x * 0.008f + 31.7f, z * 0.008f - 17.3f, 3, 902) - 0.5f) * 44f
        val wx = x + warpX
        val wz = z + warpZ

        // Broad low-frequency domes with rounded-cap shaping (zero upside-down V spikes)
        val massifRaw = Noise.fbm2D(wx * 0.0038f, wz * 0.0038f, 3, 4242, persistence = 0.36f)
        val massifBase = smoothstep(0.12f, 0.88f, massifRaw)
        val massif = 1f - (1f - massifBase).pow(1.65f)
        val gullyMask = smoothstep(0.25f, 0.78f, Noise.fbm2D(wx * 0.022f, wz * 0.022f, 3, 7711, persistence = 0.42f))
        val hills = Noise.fbm2D(wx * 0.011f, wz * 0.011f, 4, 2026, persistence = 0.40f)
        val detail = Noise.fbm2D(x * 0.065f, z * 0.065f, 3, 1337, persistence = 0.42f) - 0.5f

        val benchHeight = spline.y + (hills - 0.5f) * lerp(6.0f, 2.2f, beachFactor) + detail * 1.4f

        // Dramatic Big Sur cliff-wall rise right beside Highway 1 that rounds smoothly into broad domes inland
        val inlandDist = max(0f, -dx - 14f)
        val riseT = 1f - kotlin.math.exp(-inlandDist / 145f)
        val farTaper = 1f - 0.06f * smoothstep(380f, 860f, inlandDist)
        val maxRidgeH = lerp(24f, 215f, steepness)
        val ridgeProfile = riseT * farTaper * maxRidgeH
        val rollingHills = (hills - 0.35f) * lerp(10f, 28f, steepness) * smoothstep(0f, 85f, inlandDist)
        val erosionCut = (1f - gullyMask) * lerp(-1.5f, -7.5f, steepness) * smoothstep(14f, 80f, inlandDist)

        val mountainHeight =
            benchHeight +
                ridgeProfile * (0.58f + massif * 0.52f) +
                rollingHills +
                erosionCut +
                detail * lerp(1.5f, 3.6f, steepness) * smoothstep(0f, 50f, inlandDist)

        // Oceanward: blend between jagged rocky sea cliffs and wide, gentle sandy beach coves
        val rockyCoast = 1f - beachFactor
        val oceanDist = max(0f, dx - 10f)
        // Jagged promontory spurs & craggy rocky inlets along steep non-beach coastlines
        val spurMacro = (Noise.fbm2D(x * 0.028f + 11.3f, z * 0.028f - 5.7f, 3, 6103, persistence = 0.52f) - 0.48f) * 28f
        val spurFine = (Noise.fbm2D(x * 0.075f - 4.2f, z * 0.075f + 9.1f, 2, 6109, persistence = 0.50f) - 0.50f) * 12f
        val jaggedDist = max(0f, oceanDist + (spurMacro + spurFine) * rockyCoast * smoothstep(2f, 16f, oceanDist))

        val cliffDropWidth = lerp(74f, 38f, steepness)
        val dropWidth = lerp(cliffDropWidth, 115f, beachFactor)
        val cliffDrop = smoothstep(0f, dropWidth, jaggedDist)
        val seaFloor = lerp(-12f, -5.5f, beachFactor) + detail * lerp(4f, 1.2f, beachFactor)
        // Craggy rocky ribs & eroded headland spurs breaking up the smooth cliff-to-water ramp
        val cragRidges = (1f - abs(Noise.fbm2D(x * 0.052f + 2.1f, z * 0.052f - 6.8f, 3, 6113, persistence = 0.50f) * 2f - 1f))
        val cragFactor = rockyCoast * smoothstep(3f, 22f, oceanDist) * (1f - smoothstep(dropWidth * 0.72f, dropWidth * 1.15f, jaggedDist))
        val coveBluffNoise =
            ((hills - 0.45f) * 14f + (cragRidges - 0.45f) * 11f + detail * 4.5f) * cragFactor

        var h = benchHeight
        if (dx < -14f) {
            val t = smoothstep(-14f, -42f, dx)
            h = lerp(h, mountainHeight, t)
        } else if (dx > 10f) {
            h = lerp(h, seaFloor, cliffDrop) + coveBluffNoise
        }

        if (includeRoad) {
            val roadSp = RoadSpline.evalRoadSpline(z, varyingRoad, steepnessOverride)
            val absDx = abs(x - roadSp.x)
            val roadHalfW = 7.0f
            val shoulderBlend = smoothstep(roadHalfW, roadHalfW + 9.0f, absDx)
            val roadbedY = roadSp.y - 0.70f
            val carveWeight = 1f - smoothstep(0.05f, 0.25f, bridgeFactor)
            val carved = lerp(roadbedY, h, shoulderBlend)
            h = lerp(h, carved, carveWeight)
            // Guarantee terrain never pokes up through the highway deck (including bridge abutments & curves)
            val deckClearance = lerp(roadSp.y - 0.65f, h, smoothstep(roadHalfW + 1.5f, roadHalfW + 8.5f, absDx))
            h = min(h, deckClearance)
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
        varyingRoad: Boolean = false,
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
                val y = sampleTerrainHeight(x, z, steepness, includeRoad, varyingRoad)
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

            val hL = sampleTerrainHeight(x - eps, z, steepness, includeRoad, varyingRoad)
            val hR = sampleTerrainHeight(x + eps, z, steepness, includeRoad, varyingRoad)
            val hD = sampleTerrainHeight(x, z - eps, steepness, includeRoad, varyingRoad)
            val hU = sampleTerrainHeight(x, z + eps, steepness, includeRoad, varyingRoad)

            val nx = hL - hR
            val ny = 2f * eps
            val nz = hD - hU
            val len = hypot(nx, hypot(ny, nz))
            normals[i * 3] = nx / len
            normals[i * 3 + 1] = ny / len
            normals[i * 3 + 2] = nz / len

            val avgAround =
                0.25f *
                    (sampleTerrainHeight(x - aoSampleDist, z, steepness, includeRoad, varyingRoad) +
                        sampleTerrainHeight(x + aoSampleDist, z, steepness, includeRoad, varyingRoad) +
                        sampleTerrainHeight(x, z - aoSampleDist, steepness, includeRoad, varyingRoad) +
                        sampleTerrainHeight(x, z + aoSampleDist, steepness, includeRoad, varyingRoad))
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
