package com.joko.coastalhighway.math

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class SplinePoint(val x: Float, val y: Float)

data class SplineFrame(
    val x: Float,
    val y: Float,
    val z: Float,
    val tx: Float,
    val ty: Float,
    val tz: Float,
)

class RoadChunkData(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
)

class GuardrailChunkData(
    val positions: FloatArray,
    val normals: FloatArray,
    val indices: IntArray,
)

object RoadSpline {
    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = kotlin.math.max(0f, kotlin.math.min(1f, (x - edge0) / (edge1 - edge0)))
        return t * t * (3f - 2f * t)
    }

    /**
     * Smooth [0..1] factor indicating low-lying sandy beach coves along Z.
     */
    fun evalBeachFactor(z: Float): Float {
        val wave = sin(z * 0.0017f - 0.9f) * 0.5f + 0.5f
        return smoothstep(0.56f, 0.88f, wave)
    }

    fun evalCoastSpline(z: Float): SplinePoint {
        val x =
            sin(z * 0.0045f) * 85f +
                sin(z * 0.0115f + 1.2f) * 32f +
                cos(z * 0.023f + 0.4f) * 10f

        val cliffY =
            26f +
                sin(z * 0.006f + 0.7f) * 9f +
                cos(z * 0.015f + 2.1f) * 4f
        val beachFactor = evalBeachFactor(z)
        val beachY = 5.5f + sin(z * 0.012f) * 1.2f
        val y = cliffY + (beachY - cliffY) * beachFactor

        return SplinePoint(x, y)
    }

    fun evalCoastSplineFrame(z: Float): SplineFrame {
        val eps = 0.25f
        val p0 = evalCoastSpline(z - eps)
        val p1 = evalCoastSpline(z)
        val p2 = evalCoastSpline(z + eps)

        val dx = (p2.x - p0.x) / (2f * eps)
        val dy = (p2.y - p0.y) / (2f * eps)
        val len = hypot(dx, hypot(dy, 1f))

        return SplineFrame(
            x = p1.x,
            y = p1.y,
            z = z,
            tx = dx / len,
            ty = dy / len,
            tz = 1f / len,
        )
    }

    fun buildRoadChunkData(
        zStart: Float,
        chunkLength: Float = 120f,
        segZ: Int = 48,
        halfWidth: Float = 7.0f,
    ): RoadChunkData {
        val cols = 5 // outer-left dirt (-1), asphalt-left (-0.70), crown (0), asphalt-right (0.70), outer-right dirt (+1)
        val rows = segZ + 1
        val vertCount = cols * rows

        val positions = FloatArray(vertCount * 3)
        val normals = FloatArray(vertCount * 3)
        val uvs = FloatArray(vertCount * 2)
        val indices = IntArray((cols - 1) * segZ * 6)

        val stepZ = chunkLength / segZ
        val offsets = floatArrayOf(-1f, -0.70f, 0f, 0.70f, 1f)
        val crowns = floatArrayOf(-0.22f, 0.0f, 0.05f, 0.0f, -0.22f)

        for (iz in 0 until rows) {
            val z = zStart + iz * stepZ
            val f = evalCoastSplineFrame(z)
            val xzLen = hypot(f.tx, f.tz)
            val rx = f.tz / xzLen
            val rz = -f.tx / xzLen

            for (ix in 0 until cols) {
                val u = offsets[ix]
                val vi = iz * cols + ix
                positions[vi * 3] = f.x + rx * (u * halfWidth)
                positions[vi * 3 + 1] = f.y + crowns[ix]
                positions[vi * 3 + 2] = z + rz * (u * halfWidth)

                normals[vi * 3] = 0f
                normals[vi * 3 + 1] = 1f
                normals[vi * 3 + 2] = 0f

                uvs[vi * 2] = u
                uvs[vi * 2 + 1] = z
            }
        }

        var ptr = 0
        for (iz in 0 until segZ) {
            for (ix in 0 until cols - 1) {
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

        return RoadChunkData(positions, normals, uvs, indices)
    }

    fun buildGuardrailChunkData(
        zStart: Float,
        chunkLength: Float = 120f,
        segZ: Int = 40,
        railOffset: Float = 5.25f,
        postSpacing: Float = 6f,
    ): GuardrailChunkData {
        val posList = ArrayList<Float>(segZ * 48)
        val normList = ArrayList<Float>(segZ * 48)
        val idxList = ArrayList<Int>(segZ * 24)
        var vertCursor = 0

        fun pushQuad(
            p0x: Float, p0y: Float, p0z: Float,
            p1x: Float, p1y: Float, p1z: Float,
            p2x: Float, p2y: Float, p2z: Float,
            p3x: Float, p3y: Float, p3z: Float,
            nx: Float, ny: Float, nz: Float,
        ) {
            posList.add(p0x); posList.add(p0y); posList.add(p0z)
            posList.add(p1x); posList.add(p1y); posList.add(p1z)
            posList.add(p2x); posList.add(p2y); posList.add(p2z)
            posList.add(p3x); posList.add(p3y); posList.add(p3z)
            for (i in 0 until 4) {
                normList.add(nx); normList.add(ny); normList.add(nz)
            }
            idxList.add(vertCursor); idxList.add(vertCursor + 2); idxList.add(vertCursor + 1)
            idxList.add(vertCursor + 1); idxList.add(vertCursor + 2); idxList.add(vertCursor + 3)
            vertCursor += 4
        }

        val stepZ = chunkLength / segZ
        val railBottom = 0.48f
        val railTop = 0.78f
        val railThick = 0.12f

        for (iz in 0 until segZ) {
            val z0 = zStart + iz * stepZ
            val z1 = z0 + stepZ
            val f0 = evalCoastSplineFrame(z0)
            val f1 = evalCoastSplineFrame(z1)

            val l0 = hypot(f0.tx, f0.tz)
            val rx0 = f0.tz / l0
            val rz0 = -f0.tx / l0
            val l1 = hypot(f1.tx, f1.tz)
            val rx1 = f1.tz / l1
            val rz1 = -f1.tx / l1

            val x0 = f0.x + rx0 * railOffset
            val pz0 = z0 + rz0 * railOffset
            val x1 = f1.x + rx1 * railOffset
            val pz1 = z1 + rz1 * railOffset

            pushQuad(
                x0 - rx0 * railThick, f0.y + railBottom, pz0 - rz0 * railThick,
                x0 - rx0 * railThick, f0.y + railTop, pz0 - rz0 * railThick,
                x1 - rx1 * railThick, f1.y + railBottom, pz1 - rz1 * railThick,
                x1 - rx1 * railThick, f1.y + railTop, pz1 - rz1 * railThick,
                -rx0, 0f, -rz0,
            )
            pushQuad(
                x0 + rx0 * railThick, f0.y + railTop, pz0 + rz0 * railThick,
                x0 + rx0 * railThick, f0.y + railBottom, pz0 + rz0 * railThick,
                x1 + rx1 * railThick, f1.y + railTop, pz1 + rz1 * railThick,
                x1 + rx1 * railThick, f1.y + railBottom, pz1 + rz1 * railThick,
                rx0, 0f, rz0,
            )
            pushQuad(
                x0 - rx0 * railThick, f0.y + railTop, pz0 - rz0 * railThick,
                x0 + rx0 * railThick, f0.y + railTop, pz0 + rz0 * railThick,
                x1 - rx1 * railThick, f1.y + railTop, pz1 - rz1 * railThick,
                x1 + rx1 * railThick, f1.y + railTop, pz1 + rz1 * railThick,
                0f, 1f, 0f,
            )
        }

        val postCount = (chunkLength / postSpacing).toInt()
        val pw = 0.09f
        for (i in 0 until postCount) {
            val z = zStart + i * postSpacing + postSpacing * 0.5f
            val f = evalCoastSplineFrame(z)
            val l = hypot(f.tx, f.tz)
            val rx = f.tz / l
            val rz = -f.tx / l
            val cx = f.x + rx * (railOffset + 0.08f)
            val cz = z + rz * (railOffset + 0.08f)
            val y0 = f.y - 0.1f
            val y1 = f.y + 0.80f

            pushQuad(cx - pw, y0, cz - pw, cx - pw, y1, cz - pw, cx + pw, y0, cz - pw, cx + pw, y1, cz - pw, 0f, 0f, -1f)
            pushQuad(cx + pw, y0, cz + pw, cx + pw, y1, cz + pw, cx - pw, y0, cz + pw, cx - pw, y1, cz + pw, 0f, 0f, 1f)
            pushQuad(cx - pw, y0, cz + pw, cx - pw, y1, cz + pw, cx - pw, y0, cz - pw, cx - pw, y1, cz - pw, -1f, 0f, 0f)
            pushQuad(cx + pw, y0, cz - pw, cx + pw, y1, cz - pw, cx + pw, y0, cz + pw, cx + pw, y1, cz + pw, 1f, 0f, 0f)
        }

        return GuardrailChunkData(
            posList.toFloatArray(),
            normList.toFloatArray(),
            idxList.toIntArray(),
        )
    }
}
