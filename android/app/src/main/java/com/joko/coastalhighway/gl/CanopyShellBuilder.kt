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
        varyingRoad: Boolean = false,
    ): Float {
        if (terrainY < 6.0f) return 0f
        if (slope > 0.72f) return 0f

        val spline = RoadSpline.evalCoastSpline(z)
        val dx = x - spline.x
        if (includeRoad) {
            val roadSp = RoadSpline.evalRoadSpline(z, varyingRoad, steepness)
            if (abs(x - roadSp.x) < 12.0f) return 0f
        }
        if (dx > 22.0f || dx < -420.0f) return 0f

        // Macro woodland patches + organic noise-warped road border (eliminates straight ribbon edge)
        val macro = Noise.fbm2D(x * 0.012f, z * 0.012f, 3, 6101, persistence = 0.48f)
        val roadWarp = (Noise.fbm2D(x * 0.024f, z * 0.024f, 2, 6105) - 0.5f) * 42f
        val dxWarped = dx + roadWarp
        val zoneBias = smoothstep(14f, -26f, dxWarped) * (1f - smoothstep(-230f, -390f, dx))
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
        varyingRoad: Boolean,
    ): Pair<Float, Float> {
        val terrainY = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad, varyingRoad)
        val hR = CoastalTerrain.sampleTerrainHeight(x + 2.5f, z, steepness, includeRoad, varyingRoad)
        val hU = CoastalTerrain.sampleTerrainHeight(x, z + 2.5f, steepness, includeRoad, varyingRoad)
        val slope = hypot(hR - terrainY, hU - terrainY) / 2.5f

        val mask = evalForestMask(x, z, steepness, includeRoad, terrainY, slope, varyingRoad)
        val edgeT = smoothstep(THRESHOLD - 0.06f, THRESHOLD + 0.16f, mask)

        // Multi-lobed medium-frequency treetop domes
        val domeA = Noise.fbm2D(x * 0.12f, z * 0.12f, 2, 6202)
        val domeB = abs(sin(x * 0.24f + domeA * 2.8f) * cos(z * 0.24f - domeA * 2.3f))
        val crownOffset = (2.4f + domeA * 3.0f + domeB * 2.2f)

        // Taper perimeter skirt smoothly to -0.15m below terrain so edges tuck cleanly without steep dark walls
        val heightAboveTerrain = -0.15f + (crownOffset + 0.15f) * edgeT
        return Pair(terrainY + heightAboveTerrain, edgeT)
    }

    fun buildCanopyChunkData(
        zStart: Float,
        chunkLength: Float = 120f,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
        varyingRoad: Boolean = false,
        includeHouses: Boolean = true,
    ): CanopyShellData? {
        val xMin = -320f
        val xMax = 28f
        val segX = 76
        val segZ = 48
        val cols = segX + 1
        val rows = segZ + 1
        val vertCount = cols * rows

        val chunkIdx = (zStart / chunkLength).toInt()
        val clearBoxes = ArrayList<FloatArray>(12)
        if (includeHouses) {
            for (h in ArchitectureBuilder.computeHillsidePlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad, varyingRoad)) {
                clearBoxes.add(floatArrayOf(h.x, h.z, 5.2f * h.scale + 4.5f, 6.6f * h.scale + 4.5f))
            }
            if (includeRoad) {
                for (b in ArchitectureBuilder.computeBeachPlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad, varyingRoad)) {
                    clearBoxes.add(floatArrayOf(b.x, b.z, b.halfD + 4.5f, b.halfW + 4.5f))
                }
            }
        }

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
                var (cy, ch) = sampleCanopySurface(x, z, steepness, includeRoad, varyingRoad)
                if (ch > 0.01f && clearBoxes.isNotEmpty()) {
                    var clearMin = 1f
                    for (box in clearBoxes) {
                        val dx = abs(x - box[0]) - box[2]
                        val dz = abs(z - box[1]) - box[3]
                        val d = max(dx, dz)
                        if (d < 4.5f) {
                            val t = smoothstep(0f, 4.5f, d)
                            if (t < clearMin) clearMin = t
                        }
                    }
                    if (clearMin < 1f) {
                        val terrY = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad, varyingRoad)
                        ch *= clearMin
                        cy = terrY - 0.15f + (cy - (terrY - 0.15f)) * clearMin
                    }
                }
                val idx = iz * cols + ix
                worldX[idx] = x
                worldY[idx] = cy
                worldZ[idx] = z
                crownH[idx] = ch
                if (ch > 0.02f) anyVisible = true
            }
        }

        if (!anyVisible) return null

        // Suppress tiny isolated canopy mounds (minimum connected patch area filter)
        val visited = BooleanArray(vertCount)
        val queue = IntArray(vertCount)
        val comp = IntArray(vertCount)
        for (start in 0 until vertCount) {
            if (visited[start] || crownH[start] <= 0.05f) continue
            var qHead = 0
            var qTail = 0
            var cSize = 0
            var touchesZEdge = false
            visited[start] = true
            queue[qTail++] = start
            while (qHead < qTail) {
                val cur = queue[qHead++]
                comp[cSize++] = cur
                val cz = cur / cols
                val cx = cur % cols
                if (cz == 0 || cz == segZ) touchesZEdge = true
                if (cx > 0) {
                    val n = cur - 1
                    if (!visited[n] && crownH[n] > 0.05f) { visited[n] = true; queue[qTail++] = n }
                }
                if (cx < cols - 1) {
                    val n = cur + 1
                    if (!visited[n] && crownH[n] > 0.05f) { visited[n] = true; queue[qTail++] = n }
                }
                if (cz > 0) {
                    val n = cur - cols
                    if (!visited[n] && crownH[n] > 0.05f) { visited[n] = true; queue[qTail++] = n }
                }
                if (cz < segZ) {
                    val n = cur + cols
                    if (!visited[n] && crownH[n] > 0.05f) { visited[n] = true; queue[qTail++] = n }
                }
            }
            val minCells = if (touchesZEdge) 10 else 28
            if (cSize < minCells) {
                for (k in 0 until cSize) {
                    val vi = comp[k]
                    crownH[vi] = 0f
                }
            }
        }
        anyVisible = false
        for (i in 0 until vertCount) {
            if (crownH[i] > 0.02f) { anyVisible = true; break }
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
        for (iz in 0 until rows) {
            for (ix in 0 until cols) {
                val i = iz * cols + ix
                val x = worldX[i]
                val z = worldZ[i]
                positions[i * 3] = x
                positions[i * 3 + 1] = worldY[i]
                positions[i * 3 + 2] = z

                if (crownH[i] > 0.01f) {
                    val nx: Float
                    val ny: Float
                    val nz: Float
                    if (ix > 0 && ix < cols - 1 && iz > 0 && iz < rows - 1) {
                        val dxSpan = max(0.5f, worldX[i + 1] - worldX[i - 1])
                        val dzSpan = max(0.5f, worldZ[i + cols] - worldZ[i - cols])
                        nx = (worldY[i - 1] - worldY[i + 1]) / dxSpan
                        ny = 1f
                        nz = (worldY[i - cols] - worldY[i + cols]) / dzSpan
                    } else {
                        val hL = sampleCanopySurface(x - eps, z, steepness, includeRoad, varyingRoad).first
                        val hR = sampleCanopySurface(x + eps, z, steepness, includeRoad, varyingRoad).first
                        val hD = sampleCanopySurface(x, z - eps, steepness, includeRoad, varyingRoad).first
                        val hU = sampleCanopySurface(x, z + eps, steepness, includeRoad, varyingRoad).first
                        nx = hL - hR
                        ny = 2f * eps
                        nz = hD - hU
                    }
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
        }

        return CanopyShellData(positions, normals, crownH, idxList.toIntArray())
    }
}
