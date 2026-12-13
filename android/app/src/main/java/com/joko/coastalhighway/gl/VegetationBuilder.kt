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
    val indices: IntArray,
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

        fun pushVert(n: FloatArray): Int {
            val idx = posList.size / 3
            val disp = if (craggyNoise > 0f) {
                1f + craggyNoise * (sin(n[0] * 5.3f + n[2] * 3.7f) * 0.5f + cos(n[1] * 4.1f - n[0] * 2.9f) * 0.5f)
            } else 1f
            posList.add(n[0] * radius * sx * disp + tx)
            posList.add(n[1] * radius * sy * disp + ty)
            posList.add(n[2] * radius * sz * disp + tz)
            normList.add(n[0])
            normList.add(n[1])
            normList.add(n[2])
            return idx
        }

        for (i in rawFaces.indices step 3) {
            val v0 = normVert(rawVerts[rawFaces[i]])
            val v1 = normVert(rawVerts[rawFaces[i + 1]])
            val v2 = normVert(rawVerts[rawFaces[i + 2]])
            val a = mid(v0, v1)
            val b = mid(v1, v2)
            val c = mid(v2, v0)

            val i0 = pushVert(v0); val i1 = pushVert(v1); val i2 = pushVert(v2)
            val ia = pushVert(a); val ib = pushVert(b); val ic = pushVert(c)

            idxList.add(i0); idxList.add(ia); idxList.add(ic)
            idxList.add(ia); idxList.add(i1); idxList.add(ib)
            idxList.add(ic); idxList.add(ib); idxList.add(i2)
            idxList.add(ia); idxList.add(ib); idxList.add(ic)
        }

        return MeshData(posList.toFloatArray(), normList.toFloatArray(), idxList.toIntArray())
    }

    private fun mergeMeshes(meshes: List<MeshData>): MeshData {
        var totalFloats = 0
        var totalIdx = 0
        for (m in meshes) {
            totalFloats += m.positions.size
            totalIdx += m.indices.size
        }
        val pos = FloatArray(totalFloats)
        val norm = FloatArray(totalFloats)
        val idx = IntArray(totalIdx)
        var fOff = 0
        var iOff = 0
        var vOff = 0
        for (m in meshes) {
            m.positions.copyInto(pos, fOff)
            m.normals.copyInto(norm, fOff)
            for (k in m.indices.indices) {
                idx[iOff + k] = m.indices[k] + vOff
            }
            fOff += m.positions.size
            iOff += m.indices.size
            vOff += m.positions.size / 3
        }
        return MeshData(pos, norm, idx)
    }

    fun createScrubClusterMesh(): MeshData {
        return mergeMeshes(
            listOf(
                buildUnitIcosahedron(1.0f, 1.4f, 0.65f, 1.2f, 0.0f, 0.35f, 0.0f, 0.12f),
                buildUnitIcosahedron(1.0f, 1.1f, 0.55f, 1.0f, 1.4f, 0.28f, 0.8f, 0.12f),
                buildUnitIcosahedron(1.0f, 1.2f, 0.60f, 1.1f, -1.3f, 0.30f, 0.7f, 0.12f),
                buildUnitIcosahedron(1.0f, 1.0f, 0.50f, 1.2f, 0.6f, 0.25f, -1.2f, 0.12f),
                buildUnitIcosahedron(1.0f, 1.1f, 0.52f, 0.9f, -0.9f, 0.22f, -1.0f, 0.12f),
            )
        )
    }

    private fun buildIrregularConicalCrown(
        radius: Float,
        height: Float,
        tx: Float,
        ty: Float,
        tz: Float,
        sides: Int = 7,
    ): MeshData {
        // Tapered 2-tier coastal pine/cypress silhouette with organic vertex perturbation
        val pos = ArrayList<Float>()
        val norm = ArrayList<Float>()
        val idx = ArrayList<Int>()

        fun addRing(r: Float, y: Float, wobble: Float): Int {
            val start = pos.size / 3
            for (i in 0 until sides) {
                val a = (i.toFloat() / sides) * (2f * PI.toFloat())
                val rr = r * (1f + wobble * sin(a * 3f + tx + tz))
                val x = cos(a) * rr + tx
                val z = sin(a) * rr + tz
                pos.add(x); pos.add(y + ty); pos.add(z)
                val nx = cos(a); val nz = sin(a)
                val nl = hypot(nx, hypot(0.45f, nz))
                norm.add(nx / nl); norm.add(0.45f / nl); norm.add(nz / nl)
            }
            return start
        }

        val base = addRing(radius, 0f, 0.18f)
        val mid = addRing(radius * 0.62f, height * 0.52f, 0.22f)
        val tipIdx = pos.size / 3
        pos.add(tx + 0.12f); pos.add(height + ty); pos.add(tz - 0.1f)
        norm.add(0f); norm.add(1f); norm.add(0f)

        for (i in 0 until sides) {
            val next = (i + 1) % sides
            idx.add(base + i); idx.add(base + next); idx.add(mid + i)
            idx.add(mid + i); idx.add(base + next); idx.add(mid + next)
            idx.add(mid + i); idx.add(mid + next); idx.add(tipIdx)
        }
        return MeshData(pos.toFloatArray(), norm.toFloatArray(), idx.toIntArray())
    }

    fun createTreeGroveMesh(): MeshData {
        // Irregular multi-lobed conical coastal pine/cypress grove (no spherical balls)
        val trees = arrayOf(
            floatArrayOf(0.0f, 0.0f, 1.9f, 4.8f),
            floatArrayOf(2.2f, 1.4f, 1.6f, 3.9f),
            floatArrayOf(-2.1f, 1.7f, 1.7f, 4.2f),
            floatArrayOf(1.6f, -2.1f, 1.5f, 3.6f),
            floatArrayOf(-1.8f, -1.7f, 1.8f, 4.4f),
        )
        val parts = ArrayList<MeshData>(trees.size)
        for (t in trees) {
            parts.add(buildIrregularConicalCrown(t[2], t[3], t[0], 0.4f, t[1]))
        }
        return mergeMeshes(parts)
    }

    fun createSeaStackMesh(): MeshData {
        // Craggy offshore sea-stack rock cluster (main spire + shoulder rocks)
        return mergeMeshes(
            listOf(
                buildUnitIcosahedron(2.8f, 1.1f, 1.9f, 1.0f, 0.0f, 1.6f, 0.0f, 0.28f),
                buildUnitIcosahedron(1.9f, 1.3f, 1.1f, 1.2f, 2.2f, 0.4f, 1.1f, 0.25f),
                buildUnitIcosahedron(1.6f, 1.2f, 0.9f, 1.1f, -2.0f, 0.2f, -1.3f, 0.25f),
            )
        )
    }

    fun buildChunkInstances(
        zStart: Float,
        chunkLength: Float = 120f,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
    ): Triple<InstanceBatch, InstanceBatch, InstanceBatch> {
        val chunkIdx = (zStart / chunkLength).toInt()
        val tempMat = FloatArray(16)

        val scrubMats = ArrayList<Float>(165 * 16)
        val scrubCols = ArrayList<Float>(165 * 3)
        var scrubCount = 0

        for (i in 0 until 165) {
            val rz = Noise.hash2D(chunkIdx, i * 3 + 1, 5101)
            val rx = Noise.hash2D(chunkIdx, i * 3 + 2, 5102)
            val rs = Noise.hash2D(chunkIdx, i * 3 + 3, 5103)
            val rt = Noise.hash2D(chunkIdx, i * 3 + 4, 5104)

            val z = zStart + rz * chunkLength
            val spline = RoadSpline.evalCoastSpline(z)
            val dx = -190f + rx * 235f
            if (includeRoad && abs(dx) < 9.5f) continue

            val x = spline.x + dx
            val y = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad)
            if (y < 3.5f) continue

            val hR = CoastalTerrain.sampleTerrainHeight(x + 2.5f, z, steepness, includeRoad)
            val hU = CoastalTerrain.sampleTerrainHeight(x, z + 2.5f, steepness, includeRoad)
            val gx = (hR - y) / 2.5f
            val gz = (hU - y) / 2.5f
            val slope = hypot(gx, gz)
            if (slope > 0.78f) continue

            // Keep scrub out of dense forest shell interiors; focus on open bluffs & forest fringes
            val fMask = CanopyShellBuilder.evalForestMask(x, z, steepness, includeRoad, y, slope)
            if (fMask > 0.48f) continue

            // Low-profile ground-hugging coastal scrub (scaleY = 0.35..0.55 relative to XZ)
            val sXZ = 0.95f + rs * 1.45f
            val sY = sXZ * (0.35f + rt * 0.20f)
            val sZ = sXZ * (0.85f + rz * 0.30f)
            Matrix.setIdentityM(tempMat, 0)
            Matrix.translateM(tempMat, 0, x, y - 0.55f, z)
            Matrix.rotateM(tempMat, 0, (-gx * 18f).coerceIn(-16f, 16f), 0f, 0f, 1f)
            Matrix.rotateM(tempMat, 0, (gz * 18f).coerceIn(-16f, 16f), 1f, 0f, 0f)
            Matrix.rotateM(tempMat, 0, rs * 360f, 0f, 1f, 0f)
            Matrix.scaleM(tempMat, 0, sXZ, sY, sZ)
            for (k in 0 until 16) scrubMats.add(tempMat[k])

            // Vary across dusty olive, muted sage, and warm bronze-green scrub
            val dryBlend = (slope * 0.7f + rt * 0.5f).coerceIn(0f, 1f)
            scrubCols.add(0.16f + dryBlend * 0.16f + rs * 0.05f)
            scrubCols.add(0.18f + dryBlend * 0.10f + rz * 0.04f)
            scrubCols.add(0.10f + (1f - dryBlend) * 0.04f + rx * 0.03f)
            scrubCount++
        }

        val groveMats = ArrayList<Float>(85 * 16)
        val groveCols = ArrayList<Float>(85 * 3)
        var groveCount = 0

        for (i in 0 until 85) {
            val rz = Noise.hash2D(chunkIdx, i * 3 + 1, 8201)
            val rx = Noise.hash2D(chunkIdx, i * 3 + 2, 8202)
            val rs = Noise.hash2D(chunkIdx, i * 3 + 3, 8203)
            val rt = Noise.hash2D(chunkIdx, i * 3 + 4, 8204)

            val z = zStart + rz * chunkLength
            val spline = RoadSpline.evalCoastSpline(z)
            val dx = -230f + rx * 220f
            if (includeRoad && abs(dx) < 15.0f) continue
            if (!includeRoad && dx > 5.0f) continue

            val x = spline.x + dx
            val y = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad)
            if (y < 7.5f) continue

            val hR = CoastalTerrain.sampleTerrainHeight(x + 3.0f, z, steepness, includeRoad)
            val hU = CoastalTerrain.sampleTerrainHeight(x, z + 3.0f, steepness, includeRoad)
            val gx = (hR - y) / 3.0f
            val gz = (hU - y) / 3.0f
            val slope = hypot(gx, gz)
            if (slope > 0.85f) continue

            // Place edge trees primarily along outer transition fringes of forest shells & sparse open slopes
            val fMask = CanopyShellBuilder.evalForestMask(x, z, steepness, includeRoad, y, slope)
            if (fMask > 0.52f) continue
            if (fMask < 0.24f && rs > 0.35f) continue

            // Low-profile coastal chaparral/cypress groves hugging slopes (avoid tall spheres)
            val sW = 0.85f + rs * 1.15f
            val sH = sW * (0.45f + rt * 0.35f)
            val sD = sW * (0.85f + rz * 0.30f)
            Matrix.setIdentityM(tempMat, 0)
            Matrix.translateM(tempMat, 0, x, y - 1.1f, z)
            Matrix.rotateM(tempMat, 0, (-gx * 10f).coerceIn(-9f, 9f), 0f, 0f, 1f)
            Matrix.rotateM(tempMat, 0, (gz * 10f).coerceIn(-9f, 9f), 1f, 0f, 0f)
            Matrix.rotateM(tempMat, 0, rs * 360f, 0f, 1f, 0f)
            Matrix.scaleM(tempMat, 0, sW, sH, sD)
            for (k in 0 until 16) groveMats.add(tempMat[k])

            val elevT = ((y - 10f) / 60f).coerceIn(0f, 1f)
            groveCols.add(0.10f + (1f - elevT) * 0.08f + rs * 0.04f)
            groveCols.add(0.14f + rt * 0.05f + (1f - elevT) * 0.04f)
            groveCols.add(0.08f + elevT * 0.03f + rx * 0.03f)
            groveCount++
        }

        // 3. Occasional offshore coastal sea-stack rock groups near headlands (infrequent, mostly small)
        val stackMats = ArrayList<Float>(4 * 16)
        val stackCols = ArrayList<Float>(4 * 3)
        var stackCount = 0
        val spawnGroup = Noise.hash2D(chunkIdx, 0, 9300) < 0.28f
        if (spawnGroup) {
            val baseRz = Noise.hash2D(chunkIdx, 1, 9301)
            val baseZ = zStart + baseRz * chunkLength
            if (RoadSpline.evalBeachFactor(baseZ) <= 0.40f) {
                val baseSpline = RoadSpline.evalCoastSpline(baseZ)
                val baseRx = Noise.hash2D(chunkIdx, 2, 9302)
                val groupX = baseSpline.x + 48f + baseRx * 28f
                val countInGroup = 2 + (Noise.hash2D(chunkIdx, 3, 9303) * 2f).toInt() // 2-3 rocks in cluster

                for (i in 0 until countInGroup) {
                    val jx = (Noise.hash2D(chunkIdx, i * 4 + 1, 9310) - 0.5f) * 18f
                    val jz = (Noise.hash2D(chunkIdx, i * 4 + 2, 9311) - 0.5f) * 18f
                    val rs = Noise.hash2D(chunkIdx, i * 4 + 3, 9312)
                    val isRareLarge = i == 0 && Noise.hash2D(chunkIdx, 99, 9313) > 0.82f

                    val sXZ = if (isRareLarge) 0.80f + rs * 0.35f else 0.30f + rs * 0.35f
                    val sY = if (isRareLarge) 0.80f + rs * 0.40f else 0.25f + rs * 0.32f

                    Matrix.setIdentityM(tempMat, 0)
                    Matrix.translateM(tempMat, 0, groupX + jx, -0.55f, baseZ + jz)
                    Matrix.rotateM(tempMat, 0, rs * 360f, 0f, 1f, 0f)
                    Matrix.scaleM(tempMat, 0, sXZ, sY, sXZ * (0.8f + rs * 0.35f))
                    for (k in 0 until 16) stackMats.add(tempMat[k])
                    stackCols.add(0.24f + rs * 0.08f)
                    stackCols.add(0.22f + rs * 0.07f)
                    stackCols.add(0.20f + rs * 0.06f)
                    stackCount++
                }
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
        return MeshData(pos.toFloatArray(), norm.toFloatArray(), idx.toIntArray())
    }
}
