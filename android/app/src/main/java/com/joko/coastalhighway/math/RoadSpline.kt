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

    @Volatile var safeRoads: Boolean = false

    /**
     * Smooth [0..1] factor indicating low-lying sandy beach coves along Z.
     * Smoother coastal terrain modes produce much more frequent, sweeping sandy beaches.
     */
    fun evalBeachFactor(z: Float, steepnessOverride: Float = -1f): Float {
        val autoSteepness = 0.5f + 0.5f * sin(z * 0.0022f + 0.5f)
        val effSteepness = if (steepnessOverride >= 0f) steepnessOverride else autoSteepness
        val wave = sin(z * 0.0017f - 0.9f) * 0.5f + 0.5f
        // Lower threshold on smooth terrain (0.14..0.52 -> ~80% beaches) vs steep cliffs (0.60..0.90 -> ~25% coves)
        val lo = 0.14f + (0.60f - 0.14f) * effSteepness
        val hi = 0.52f + (0.90f - 0.52f) * effSteepness
        return smoothstep(lo, hi, wave)
    }

    /**
     * Smooth [0..1] factor indicating stretches where the highway curves away from the coast
     * onto gentle inland meadows (suppressed on steep cliffs so it never slices a trench through a mountain).
     */
    fun evalRoadInlandFactor(z: Float, steepnessOverride: Float = -1f): Float {
        val autoSteepness = 0.5f + 0.5f * sin(z * 0.0022f + 0.5f)
        val effSteepness = if (steepnessOverride >= 0f) steepnessOverride else autoSteepness
        val gentleMask = 1f - smoothstep(0.28f, 0.58f, effSteepness)
        if (gentleMask <= 0f) return 0f
        val wave = sin(z * 0.0012f - 0.6f) * 0.5f + 0.5f
        return smoothstep(0.58f, 0.86f, wave) * gentleMask
    }

    /**
     * Smooth [0..1] factor indicating a Sea-Cliff-Bridge-style coastal viaduct spanning an ocean cove.
     * Suppressed in low sandy beach coves and when the road has curved inland.
     */
    fun evalBridgeFactor(z: Float, varyingRoad: Boolean = false, steepness: Float = -1f): Float {
        if (safeRoads) return 0f
        val beach = evalBeachFactor(z, steepness)
        val beachMask = 1f - smoothstep(0.05f, 0.55f, beach)
        val inlandMask = if (varyingRoad) 1f - smoothstep(0.02f, 0.28f, evalRoadInlandFactor(z, steepness)) else 1f
        if (beachMask <= 0f || inlandMask <= 0f) return 0f
        val wave = sin(z * 0.0042f + 1.4f) * 0.5f + 0.5f
        return smoothstep(0.68f, 0.92f, wave) * beachMask * inlandMask
    }

    fun evalRoadSpline(z: Float, varyingRoad: Boolean = false, steepness: Float = -1f): SplinePoint {
        val coast = evalCoastSpline(z)
        val safeShift = if (safeRoads) 38f else 0f
        val safeLift = if (safeRoads) 4.5f else 0f
        if (!varyingRoad) {
            return if (safeRoads) SplinePoint(coast.x - safeShift, coast.y + safeLift) else coast
        }
        val inlandT = evalRoadInlandFactor(z, steepness)
        // Curve up to 175m inland across gentle bluffs/meadows; keep >= 38m inland when Safe Roads is enabled
        val x = coast.x - safeShift - inlandT * (175f - safeShift)
        val y = coast.y + safeLift + inlandT * (24f - safeLift)
        return SplinePoint(x, y)
    }

    fun evalRoadSplineFrame(z: Float, varyingRoad: Boolean = false, steepness: Float = -1f): SplineFrame {
        val eps = 0.25f
        val p0 = evalRoadSpline(z - eps, varyingRoad, steepness)
        val p1 = evalRoadSpline(z, varyingRoad, steepness)
        val p2 = evalRoadSpline(z + eps, varyingRoad, steepness)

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

    fun evalCoastSpline(z: Float): SplinePoint {
        val x =
            sin(z * 0.0045f) * 85f +
                sin(z * 0.0115f + 1.2f) * 32f +
                cos(z * 0.023f + 0.4f) * 10f

        val cliffY =
            26f +
                sin(z * 0.006f + 0.7f) * 9f +
                cos(z * 0.015f + 2.1f) * 4f
        val beachFactor = evalBeachFactor(z, -1f)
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
        varyingRoad: Boolean = false,
        steepness: Float = -1f,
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

        // Precompute true 3D arc length along the spline so dashed lines stay uniform on curves & seamless at chunk borders
        val frames = Array(rows) { iz ->
            evalRoadSplineFrame(zStart + iz * stepZ, varyingRoad, steepness)
        }
        val arcLens = FloatArray(rows)
        for (iz in 1 until rows) {
            val prev = frames[iz - 1]
            val curr = frames[iz]
            arcLens[iz] = arcLens[iz - 1] + hypot(curr.x - prev.x, hypot(curr.y - prev.y, curr.z - prev.z))
        }
        val totalArc = arcLens[rows - 1].coerceAtLeast(1f)
        val dashCycles = kotlin.math.round(totalArc / 12.0f).coerceAtLeast(1f)

        for (iz in 0 until rows) {
            val z = zStart + iz * stepZ
            val f = frames[iz]
            val bridge = evalBridgeFactor(z, varyingRoad, steepness)
            val xzLen = hypot(f.tx, f.tz)
            val rx = f.tz / xzLen
            val rz = -f.tx / xzLen
            val dashCoord = (arcLens[iz] / totalArc) * dashCycles

            for (ix in 0 until cols) {
                val u = offsets[ix]
                // Pull outer gravel apron tight to the concrete bridge deck on bridge spans
                val effU = if (ix == 0 || ix == 4) u * (1f - bridge * 0.24f) else u
                val crownY = if (ix == 0 || ix == 4) crowns[ix] * (1f - bridge) else crowns[ix]
                val vi = iz * cols + ix
                positions[vi * 3] = f.x + rx * (effU * halfWidth)
                positions[vi * 3 + 1] = f.y + crownY
                positions[vi * 3 + 2] = z + rz * (effU * halfWidth)

                normals[vi * 3] = 0f
                normals[vi * 3 + 1] = 1f
                normals[vi * 3 + 2] = 0f

                uvs[vi * 2] = u
                uvs[vi * 2 + 1] = dashCoord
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
        postSpacing: Float = 3f,
        varyingRoad: Boolean = false,
        steepness: Float = -1f,
        skipZRange: Pair<Float, Float>? = null,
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
            if (skipZRange != null && z1 >= skipZRange.first && z0 <= skipZRange.second) continue
            val f0 = evalRoadSplineFrame(z0, varyingRoad, steepness)
            val f1 = evalRoadSplineFrame(z1, varyingRoad, steepness)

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
            if (skipZRange != null && z >= skipZRange.first && z <= skipZRange.second) continue
            val f = evalRoadSplineFrame(z, varyingRoad, steepness)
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

    /**
     * Build Sea-Cliff-Bridge-style concrete box-girder deck + tall viaduct piers where evalBridgeFactor(z) > 0.15.
     * Returns null if this chunk contains no bridge span.
     */
    fun buildBridgeChunkData(
        zStart: Float,
        chunkLength: Float = 120f,
        segZ: Int = 40,
        deckHalfW: Float = 5.4f,
        pierSpacing: Float = 24f,
        varyingRoad: Boolean = false,
        steepness: Float = -1f,
    ): GuardrailChunkData? {
        val posList = ArrayList<Float>()
        val normList = ArrayList<Float>()
        val idxList = ArrayList<Int>()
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
        val deckDepth = 1.65f
        val parapetH = 0.72f

        // Strict canyon-span guardrail: only spawn viaduct girders & piers over genuine deep depressions
        // (terrainHeight < roadHeight - 14.0m across >= 35m span) so piers never clip down through solid headlands.
        fun isDeepCanyonAt(z: Float): Boolean {
            if (evalBridgeFactor(z, varyingRoad, steepness) < 0.20f) return false
            val f = evalRoadSpline(z, varyingRoad, steepness)
            val groundY = CoastalTerrain.sampleTerrainHeight(f.x, z, steepness, true, varyingRoad)
            if (f.y - groundY < 14.0f) return false
            val fPrev = evalRoadSpline(z - 17.5f, varyingRoad, steepness)
            val fNext = evalRoadSpline(z + 17.5f, varyingRoad, steepness)
            return (fPrev.y - CoastalTerrain.sampleTerrainHeight(fPrev.x, z - 17.5f, steepness, true, varyingRoad) > 9.0f) &&
                   (fNext.y - CoastalTerrain.sampleTerrainHeight(fNext.x, z + 17.5f, steepness, true, varyingRoad) > 9.0f)
        }
        fun isBridgeDeckAt(z: Float): Boolean {
            if (evalBridgeFactor(z, varyingRoad, steepness) < 0.16f) return false
            val f = evalRoadSpline(z, varyingRoad, steepness)
            return (f.y - CoastalTerrain.sampleTerrainHeight(f.x, z, steepness, true, varyingRoad)) > 4.5f
        }

        for (iz in 0 until segZ) {
            val z0 = zStart + iz * stepZ
            val z1 = z0 + stepZ
            if (!isBridgeDeckAt(z0) && !isBridgeDeckAt(z1)) continue

            val f0 = evalRoadSplineFrame(z0, varyingRoad, steepness)
            val f1 = evalRoadSplineFrame(z1, varyingRoad, steepness)
            val l0 = hypot(f0.tx, f0.tz)
            val rx0 = f0.tz / l0
            val rz0 = -f0.tx / l0
            val l1 = hypot(f1.tx, f1.tz)
            val rx1 = f1.tz / l1
            val rz1 = -f1.tx / l1

            // Ocean-side concrete girder + parapet wall (+deckHalfW)
            val ox0 = f0.x + rx0 * deckHalfW
            val oz0 = z0 + rz0 * deckHalfW
            val ox1 = f1.x + rx1 * deckHalfW
            val oz1 = z1 + rz1 * deckHalfW
            pushQuad(
                ox0, f0.y + parapetH, oz0,
                ox0, f0.y - deckDepth, oz0,
                ox1, f1.y + parapetH, oz1,
                ox1, f1.y - deckDepth, oz1,
                rx0, 0f, rz0,
            )

            // Inland-side concrete girder + parapet wall (-deckHalfW)
            val ix0 = f0.x - rx0 * deckHalfW
            val iz0 = z0 - rz0 * deckHalfW
            val ix1 = f1.x - rx1 * deckHalfW
            val iz1 = z1 - rz1 * deckHalfW
            pushQuad(
                ix0, f0.y - deckDepth, iz0,
                ix0, f0.y + parapetH, iz0,
                ix1, f1.y - deckDepth, iz1,
                ix1, f1.y + parapetH, iz1,
                -rx0, 0f, -rz0,
            )

            // Underside soffit of box girder
            pushQuad(
                ox0, f0.y - deckDepth, oz0,
                ix0, f0.y - deckDepth, iz0,
                ox1, f1.y - deckDepth, oz1,
                ix1, f1.y - deckDepth, iz1,
                0f, -1f, 0f,
            )
        }

        // Smooth tapered 8-sided concrete column shaft + flared base footing
        fun pushTaperedColumn(cx: Float, cz: Float, yBot: Float, yTop: Float, rBot: Float, rTop: Float, sides: Int = 8) {
            val midY = kotlin.math.min(yTop - 1.5f, 2.2f)
            val ringYs = floatArrayOf(yBot, midY, yTop)
            val ringRs = floatArrayOf(rBot * 1.28f, rBot, rTop)
            val ringStarts = IntArray(3)
            for (r in 0 until 3) {
                ringStarts[r] = vertCursor
                val y = ringYs[r]
                val rad = ringRs[r]
                for (i in 0 until sides) {
                    val a = (i.toFloat() / sides) * (2f * kotlin.math.PI.toFloat())
                    val ca = cos(a)
                    val sa = sin(a)
                    posList.add(cx + ca * rad); posList.add(y); posList.add(cz + sa * rad)
                    normList.add(ca); normList.add(0.08f); normList.add(sa)
                    vertCursor++
                }
            }
            for (r in 0 until 2) {
                val s0 = ringStarts[r]
                val s1 = ringStarts[r + 1]
                for (i in 0 until sides) {
                    val next = (i + 1) % sides
                    idxList.add(s0 + i); idxList.add(s0 + next); idxList.add(s1 + i)
                    idxList.add(s1 + i); idxList.add(s0 + next); idxList.add(s1 + next)
                }
            }
        }

        // Spline-aligned twin tapered 8-sided concrete viaduct columns + flared hammerhead cap beam
        val firstPier = (kotlin.math.ceil(zStart / pierSpacing) * pierSpacing)
        var pz = firstPier
        while (pz < zStart + chunkLength) {
            if (isDeepCanyonAt(pz)) {
                val f = evalRoadSplineFrame(pz, varyingRoad, steepness)
                val l = hypot(f.tx, f.tz)
                val rx = f.tz / l
                val rz = -f.tx / l
                val tx = f.tx / l
                val tz = f.tz / l

                val yDeckBot = f.y - deckDepth
                val capH = 1.65f
                val yCapBot = yDeckBot - capH
                val groundY = CoastalTerrain.sampleTerrainHeight(f.x, pz, steepness, true, varyingRoad)
                val yBot = kotlin.math.min(groundY - 4.0f, -4.0f)

                val colOff = 2.65f
                pushTaperedColumn(f.x - rx * colOff, pz - rz * colOff, yBot, yCapBot + 0.15f, 1.05f, 0.78f, 8)
                pushTaperedColumn(f.x + rx * colOff, pz + rz * colOff, yBot, yCapBot + 0.15f, 1.05f, 0.78f, 8)

                val capHalfWTop = deckHalfW * 0.90f
                val capHalfWBot = colOff + 0.85f
                val capHalfT = 0.85f
                fun px(lat: Float, fwd: Float) = f.x + rx * lat + tx * fwd
                fun pzz(lat: Float, fwd: Float) = pz + rz * lat + tz * fwd

                pushQuad(
                    px(-capHalfWBot, -capHalfT), yCapBot, pzz(-capHalfWBot, -capHalfT),
                    px(-capHalfWTop, -capHalfT), yDeckBot + 0.08f, pzz(-capHalfWTop, -capHalfT),
                    px(capHalfWBot, -capHalfT), yCapBot, pzz(capHalfWBot, -capHalfT),
                    px(capHalfWTop, -capHalfT), yDeckBot + 0.08f, pzz(capHalfWTop, -capHalfT),
                    -tx, -0.15f, -tz,
                )
                pushQuad(
                    px(capHalfWBot, capHalfT), yCapBot, pzz(capHalfWBot, capHalfT),
                    px(capHalfWTop, capHalfT), yDeckBot + 0.08f, pzz(capHalfWTop, capHalfT),
                    px(-capHalfWBot, capHalfT), yCapBot, pzz(-capHalfWBot, capHalfT),
                    px(-capHalfWTop, capHalfT), yDeckBot + 0.08f, pzz(-capHalfWTop, capHalfT),
                    tx, -0.15f, tz,
                )
                pushQuad(
                    px(-capHalfWBot, capHalfT), yCapBot, pzz(-capHalfWBot, capHalfT),
                    px(-capHalfWTop, capHalfT), yDeckBot + 0.08f, pzz(-capHalfWTop, capHalfT),
                    px(-capHalfWBot, -capHalfT), yCapBot, pzz(-capHalfWBot, -capHalfT),
                    px(-capHalfWTop, -capHalfT), yDeckBot + 0.08f, pzz(-capHalfWTop, -capHalfT),
                    -rx, -0.35f, -rz,
                )
                pushQuad(
                    px(capHalfWBot, -capHalfT), yCapBot, pzz(capHalfWBot, -capHalfT),
                    px(capHalfWTop, -capHalfT), yDeckBot + 0.08f, pzz(capHalfWTop, -capHalfT),
                    px(capHalfWBot, capHalfT), yCapBot, pzz(capHalfWBot, capHalfT),
                    px(capHalfWTop, capHalfT), yDeckBot + 0.08f, pzz(capHalfWTop, capHalfT),
                    rx, -0.35f, rz,
                )
                pushQuad(
                    px(capHalfWBot, -capHalfT), yCapBot, pzz(capHalfWBot, -capHalfT),
                    px(-capHalfWBot, -capHalfT), yCapBot, pzz(-capHalfWBot, -capHalfT),
                    px(capHalfWBot, capHalfT), yCapBot, pzz(capHalfWBot, capHalfT),
                    px(-capHalfWBot, capHalfT), yCapBot, pzz(-capHalfWBot, capHalfT),
                    0f, -1f, 0f,
                )

                // Bixby-style twin parabolic concrete arch ribs spanning to the next deep-canyon pier
                val nextPz = pz + pierSpacing
                if (isDeepCanyonAt(nextPz)) {
                    val archSegs = 6
                    val archDrop = 9.5f
                    val archThick = 0.95f
                    val ribHalfW = 0.55f
                    val ribOffsets = floatArrayOf(-3.1f, 3.1f)
                    for (latOff in ribOffsets) {
                        for (s in 0 until archSegs) {
                            val u0 = s.toFloat() / archSegs
                            val u1 = (s + 1).toFloat() / archSegs
                            val za = pz + u0 * pierSpacing
                            val zb = pz + u1 * pierSpacing
                            val fa = evalRoadSplineFrame(za, varyingRoad, steepness)
                            val fb = evalRoadSplineFrame(zb, varyingRoad, steepness)
                            val la = hypot(fa.tx, fa.tz)
                            val rxa = fa.tz / la; val rza = -fa.tx / la
                            val lb = hypot(fb.tx, fb.tz)
                            val rxb = fb.tz / lb; val rzb = -fb.tx / lb

                            val d0 = (u0 - 0.5f) * 2f
                            val d1 = (u1 - 0.5f) * 2f
                            val yaTop = (fa.y - deckDepth - 0.25f) - d0 * d0 * archDrop
                            val ybTop = (fb.y - deckDepth - 0.25f) - d1 * d1 * archDrop
                            val yaBot = yaTop - archThick
                            val ybBot = ybTop - archThick

                            val axOut = fa.x + rxa * (latOff + ribHalfW); val azOut = za + rza * (latOff + ribHalfW)
                            val axIn = fa.x + rxa * (latOff - ribHalfW); val azIn = za + rza * (latOff - ribHalfW)
                            val bxOut = fb.x + rxb * (latOff + ribHalfW); val bzOut = zb + rzb * (latOff + ribHalfW)
                            val bxIn = fb.x + rxb * (latOff - ribHalfW); val bzIn = zb + rzb * (latOff - ribHalfW)

                            pushQuad(axOut, yaTop, azOut, axOut, yaBot, azOut, bxOut, ybTop, bzOut, bxOut, ybBot, bzOut, rxa, 0f, rza)
                            pushQuad(axIn, yaBot, azIn, axIn, yaTop, azIn, bxIn, ybBot, bzIn, bxIn, ybTop, bzIn, -rxa, 0f, -rza)
                            pushQuad(axOut, yaBot, azOut, axIn, yaBot, azIn, bxOut, ybBot, bzOut, bxIn, ybBot, bzIn, 0f, -1f, 0f)
                        }
                    }
                }
            }
            pz += pierSpacing
        }

        if (idxList.isEmpty()) return null
        return GuardrailChunkData(
            posList.toFloatArray(),
            normList.toFloatArray(),
            idxList.toIntArray(),
        )
    }
}
