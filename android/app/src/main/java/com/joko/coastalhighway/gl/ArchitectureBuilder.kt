package com.joko.coastalhighway.gl

import android.opengl.Matrix
import com.joko.coastalhighway.math.CoastalTerrain
import com.joko.coastalhighway.math.Noise
import com.joko.coastalhighway.math.RoadSpline
import com.joko.coastalhighway.math.SplineFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class ArchMeshData(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val matIds: FloatArray,
    val indices: IntArray,
)

class DrivewayChunkData(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
)

/**
 * Procedural Coastal Architecture:
 * - 3 Big Sur hillside modern homes (9.5m-10m deep stone foundation skirts)
 * - 2 Malibu shoreline beach houses (5.5m pier pilings, decks, side windows, glass railings)
 *
 * Material IDs (aMatId):
 * 0.0 = Stone / concrete foundation skirt
 * 1.0 = Warm California cedar siding / deck
 * 2.0 = Crisp coastal off-white stucco
 * 3.0 = Dark architectural steel trim / flat roof fascia / pier pilings
 * 4.0 = Panoramic interior glass window (Fresnel sky reflection + warm evening tungsten glow)
 * 5.0 = Exterior glass balcony railing (Fresnel reflective glass, non-emissive)
 */
object ArchitectureBuilder {

    const val VARIANT_COUNT = 10
    private const val HILLSIDE_COUNT = 3
    private val BEACH_HALF_WIDTHS = floatArrayOf(7.2f, 7.4f, 7.6f, 7.2f)

    data class HillsidePlacement(
        val x: Float,
        val y: Float,
        val z: Float,
        val yawDeg: Float,
        val scale: Float,
        val chunkIdx: Int,
        val houseIdx: Int,
    )

    data class BeachPlacement(
        val x: Float,
        val y: Float,
        val z: Float,
        val yawDeg: Float,
        val scale: Float,
        val variantIdx: Int,
        val halfW: Float,
        val halfD: Float,
        val chunkIdx: Int,
        val houseIdx: Int,
        val roadFrame: SplineFrame,
    )

    data class BeachStripBounds(
        val zMin: Float,
        val zMax: Float,
    )

    private class BoxCollector {
        private val pos = ArrayList<Float>(1024)
        private val norm = ArrayList<Float>(1024)
        private val uv = ArrayList<Float>(768)
        private val mat = ArrayList<Float>(384)
        private val idx = ArrayList<Int>(512)

        fun addBox(
            x0: Float, y0: Float, z0: Float,
            x1: Float, y1: Float, z1: Float,
            matId: Float,
            pyMat: Float = matId,
            nyMat: Float = matId,
        ) {
            val dx = x1 - x0
            val dy = y1 - y0
            val dz = z1 - z0

            // +X (ocean-facing front)
            addFace(
                matId, 1f, 0f, 0f,
                x1, y0, z1, 0f, 0f,
                x1, y0, z0, dz, 0f,
                x1, y1, z0, dz, dy,
                x1, y1, z1, 0f, dy,
            )
            // -X (inland back)
            addFace(
                matId, -1f, 0f, 0f,
                x0, y0, z0, 0f, 0f,
                x0, y0, z1, dz, 0f,
                x0, y1, z1, dz, dy,
                x0, y1, z0, 0f, dy,
            )
            // +Y (roof / deck top)
            addFace(
                pyMat, 0f, 1f, 0f,
                x0, y1, z1, 0f, 0f,
                x1, y1, z1, dx, 0f,
                x1, y1, z0, dx, dz,
                x0, y1, z0, 0f, dz,
            )
            // -Y (soffit / underside)
            addFace(
                nyMat, 0f, -1f, 0f,
                x0, y0, z0, 0f, 0f,
                x1, y0, z0, dx, 0f,
                x1, y0, z1, dx, dz,
                x0, y0, z1, 0f, dz,
            )
            // +Z (north/forward side)
            addFace(
                matId, 0f, 0f, 1f,
                x0, y0, z1, 0f, 0f,
                x1, y0, z1, dx, 0f,
                x1, y1, z1, dx, dy,
                x0, y1, z1, 0f, dy,
            )
            // -Z (south/camera-facing side)
            addFace(
                matId, 0f, 0f, -1f,
                x1, y0, z0, 0f, 0f,
                x0, y0, z0, dx, 0f,
                x0, y1, z0, dx, dy,
                x1, y1, z0, 0f, dy,
            )
        }

        private fun addFace(
            m: Float, nx: Float, ny: Float, nz: Float,
            x0: Float, y0: Float, z0: Float, u0: Float, v0: Float,
            x1: Float, y1: Float, z1: Float, u1: Float, v1: Float,
            x2: Float, y2: Float, z2: Float, u2: Float, v2: Float,
            x3: Float, y3: Float, z3: Float, u3: Float, v3: Float,
        ) {
            if (m < 0f) return
            val base = pos.size / 3
            pos.add(x0); pos.add(y0); pos.add(z0)
            pos.add(x1); pos.add(y1); pos.add(z1)
            pos.add(x2); pos.add(y2); pos.add(z2)
            pos.add(x3); pos.add(y3); pos.add(z3)
            for (k in 0 until 4) {
                norm.add(nx); norm.add(ny); norm.add(nz)
                mat.add(m)
            }
            uv.add(u0); uv.add(v0)
            uv.add(u1); uv.add(v1)
            uv.add(u2); uv.add(v2)
            uv.add(u3); uv.add(v3)
            idx.add(base); idx.add(base + 1); idx.add(base + 2)
            idx.add(base); idx.add(base + 2); idx.add(base + 3)
        }

        private fun addTri(
            m: Float, nx: Float, ny: Float, nz: Float,
            x0: Float, y0: Float, z0: Float, u0: Float, v0: Float,
            x1: Float, y1: Float, z1: Float, u1: Float, v1: Float,
            x2: Float, y2: Float, z2: Float, u2: Float, v2: Float,
        ) {
            if (m < 0f) return
            val base = pos.size / 3
            pos.add(x0); pos.add(y0); pos.add(z0)
            pos.add(x1); pos.add(y1); pos.add(z1)
            pos.add(x2); pos.add(y2); pos.add(z2)
            for (k in 0 until 3) {
                norm.add(nx); norm.add(ny); norm.add(nz)
                mat.add(m)
            }
            uv.add(u0); uv.add(v0)
            uv.add(u1); uv.add(v1)
            uv.add(u2); uv.add(v2)
            idx.add(base); idx.add(base + 1); idx.add(base + 2)
        }

        /** Sloped shed roof from (x0, yLow) up to (x1, yHigh) across [z0, z1]. */
        fun addShedRoof(
            x0: Float, x1: Float,
            z0: Float, z1: Float,
            yLow: Float, yHigh: Float,
            thickness: Float,
            roofMat: Float,
            wallMat: Float,
        ) {
            val dx = x1 - x0
            val dy = yHigh - yLow
            val dz = z1 - z0
            val len = hypot(dx, dy).coerceAtLeast(1e-4f)
            val nx = -dy / len
            val ny = dx / len
            // Top sloped deck
            addFace(
                roofMat, nx, ny, 0f,
                x0, yLow + thickness, z1, 0f, 0f,
                x1, yHigh + thickness, z1, len, 0f,
                x1, yHigh + thickness, z0, len, dz,
                x0, yLow + thickness, z0, 0f, dz,
            )
            // Bottom soffit
            addFace(
                wallMat, -nx, -ny, 0f,
                x0, yLow, z0, 0f, 0f,
                x1, yHigh, z0, len, 0f,
                x1, yHigh, z1, len, dz,
                x0, yLow, z1, 0f, dz,
            )
            // High ocean-side fascia
            addFace(
                roofMat, 1f, 0f, 0f,
                x1, yHigh, z1, 0f, 0f,
                x1, yHigh, z0, dz, 0f,
                x1, yHigh + thickness, z0, dz, thickness,
                x1, yHigh + thickness, z1, 0f, thickness,
            )
            // Low road-side fascia
            addFace(
                roofMat, -1f, 0f, 0f,
                x0, yLow, z0, 0f, 0f,
                x0, yLow, z1, dz, 0f,
                x0, yLow + thickness, z1, dz, thickness,
                x0, yLow + thickness, z0, 0f, thickness,
            )
            // Side wedge walls + fascia
            addFace(
                wallMat, 0f, 0f, 1f,
                x0, yLow, z1, 0f, 0f,
                x1, yLow, z1, dx, 0f,
                x1, yHigh + thickness, z1, dx, dy + thickness,
                x0, yLow + thickness, z1, 0f, thickness,
            )
            addFace(
                wallMat, 0f, 0f, -1f,
                x1, yLow, z0, 0f, 0f,
                x0, yLow, z0, dx, 0f,
                x0, yLow + thickness, z0, dx, thickness,
                x1, yHigh + thickness, z0, 0f, dy + thickness,
            )
        }

        /** Low-pitched gable roof with ridge running along Z at xMid. */
        fun addGableRoof(
            x0: Float, x1: Float,
            z0: Float, z1: Float,
            yEave: Float, yPeak: Float,
            roofMat: Float,
            gableMat: Float,
        ) {
            val xMid = 0.5f * (x0 + x1)
            val halfW = (x1 - x0) * 0.5f
            val rise = yPeak - yEave
            val dz = z1 - z0
            val slopeLen = hypot(halfW, rise).coerceAtLeast(1e-4f)
            val nx = rise / slopeLen
            val ny = halfW / slopeLen
            // Road-side slope (-X)
            addFace(
                roofMat, -nx, ny, 0f,
                x0, yEave, z1, 0f, 0f,
                xMid, yPeak, z1, slopeLen, 0f,
                xMid, yPeak, z0, slopeLen, dz,
                x0, yEave, z0, 0f, dz,
            )
            // Ocean-side slope (+X)
            addFace(
                roofMat, nx, ny, 0f,
                xMid, yPeak, z1, 0f, 0f,
                x1, yEave, z1, slopeLen, 0f,
                x1, yEave, z0, slopeLen, dz,
                xMid, yPeak, z0, 0f, dz,
            )
            // Gable end triangles (+Z and -Z)
            addTri(
                gableMat, 0f, 0f, 1f,
                x0, yEave, z1, 0f, 0f,
                x1, yEave, z1, halfW * 2f, 0f,
                xMid, yPeak, z1, halfW, rise,
            )
            addTri(
                gableMat, 0f, 0f, -1f,
                x1, yEave, z0, 0f, 0f,
                x0, yEave, z0, halfW * 2f, 0f,
                xMid, yPeak, z0, halfW, rise,
            )
        }

        fun addStairRamp(x0: Float, yTop: Float, x1: Float, yBot: Float, z0: Float, z1: Float) {
            val dx = x1 - x0
            val dy = yTop - yBot
            val dz = z1 - z0
            val len = hypot(dx, dy).coerceAtLeast(1e-4f)
            val nx = dy / len
            val ny = dx / len
            addFace(7f, nx, ny, 0f, x0, yTop, z1, 0f, 0f, x1, yBot, z1, 0f, len * 0.45f, x1, yBot, z0, dz, len * 0.45f, x0, yTop, z0, dz, 0f)
            addFace(1f, 0f, 0f, 1f, x0, yTop - 0.35f, z1, 0f, 0f, x1, yBot - 0.35f, z1, len, 0f, x1, yBot, z1, len, 0.35f, x0, yTop, z1, 0f, 0.35f)
            addFace(1f, 0f, 0f, -1f, x1, yBot - 0.35f, z0, 0f, 0f, x0, yTop - 0.35f, z0, len, 0f, x0, yTop, z0, len, 0.35f, x1, yBot, z0, 0f, 0.35f)
        }

        private fun addFaceAuto(
            m: Float,
            x0: Float, y0: Float, z0: Float,
            x1: Float, y1: Float, z1: Float,
            x2: Float, y2: Float, z2: Float,
            x3: Float, y3: Float, z3: Float,
        ) {
            val ux = x1 - x0; val uy = y1 - y0; val uz = z1 - z0
            val vx = x3 - x0; val vy = y3 - y0; val vz = z3 - z0
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            val len = hypot(nx, hypot(ny, nz)).coerceAtLeast(1e-5f)
            addFace(m, nx / len, ny / len, nz / len, x0, y0, z0, 0f, 0f, x1, y1, z1, 1f, 0f, x2, y2, z2, 1f, 1f, x3, y3, z3, 0f, 1f)
        }

        fun addTaperedBox(
            xb0: Float, xb1: Float, zb0: Float, zb1: Float, y0: Float,
            xt0: Float, xt1: Float, zt0: Float, zt1: Float, y1: Float,
            matId: Float, topMat: Float = matId, frontMat: Float = matId, backMat: Float = matId, sideMat: Float = matId,
        ) {
            addFaceAuto(frontMat, xb0, y0, zb1, xb1, y0, zb1, xt1, y1, zt1, xt0, y1, zt1)
            addFaceAuto(backMat, xb1, y0, zb0, xb0, y0, zb0, xt0, y1, zt0, xt1, y1, zt0)
            addFaceAuto(sideMat, xb1, y0, zb1, xb1, y0, zb0, xt1, y1, zt0, xt1, y1, zt1)
            addFaceAuto(sideMat, xb0, y0, zb0, xb0, y0, zb1, xt0, y1, zt1, xt0, y1, zt0)
            addFaceAuto(topMat, xt0, y1, zt1, xt1, y1, zt1, xt1, y1, zt0, xt0, y1, zt0)
        }

        fun addWheel(cx: Float, cy: Float, cz: Float, r: Float, w: Float, sides: Int = 6) {
            val x0 = cx - w * 0.5f
            val x1 = cx + w * 0.5f
            val capX = if (cx < 0f) x0 else x1
            val capNx = if (cx < 0f) -1f else 1f
            val yB = cy
            val zB = cz + r
            for (i in 0 until sides) {
                val a0 = (i.toFloat() / sides) * (2f * PI.toFloat())
                val a1 = ((i + 1).toFloat() / sides) * (2f * PI.toFloat())
                val y0 = cy + sin(a0) * r; val z0 = cz + cos(a0) * r
                val y1 = cy + sin(a1) * r; val z1 = cz + cos(a1) * r
                addFaceAuto(9f, x0, y0, z0, x1, y0, z0, x1, y1, z1, x0, y1, z1)
                if (i in 1 until sides - 1) {
                    addTri(9f, capNx, 0f, 0f, capX, yB, zB, 0f, 0f, capX, y0, z0, 1f, 0f, capX, y1, z1, 0f, 1f)
                }
            }
        }

        fun build(): ArchMeshData = ArchMeshData(
            positions = pos.toFloatArray(),
            normals = norm.toFloatArray(),
            uvs = uv.toFloatArray(),
            matIds = mat.toFloatArray(),
            indices = idx.toIntArray(),
        )
    }

    fun createAllVariantMeshes(): Array<ArchMeshData> = arrayOf(
        buildHillsidePavilion(),
        buildHillsideSplitLevel(),
        buildHillsideCourtyard(),
        buildBeachStuccoTwoStory(),
        buildBeachModernVilla(),
        buildBeachShedPavilion(),
        buildBeachLowGableBungalow(),
        buildPickupTruck(),
        buildCoastalSuv(),
        buildWoodFence(),
    )

    // Variant 0: Big Sur Cantilever Pavilion (grounded <= 4.5m retaining wall)
    private fun buildHillsidePavilion(): ArchMeshData {
        val b = BoxCollector()
        b.addBox(-5.2f, -4.4f, -6.2f, 3.6f, 0.2f, 6.2f, 0f)
        b.addBox(-5.4f, -0.15f, -7.2f, 6.4f, 0.25f, 7.2f, 1f, pyMat = 1f, nyMat = 3f)
        b.addBox(6.22f, 0.25f, -7.0f, 6.38f, 1.25f, 7.0f, 5f)
        b.addBox(6.20f, 1.25f, -7.05f, 6.42f, 1.35f, 7.05f, 3f)
        b.addBox(-5.0f, 0.25f, -6.4f, 4.2f, 3.65f, 6.4f, 1f)
        b.addBox(4.15f, 0.55f, -5.6f, 4.40f, 3.35f, 5.6f, 4f)
        b.addBox(-1.2f, 0.55f, 6.35f, 3.8f, 3.35f, 6.60f, 4f)
        b.addBox(-1.2f, 0.55f, -6.60f, 3.8f, 3.35f, -6.35f, 4f)
        b.addBox(-5.9f, 3.65f, -7.6f, 6.8f, 4.18f, 7.6f, 3f, nyMat = 1f)
        // Low-profile roof coping rim + skylight + stone chimney cap
        b.addBox(-5.92f, 4.18f, -7.62f, 6.82f, 4.34f, -7.38f, 3f)
        b.addBox(-5.92f, 4.18f, 7.38f, 6.82f, 4.34f, 7.62f, 3f)
        b.addBox(0.8f, 4.18f, -4.6f, 3.6f, 4.38f, -1.4f, 3f)
        b.addBox(1.0f, 4.32f, -4.4f, 3.4f, 4.44f, -1.6f, 5f)
        b.addBox(-2.6f, 3.8f, -1.8f, -0.4f, 5.4f, 1.0f, 0f)
        b.addBox(-2.72f, 5.4f, -1.92f, -0.28f, 5.56f, 1.12f, 3f)
        b.addBox(-4.2f, 4.18f, 1.8f, 1.2f, 4.85f, 5.2f, 3f)
        return b.build()
    }

    // Variant 1: Mid-Century Split-Level Cliff House (grounded <= 4.5m retaining wall)
    private fun buildHillsideSplitLevel(): ArchMeshData {
        val b = BoxCollector()
        b.addBox(-5.8f, -4.4f, -6.8f, 3.2f, 0.2f, 6.8f, 0f)
        b.addBox(-5.4f, -0.1f, -7.0f, 5.6f, 0.25f, 4.8f, 1f)
        b.addBox(-5.2f, 0.25f, -6.6f, 3.8f, 3.45f, 4.2f, 2f)
        b.addBox(3.75f, 0.55f, -5.8f, 4.00f, 3.15f, 3.5f, 4f)
        b.addBox(-5.8f, 3.45f, -7.2f, 5.2f, 3.88f, 4.8f, 3f, nyMat = 1f)
        b.addBox(-5.6f, 2.8f, -0.6f, 4.6f, 6.2f, 6.6f, 1f)
        b.addBox(4.55f, 3.25f, 0.2f, 4.80f, 5.85f, 5.9f, 4f)
        b.addBox(-0.8f, 3.25f, 6.55f, 4.2f, 5.85f, 6.80f, 4f)
        b.addBox(-6.3f, 6.2f, -1.4f, 6.0f, 6.65f, 7.5f, 3f, nyMat = 1f)
        // Skylight & low-profile roof clerestory cap
        b.addBox(-3.4f, 6.65f, 1.0f, 1.4f, 6.92f, 4.6f, 3f)
        b.addBox(-3.15f, 6.86f, 1.25f, 1.15f, 6.98f, 4.35f, 5f)
        b.addBox(-4.2f, 3.88f, -5.6f, -1.0f, 4.14f, -2.4f, 3f)
        b.addBox(-3.95f, 4.08f, -5.35f, -1.25f, 4.18f, -2.65f, 5f)
        b.addBox(4.0f, -3.5f, 5.8f, 4.3f, 2.8f, 6.1f, 3f)
        b.addBox(4.0f, -3.5f, 0.1f, 4.3f, 2.8f, 0.4f, 3f)
        return b.build()
    }

    // Variant 2: Modern Big Sur Redwood Courtyard Residence (grounded <= 4.5m retaining wall)
    private fun buildHillsideCourtyard(): ArchMeshData {
        val b = BoxCollector()
        b.addBox(-6.0f, -4.4f, -7.4f, 3.8f, 0.2f, 7.4f, 0f)
        b.addBox(-5.6f, -0.1f, -7.6f, 5.8f, 0.25f, 7.6f, 1f)
        b.addBox(-5.4f, 0.25f, 0.8f, 4.4f, 3.85f, 7.0f, 1f)
        b.addBox(4.35f, 0.55f, 1.5f, 4.60f, 3.50f, 6.3f, 4f)
        b.addBox(-5.4f, 0.25f, -7.0f, 2.6f, 3.65f, -0.6f, 0f)
        b.addBox(2.55f, 0.55f, -6.2f, 2.80f, 3.30f, -1.4f, 4f)
        b.addBox(-5.0f, 0.25f, -0.8f, 0.8f, 3.55f, 1.0f, 1f)
        b.addBox(0.75f, 0.55f, -0.6f, 1.00f, 3.25f, 0.8f, 4f)
        b.addBox(-6.2f, 3.85f, 0.1f, 6.0f, 4.35f, 7.9f, 3f, nyMat = 1f)
        b.addBox(-6.2f, 3.65f, -7.8f, 4.4f, 4.12f, 0.4f, 3f, nyMat = 1f)
        // Rooftop skylight & chimney cap
        b.addBox(-2.8f, 4.35f, 2.4f, 1.8f, 4.62f, 5.4f, 3f)
        b.addBox(-2.55f, 4.56f, 2.65f, 1.55f, 4.68f, 5.15f, 5f)
        b.addBox(-4.6f, 4.12f, -5.8f, -2.2f, 5.10f, -3.4f, 0f)
        b.addBox(-4.72f, 5.10f, -5.92f, -2.08f, 5.24f, -3.28f, 3f)
        for (pz in floatArrayOf(-0.2f, 0.5f, 1.2f)) {
            b.addBox(0.8f, 3.45f, pz - 0.1f, 4.6f, 3.70f, pz + 0.1f, 3f)
        }
        return b.build()
    }

    // Variant 3: Wide L-Shaped Two-Story Beach House (flat roof, wider overhangs, chimney, stairs)
    private fun buildBeachStuccoTwoStory(): ArchMeshData {
        val b = BoxCollector()
        for (px in floatArrayOf(-3.6f, 0.2f, 4.0f)) {
            for (pz in floatArrayOf(-6.2f, -2.0f, 2.0f, 6.2f)) {
                b.addBox(px - 0.22f, -4.5f, pz - 0.22f, px + 0.22f, 0.1f, pz + 0.22f, 3f)
            }
        }
        b.addBox(-4.4f, -0.1f, -7.2f, 6.0f, 0.26f, 7.2f, 1f)
        b.addBox(5.88f, 0.26f, -7.1f, 6.00f, 1.18f, 2.6f, 5f)
        b.addBox(5.88f, 0.26f, 4.8f, 6.00f, 1.18f, 7.1f, 5f)
        b.addStairRamp(6.0f, 0.26f, 8.8f, -2.2f, 2.6f, 4.8f)
        b.addBox(-4.2f, 0.26f, -6.5f, 2.6f, 3.05f, 6.5f, 2f)
        b.addBox(2.6f, 0.26f, -6.5f, 4.1f, 3.05f, 1.2f, 1f)
        b.addBox(4.05f, 0.48f, -5.8f, 4.25f, 2.75f, 0.8f, 4f)
        b.addBox(2.55f, 0.48f, 1.6f, 2.75f, 2.75f, 5.8f, 4f)
        b.addBox(-1.8f, 0.75f, -6.70f, 2.0f, 2.65f, -6.44f, 4f)
        b.addBox(-4.2f, 3.05f, -6.7f, 4.8f, 3.30f, 4.2f, 1f)
        b.addBox(4.68f, 3.30f, -6.6f, 4.80f, 4.18f, 4.1f, 5f)
        b.addBox(-4.4f, 3.30f, -6.0f, 2.5f, 5.85f, 3.2f, 2f)
        b.addBox(2.45f, 3.55f, -5.2f, 2.68f, 5.55f, 2.6f, 4f)
        b.addBox(-0.8f, 3.80f, -6.22f, 1.8f, 5.45f, -5.94f, 4f)
        b.addBox(-5.2f, 5.85f, -6.8f, 3.6f, 6.22f, 4.0f, 3f, nyMat = 1f)
        b.addBox(-4.8f, 3.05f, 2.6f, 3.2f, 3.45f, 7.2f, 3f, nyMat = 1f)
        b.addBox(-3.2f, 6.22f, -4.4f, -1.8f, 7.05f, -3.0f, 0f)
        b.addBox(-2.4f, 6.22f, 0.2f, 0.4f, 6.38f, 2.6f, 6f)
        return b.build()
    }

    // Variant 4: Modern Malibu Glass & Cedar L-Villa (stepped dual volumes + wide overhangs + stairs)
    private fun buildBeachModernVilla(): ArchMeshData {
        val b = BoxCollector()
        for (px in floatArrayOf(-3.6f, 0.2f, 4.0f)) {
            for (pz in floatArrayOf(-6.4f, -2.1f, 2.1f, 6.4f)) {
                b.addBox(px - 0.22f, -4.5f, pz - 0.22f, px + 0.22f, 0.1f, pz + 0.22f, 3f)
            }
        }
        b.addBox(-4.4f, -0.1f, -7.4f, 6.2f, 0.26f, 7.4f, 1f)
        b.addBox(6.08f, 0.26f, -7.3f, 6.20f, 1.15f, -4.8f, 5f)
        b.addBox(6.08f, 0.26f, -2.6f, 6.20f, 1.15f, 7.3f, 5f)
        b.addStairRamp(6.2f, 0.26f, 9.0f, -2.2f, -4.8f, -2.6f)
        b.addBox(-4.2f, 0.26f, -6.7f, 3.0f, 3.05f, 6.7f, 2f)
        b.addBox(2.95f, 0.48f, -5.8f, 3.18f, 2.80f, 5.8f, 4f)
        b.addBox(-1.2f, 0.65f, -6.90f, 2.2f, 2.70f, -6.64f, 4f)
        b.addBox(-0.6f, 0.48f, 6.64f, 2.4f, 2.80f, 6.90f, 4f)
        b.addBox(-4.4f, 3.05f, -7.0f, 4.0f, 5.75f, 1.8f, 2f, nyMat = 1f)
        b.addBox(3.95f, 3.35f, -6.0f, 4.18f, 5.45f, 1.2f, 4f)
        b.addBox(-4.4f, 3.05f, 1.8f, 1.6f, 5.20f, 6.6f, 1f)
        b.addBox(1.55f, 3.35f, 2.4f, 1.78f, 4.95f, 5.8f, 4f)
        b.addBox(4.45f, 3.05f, 1.8f, 4.58f, 3.98f, 6.9f, 5f)
        b.addBox(-5.2f, 5.75f, -7.8f, 5.0f, 6.14f, 2.6f, 3f, nyMat = 1f)
        b.addBox(-5.1f, 5.20f, 1.6f, 2.6f, 5.55f, 7.4f, 3f, nyMat = 1f)
        b.addBox(-2.8f, 6.14f, -1.2f, -1.6f, 6.75f, 0.0f, 3f)
        b.addBox(-3.4f, 6.14f, -5.6f, -0.2f, 6.24f, -2.2f, 6f)
        return b.build()
    }

    // Variant 5: Coastal Shed-Roof Pavilion (L-shaped + true angled shed roof + wider eaves + stairs)
    private fun buildBeachShedPavilion(): ArchMeshData {
        val b = BoxCollector()
        for (px in floatArrayOf(-3.4f, 0.4f, 4.2f)) {
            for (pz in floatArrayOf(-6.6f, -2.2f, 2.2f, 6.6f)) {
                b.addBox(px - 0.22f, -4.5f, pz - 0.22f, px + 0.22f, 0.1f, pz + 0.22f, 3f)
            }
        }
        b.addBox(-4.2f, -0.1f, -7.6f, 6.4f, 0.26f, 7.6f, 1f)
        b.addBox(6.28f, 0.26f, -7.5f, 6.40f, 1.16f, 2.2f, 5f)
        b.addBox(6.28f, 0.26f, 4.4f, 6.40f, 1.16f, 7.5f, 5f)
        b.addStairRamp(6.4f, 0.26f, 9.2f, -2.2f, 2.2f, 4.4f)
        b.addBox(-4.0f, 0.26f, -6.9f, 3.2f, 3.20f, 3.8f, 1f)
        b.addBox(-3.4f, 0.26f, 3.8f, 2.2f, 3.00f, 6.9f, 2f)
        b.addBox(3.15f, 0.48f, -6.1f, 3.38f, 2.95f, 3.2f, 4f)
        b.addBox(2.15f, 0.48f, 4.2f, 2.38f, 2.75f, 6.3f, 4f)
        b.addBox(-2.0f, 0.65f, -7.10f, 2.0f, 2.80f, -6.84f, 4f)
        b.addShedRoof(-5.0f, 5.0f, -7.7f, 4.4f, 3.20f, 5.15f, 0.34f, roofMat = 3f, wallMat = 1f)
        b.addBox(-4.2f, 3.00f, 3.6f, 3.0f, 3.34f, 7.6f, 3f, nyMat = 1f)
        b.addBox(-3.2f, 3.80f, -4.8f, -2.0f, 5.20f, -3.6f, 0f)
        b.addBox(-1.2f, 4.45f, -3.2f, 1.6f, 4.60f, -0.2f, 6f)
        return b.build()
    }

    // Variant 6: Low-Gable Beach Bungalow (L-shaped + pitched gable roof + wide eaves + stairs)
    private fun buildBeachLowGableBungalow(): ArchMeshData {
        val b = BoxCollector()
        for (px in floatArrayOf(-3.4f, 0.4f, 4.0f)) {
            for (pz in floatArrayOf(-6.2f, -2.0f, 2.0f, 6.2f)) {
                b.addBox(px - 0.22f, -4.5f, pz - 0.22f, px + 0.22f, 0.1f, pz + 0.22f, 3f)
            }
        }
        b.addBox(-4.2f, -0.1f, -7.2f, 6.0f, 0.26f, 7.2f, 1f)
        b.addBox(5.88f, 0.26f, -7.1f, 6.00f, 1.16f, -3.6f, 5f)
        b.addBox(5.88f, 0.26f, -1.4f, 6.00f, 1.16f, 7.1f, 5f)
        b.addStairRamp(6.0f, 0.26f, 8.8f, -2.2f, -3.6f, -1.4f)
        b.addBox(-4.0f, 0.26f, -6.4f, 3.0f, 3.15f, 2.6f, 2f)
        b.addBox(-3.6f, 0.26f, 2.6f, 3.8f, 3.15f, 6.4f, 1f)
        b.addBox(2.95f, 0.48f, -5.5f, 3.18f, 2.85f, 2.0f, 4f)
        b.addBox(3.75f, 0.48f, 3.1f, 3.98f, 2.85f, 5.8f, 4f)
        b.addBox(-1.6f, 0.65f, -6.60f, 2.0f, 2.75f, -6.34f, 4f)
        b.addGableRoof(-5.0f, 4.2f, -7.2f, 3.4f, 3.15f, 4.95f, roofMat = 3f, gableMat = 2f)
        b.addGableRoof(-4.4f, 4.6f, 2.4f, 7.2f, 3.15f, 4.65f, roofMat = 3f, gableMat = 1f)
        b.addBox(-2.4f, 4.10f, -2.8f, -1.2f, 5.35f, -1.6f, 0f)
        return b.build()
    }

    // Prop 7: Sleek Chamfered Coastal Pickup Truck (~160 triangles)
    private fun buildPickupTruck(): ArchMeshData {
        val b = BoxCollector()
        b.addTaperedBox(-0.98f, 0.98f, -2.35f, 1.10f, 0.24f, -0.94f, 0.94f, -2.32f, 1.10f, 0.88f, 8f)
        b.addTaperedBox(-0.96f, 0.96f, 1.10f, 2.38f, 0.24f, -0.84f, 0.84f, 1.10f, 2.26f, 0.76f, 8f)
        b.addTaperedBox(-0.92f, 0.92f, -0.35f, 1.15f, 0.88f, -0.78f, 0.78f, -0.22f, 0.72f, 1.54f, 8f, topMat = 8f, frontMat = 9f, backMat = 9f, sideMat = 8f)
        b.addBox(-0.88f, 0.96f, -0.15f, -0.82f, 1.44f, 0.68f, 9f)
        b.addBox(0.82f, 0.96f, -0.15f, 0.88f, 1.44f, 0.68f, 9f)
        b.addBox(-0.82f, 0.86f, -2.20f, 0.82f, 0.91f, -0.42f, 9f)
        for (wx in floatArrayOf(-0.94f, 0.94f)) {
            for (wz in floatArrayOf(-1.45f, 1.45f)) {
                b.addWheel(wx, 0.30f, wz, 0.31f, 0.26f, 6)
            }
        }
        return b.build()
    }

    // Prop 8: Sleek Chamfered Coastal SUV (~150 triangles)
    private fun buildCoastalSuv(): ArchMeshData {
        val b = BoxCollector()
        b.addTaperedBox(-0.98f, 0.98f, -2.18f, 1.05f, 0.24f, -0.94f, 0.94f, -2.12f, 1.05f, 0.90f, 8f)
        b.addTaperedBox(-0.96f, 0.96f, 1.05f, 2.28f, 0.24f, -0.84f, 0.84f, 1.05f, 2.16f, 0.76f, 8f)
        b.addTaperedBox(-0.92f, 0.92f, -1.92f, 1.08f, 0.90f, -0.76f, 0.76f, -1.48f, 0.56f, 1.56f, 8f, topMat = 8f, frontMat = 9f, backMat = 9f, sideMat = 9f)
        for (wx in floatArrayOf(-0.92f, 0.92f)) {
            for (wz in floatArrayOf(-1.35f, 1.35f)) {
                b.addWheel(wx, 0.30f, wz, 0.31f, 0.26f, 6)
            }
        }
        return b.build()
    }

    // Prop 9: Weathered Wooden Lot Privacy Fence (~36 triangles)
    private fun buildWoodFence(): ArchMeshData {
        val b = BoxCollector()
        b.addBox(-3.6f, -0.35f, -0.06f, 3.6f, 1.15f, 0.06f, 1f)
        for (px in floatArrayOf(-3.4f, 0.0f, 3.4f)) {
            b.addBox(px - 0.10f, -0.50f, -0.10f, px + 0.10f, 1.28f, 0.10f, 1f)
        }
        return b.build()
    }

    private fun sampleNormalY(x: Float, z: Float, steepness: Float, includeRoad: Boolean, varyingRoad: Boolean): Float {
        val eps = 2.0f
        val hL = CoastalTerrain.sampleTerrainHeight(x - eps, z, steepness, includeRoad, varyingRoad)
        val hR = CoastalTerrain.sampleTerrainHeight(x + eps, z, steepness, includeRoad, varyingRoad)
        val hD = CoastalTerrain.sampleTerrainHeight(x, z - eps, steepness, includeRoad, varyingRoad)
        val hU = CoastalTerrain.sampleTerrainHeight(x, z + eps, steepness, includeRoad, varyingRoad)
        val nx = hL - hR
        val ny = 2.0f * eps
        val nz = hD - hU
        return ny / hypot(nx, hypot(ny, nz))
    }

    private fun sampleFootprintMinMax(
        cx: Float,
        cz: Float,
        hx: Float,
        hz: Float,
        yawDeg: Float,
        steepness: Float,
        includeRoad: Boolean,
        varyingRoad: Boolean,
    ): Pair<Float, Float> {
        val rad = (yawDeg * PI / 180.0).toFloat()
        val c = cos(rad)
        val s = sin(rad)
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (sx in floatArrayOf(-1f, 1f)) {
            for (sz in floatArrayOf(-1f, 1f)) {
                val lx = sx * hx
                val lz = sz * hz
                val wx = cx + lx * c + lz * s
                val wz = cz - lx * s + lz * c
                val h = CoastalTerrain.sampleTerrainHeight(wx, wz, steepness, includeRoad, varyingRoad)
                if (h < minY) minY = h
                if (h > maxY) maxY = h
            }
        }
        return minY to maxY
    }

    private fun findShoreX(z: Float, roadX: Float, steepness: Float, includeRoad: Boolean, varyingRoad: Boolean): Float {
        var lo = 6.0f
        var hi = 96.0f
        for (step in 0 until 7) {
            val mid = 0.5f * (lo + hi)
            val ym = CoastalTerrain.sampleTerrainHeight(roadX + mid, z, steepness, includeRoad, varyingRoad)
            if (ym > 0.35f) lo = mid else hi = mid
        }
        return roadX + 0.5f * (lo + hi)
    }

    fun computeHillsidePlacements(
        chunkIdx: Int,
        zStart: Float,
        chunkLength: Float = 120f,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
        varyingRoad: Boolean = false,
    ): List<HillsidePlacement> {
        val hillTrigger = Noise.hash2D(chunkIdx, 11, 8201)
        if (hillTrigger >= 0.48f) return emptyList()

        val result = ArrayList<HillsidePlacement>(3)
        val clusterRoll = Noise.hash2D(chunkIdx, 12, 8202)
        val count = if (clusterRoll < 0.45f) 1 else if (clusterRoll < 0.82f) 2 else 3
        val baseZ = zStart + 18f + Noise.hash2D(chunkIdx, 13, 8203) * (chunkLength - 36f)
        val baseInland = 24f + Noise.hash2D(chunkIdx, 14, 8204) * 52f

        for (i in 0 until count) {
            val zOff = (i - (count - 1) * 0.5f) * (24f + Noise.hash2D(chunkIdx, i * 7 + 1, 8210) * 12f)
            val z = baseZ + zOff
            if (z < zStart + 6f || z > zStart + chunkLength - 6f) continue

            val coast = RoadSpline.evalCoastSpline(z)
            val road = RoadSpline.evalRoadSpline(z, varyingRoad, steepness)
            val xJitter = (Noise.hash2D(chunkIdx, i * 7 + 2, 8211) - 0.5f) * 18f
            val x = min(coast.x, road.x) - baseInland + xJitter

            if (includeRoad && abs(x - road.x) < 17.5f) continue

            val y = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad, varyingRoad)
            if (y < 14.0f || y > 135.0f) continue

            val hR = CoastalTerrain.sampleTerrainHeight(x + 2.5f, z, steepness, includeRoad, varyingRoad)
            val hU = CoastalTerrain.sampleTerrainHeight(x, z + 2.5f, steepness, includeRoad, varyingRoad)
            val slope = hypot(hR - y, hU - y) / 2.5f
            if (CanopyShellBuilder.evalForestMask(x, z, steepness, includeRoad, y, slope, varyingRoad) > 0.34f) continue
            if (CanopyShellBuilder.evalForestMask(x + 6f, z, steepness, includeRoad, y, slope, varyingRoad) > 0.34f) continue
            if (CanopyShellBuilder.evalForestMask(x - 6f, z, steepness, includeRoad, y, slope, varyingRoad) > 0.34f) continue

            val coastAhead = RoadSpline.evalCoastSpline(z + 10f)
            val coastBehind = RoadSpline.evalCoastSpline(z - 10f)
            val coastAngleDeg = (atan2(-(coastAhead.x - coastBehind.x), 20.0f) * (180.0 / PI)).toFloat()
            val yawJitterDeg = (Noise.hash2D(chunkIdx, i * 7 + 3, 8212) - 0.5f) * 16f
            val yawDeg = coastAngleDeg + yawJitterDeg
            val scale = 0.90f + Noise.hash2D(chunkIdx, i * 7 + 4, 8213) * 0.22f

            // 4-corner footprint slope check: reject sheer cliffs, only allow natural benches/saddles (<= 3.5m drop)
            val (minCornerY, maxCornerY) = sampleFootprintMinMax(
                x, z, 4.8f * scale, 6.2f * scale, yawDeg, steepness, includeRoad, varyingRoad
            )
            if (maxCornerY - minCornerY > 3.5f) continue

            // Embed uphill edge slightly into terrain so downhill retaining wall stays <= 4.5m
            val groundedY = maxCornerY - 0.35f
            result.add(HillsidePlacement(x, groundedY, z, yawDeg, scale, chunkIdx, i))
        }
        return result
    }

    fun computeBeachPlacements(
        chunkIdx: Int,
        zStart: Float,
        chunkLength: Float = 120f,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
        varyingRoad: Boolean = false,
    ): List<BeachPlacement> {
        if (!includeRoad) return emptyList()
        val midZ = zStart + chunkLength * 0.5f
        if (RoadSpline.evalBeachFactor(midZ, steepness) <= 0.48f) return emptyList()
        if (Noise.hash2D(chunkIdx, 21, 8301) >= 0.42f) return emptyList()

        val roadMid = RoadSpline.evalRoadSpline(midZ, varyingRoad, steepness)
        val shoreMid = findShoreX(midZ, roadMid.x, steepness, includeRoad, varyingRoad)
        val coveWidth = shoreMid - roadMid.x
        if (coveWidth < 25f || coveWidth > 105f) return emptyList()

        val targetCount = 4 + (Noise.hash2D(chunkIdx, 22, 8302) * 4.99f).toInt().coerceIn(0, 4) // 4 to 8 homes
        val startOffset = 8f + Noise.hash2D(chunkIdx, 24, 8304) * 10f
        var zCursor = zStart + startOffset
        var prevHalfW = 0f
        val baseOffset = 19.5f + (Noise.hash2D(chunkIdx, 25, 8305) - 0.5f) * 1.6f
        val list = ArrayList<BeachPlacement>(targetCount)

        for (i in 0 until targetCount) {
            val localVariant = (Noise.hash2D(chunkIdx, i * 7 + 5, 8314) * BEACH_HALF_WIDTHS.size).toInt()
                .coerceIn(0, BEACH_HALF_WIDTHS.size - 1)
            val variantIdx = HILLSIDE_COUNT + localVariant
            val scale = 0.88f + Noise.hash2D(chunkIdx, i * 7 + 4, 8313) * 0.16f
            val halfW = BEACH_HALF_WIDTHS[localVariant] * scale
            val halfD = 5.4f * scale

            if (i > 0) {
                val frameStep = RoadSpline.evalRoadSplineFrame(zCursor, varyingRoad, steepness)
                val gap = 4.6f + Noise.hash2D(chunkIdx, i * 7 + 1, 8310) * 2.4f // strict >= 4.5m buffer
                zCursor += (prevHalfW + halfW + gap) * frameStep.tz
            }
            if (zCursor + halfW > zStart + chunkLength - 4f) break
            prevHalfW = halfW

            if (RoadSpline.evalBeachFactor(zCursor, steepness) < 0.44f) continue

            val frame = RoadSpline.evalRoadSplineFrame(zCursor, varyingRoad, steepness)
            val shoreX = findShoreX(zCursor, frame.x, steepness, includeRoad, varyingRoad)
            val localCove = shoreX - frame.x
            if (localCove < 24f || localCove > 108f) continue

            // Clean road-parallel alignment + subtle +/-1.0m perpendicular setback jitter
            val setbackJitter = (Noise.hash2D(chunkIdx, i * 7 + 2, 8311) - 0.5f) * 2.0f
            val perpDist = (baseOffset + setbackJitter).coerceIn(17.0f, 23.5f)
            val perpX = frame.tz
            val perpZ = -frame.tx
            val x = frame.x + perpX * perpDist
            val z = frame.z + perpZ * perpDist

            val deckEdgeX = x + 6.2f * scale
            if (shoreX - deckEdgeX < 10.5f) continue

            val y = CoastalTerrain.sampleTerrainHeight(x, z, steepness, includeRoad, varyingRoad)
            if (y < 1.4f || y > 18.0f) continue

            val ny = sampleNormalY(x, z, steepness, includeRoad, varyingRoad)
            if (ny < 0.82f) continue

            val yawDeg = (atan2(-frame.tx, frame.tz) * (180.0 / PI)).toFloat()
            val (minCornerY, maxCornerY) = sampleFootprintMinMax(
                x, z, halfD, halfW, yawDeg, steepness, includeRoad, varyingRoad
            )
            if (maxCornerY - minCornerY > 2.8f) continue

            val groundedY = max(y, maxCornerY - 0.25f) + 0.70f
            list.add(BeachPlacement(x, groundedY, z, yawDeg, scale, variantIdx, halfW, halfD, chunkIdx, i, frame))
        }
        return list
    }

    fun computeBeachStripBounds(
        chunkIdx: Int,
        zStart: Float,
        chunkLength: Float = 120f,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
        varyingRoad: Boolean = false,
    ): BeachStripBounds? {
        val list = computeBeachPlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad, varyingRoad)
        if (list.isEmpty()) return null
        val first = list.first()
        val last = list.last()
        return BeachStripBounds(
            zMin = max(zStart + 2f, first.z - first.halfW - 4f),
            zMax = min(zStart + chunkLength - 2f, last.z + last.halfW + 4f),
        )
    }

    fun buildChunkDrivewayData(
        zStart: Float,
        chunkLength: Float = 120f,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
        varyingRoad: Boolean = false,
    ): DrivewayChunkData? {
        if (!includeRoad) return null
        val chunkIdx = (zStart / chunkLength).toInt()
        val beachHomes = computeBeachPlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad, varyingRoad)
        if (beachHomes.isEmpty()) return null

        val pos = ArrayList<Float>(1024)
        val norm = ArrayList<Float>(1024)
        val uv = ArrayList<Float>(768)
        val idx = ArrayList<Int>(1024)

        val stepsU = 6 // road -> house
        val stepsV = 4 // across driveway width

        for (b in beachHomes) {
            val carRoll = Noise.hash2D(chunkIdx, b.houseIdx * 11 + 1, 8601)
            val carCount = if (carRoll < 0.30f) 0 else if (carRoll < 0.78f) 1 else 2
            val f = b.roadFrame
            val perpX = f.tz
            val perpZ = -f.tx

            // Center apron around parked vehicles (or house center if 0 cars)
            var minAlong = -3.4f
            var maxAlong = 3.4f
            val carPositions = ArrayList<Triple<Float, Float, Float>>(carCount) // x, z, yawRad
            for (ci in 0 until carCount) {
                val cr1 = Noise.hash2D(chunkIdx, b.houseIdx * 11 + ci * 4 + 2, 8602)
                val cr2 = Noise.hash2D(chunkIdx, b.houseIdx * 11 + ci * 4 + 3, 8603)
                val apronDist = 10.6f + cr1 * 2.2f
                val alongZ = (if (ci == 0) -1.8f else 2.2f) + (cr2 - 0.5f) * 1.4f
                val cx = f.x + perpX * apronDist + f.tx * alongZ
                val cz = f.z + perpZ * apronDist + f.tz * alongZ
                val cy = CoastalTerrain.sampleTerrainHeight(cx, cz, steepness, includeRoad, varyingRoad)
                if (cy < 1.0f) continue
                val angleOff = if (cr2 > 0.45f) 0f else 90f
                val yawDeg = b.yawDeg + angleOff + (cr1 - 0.5f) * 9f
                carPositions.add(Triple(cx, cz, Math.toRadians(yawDeg.toDouble()).toFloat()))
                minAlong = min(minAlong, alongZ - 3.0f)
                maxAlong = max(maxAlong, alongZ + 3.0f)
            }

            // Span perpendicular from ocean-side road shoulder (5.15m) to house front edge
            val roadEdgePerp = 5.15f
            val housePerp = hypot(b.x - f.x, b.z - f.z)
            val houseFrontPerp = (housePerp - b.halfD + 0.8f).coerceAtLeast(roadEdgePerp + 6.5f)

            // 1. Terrain-conforming driveway apron grid (6x4)
            val baseV = pos.size / 3
            for (iu in 0 until stepsU) {
                val u = iu.toFloat() / (stepsU - 1)
                val pDist = roadEdgePerp + (houseFrontPerp - roadEdgePerp) * u
                for (iv in 0 until stepsV) {
                    val v = iv.toFloat() / (stepsV - 1)
                    val along = minAlong + (maxAlong - minAlong) * v
                    val wx = f.x + perpX * pDist + f.tx * along
                    val wz = f.z + perpZ * pDist + f.tz * along
                    val wy = CoastalTerrain.sampleTerrainHeight(wx, wz, steepness, includeRoad, varyingRoad) + 0.06f
                    val hL = CoastalTerrain.sampleTerrainHeight(wx - 0.6f, wz, steepness, includeRoad, varyingRoad)
                    val hR = CoastalTerrain.sampleTerrainHeight(wx + 0.6f, wz, steepness, includeRoad, varyingRoad)
                    val hD = CoastalTerrain.sampleTerrainHeight(wx, wz - 0.6f, steepness, includeRoad, varyingRoad)
                    val hU = CoastalTerrain.sampleTerrainHeight(wx, wz + 0.6f, steepness, includeRoad, varyingRoad)
                    var nx = hL - hR
                    var ny = 1.2f
                    var nz = hD - hU
                    val nl = hypot(nx, hypot(ny, nz)).coerceAtLeast(1e-4f)
                    nx /= nl; ny /= nl; nz /= nl
                    pos.add(wx); pos.add(wy); pos.add(wz)
                    norm.add(nx); norm.add(ny); norm.add(nz)
                    uv.add(u); uv.add(v)
                }
            }
            for (iu in 0 until stepsU - 1) {
                for (iv in 0 until stepsV - 1) {
                    val a = baseV + iu * stepsV + iv
                    val bIdx = a + 1
                    val c = a + stepsV
                    val d = c + 1
                    idx.add(a); idx.add(bIdx); idx.add(c)
                    idx.add(bIdx); idx.add(d); idx.add(c)
                }
            }

            // 2. Grounded under-car contact shadow AO quads (0.02m above driveway surface)
            // Flagged via uv.x = -2.0 + localU (so shader knows it's a contact shadow blob)
            // Vehicle mesh width is along local X (-0.98..+0.98) and length along local Z (-2.35..+2.38)
            val halfWid = 1.40f
            val halfLen = 2.85f
            for ((cx, cz, yawRad) in carPositions) {
                val cs = cos(yawRad)
                val sn = sin(yawRad)
                val sb = pos.size / 3
                val corners = arrayOf(
                    floatArrayOf(-halfWid, -halfLen, 0f, 0f),
                    floatArrayOf(halfWid, -halfLen, 1f, 0f),
                    floatArrayOf(halfWid, halfLen, 1f, 1f),
                    floatArrayOf(-halfWid, halfLen, 0f, 1f),
                )
                for (c in corners) {
                    val lx = c[0]
                    val lz = c[1]
                    val wx = cx + lx * cs + lz * sn
                    val wz = cz - lx * sn + lz * cs
                    val wy = CoastalTerrain.sampleTerrainHeight(wx, wz, steepness, includeRoad, varyingRoad) + 0.08f
                    pos.add(wx); pos.add(wy); pos.add(wz)
                    norm.add(0f); norm.add(1f); norm.add(0f)
                    uv.add(-2.0f + c[2]); uv.add(c[3])
                }
                idx.add(sb); idx.add(sb + 2); idx.add(sb + 1)
                idx.add(sb); idx.add(sb + 3); idx.add(sb + 2)
            }
        }

        if (idx.isEmpty()) return null
        return DrivewayChunkData(
            positions = pos.toFloatArray(),
            normals = norm.toFloatArray(),
            uvs = uv.toFloatArray(),
            indices = idx.toIntArray(),
        )
    }

    fun buildChunkHouseInstances(
        zStart: Float,
        chunkLength: Float = 120f,
        steepness: Float = -1f,
        includeRoad: Boolean = true,
        varyingRoad: Boolean = false,
    ): Array<InstanceBatch> {
        val chunkIdx = (zStart / chunkLength).toInt()
        val tempMat = FloatArray(16)
        val mats = Array(VARIANT_COUNT) { ArrayList<Float>(48) }
        val cols = Array(VARIANT_COUNT) { ArrayList<Float>(12) }
        val counts = IntArray(VARIANT_COUNT)

        // 1. HILLSIDE BIG SUR HOMES (4-corner slope check, grounded foundation, perimeter landscaping)
        val hillHomes = computeHillsidePlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad, varyingRoad)
        for (h in hillHomes) {
            val variantIdx = (Noise.hash2D(chunkIdx, h.houseIdx * 7 + 5, 8214) * HILLSIDE_COUNT)
                .toInt().coerceIn(0, HILLSIDE_COUNT - 1)
            Matrix.setIdentityM(tempMat, 0)
            Matrix.translateM(tempMat, 0, h.x, h.y, h.z)
            Matrix.rotateM(tempMat, 0, h.yawDeg, 0f, 1f, 0f)
            Matrix.scaleM(tempMat, 0, h.scale, h.scale, h.scale)
            for (k in 0 until 16) mats[variantIdx].add(tempMat[k])
            cols[variantIdx].add(Noise.hash2D(chunkIdx, h.houseIdx * 7 + 6, 8215))
            cols[variantIdx].add(Noise.hash2D(chunkIdx, h.houseIdx * 7 + 7, 8216))
            cols[variantIdx].add(Noise.hash2D(chunkIdx, h.houseIdx * 7 + 8, 8217))
            counts[variantIdx]++
        }

        // 2. MALIBU ROAD-ANCHORED BEACH HOUSE COMMUNITIES + PARKED VEHICLES + FENCES
        val beachHomes = computeBeachPlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad, varyingRoad)
        for (bi in beachHomes.indices) {
            val b = beachHomes[bi]
            Matrix.setIdentityM(tempMat, 0)
            Matrix.translateM(tempMat, 0, b.x, b.y, b.z)
            Matrix.rotateM(tempMat, 0, b.yawDeg, 0f, 1f, 0f)
            Matrix.scaleM(tempMat, 0, b.scale, b.scale, b.scale)
            for (k in 0 until 16) mats[b.variantIdx].add(tempMat[k])
            cols[b.variantIdx].add(Noise.hash2D(chunkIdx, b.houseIdx * 7 + 6, 8315))
            cols[b.variantIdx].add(Noise.hash2D(chunkIdx, b.houseIdx * 7 + 7, 8316))
            cols[b.variantIdx].add(Noise.hash2D(chunkIdx, b.houseIdx * 7 + 8, 8317))
            counts[b.variantIdx]++

            // 0-2 parked vehicles in the gravel pullout apron
            val carRoll = Noise.hash2D(chunkIdx, b.houseIdx * 11 + 1, 8601)
            val carCount = if (carRoll < 0.30f) 0 else if (carRoll < 0.78f) 1 else 2
            val f = b.roadFrame
            val perpX = f.tz
            val perpZ = -f.tx
            for (ci in 0 until carCount) {
                val cr1 = Noise.hash2D(chunkIdx, b.houseIdx * 11 + ci * 4 + 2, 8602)
                val cr2 = Noise.hash2D(chunkIdx, b.houseIdx * 11 + ci * 4 + 3, 8603)
                val cr3 = Noise.hash2D(chunkIdx, b.houseIdx * 11 + ci * 4 + 4, 8604)
                val apronDist = 10.6f + cr1 * 2.2f
                val alongZ = (if (ci == 0) -1.8f else 2.2f) + (cr2 - 0.5f) * 1.4f
                val cx = f.x + perpX * apronDist + f.tx * alongZ
                val cz = f.z + perpZ * apronDist + f.tz * alongZ
                val cy = CoastalTerrain.sampleTerrainHeight(cx, cz, steepness, includeRoad, varyingRoad)
                if (cy < 1.0f) continue
                val carIdx = if (cr3 < 0.45f) 7 else 8
                val angleOff = if (cr2 > 0.45f) 0f else 90f
                Matrix.setIdentityM(tempMat, 0)
                // Lift vehicle slightly so tires sit cleanly above driveway (+0.06m) & contact shadow (+0.08m) without z-fighting
                Matrix.translateM(tempMat, 0, cx, cy + 0.09f, cz)
                Matrix.rotateM(tempMat, 0, b.yawDeg + angleOff + (cr1 - 0.5f) * 9f, 0f, 1f, 0f)
                for (k in 0 until 16) mats[carIdx].add(tempMat[k])
                cols[carIdx].add(cr3)
                cols[carIdx].add(cr1)
                cols[carIdx].add(cr2)
                counts[carIdx]++
            }

            // Between-lot weathered wood privacy fence
            if (bi < beachHomes.size - 1) {
                val next = beachHomes[bi + 1]
                val fx = 0.5f * (b.x + next.x) - 0.6f
                val fz = 0.5f * (b.z + next.z)
                val fy = CoastalTerrain.sampleTerrainHeight(fx, fz, steepness, includeRoad, varyingRoad)
                if (fy >= 1.1f) {
                    Matrix.setIdentityM(tempMat, 0)
                    Matrix.translateM(tempMat, 0, fx, fy, fz)
                    Matrix.rotateM(tempMat, 0, b.yawDeg, 0f, 1f, 0f)
                    for (k in 0 until 16) mats[9].add(tempMat[k])
                    cols[9].add(0.4f); cols[9].add(0.35f); cols[9].add(0.5f)
                    counts[9]++
                }
            }
        }

        return Array(VARIANT_COUNT) { v ->
            InstanceBatch(mats[v].toFloatArray(), cols[v].toFloatArray(), counts[v])
        }
    }
}
