package com.joko.coastalhighway.gl

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import com.joko.coastalhighway.CoastalSettings
import com.joko.coastalhighway.math.AtmosphereModel
import com.joko.coastalhighway.math.AtmospherePreset
import com.joko.coastalhighway.math.CoastalTerrain
import com.joko.coastalhighway.math.GuardrailChunkData
import com.joko.coastalhighway.math.RoadChunkData
import com.joko.coastalhighway.math.RoadSpline
import com.joko.coastalhighway.math.TerrainChunkData
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

class CoastalRenderer(
    private val onStatsUpdate: (fps: Int, worldZ: Int, chunks: Int, hour: Float, height: Float) -> Unit,
) : GLSurfaceView.Renderer {

    @Volatile var timeMode: Int = CoastalSettings.TIME_MODE_DEVICE
    @Volatile var timeOfDayHours: Float = 12f
    @Volatile var weatherMode: Int = CoastalSettings.WEATHER_AUTO
    @Volatile var isFoggy: Boolean = false
    @Volatile var speed: Float = 5f
    @Volatile var heightOffset: Float = 90f
    @Volatile var autoHeight: Boolean = false
    @Volatile var steepness: Float = -1f
        set(value) {
            if (field != value) {
                field = value
                needsRebuild = true
            }
        }
    @Volatile var includeRoad: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                needsRebuild = true
            }
        }
    @Volatile var isPaused: Boolean = false
    @Volatile var parallaxInput: Float = 0f
    @Volatile var targetFps: Int = 60 // 0 = uncapped, 30 or 60 = paced
    @Volatile var externalPacing: Boolean = false // true when Choreographer drives RENDERMODE_WHEN_DIRTY

    @Volatile private var needsRebuild = false

    fun resetFrameTimer() {
        lastFrameNanos = 0L
    }

    private var worldZ = 0f
    private var originZ = 0f
    private var simTime = 0f
    private var parallaxSmooth = 0f
    private var lastFrameNanos = 0L

    private var fpsAcc = 0f
    private var fpsFrames = 0

    private val chunkLength = 120f
    private val chunksAhead = 12
    private val chunksBehind = 1
    private val rebaseThreshold = 600f

    private class ProgramUniforms(val prog: Int) {
        val uModel = GLES30.glGetUniformLocation(prog, "uModel")
        val uViewProj = GLES30.glGetUniformLocation(prog, "uViewProj")
        val uWorldOffset = GLES30.glGetUniformLocation(prog, "uWorldOffset")
        val uCamLocalPos = GLES30.glGetUniformLocation(prog, "uCamLocalPos")
        val uTime = GLES30.glGetUniformLocation(prog, "uTime")
        val uMoonDir = GLES30.glGetUniformLocation(prog, "uMoonDir")
        val uNightAmount = GLES30.glGetUniformLocation(prog, "uNightAmount")
        val uCloudCover = GLES30.glGetUniformLocation(prog, "uCloudCover")
        val uStormAmount = GLES30.glGetUniformLocation(prog, "uStormAmount")
        val uCameraWorldPos = GLES30.glGetUniformLocation(prog, "uCameraWorldPos")
        val uSunDir = GLES30.glGetUniformLocation(prog, "uSunDir")
        val uSunColor = GLES30.glGetUniformLocation(prog, "uSunColor")
        val uAmbientColor = GLES30.glGetUniformLocation(prog, "uAmbientColor")
        val uSkyTop = GLES30.glGetUniformLocation(prog, "uSkyTop")
        val uSkyHorizon = GLES30.glGetUniformLocation(prog, "uSkyHorizon")
        val uFogColor = GLES30.glGetUniformLocation(prog, "uFogColor")
        val uFogDensity = GLES30.glGetUniformLocation(prog, "uFogDensity")
        val uWaterShallow = GLES30.glGetUniformLocation(prog, "uWaterShallow")
        val uWaterDeep = GLES30.glGetUniformLocation(prog, "uWaterDeep")
        val uIncludeRoad = GLES30.glGetUniformLocation(prog, "uIncludeRoad")
    }

    private lateinit var terrainU: ProgramUniforms
    private lateinit var oceanU: ProgramUniforms
    private lateinit var skyU: ProgramUniforms
    private lateinit var roadU: ProgramUniforms
    private lateinit var guardrailU: ProgramUniforms
    private lateinit var foliageU: ProgramUniforms
    private lateinit var canopyU: ProgramUniforms
    private lateinit var seaStackU: ProgramUniforms

    private var skyVao = 0
    private var skyIdxCount = 0
    private var oceanVao = 0

    private val scrubMesh = VegetationBuilder.createScrubClusterMesh()
    private val groveMesh = VegetationBuilder.createTreeGroveMesh()
    private val seaStackMesh = VegetationBuilder.createSeaStackMesh()

    private class CpuChunkPayload(
        val genId: Int,
        val terrain: TerrainChunkData,
        val road: RoadChunkData?,
        val guardrail: GuardrailChunkData?,
        val canopy: CanopyShellData?,
        val scrub: InstanceBatch,
        val grove: InstanceBatch,
        val seaStack: InstanceBatch,
    )

    private class GpuChunk(
        val terrainVao: Int,
        val terrainIdxCount: Int,
        val roadVao: Int,
        val roadIdxCount: Int,
        val guardrailVao: Int,
        val guardrailIdxCount: Int,
        val canopyVao: Int,
        val canopyIdxCount: Int,
        val scrubVao: Int,
        val scrubCount: Int,
        val groveVao: Int,
        val groveCount: Int,
        val seaStackVao: Int,
        val seaStackCount: Int,
        val vbos: IntArray,
    )

    private val activeChunks = HashMap<Int, GpuChunk>()
    private val readyChunks = ConcurrentHashMap<Int, CpuChunkPayload>()
    private val pendingChunks = HashSet<Int>()
    private val chunkExecutor = Executors.newSingleThreadExecutor()
    private val generationId = AtomicInteger(0)

    private val projMat = FloatArray(16)
    private val viewMat = FloatArray(16)
    private val viewProjMat = FloatArray(16)
    private val modelMat = FloatArray(16)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)

        terrainU = ProgramUniforms(createProgram(Shaders.TERRAIN_VERT, Shaders.TERRAIN_FRAG))
        oceanU = ProgramUniforms(createProgram(Shaders.OCEAN_VERT, Shaders.OCEAN_FRAG))
        skyU = ProgramUniforms(createProgram(Shaders.SKY_VERT, Shaders.SKY_FRAG))
        roadU = ProgramUniforms(createProgram(Shaders.ROAD_VERT, Shaders.ROAD_FRAG))
        guardrailU = ProgramUniforms(createProgram(Shaders.GUARDRAIL_VERT, Shaders.GUARDRAIL_FRAG))
        foliageU = ProgramUniforms(createProgram(Shaders.FOLIAGE_VERT, Shaders.FOLIAGE_FRAG))
        canopyU = ProgramUniforms(createProgram(Shaders.CANOPY_VERT, Shaders.FOLIAGE_FRAG))
        seaStackU = ProgramUniforms(createProgram(Shaders.FOLIAGE_VERT, Shaders.SEA_STACK_FRAG))

        initSkyDome()
        initOceanPlane()
        activeChunks.clear()
        readyChunks.clear()
        pendingChunks.clear()
        generationId.incrementAndGet()
        lastFrameNanos = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        val aspect = width.toFloat() / height.coerceAtLeast(1).toFloat()
        val fovy = if (aspect < 1f) 66f else 58f
        Matrix.perspectiveM(projMat, 0, fovy, aspect, 2.0f, 2200f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0.016f else min((now - lastFrameNanos) / 1_000_000_000f, 0.1f)
        lastFrameNanos = now

        if (needsRebuild) {
            needsRebuild = false
            clearAllChunks()
        }

        if (!isPaused) {
            simTime += dt
            worldZ += speed * dt
            if (timeMode == CoastalSettings.TIME_MODE_CYCLE) {
                timeOfDayHours = (timeOfDayHours + dt * 0.20f) % 24f
            }
            if (autoHeight) {
                heightOffset = 72f + 22f * sin(simTime * 0.06f)
            }
        }
        if (timeMode == CoastalSettings.TIME_MODE_DEVICE) {
            val nowMs = System.currentTimeMillis()
            val localMs = nowMs + TimeZone.getDefault().getOffset(nowMs)
            val msInDay = ((localMs % 86_400_000L) + 86_400_000L) % 86_400_000L
            timeOfDayHours = msInDay / 3_600_000f
        }
        parallaxSmooth += (parallaxInput - parallaxSmooth) * min(1f, dt * 5f)

        val (cloudCover, stormAmount) = when (weatherMode) {
            CoastalSettings.WEATHER_CLEAR -> Pair(0.16f, 0f)
            CoastalSettings.WEATHER_PARTLY_CLOUDY -> Pair(0.48f, 0f)
            CoastalSettings.WEATHER_OVERCAST -> Pair(0.84f, 0.10f)
            CoastalSettings.WEATHER_STORMY -> Pair(0.95f, 1.0f)
            else -> {
                // Auto (Varying): starts Partly Cloudy and drifts Clear <-> Overcast <-> Stormy
                val phase = 0.5f - 0.5f * kotlin.math.cos(simTime * 0.045f + 1.35f)
                val cover = 0.16f + phase * 0.78f
                val storm = ((phase - 0.72f) / 0.28f).coerceIn(0f, 1f)
                Pair(cover, storm)
            }
        }
        val p = AtmosphereModel.evaluate(timeOfDayHours, isFoggy, cloudCover, stormAmount)

        updateChunksAsync()

        val frame = RoadSpline.evalCoastSplineFrame(worldZ)
        val farTrendX =
            (RoadSpline.evalCoastSpline(worldZ + 180f).x +
                RoadSpline.evalCoastSpline(worldZ + 300f).x +
                RoadSpline.evalCoastSpline(worldZ + 440f).x) / 3f

        val camWorldX = frame.x + 8f + parallaxSmooth * 20f
        val camWorldY = frame.y + heightOffset
        val camWorldZ = worldZ

        val lookDist = 380f
        val targetWorldX = farTrendX + 12f + parallaxSmooth * 8f
        val targetWorldY = camWorldY - 40f
        val targetWorldZ = camWorldZ + lookDist

        val camLocalZ = camWorldZ - originZ
        Matrix.setLookAtM(
            viewMat, 0,
            camWorldX, camWorldY, camLocalZ,
            targetWorldX, targetWorldY, targetWorldZ - originZ,
            0f, 1f, 0f,
        )
        Matrix.multiplyMM(viewProjMat, 0, projMat, 0, viewMat, 0)

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        // 1. Sky Dome
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(skyU.prog)
        GLES30.glUniformMatrix4fv(skyU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(skyU.uCamLocalPos, camWorldX, camWorldY, camLocalZ)
        GLES30.glUniform1f(skyU.uTime, simTime)
        GLES30.glUniform3fv(skyU.uMoonDir, 1, p.moonDir, 0)
        GLES30.glUniform1f(skyU.uNightAmount, p.nightAmount)
        GLES30.glUniform1f(skyU.uCloudCover, p.cloudCover)
        GLES30.glUniform1f(skyU.uStormAmount, p.stormAmount)
        setAtmosphereUniforms(skyU, p, camWorldX, camWorldY, camWorldZ, useSolarDir = true)
        GLES30.glBindVertexArray(skyVao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, skyIdxCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_CULL_FACE)

        // 2. Ocean Plane
        GLES30.glUseProgram(oceanU.prog)
        Matrix.setIdentityM(modelMat, 0)
        Matrix.translateM(modelMat, 0, camWorldX + 400f, 0f, camLocalZ + 400f)
        GLES30.glUniformMatrix4fv(oceanU.uModel, 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(oceanU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(oceanU.uWorldOffset, 0f, 0f, originZ)
        GLES30.glUniform1f(oceanU.uTime, simTime)
        setAtmosphereUniforms(oceanU, p, camWorldX, camWorldY, camWorldZ)
        GLES30.glBindVertexArray(oceanVao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, 6, GLES30.GL_UNSIGNED_INT, 0)

        // Chunk model matrix
        Matrix.setIdentityM(modelMat, 0)
        Matrix.translateM(modelMat, 0, 0f, 0f, -originZ)

        // 3. Terrain Chunks
        GLES30.glUseProgram(terrainU.prog)
        GLES30.glUniformMatrix4fv(terrainU.uModel, 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(terrainU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(terrainU.uWorldOffset, 0f, 0f, originZ)
        GLES30.glUniform1f(terrainU.uIncludeRoad, if (includeRoad) 1f else 0f)
        setAtmosphereUniforms(terrainU, p, camWorldX, camWorldY, camWorldZ)
        for (chunk in activeChunks.values) {
            GLES30.glBindVertexArray(chunk.terrainVao)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.terrainIdxCount, GLES30.GL_UNSIGNED_INT, 0)
        }

        // 4. Road & Guardrail Chunks
        if (includeRoad) {
            GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glPolygonOffset(-2f, -2f)
            GLES30.glUseProgram(roadU.prog)
            GLES30.glUniformMatrix4fv(roadU.uModel, 1, false, modelMat, 0)
            GLES30.glUniformMatrix4fv(roadU.uViewProj, 1, false, viewProjMat, 0)
            GLES30.glUniform3f(roadU.uWorldOffset, 0f, 0f, originZ)
            setAtmosphereUniforms(roadU, p, camWorldX, camWorldY, camWorldZ)
            for (chunk in activeChunks.values) {
                if (chunk.roadVao != 0) {
                    GLES30.glBindVertexArray(chunk.roadVao)
                    GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.roadIdxCount, GLES30.GL_UNSIGNED_INT, 0)
                }
            }
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)

            GLES30.glUseProgram(guardrailU.prog)
            GLES30.glUniformMatrix4fv(guardrailU.uModel, 1, false, modelMat, 0)
            GLES30.glUniformMatrix4fv(guardrailU.uViewProj, 1, false, viewProjMat, 0)
            GLES30.glUniform3f(guardrailU.uWorldOffset, 0f, 0f, originZ)
            setAtmosphereUniforms(guardrailU, p, camWorldX, camWorldY, camWorldZ)
            for (chunk in activeChunks.values) {
                if (chunk.guardrailVao != 0) {
                    GLES30.glBindVertexArray(chunk.guardrailVao)
                    GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.guardrailIdxCount, GLES30.GL_UNSIGNED_INT, 0)
                }
            }
        }

        // 5a. Continuous Forest Canopy Shells (<= 1080m ahead)
        val currentIdx = floor(worldZ / chunkLength).toInt()
        GLES30.glUseProgram(canopyU.prog)
        GLES30.glUniformMatrix4fv(canopyU.uModel, 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(canopyU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(canopyU.uWorldOffset, 0f, 0f, originZ)
        setAtmosphereUniforms(canopyU, p, camWorldX, camWorldY, camWorldZ)
        for ((idx, chunk) in activeChunks) {
            if (idx > currentIdx + 9 || chunk.canopyVao == 0) continue
            GLES30.glBindVertexArray(chunk.canopyVao)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.canopyIdxCount, GLES30.GL_UNSIGNED_INT, 0)
        }

        // 5b. Instanced Scrub & Edge Tree Groves (draw near/midground chunks <= 840m ahead)
        GLES30.glUseProgram(foliageU.prog)
        GLES30.glUniformMatrix4fv(foliageU.uModel, 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(foliageU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(foliageU.uWorldOffset, 0f, 0f, originZ)
        setAtmosphereUniforms(foliageU, p, camWorldX, camWorldY, camWorldZ)
        for ((idx, chunk) in activeChunks) {
            if (idx > currentIdx + 7) continue
            if (chunk.scrubCount > 0) {
                GLES30.glBindVertexArray(chunk.scrubVao)
                GLES30.glDrawElementsInstanced(
                    GLES30.GL_TRIANGLES,
                    scrubMesh.indices.size,
                    GLES30.GL_UNSIGNED_INT,
                    0,
                    chunk.scrubCount,
                )
            }
            if (chunk.groveCount > 0) {
                GLES30.glBindVertexArray(chunk.groveVao)
                GLES30.glDrawElementsInstanced(
                    GLES30.GL_TRIANGLES,
                    groveMesh.indices.size,
                    GLES30.GL_UNSIGNED_INT,
                    0,
                    chunk.groveCount,
                )
            }
        }

        // 6. Instanced Coastal Sea Stacks
        GLES30.glUseProgram(seaStackU.prog)
        GLES30.glUniformMatrix4fv(seaStackU.uModel, 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(seaStackU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(seaStackU.uWorldOffset, 0f, 0f, originZ)
        GLES30.glUniform1f(seaStackU.uTime, simTime)
        setAtmosphereUniforms(seaStackU, p, camWorldX, camWorldY, camWorldZ)
        for ((idx, chunk) in activeChunks) {
            if (idx > currentIdx + 8) continue
            if (chunk.seaStackCount > 0) {
                GLES30.glBindVertexArray(chunk.seaStackVao)
                GLES30.glDrawElementsInstanced(
                    GLES30.GL_TRIANGLES,
                    seaStackMesh.indices.size,
                    GLES30.GL_UNSIGNED_INT,
                    0,
                    chunk.seaStackCount,
                )
            }
        }

        GLES30.glBindVertexArray(0)

        fpsAcc += dt
        fpsFrames++
        if (fpsAcc >= 0.5f) {
            val fps = (fpsFrames / fpsAcc).toInt()
            fpsAcc = 0f
            fpsFrames = 0
            onStatsUpdate(fps, camWorldZ.toInt(), activeChunks.size, timeOfDayHours, heightOffset)
        }

        if (!externalPacing) {
            val cap = targetFps
            if (cap > 0) {
                val targetNanos = 1_000_000_000L / cap
                val elapsed = System.nanoTime() - now
                val sleepMs = (targetNanos - elapsed) / 1_000_000L
                if (sleepMs > 1L) {
                    try {
                        Thread.sleep(sleepMs)
                    } catch (_: InterruptedException) {
                    }
                }
            }
        }
    }

    private fun setAtmosphereUniforms(
        u: ProgramUniforms,
        p: AtmospherePreset,
        cx: Float,
        cy: Float,
        cz: Float,
        useSolarDir: Boolean = false,
    ) {
        val dir = if (useSolarDir) p.sunDir else p.lightDir
        GLES30.glUniform3f(u.uCameraWorldPos, cx, cy, cz)
        GLES30.glUniform3fv(u.uSunDir, 1, dir, 0)
        GLES30.glUniform3fv(u.uSunColor, 1, p.sunColor, 0)
        GLES30.glUniform3fv(u.uAmbientColor, 1, p.ambientColor, 0)
        GLES30.glUniform3fv(u.uSkyTop, 1, p.skyTop, 0)
        GLES30.glUniform3fv(u.uSkyHorizon, 1, p.skyHorizon, 0)
        GLES30.glUniform3fv(u.uFogColor, 1, p.fogColor, 0)
        GLES30.glUniform1f(u.uFogDensity, p.fogDensity)
        GLES30.glUniform3fv(u.uWaterShallow, 1, p.waterShallow, 0)
        GLES30.glUniform3fv(u.uWaterDeep, 1, p.waterDeep, 0)
    }

    private fun updateChunksAsync() {
        if (worldZ - originZ > rebaseThreshold) {
            originZ += rebaseThreshold
        }

        val currentIdx = floor(worldZ / chunkLength).toInt()
        val minIdx = currentIdx - chunksBehind
        val maxIdx = currentIdx + chunksAhead

        // Recycle old chunks behind camera
        val it = activeChunks.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.key < minIdx || entry.key > maxIdx) {
                deleteChunk(entry.value)
                it.remove()
            }
        }

        val gen = generationId.get()

        // Upload at most 1 ready chunk per frame on initial load? Allow up to 4 on startup (when activeChunks < 6) so screen fills fast,
        // and 1 per frame during steady flight so there is zero render hitch!
        val maxUploads = if (activeChunks.size < 6) 4 else 1
        var uploads = 0
        for (idx in minIdx..maxIdx) {
            if (uploads >= maxUploads) break
            if (!activeChunks.containsKey(idx)) {
                val payload = readyChunks.remove(idx)
                if (payload != null) {
                    pendingChunks.remove(idx)
                    if (payload.genId == gen) {
                        activeChunks[idx] = uploadCpuChunk(payload)
                        uploads++
                    }
                }
            }
        }

        // Queue missing chunks onto single-thread background executor
        val steepSnap = steepness
        val roadSnap = includeRoad
        for (idx in minIdx..maxIdx) {
            if (!activeChunks.containsKey(idx) && !readyChunks.containsKey(idx) && !pendingChunks.contains(idx)) {
                pendingChunks.add(idx)
                val zStart = idx * chunkLength
                chunkExecutor.execute {
                    if (generationId.get() != gen) return@execute
                    val tData = CoastalTerrain.buildTerrainChunkData(
                        zStart = zStart,
                        chunkLength = chunkLength,
                        steepness = steepSnap,
                        includeRoad = roadSnap,
                    )
                    val rData = if (roadSnap) RoadSpline.buildRoadChunkData(zStart = zStart, chunkLength = chunkLength) else null
                    val gData = if (roadSnap) RoadSpline.buildGuardrailChunkData(zStart = zStart, chunkLength = chunkLength) else null
                    val canopyData = CanopyShellBuilder.buildCanopyChunkData(
                        zStart = zStart,
                        chunkLength = chunkLength,
                        steepness = steepSnap,
                        includeRoad = roadSnap,
                    )
                    val (scrub, grove, stack) = VegetationBuilder.buildChunkInstances(
                        zStart = zStart,
                        chunkLength = chunkLength,
                        steepness = steepSnap,
                        includeRoad = roadSnap,
                    )
                    if (generationId.get() == gen) {
                        readyChunks[idx] = CpuChunkPayload(gen, tData, rData, gData, canopyData, scrub, grove, stack)
                    }
                }
            }
        }
    }

    private fun clearAllChunks() {
        generationId.incrementAndGet()
        readyChunks.clear()
        pendingChunks.clear()
        for (chunk in activeChunks.values) {
            deleteChunk(chunk)
        }
        activeChunks.clear()
    }

    private fun deleteChunk(chunk: GpuChunk) {
        val vaos = IntArray(7)
        var n = 0
        if (chunk.terrainVao != 0) vaos[n++] = chunk.terrainVao
        if (chunk.roadVao != 0) vaos[n++] = chunk.roadVao
        if (chunk.guardrailVao != 0) vaos[n++] = chunk.guardrailVao
        if (chunk.canopyVao != 0) vaos[n++] = chunk.canopyVao
        if (chunk.scrubVao != 0) vaos[n++] = chunk.scrubVao
        if (chunk.groveVao != 0) vaos[n++] = chunk.groveVao
        if (chunk.seaStackVao != 0) vaos[n++] = chunk.seaStackVao
        if (n > 0) GLES30.glDeleteVertexArrays(n, vaos, 0)
        if (chunk.vbos.isNotEmpty()) GLES30.glDeleteBuffers(chunk.vbos.size, chunk.vbos, 0)
    }

    private fun uploadCpuChunk(p: CpuChunkPayload): GpuChunk {
        val vboList = ArrayList<Int>(20)

        val tVao = createVao()
        vboList.add(bindFloatVbo(0, 3, p.terrain.positions))
        vboList.add(bindFloatVbo(1, 3, p.terrain.normals))
        vboList.add(bindFloatVbo(2, 1, p.terrain.ao))
        vboList.add(bindIndexVbo(p.terrain.indices))

        var rVao = 0
        var rIdxCount = 0
        var gVao = 0
        var gIdxCount = 0
        if (p.road != null && p.guardrail != null) {
            rVao = createVao()
            vboList.add(bindFloatVbo(0, 3, p.road.positions))
            vboList.add(bindFloatVbo(1, 3, p.road.normals))
            vboList.add(bindFloatVbo(2, 2, p.road.uvs))
            vboList.add(bindIndexVbo(p.road.indices))
            rIdxCount = p.road.indices.size

            gVao = createVao()
            vboList.add(bindFloatVbo(0, 3, p.guardrail.positions))
            vboList.add(bindFloatVbo(1, 3, p.guardrail.normals))
            vboList.add(bindIndexVbo(p.guardrail.indices))
            gIdxCount = p.guardrail.indices.size
        }

        var cVao = 0
        var cIdxCount = 0
        if (p.canopy != null) {
            cVao = createVao()
            vboList.add(bindFloatVbo(0, 3, p.canopy.positions))
            vboList.add(bindFloatVbo(1, 3, p.canopy.normals))
            vboList.add(bindFloatVbo(2, 1, p.canopy.crownHeights))
            vboList.add(bindIndexVbo(p.canopy.indices))
            cIdxCount = p.canopy.indices.size
        }

        val sVao = if (p.scrub.count > 0) buildInstancedVao(scrubMesh, p.scrub, vboList) else 0
        val grVao = if (p.grove.count > 0) buildInstancedVao(groveMesh, p.grove, vboList) else 0
        val stVao = if (p.seaStack.count > 0) buildInstancedVao(seaStackMesh, p.seaStack, vboList) else 0

        GLES30.glBindVertexArray(0)
        return GpuChunk(
            terrainVao = tVao,
            terrainIdxCount = p.terrain.indices.size,
            roadVao = rVao,
            roadIdxCount = rIdxCount,
            guardrailVao = gVao,
            guardrailIdxCount = gIdxCount,
            canopyVao = cVao,
            canopyIdxCount = cIdxCount,
            scrubVao = sVao,
            scrubCount = p.scrub.count,
            groveVao = grVao,
            groveCount = p.grove.count,
            seaStackVao = stVao,
            seaStackCount = p.seaStack.count,
            vbos = vboList.toIntArray(),
        )
    }

    private fun buildInstancedVao(mesh: MeshData, batch: InstanceBatch, vboList: MutableList<Int>): Int {
        val vao = createVao()
        vboList.add(bindFloatVbo(0, 3, mesh.positions))
        vboList.add(bindFloatVbo(1, 3, mesh.normals))
        vboList.add(bindIndexVbo(mesh.indices))

        val matVbo = createBuffer()
        vboList.add(matVbo)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, matVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, batch.matrices.size * 4, toFloatBuffer(batch.matrices), GLES30.GL_STATIC_DRAW)
        for (col in 0 until 4) {
            val loc = 2 + col
            GLES30.glEnableVertexAttribArray(loc)
            GLES30.glVertexAttribPointer(loc, 4, GLES30.GL_FLOAT, false, 64, col * 16)
            GLES30.glVertexAttribDivisor(loc, 1)
        }

        val colVbo = createBuffer()
        vboList.add(colVbo)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, colVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, batch.colors.size * 4, toFloatBuffer(batch.colors), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(6)
        GLES30.glVertexAttribPointer(6, 3, GLES30.GL_FLOAT, false, 12, 0)
        GLES30.glVertexAttribDivisor(6, 1)

        return vao
    }

    private fun initSkyDome() {
        val sphere = VegetationBuilder.createUnitSphereMesh()
        skyVao = createVao()
        bindFloatVbo(0, 3, sphere.positions)
        bindIndexVbo(sphere.indices)
        skyIdxCount = sphere.indices.size
        GLES30.glBindVertexArray(0)
    }

    private fun initOceanPlane() {
        val verts = floatArrayOf(
            -1600f, 0f, -1200f,
             1600f, 0f, -1200f,
            -1600f, 0f,  1200f,
             1600f, 0f,  1200f,
        )
        val idx = intArrayOf(0, 2, 1, 1, 2, 3)
        oceanVao = createVao()
        bindFloatVbo(0, 3, verts)
        bindIndexVbo(idx)
        GLES30.glBindVertexArray(0)
    }

    private fun createVao(): Int {
        val arr = IntArray(1)
        GLES30.glGenVertexArrays(1, arr, 0)
        GLES30.glBindVertexArray(arr[0])
        return arr[0]
    }

    private fun createBuffer(): Int {
        val arr = IntArray(1)
        GLES30.glGenBuffers(1, arr, 0)
        return arr[0]
    }

    private fun bindFloatVbo(loc: Int, size: Int, data: FloatArray): Int {
        val vbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, toFloatBuffer(data), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(loc)
        GLES30.glVertexAttribPointer(loc, size, GLES30.GL_FLOAT, false, 0, 0)
        return vbo
    }

    private fun bindIndexVbo(data: IntArray): Int {
        val vbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, data.size * 4, toIntBuffer(data), GLES30.GL_STATIC_DRAW)
        return vbo
    }

    private fun toFloatBuffer(arr: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(arr)
            position(0)
        }

    private fun toIntBuffer(arr: IntArray): IntBuffer =
        ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().apply {
            put(arr)
            position(0)
        }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            Log.e("CoastalGL", "Shader compile error:\n$log")
            throw RuntimeException("Shader compile error: $log")
        }
        return shader
    }

    private fun createProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val status = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(prog)
            Log.e("CoastalGL", "Program link error:\n$log")
            throw RuntimeException("Program link error: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return prog
    }
}
