package com.joko.coastalhighway.gl

import com.joko.coastalhighway.math.CoastalTerrain
import com.joko.coastalhighway.math.Noise
import com.joko.coastalhighway.math.RoadSpline
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class CanopyShellData(
    val positions: FloatArray,
    val normals: FloatArray,
    val crownHeights: FloatArray, // [0..1] normalized height above terrain for base-to-tip shading
    val indices: IntArray,
)

object CanopyShellBuilder {
    private const val THRESHOLD = 0.44f

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = max(0f, min(1f, (x - edge0) / (edge1 - edge0)))
        return t * t * (3f - 2f * t)
    }

    /**
     * Evaluate [0..1] forest canopy density mask at world (x, z).
     * Biased toward sheltered inland ravines & lower/moderate slopes; masked off road, ocean, and sheer cliffs.
     */
    fun evalForestMask(
        x: Float,
        z: Float,
        steepness: Float,
        includeRoad: Boolean,
        terrainY: Float,
        slope: Float,
    ): Float {
        if (terrainY < 6.0f) return 0f
        if (slope > 0.72f) return 0f

        val spline = RoadSpline.evalCoastSpline(z)
        val dx = x - spline.x
        if (includeRoad && abs(dx) < 12.0f) return 0f
        if (dx > 22.0f || dx < -420.0f) return 0f

        // Macro woodland patches
        val macro = Noise.fbm2D(x * 0.012f, z * 0.012f, 3, 6101, persistence = 0.48f)
        // Bias toward sheltered lower-to-mid inland slopes (-260..-18m)
        val zoneBias = smoothstep(20f, -18f, dx) * (1f - smoothstep(-240f, -400f, dx))
        // Suppress on very high exposed upper peaks
        val altFade = 1f - smoothstep(85f, 155f, terrainY)
        val cliffFade = 1f - smoothstep(0.45f, 0.72f, slope)

        return (macro * 0.75f + 0.25f) * zoneBias * altFade * cliffFade
    }

    private fun sampleCanopySurface(
        x: Float,
        z: Float,
        steepness: Float,
        includeRoad: Boolean,
    ): Pair<Float, Float> {
        val terrainY = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad)
        val hR = CoastalTerrain.sampleTerrainHeight(x + 2.5f, z, steepness, includeRoad)
        val hU = CoastalTerrain.sampleTerrainHeight(x, z + 2.5f, steepness, includeRoad)
        val slope = hypot(hR - terrainY, hU - terrainY) / 2.5f

        val mask = evalForestMask(x, z, steepness, includeRoad, terrainY, slope)
        val edgeT = smoothstep(THRESHOLD - 0.06f, THRESHOLD + 0.16f, mask)

        // Multi-lobed medium-frequency treetop domes
        val domeA = Noise.fbm2D(x * 0.12f, z * 0.12f, 2, 6202)
        val domeB = abs(sin(x * 0.24f + domeA * 2.8f) * cos(z * 0.24f - domeA * 2.3f))
        val crownOffset = (2.4f + domeA * 3.0f + domeB * 2.2f)

        // Taper perimeter skirt smoothly to -0.6m below terrain so edges tuck cleanly into hillside
        val heightAboveTerrain = -0.6f + (crownOffset + 0.6f) * edgeT
        return Pair(terrainY + heightAboveTerrain, edgeT)
    }

    fun buildCanopyChunkData(
        zStart: Float,
        chunkLength: Float = 120f,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
    ): CanopyShellData? {
        val xMin = -320f
        val xMax = 28f
        val segX = 52
        val segZ = 36
        val cols = segX + 1
        val rows = segZ + 1
        val vertCount = cols * rows

        val worldX = FloatArray(vertCount)
        val worldY = FloatArray(vertCount)
        val worldZ = FloatArray(vertCount)
        val crownH = FloatArray(vertCount)

        val stepX = (xMax - xMin) / segX
        val stepZ = chunkLength / segZ

        var anyVisible = false
        for (iz in 0 until rows) {
            val z = zStart + iz * stepZ
            val center = RoadSpline.evalCoastSpline(z).x
            for (ix in 0 until cols) {
                val x = center + xMin + ix * stepX
                val (cy, ch) = sampleCanopySurface(x, z, steepness, includeRoad)
                val idx = iz * cols + ix
                worldX[idx] = x
                worldY[idx] = cy
                worldZ[idx] = z
                crownH[idx] = ch
                if (ch > 0.02f) anyVisible = true
            }
        }

        if (!anyVisible) return null

        // Emit only triangles that touch visible canopy (ch > 0.02)
        val idxList = ArrayList<Int>(segX * segZ * 3)
        for (iz in 0 until segZ) {
            for (ix in 0 until segX) {
                val a = iz * cols + ix
                val b = a + 1
                val c = a + cols
                val d = c + 1
                if (crownH[a] > 0.02f || crownH[c] > 0.02f || crownH[b] > 0.02f) {
                    idxList.add(a); idxList.add(c); idxList.add(b)
                }
                if (crownH[b] > 0.02f || crownH[c] > 0.02f || crownH[d] > 0.02f) {
                    idxList.add(b); idxList.add(c); idxList.add(d)
                }
            }
        }

        if (idxList.isEmpty()) return null

        val positions = FloatArray(vertCount * 3)
        val normals = FloatArray(vertCount * 3)
        val eps = 1.6f
        for (i in 0 until vertCount) {
            val x = worldX[i]
            val z = worldZ[i]
            positions[i * 3] = x
            positions[i * 3 + 1] = worldY[i]
            positions[i * 3 + 2] = z

            if (crownH[i] > 0.01f) {
                val hL = sampleCanopySurface(x - eps, z, steepness, includeRoad).first
                val hR = sampleCanopySurface(x + eps, z, steepness, includeRoad).first
                val hD = sampleCanopySurface(x, z - eps, steepness, includeRoad).first
                val hU = sampleCanopySurface(x, z + eps, steepness, includeRoad).first
                val nx = hL - hR
                val ny = 2f * eps
                val nz = hD - hU
                val len = hypot(nx, hypot(ny, nz))
                normals[i * 3] = nx / len
                normals[i * 3 + 1] = ny / len
                normals[i * 3 + 2] = nz / len
            } else {
                normals[i * 3] = 0f
                normals[i * 3 + 1] = 1f
                normals[i * 3 + 2] = 0f
            }
        }

        return CanopyShellData(positions, normals, crownH, idxList.toIntArray())
    }
}
