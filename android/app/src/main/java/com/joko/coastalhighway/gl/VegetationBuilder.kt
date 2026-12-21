package com.joko.coastalhighway.gl

import android.opengl.Matrix
import com.joko.coastalhighway.math.CoastalTerrain
import com.joko.coastalhighway.math.Noise
import com.joko.coastalhighway.math.RoadSpline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

class MeshData(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
    val ao: FloatArray = FloatArray(0),
)

class InstanceBatch(
    val matrices: FloatArray, // 16 floats per instance (column-major)
    val colors: FloatArray,   // 3 floats per instance (RGB)
    val count: Int,
)

object VegetationBuilder {
    private fun buildUnitIcosahedron(
        radius: Float,
        sx: Float,
        sy: Float,
        sz: Float,
        tx: Float,
        ty: Float,
        tz: Float,
        craggyNoise: Float = 0f,
        angularFacets: Boolean = false,
    ): MeshData {
        val t = (1f + sqrt(5f)) / 2f
        val rawVerts = arrayOf(
            floatArrayOf(-1f, t, 0f), floatArrayOf(1f, t, 0f), floatArrayOf(-1f, -t, 0f), floatArrayOf(1f, -t, 0f),
            floatArrayOf(0f, -1f, t), floatArrayOf(0f, 1f, t), floatArrayOf(0f, -1f, -t), floatArrayOf(0f, 1f, -t),
            floatArrayOf(t, 0f, -1f), floatArrayOf(t, 0f, 1f), floatArrayOf(-t, 0f, -1f), floatArrayOf(-t, 0f, 1f),
        )
        val rawFaces = intArrayOf(
            0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11,
            1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
            3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9,
            4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1,
        )

        val posList = ArrayList<Float>(rawFaces.size * 12)
        val normList = ArrayList<Float>(rawFaces.size * 12)
        val idxList = ArrayList<Int>(rawFaces.size * 4)

        fun normVert(v: FloatArray): FloatArray {
            val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            return floatArrayOf(v[0] / l, v[1] / l, v[2] / l)
        }

        fun mid(a: FloatArray, b: FloatArray): FloatArray =
            normVert(floatArrayOf((a[0] + b[0]) * 0.5f, (a[1] + b[1]) * 0.5f, (a[2] + b[2]) * 0.5f))

        fun displacedPos(n: FloatArray): FloatArray {
            val disp = if (craggyNoise > 0f) {
                val ridge = sin(n[0] * 5.3f + n[2] * 3.7f) * 0.5f + cos(n[1] * 4.1f - n[0] * 2.9f) * 0.5f
                val fracture = if (angularFacets) (1f - abs(sin(n[2] * 6.4f - n[1] * 4.7f))) * 0.45f - 0.15f else 0f
                1f + craggyNoise * (ridge + fracture)
            } else 1f
            val px = n[0] * radius * sx * disp + tx
            val py = n[1] * radius * sy * disp + ty
            val pz = n[2] * radius * sz * disp + tz
            return floatArrayOf(px, py, pz)
        }

        fun pushTri(a: FloatArray, b: FloatArray, c: FloatArray) {
            val pa = displacedPos(a)
            val pb = displacedPos(b)
            val pc = displacedPos(c)
            val base = posList.size / 3
            posList.add(pa[0]); posList.add(pa[1]); posList.add(pa[2])
            posList.add(pb[0]); posList.add(pb[1]); posList.add(pb[2])
            posList.add(pc[0]); posList.add(pc[1]); posList.add(pc[2])
            if (angularFacets) {
                val ux = pb[0] - pa[0]; val uy = pb[1] - pa[1]; val uz = pb[2] - pa[2]
                val vx = pc[0] - pa[0]; val vy = pc[1] - pa[1]; val vz = pc[2] - pa[2]
                var fnx = uy * vz - uz * vy
                var fny = uz * vx - ux * vz
                var fnz = ux * vy - uy * vx
                val fl = sqrt(fnx * fnx + fny * fny + fnz * fnz).coerceAtLeast(1e-5f)
                fnx /= fl; fny /= fl; fnz /= fl
                for (k in 0 until 3) {
                    normList.add(fnx); normList.add(fny); normList.add(fnz)
                }
            } else {
                normList.add(a[0]); normList.add(a[1]); normList.add(a[2])
                normList.add(b[0]); normList.add(b[1]); normList.add(b[2])
                normList.add(c[0]); normList.add(c[1]); normList.add(c[2])
            }
            idxList.add(base); idxList.add(base + 1); idxList.add(base + 2)
        }

        for (i in rawFaces.indices step 3) {
            val v0 = normVert(rawVerts[rawFaces[i]])
            val v1 = normVert(rawVerts[rawFaces[i + 1]])
            val v2 = normVert(rawVerts[rawFaces[i + 2]])
            val a = mid(v0, v1)
            val b = mid(v1, v2)
            val c = mid(v2, v0)

            pushTri(v0, a, c)
            pushTri(a, v1, b)
            pushTri(c, b, v2)
            pushTri(a, b, c)
        }

        return MeshData(posList.toFloatArray(), normList.toFloatArray(), FloatArray((posList.size / 3) * 2), idxList.toIntArray())
    }

    private fun mergeMeshes(meshes: List<MeshData>): MeshData {
        var totalFloats = 0
        var totalUvs = 0
        var totalIdx = 0
        for (m in meshes) {
            totalFloats += m.positions.size
            totalUvs += m.uvs.size
            totalIdx += m.indices.size
        }
        val vertTotal = totalFloats / 3
        val pos = FloatArray(totalFloats)
        val norm = FloatArray(totalFloats)
        val uvs = FloatArray(totalUvs)
        val ao = FloatArray(vertTotal) { 1f }
        val idx = IntArray(totalIdx)
        var fOff = 0
        var uOff = 0
        var iOff = 0
        var vOff = 0
        for (m in meshes) {
            val vc = m.positions.size / 3
            m.positions.copyInto(pos, fOff)
            m.normals.copyInto(norm, fOff)
            m.uvs.copyInto(uvs, uOff)
            if (m.ao.isNotEmpty()) {
                m.ao.copyInto(ao, vOff)
            }
            for (k in m.indices.indices) {
                idx[iOff + k] = m.indices[k] + vOff
            }
            fOff += m.positions.size
            uOff += m.uvs.size
            iOff += m.indices.size
            vOff += vc
        }
        return MeshData(pos, norm, uvs, idx, ao)
    }

    /**
     * Tightly cropped 6-sided polygonal foliage card (7 vertices, 6 triangles)
     * with spherical crown normals and baked core-to-tip vertex AO.
     */
    private fun buildHexFoliageCard(
        cx: Float,
        cy: Float,
        cz: Float,
        width: Float,
        height: Float,
        yaw: Float,
        pitch: Float,
        crownCenterX: Float,
        crownCenterY: Float,
        crownCenterZ: Float,
        crownRadius: Float,
        tileCol: Int,
        tileRow: Int,
    ): MeshData {
        val hw = width * 0.5f
        val hh = height * 0.5f
        val cyaw = cos(yaw)
        val syaw = sin(yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)

        val pad = 0.015f
        val uBase = tileCol * 0.5f + pad
        val vBase = tileRow * 0.5f + pad
        val uvSpan = 0.5f - pad * 2f

        val pos = FloatArray(7 * 3)
        val norm = FloatArray(7 * 3)
        val uvs = FloatArray(7 * 2)
        val ao = FloatArray(7)

        for (i in 0 until 7) {
            val lx: Float
            val ly: Float
            val ux: Float
            val uy: Float
            if (i == 0) {
                lx = 0f; ly = 0f
                ux = 0.5f; uy = 0.5f
            } else {
                val a = ((i - 1).toFloat() / 6f) * (2f * PI.toFloat())
                val ca = cos(a)
                val sa = sin(a)
                lx = ca * hw
                ly = sa * hh
                ux = 0.5f + ca * 0.48f
                uy = 0.5f - sa * 0.48f
            }
            val py = ly * cp
            val pz = ly * sp
            val rx = lx * cyaw + pz * syaw
            val rz = -lx * syaw + pz * cyaw
            val wx = cx + rx
            val wy = cy + py
            val wz = cz + rz
            pos[i * 3] = wx
            pos[i * 3 + 1] = wy
            pos[i * 3 + 2] = wz

            uvs[i * 2] = uBase + ux * uvSpan
            uvs[i * 2 + 1] = vBase + uy * uvSpan

            // Spherical normal pointing radially outward from crown center + upward bias
            val dx = wx - crownCenterX
            val dy = wy - crownCenterY
            val dz = wz - crownCenterZ
            val ny = (dy * 0.68f + 0.75f).coerceAtLeast(0.30f)
            val nl = hypot(dx, hypot(ny, dz)).coerceAtLeast(1e-4f)
            norm[i * 3] = dx / nl
            norm[i * 3 + 1] = ny / nl
            norm[i * 3 + 2] = dz / nl

            // Baked vertex AO: dark inner core (0.25x), bright outer sun-facing tips (1.0x)
            val rDist = hypot(dx, hypot(dy * 0.8f, dz))
            val radialT = (rDist / crownRadius.coerceAtLeast(0.5f)).coerceIn(0f, 1f)
            val heightT = ((wy - (crownCenterY - crownRadius * 0.7f)) / (crownRadius * 1.6f)).coerceIn(0f, 1f)
            val coreBias = if (i == 0) 0.55f else 1.0f
            ao[i] = (0.25f + 0.75f * (radialT * 0.62f + heightT * 0.38f) * coreBias).coerceIn(0.25f, 1.0f)
        }

        val indices = intArrayOf(
            0, 1, 2,
            0, 2, 3,
            0, 3, 4,
            0, 4, 5,
            0, 5, 6,
            0, 6, 1,
        )
        return MeshData(pos, norm, uvs, indices, ao)
    }

    private fun buildBarkTrunk(
        tx: Float,
        tz: Float,
        baseR: Float,
        topR: Float,
        height: Float,
        leanX: Float,
        leanZ: Float,
        sides: Int = 5,
    ): MeshData {
        val pos = ArrayList<Float>(sides * 6)
        val norm = ArrayList<Float>(sides * 6)
        val uvs = ArrayList<Float>(sides * 4)
        val ao = ArrayList<Float>(sides * 2)
        val idx = ArrayList<Int>(sides * 6)
        val y0 = -0.55f
        for (ring in 0..1) {
            val r = if (ring == 0) baseR else topR
            val y = if (ring == 0) y0 else height
            val ox = if (ring == 0) tx else tx + leanX
            val oz = if (ring == 0) tz else tz + leanZ
            val ringAo = if (ring == 0) 0.25f else 0.55f
            for (i in 0 until sides) {
                val a = (i.toFloat() / sides) * (2f * PI.toFloat())
                val ca = cos(a)
                val sa = sin(a)
                pos.add(ox + ca * r); pos.add(y); pos.add(oz + sa * r)
                norm.add(ca); norm.add(0.12f); norm.add(sa)
                uvs.add(-1f); uvs.add(ring.toFloat())
                ao.add(ringAo)
            }
        }
        for (i in 0 until sides) {
            val n = (i + 1) % sides
            idx.add(i); idx.add(n); idx.add(sides + i)
            idx.add(sides + i); idx.add(n); idx.add(sides + n)
        }
        return MeshData(pos.toFloatArray(), norm.toFloatArray(), uvs.toFloatArray(), idx.toIntArray(), ao.toFloatArray())
    }

    // Mesh A: Coastal Chaparral / Scrub Mound (5 intersecting 6-sided cards = 30 triangles, 2-5m wide, 1.2-2.8m tall)
    fun createScrubClusterMesh(): MeshData {
        val piF = PI.toFloat()
        return mergeMeshes(
            listOf(
                buildHexFoliageCard(0.0f, 0.72f, 0.0f, 2.9f, 1.75f, 0.25f, 0.26f, 0f, 0.65f, 0f, 1.65f, 0, 0),
                buildHexFoliageCard(0.0f, 0.68f, 0.0f, 2.8f, 1.70f, 1.72f, -0.24f, 0f, 0.65f, 0f, 1.65f, 1, 0),
                buildHexFoliageCard(0.05f, 0.92f, -0.05f, 2.9f, 2.75f, 0.95f, piF * 0.43f, 0f, 0.65f, 0f, 1.65f, 0, 0),
                buildHexFoliageCard(0.85f, 0.54f, 0.55f, 2.2f, 1.45f, 2.35f, 0.22f, 0f, 0.65f, 0f, 1.65f, 1, 0),
                buildHexFoliageCard(-0.82f, 0.56f, -0.45f, 2.2f, 1.45f, 0.78f, -0.20f, 0f, 0.65f, 0f, 1.65f, 0, 0),
            )
        )
    }

    // Mesh B: Coastal Pine / Monterey Cypress (~70 triangles: tapered trunk + 10 layered drooping bough cards)
    fun createTreeGroveMesh(): MeshData {
        val piF = PI.toFloat()
        val height = 7.2f
        val radius = 2.65f
        val leanX = 0.55f
        val leanZ = 0.35f
        val crownY = height * 0.66f
        val parts = ArrayList<MeshData>(11)
        parts.add(buildBarkTrunk(0f, 0f, 0.30f, 0.09f, height * 0.84f, leanX, leanZ, 5))

        // 10 layered, slightly drooping & asymmetrical bough cards in upper 2/3 of tree (tightly overlapping)
        val layers = arrayOf(
            // xOff, y, zOff, width, height, yaw, pitch, tileCol
            floatArrayOf(0.0f, 3.1f, 0.0f, 4.6f, 4.2f, 0.3f, piF * 0.44f, 0f),
            floatArrayOf(0.35f, 3.9f, -0.25f, 4.8f, 4.4f, 1.5f, piF * 0.41f, 1f),
            floatArrayOf(-0.25f, 4.6f, 0.25f, 4.4f, 4.0f, 2.6f, piF * 0.42f, 0f),
            floatArrayOf(0.18f, 5.25f, 0.10f, 3.9f, 3.6f, 0.9f, piF * 0.45f, 1f),
            floatArrayOf(0.08f, 5.75f, 0.0f, 3.2f, 2.9f, 2.1f, piF * 0.46f, 0f),
            floatArrayOf(0.0f, 4.4f, 0.0f, 4.7f, 3.5f, 0.1f, 0.18f, 0f),
            floatArrayOf(0.0f, 4.5f, 0.0f, 4.6f, 3.4f, 1.15f, -0.16f, 1f),
            floatArrayOf(0.0f, 4.6f, 0.0f, 4.5f, 3.3f, 2.20f, 0.14f, 0f),
            floatArrayOf(0.55f, 3.7f, 0.35f, 3.6f, 2.7f, 0.7f, 0.24f, 1f),
            floatArrayOf(-0.45f, 4.1f, -0.35f, 3.5f, 2.6f, 2.8f, -0.22f, 0f),
        )
        for (l in layers) {
            parts.add(
                buildHexFoliageCard(
                    leanX + l[0], l[1], leanZ + l[2],
                    l[3], l[4], l[5], l[6],
                    leanX, crownY, leanZ, radius * 1.15f,
                    l[7].toInt(), 1,
                )
            )
        }
        return mergeMeshes(parts)
    }

    // Mesh C: Distant Cross-Billboard LOD (4 triangles: 2 intersecting vertical quads)
    fun createBillboardLodMesh(): MeshData {
        val pos = floatArrayOf(
            -2.4f, -0.4f, 0f,  2.4f, -0.4f, 0f,  2.4f, 6.8f, 0f,  -2.4f, 6.8f, 0f,
            0f, -0.4f, -2.4f,  0f, -0.4f, 2.4f,  0f, 6.8f, 2.4f,  0f, 6.8f, -2.4f,
        )
        val norm = floatArrayOf(
            -0.55f, 0.72f, 0.42f,  0.55f, 0.72f, 0.42f,  0.42f, 0.88f, 0.22f,  -0.42f, 0.88f, 0.22f,
            0.42f, 0.72f, -0.55f,  0.42f, 0.72f, 0.55f,  0.22f, 0.88f, 0.42f,  0.22f, 0.88f, -0.42f,
        )
        val pad = 0.015f
        val u0 = pad; val u1 = 0.5f - pad
        val v0 = 0.5f + pad; val v1 = 1.0f - pad
        val uvs = floatArrayOf(
            u0, v1,  u1, v1,  u1, v0,  u0, v0,
            u0, v1,  u1, v1,  u1, v0,  u0, v0,
        )
        val ao = floatArrayOf(0.32f, 0.32f, 1.0f, 1.0f, 0.32f, 0.32f, 1.0f, 1.0f)
        val indices = intArrayOf(0, 1, 2, 0, 2, 3, 4, 5, 6, 4, 6, 7)
        return MeshData(pos, norm, uvs, indices, ao)
    }

    fun createSeaStackMesh(): MeshData {
        // Sharp, angular fractured coastal rock spire + jagged shoulder boulders
        return mergeMeshes(
            listOf(
                buildUnitIcosahedron(2.7f, 0.95f, 2.05f, 0.85f, 0.0f, 1.5f, 0.0f, 0.44f, angularFacets = true),
                buildUnitIcosahedron(1.85f, 1.35f, 0.95f, 1.05f, 2.1f, 0.35f, 1.0f, 0.42f, angularFacets = true),
                buildUnitIcosahedron(1.55f, 1.10f, 0.80f, 1.25f, -1.9f, 0.20f, -1.2f, 0.40f, angularFacets = true),
            )
        )
    }

    fun buildChunkInstances(
        zStart: Float,
        chunkLength: Float = 120f,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
        varyingRoad: Boolean = false,
        includeHouses: Boolean = true,
    ): Triple<InstanceBatch, InstanceBatch, InstanceBatch> {
        val chunkIdx = (zStart / chunkLength).toInt()
        val tempMat = FloatArray(16)

        val scrubMats = ArrayList<Float>(280 * 16)
        val scrubCols = ArrayList<Float>(280 * 3)
        var scrubCount = 0

        // Precompute houses so vegetation never clips inside footprints
        val hillHomes = if (includeHouses) {
            ArchitectureBuilder.computeHillsidePlacements(
                chunkIdx, zStart, chunkLength, steepness, includeRoad, varyingRoad
            )
        } else {
            emptyList()
        }
        val beachHomes = if (includeHouses && includeRoad) {
            ArchitectureBuilder.computeBeachPlacements(
                chunkIdx, zStart, chunkLength, steepness, includeRoad, varyingRoad
            )
        } else {
            emptyList()
        }

        fun isInsideAnyHouse(x: Float, z: Float): Boolean {
            for (h in hillHomes) {
                if (hypot(x - h.x, z - h.z) < 9.5f * h.scale) return true
            }
            for (b in beachHomes) {
                if (hypot(x - b.x, z - b.z) < 8.5f * b.scale) return true
            }
            return false
        }

        // 1. Dense overlapping coastal chaparral thickets (2-5 mounds per anchor in gullies, cut-banks & hillsides)
        for (i in 0 until 160) {
            val rz = Noise.hash2D(chunkIdx, i * 5 + 1, 5101)
            val rx = Noise.hash2D(chunkIdx, i * 5 + 2, 5102)
            val rs = Noise.hash2D(chunkIdx, i * 5 + 3, 5103)
            val rt = Noise.hash2D(chunkIdx, i * 5 + 4, 5104)

            val z = zStart + rz * chunkLength
            val spline = RoadSpline.evalCoastSpline(z)
            val dx = -240f + rx * 275f
            val x = spline.x + dx
            if (includeRoad) {
                val roadSp = RoadSpline.evalRoadSpline(z, varyingRoad, steepness)
                if (abs(x - roadSp.x) < 10.5f) continue
            }
            if (isInsideAnyHouse(x, z)) continue

            val y = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad, varyingRoad)
            if (y < 4.5f) continue

            val hR = CoastalTerrain.sampleTerrainHeight(x + 2.5f, z, steepness, includeRoad, varyingRoad)
            val hU = CoastalTerrain.sampleTerrainHeight(x, z + 2.5f, steepness, includeRoad, varyingRoad)
            val gx = (hR - y) / 2.5f
            val gz = (hU - y) / 2.5f
            val slope = hypot(gx, gz)
            val normalY = 1f / sqrt(1f + gx * gx + gz * gz)
            if (normalY < 0.68f) continue
            if (dx > 8f && (y < 7.5f || normalY < 0.84f || RoadSpline.evalBeachFactor(z, steepness) > 0.45f)) continue

            val fMask = CanopyShellBuilder.evalForestMask(x, z, steepness, includeRoad, y, slope, varyingRoad)
            val cutBankBias = if (includeRoad && dx in -28f..-10f) 0.25f else 0f
            if (fMask + cutBankBias < 0.14f && rs > 0.34f) continue

            val clusterMounds = if (fMask > 0.26f) 4 else if (rs > 0.40f) 3 else 1
            for (m in 0 until clusterMounds) {
                val mr1 = Noise.hash2D(chunkIdx, i * 17 + m * 3 + 1, 5201)
                val mr2 = Noise.hash2D(chunkIdx, i * 17 + m * 3 + 2, 5202)
                val mr3 = Noise.hash2D(chunkIdx, i * 17 + m * 3 + 3, 5203)
                val mx = x + (mr1 - 0.5f) * 5.6f
                val mz = z + (mr2 - 0.5f) * 5.6f
                if (includeRoad) {
                    val roadSpM = RoadSpline.evalRoadSpline(mz, varyingRoad, steepness)
                    if (abs(mx - roadSpM.x) < 10.2f) continue
                }
                if (isInsideAnyHouse(mx, mz)) continue
                val my = CoastalTerrain.sampleTerrainHeight(mx, mz, steepness, includeRoad, varyingRoad)
                if (my < 4.5f) continue

                // 2m-5m wide, 1.2m-2.8m tall dome sunk 0.4m into terrain
                val sXZ = 0.85f + mr3 * 0.78f
                val sY = 0.68f + mr1 * 0.64f
                val sZ = sXZ * (0.85f + mr2 * 0.30f)
                Matrix.setIdentityM(tempMat, 0)
                Matrix.translateM(tempMat, 0, mx, my - 0.40f, mz)
                Matrix.rotateM(tempMat, 0, (-gx * 16f).coerceIn(-14f, 14f), 0f, 0f, 1f)
                Matrix.rotateM(tempMat, 0, (gz * 16f).coerceIn(-14f, 14f), 1f, 0f, 0f)
                Matrix.rotateM(tempMat, 0, mr3 * 360f, 0f, 1f, 0f)
                Matrix.scaleM(tempMat, 0, sXZ, sY, sZ)
                for (k in 0 until 16) scrubMats.add(tempMat[k])

                // Muted coastal chaparral palette matching terrain: olive, dusty sage, warm dry brush
                val dryBlend = (slope * 0.65f + rt * 0.55f).coerceIn(0f, 1f)
                scrubCols.add(0.32f + dryBlend * 0.14f + mr1 * 0.05f)
                scrubCols.add(0.36f + dryBlend * 0.04f + mr2 * 0.05f)
                scrubCols.add(0.24f + (1f - dryBlend) * 0.05f + mr3 * 0.04f)
                scrubCount++
            }
        }

        // 2. Dense Monterey Cypress & Coastal Pine Groves + Hero Ridgeline Pines
        val groveMats = ArrayList<Float>(340 * 16)
        val groveCols = ArrayList<Float>(340 * 3)
        var groveCount = 0

        for (i in 0 until 210) {
            val rz = Noise.hash2D(chunkIdx, i * 3 + 1, 8201)
            val rx = Noise.hash2D(chunkIdx, i * 3 + 2, 8202)
            val rs = Noise.hash2D(chunkIdx, i * 3 + 3, 8203)
            val rt = Noise.hash2D(chunkIdx, i * 3 + 4, 8204)

            val z = zStart + rz * chunkLength
            val spline = RoadSpline.evalCoastSpline(z)
            val dx = -270f + rx * 285f
            val x = spline.x + dx
            if (includeRoad) {
                val roadSp = RoadSpline.evalRoadSpline(z, varyingRoad, steepness)
                if (abs(x - roadSp.x) < 12.5f) continue
            } else if (dx > 10.0f) continue

            if (isInsideAnyHouse(x, z)) continue

            val y = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad, varyingRoad)
            if (y < 7.0f) continue

            val hR = CoastalTerrain.sampleTerrainHeight(x + 3.0f, z, steepness, includeRoad, varyingRoad)
            val hU = CoastalTerrain.sampleTerrainHeight(x, z + 3.0f, steepness, includeRoad, varyingRoad)
            val gx = (hR - y) / 3.0f
            val gz = (hU - y) / 3.0f
            val slope = hypot(gx, gz)
            val normalY = 1f / sqrt(1f + gx * gx + gz * gz)
            if (normalY < 0.68f) continue

            val fMask = CanopyShellBuilder.evalForestMask(x, z, steepness, includeRoad, y, slope, varyingRoad)
            val isWoodland = fMask > 0.22f
            val isRidgeHero = y > 35f && rs < 0.16f
            if (!isWoodland && !isRidgeHero && rs > 0.10f) continue

            // Woodland zones spawn tight overlapping groves of 2-4 trees; open slopes get 1 hero tree
            val treeCluster = if (fMask > 0.36f) 4 else if (isWoodland) 2 else 1
            for (t in 0 until treeCluster) {
                val tr1 = Noise.hash2D(chunkIdx, i * 19 + t * 4 + 1, 8301)
                val tr2 = Noise.hash2D(chunkIdx, i * 19 + t * 4 + 2, 8302)
                val tr3 = Noise.hash2D(chunkIdx, i * 19 + t * 4 + 3, 8303)
                val tr4 = Noise.hash2D(chunkIdx, i * 19 + t * 4 + 4, 8304)
                val tx = if (t == 0) x else x + (tr1 - 0.5f) * 9.5f
                val tz = if (t == 0) z else z + (tr2 - 0.5f) * 9.5f
                if (includeRoad) {
                    val roadSpT = RoadSpline.evalRoadSpline(tz, varyingRoad, steepness)
                    if (abs(tx - roadSpT.x) < 12.0f) continue
                }
                if (isInsideAnyHouse(tx, tz)) continue
                val ty = CoastalTerrain.sampleTerrainHeight(tx, tz, steepness, includeRoad, varyingRoad)
                if (ty < 7.0f) continue

                val sW = if (isWoodland) 0.80f + tr3 * 0.72f else 0.72f + tr3 * 0.60f
                val sH = (0.72f + tr4 * 0.66f) * (if (isRidgeHero && t == 0) 1.15f else 1.0f)
                val sD = sW * (0.85f + tr1 * 0.30f)
                Matrix.setIdentityM(tempMat, 0)
                Matrix.translateM(tempMat, 0, tx, ty - 0.45f, tz)
                Matrix.rotateM(tempMat, 0, (-gx * 8f).coerceIn(-7f, 7f), 0f, 0f, 1f)
                Matrix.rotateM(tempMat, 0, (gz * 8f).coerceIn(-7f, 7f), 1f, 0f, 0f)
                Matrix.rotateM(tempMat, 0, tr3 * 360f, 0f, 1f, 0f)
                Matrix.scaleM(tempMat, 0, sW, sH, sD)
                for (k in 0 until 16) groveMats.add(tempMat[k])

                // Muted deep pine, coastal olive-pine, dusty sage-pine
                val elevT = ((ty - 10f) / 60f).coerceIn(0f, 1f)
                groveCols.add(0.26f + (1f - elevT) * 0.08f + tr1 * 0.06f)
                groveCols.add(0.32f + tr2 * 0.06f + (1f - elevT) * 0.04f)
                groveCols.add(0.22f + elevT * 0.05f + tr3 * 0.05f)
                groveCount++
            }
        }

        // 2b. Automatic perimeter landscaping around hillside homes (downhill corners & sides)
        if (hillHomes.isNotEmpty()) {
            val cornerOffsets = arrayOf(
                floatArrayOf(4.2f, -6.6f),
                floatArrayOf(4.2f, 6.6f),
                floatArrayOf(1.2f, -7.2f),
                floatArrayOf(1.2f, 7.2f),
            )
            for (h in hillHomes) {
                val rad = (h.yawDeg * PI / 180.0).toFloat()
                val cy = cos(rad)
                val sy = sin(rad)
                val landCount = 2 + (Noise.hash2D(chunkIdx, h.houseIdx * 11 + 1, 8401) * 2.99f).toInt().coerceIn(0, 2)
                for (li in 0 until landCount) {
                    val slot = cornerOffsets[li % cornerOffsets.size]
                    val r1 = Noise.hash2D(chunkIdx, h.houseIdx * 11 + li * 3 + 2, 8402)
                    val r2 = Noise.hash2D(chunkIdx, h.houseIdx * 11 + li * 3 + 3, 8403)
                    val lx = (slot[0] + (r1 - 0.5f) * 2.0f) * h.scale
                    val lz = (slot[1] + (r2 - 0.5f) * 2.2f) * h.scale
                    val wx = h.x + lx * cy + lz * sy
                    val wz = h.z - lx * sy + lz * cy
                    val wy = CoastalTerrain.sampleTerrainHeight(wx, wz, steepness, includeRoad, varyingRoad)

                    // Dense chaparral scrub cluster tucked right at foundation seam
                    val scXZ = 1.15f + r1 * 0.85f
                    val scY = scXZ * (0.45f + r2 * 0.22f)
                    Matrix.setIdentityM(tempMat, 0)
                    Matrix.translateM(tempMat, 0, wx, wy - 0.35f, wz)
                    Matrix.rotateM(tempMat, 0, r1 * 360f, 0f, 1f, 0f)
                    Matrix.scaleM(tempMat, 0, scXZ, scY, scXZ * 0.92f)
                    for (k in 0 until 16) scrubMats.add(tempMat[k])
                    scrubCols.add(0.14f + r1 * 0.06f)
                    scrubCols.add(0.18f + r2 * 0.05f)
                    scrubCols.add(0.10f + r1 * 0.03f)
                    scrubCount++

                    // Small coastal pine tree on ~65% of perimeter slots to break up foundation silhouette
                    if (r2 > 0.35f) {
                        val tW = 0.55f + r1 * 0.35f
                        val tH = tW * (0.65f + r2 * 0.30f)
                        Matrix.setIdentityM(tempMat, 0)
                        Matrix.translateM(tempMat, 0, wx + 0.8f, wy - 0.45f, wz)
                        Matrix.rotateM(tempMat, 0, r2 * 360f, 0f, 1f, 0f)
                        Matrix.scaleM(tempMat, 0, tW, tH, tW)
                        for (k in 0 until 16) groveMats.add(tempMat[k])
                        groveCols.add(0.10f + r1 * 0.04f)
                        groveCols.add(0.15f + r2 * 0.04f)
                        groveCols.add(0.08f + r1 * 0.02f)
                        groveCount++
                    }
                }
            }
        }

        // 2c. Dune scrub / iceplant clusters around pilings/stairs + between-lot hedges & framing trees
        if (includeHouses) {
            val beachHomes = ArchitectureBuilder.computeBeachPlacements(
                chunkIdx, zStart, chunkLength, steepness, includeRoad, varyingRoad
            )
            if (beachHomes.isNotEmpty()) {
                for (b in beachHomes) {
                    val c = cos(b.yawDeg * PI / 180.0).toFloat()
                    val s = sin(b.yawDeg * PI / 180.0).toFloat()
                    val localSpots = arrayOf(
                        floatArrayOf(4.8f, -5.8f), floatArrayOf(5.4f, 5.2f),
                        floatArrayOf(7.2f, 2.2f), floatArrayOf(-3.8f, -6.2f),
                    )
                    for (si in localSpots.indices) {
                        val r1 = Noise.hash2D(chunkIdx, b.houseIdx * 13 + si * 3 + 1, 8701)
                        val r2 = Noise.hash2D(chunkIdx, b.houseIdx * 13 + si * 3 + 2, 8702)
                        if (r1 < 0.22f) continue
                        val lx = localSpots[si][0] * b.scale
                        val lz = localSpots[si][1] * b.scale
                        val wx = b.x + lx * c + lz * s
                        val wz = b.z - lx * s + lz * c
                        val wy = CoastalTerrain.sampleTerrainHeight(wx, wz, steepness, includeRoad, varyingRoad)
                        if (wy < 1.0f) continue
                        val sXZ = 0.85f + r1 * 0.75f
                        val sY = sXZ * (0.38f + r2 * 0.18f)
                        Matrix.setIdentityM(tempMat, 0)
                        Matrix.translateM(tempMat, 0, wx, wy - 0.35f, wz)
                        Matrix.rotateM(tempMat, 0, r2 * 360f, 0f, 1f, 0f)
                        Matrix.scaleM(tempMat, 0, sXZ, sY, sXZ * 1.15f)
                        for (k in 0 until 16) scrubMats.add(tempMat[k])
                        scrubCols.add(0.16f + r1 * 0.06f)
                        scrubCols.add(0.21f + r2 * 0.05f)
                        scrubCols.add(0.11f + r1 * 0.03f)
                        scrubCount++
                    }
                }
                val gapPoints = ArrayList<Pair<Float, Float>>(beachHomes.size + 1)
                val first = beachHomes.first()
                gapPoints.add((first.x - 1.2f) to (first.z - first.halfW - 2.6f))
                for (bi in 0 until beachHomes.size - 1) {
                    val a = beachHomes[bi]
                    val b = beachHomes[bi + 1]
                    gapPoints.add((0.5f * (a.x + b.x)) to (0.5f * (a.z + b.z)))
                }
                val last = beachHomes.last()
                gapPoints.add((last.x - 1.2f) to (last.z + last.halfW + 2.6f))

                for ((gi, pt) in gapPoints.withIndex()) {
                    val r1 = Noise.hash2D(chunkIdx, gi * 7 + 1, 8451)
                    val r2 = Noise.hash2D(chunkIdx, gi * 7 + 2, 8452)
                    val gx = pt.first + (r1 - 0.5f) * 1.6f
                    val gz = pt.second + (r2 - 0.5f) * 1.0f
                    val gy = CoastalTerrain.sampleTerrainHeight(gx, gz, steepness, includeRoad, varyingRoad)
                    if (gy < 1.1f) continue

                    // Low coastal privacy hedge / scrub cluster in the lot gap
                    val hXZ = 1.05f + r1 * 0.55f
                    val hY = hXZ * (0.42f + r2 * 0.18f)
                    Matrix.setIdentityM(tempMat, 0)
                    Matrix.translateM(tempMat, 0, gx, gy - 0.30f, gz)
                    Matrix.rotateM(tempMat, 0, r1 * 360f, 0f, 1f, 0f)
                    Matrix.scaleM(tempMat, 0, hXZ, hY, hXZ * 1.25f)
                    for (k in 0 until 16) scrubMats.add(tempMat[k])
                    scrubCols.add(0.14f + r1 * 0.05f)
                    scrubCols.add(0.20f + r2 * 0.05f)
                    scrubCols.add(0.10f + r1 * 0.03f)
                    scrubCount++

                    // 1-2 small coastal pines on outer ends & ~50% of gaps
                    val isEnd = gi == 0 || gi == gapPoints.lastIndex
                    if (isEnd || r2 > 0.48f) {
                        val tW = 0.52f + r1 * 0.32f
                        val tH = tW * (0.72f + r2 * 0.28f)
                        Matrix.setIdentityM(tempMat, 0)
                        Matrix.translateM(tempMat, 0, gx + 1.4f, gy - 0.40f, gz)
                        Matrix.rotateM(tempMat, 0, r2 * 360f, 0f, 1f, 0f)
                        Matrix.scaleM(tempMat, 0, tW, tH, tW)
                        for (k in 0 until 16) groveMats.add(tempMat[k])
                        groveCols.add(0.11f + r1 * 0.04f)
                        groveCols.add(0.16f + r2 * 0.04f)
                        groveCols.add(0.08f + r1 * 0.02f)
                        groveCount++
                    }
                }
            }
        }

        // 3. Offshore sea-stack groups + craggy shoreline boulders along cliff bases & shallow coves
        val stackMats = ArrayList<Float>(22 * 16)
        val stackCols = ArrayList<Float>(22 * 3)
        var stackCount = 0
        val spawnGroup = Noise.hash2D(chunkIdx, 0, 9300) < 0.35f
        if (spawnGroup) {
            val baseRz = Noise.hash2D(chunkIdx, 1, 9301)
            val baseZ = zStart + baseRz * chunkLength
            if (RoadSpline.evalBeachFactor(baseZ, steepness) <= 0.45f) {
                val baseSpline = RoadSpline.evalCoastSpline(baseZ)
                val baseRx = Noise.hash2D(chunkIdx, 2, 9302)
                val groupX = baseSpline.x + 48f + baseRx * 28f
                val countInGroup = 2 + (Noise.hash2D(chunkIdx, 3, 9303) * 2f).toInt() // 2-3 rocks in cluster

                for (i in 0 until countInGroup) {
                    val jx = (Noise.hash2D(chunkIdx, i * 4 + 1, 9310) - 0.5f) * 18f
                    val jz = (Noise.hash2D(chunkIdx, i * 4 + 2, 9311) - 0.5f) * 18f
                    val rs = Noise.hash2D(chunkIdx, i * 4 + 3, 9312)
                    val isRareLarge = i == 0 && Noise.hash2D(chunkIdx, 99, 9313) > 0.78f

                    val sXZ = if (isRareLarge) 0.80f + rs * 0.38f else 0.30f + rs * 0.35f
                    val sY = if (isRareLarge) 0.80f + rs * 0.42f else 0.25f + rs * 0.32f

                    Matrix.setIdentityM(tempMat, 0)
                    Matrix.translateM(tempMat, 0, groupX + jx, -0.55f, baseZ + jz)
                    Matrix.rotateM(tempMat, 0, rs * 360f, 0f, 1f, 0f)
                    Matrix.scaleM(tempMat, 0, sXZ, sY, sXZ * (0.8f + rs * 0.35f))
                    for (k in 0 until 16) stackMats.add(tempMat[k])
                    stackCols.add(0.26f + rs * 0.08f)
                    stackCols.add(0.24f + rs * 0.07f)
                    stackCols.add(0.22f + rs * 0.06f)
                    stackCount++
                }
            }
        }

        // Organic headland boulder piles & jagged sea stacks (dense at rocky headlands, open sandy/foam coves in between)
        val headlandRoll = Noise.hash2D(chunkIdx, 77, 9450)
        val clusterCount = if (headlandRoll < 0.38f) 0 else if (headlandRoll < 0.75f) 4 else 7
        for (pIdx in 0 until clusterCount) {
            val rz = Noise.hash2D(chunkIdx, pIdx * 9 + 1, 9401)
            val zCenter = zStart + 10f + rz * (chunkLength - 20f)
            val beach = RoadSpline.evalBeachFactor(zCenter, steepness)
            // Keep sandy coves open & clean; cluster boulders densely on rocky headlands
            if (beach > 0.48f) continue

            val spline = RoadSpline.evalCoastSpline(zCenter)
            var lo = 16f
            var hi = 84f
            for (step in 0 until 6) {
                val mid = 0.5f * (lo + hi)
                val ym = CoastalTerrain.sampleTerrainHeight(spline.x + mid, zCenter, steepness, includeRoad, varyingRoad)
                if (ym > 0.6f) lo = mid else hi = mid
            }
            val shoreX = spline.x + 0.5f * (lo + hi)
            val subCount = 2 + (Noise.hash2D(chunkIdx, pIdx * 9 + 2, 9402) * 3f).toInt() // 2-4 rocks per pile

            for (j in 0 until subCount) {
                val r1 = Noise.hash2D(chunkIdx, pIdx * 13 + j * 4 + 1, 9411)
                val r2 = Noise.hash2D(chunkIdx, pIdx * 13 + j * 4 + 2, 9412)
                val r3 = Noise.hash2D(chunkIdx, pIdx * 13 + j * 4 + 3, 9413)
                val r4 = Noise.hash2D(chunkIdx, pIdx * 13 + j * 4 + 4, 9414)

                // Spread organically from cliff toe out into shallow surf (+14m)
                val x = shoreX + (r1 - 0.25f) * 18f
                val z = zCenter + (r2 - 0.5f) * 14f
                val y = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad, varyingRoad)
                if (y < -2.6f || y > 6.2f) continue

                // Drastic scale variation: rare tall sea stack (1.6-2.4x), medium boulders (0.55-1.15x), small rubble (0.16-0.36x)
                val sizeTier = if (j == 0 && r3 > 0.72f) {
                    1.55f + r4 * 0.85f
                } else if (j == 0 || r3 > 0.45f) {
                    0.50f + r4 * 0.65f
                } else {
                    0.16f + r4 * 0.22f
                }
                val sXZ = sizeTier * (0.78f + r1 * 0.44f)
                val sY = sizeTier * (0.68f + r2 * 0.62f)
                Matrix.setIdentityM(tempMat, 0)
                Matrix.translateM(tempMat, 0, x, y - 0.55f, z)
                Matrix.rotateM(tempMat, 0, r3 * 360f, 0f, 1f, 0f)
                Matrix.rotateM(tempMat, 0, (r1 - 0.5f) * 26f, 1f, 0f, 0f)
                Matrix.scaleM(tempMat, 0, sXZ, sY, sXZ * (0.72f + r4 * 0.52f))
                for (k in 0 until 16) stackMats.add(tempMat[k])
                stackCols.add(0.18f + r3 * 0.12f)
                stackCols.add(0.16f + r3 * 0.10f)
                stackCols.add(0.15f + r3 * 0.08f)
                stackCount++
            }
        }

        return Triple(
            InstanceBatch(scrubMats.toFloatArray(), scrubCols.toFloatArray(), scrubCount),
            InstanceBatch(groveMats.toFloatArray(), groveCols.toFloatArray(), groveCount),
            InstanceBatch(stackMats.toFloatArray(), stackCols.toFloatArray(), stackCount),
        )
    }

    fun createUnitSphereMesh(latBands: Int = 18, lonBands: Int = 28): MeshData {
        val pos = ArrayList<Float>()
        val norm = ArrayList<Float>()
        val idx = ArrayList<Int>()
        for (lat in 0..latBands) {
            val theta = lat * PI / latBands
            val sinT = sin(theta).toFloat()
            val cosT = cos(theta).toFloat()
            for (lon in 0..lonBands) {
                val phi = lon * 2.0 * PI / lonBands
                val x = (cos(phi) * sinT).toFloat()
                val z = (sin(phi) * sinT).toFloat()
                pos.add(x); pos.add(cosT); pos.add(z)
                norm.add(x); norm.add(cosT); norm.add(z)
            }
        }
        val stride = lonBands + 1
        for (lat in 0 until latBands) {
            for (lon in 0 until lonBands) {
                val a = lat * stride + lon
                val b = a + stride
                idx.add(a); idx.add(a + 1); idx.add(b)
                idx.add(b); idx.add(a + 1); idx.add(b + 1)
            }
        }
        return MeshData(pos.toFloatArray(), norm.toFloatArray(), FloatArray(0), idx.toIntArray())
    }
}
