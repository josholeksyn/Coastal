package com.joko.coastalhighway.gl

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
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
    private val appContext: Context,
    private val onStatsUpdate: (fps: Int, worldZ: Int, chunks: Int, hour: Float, height: Float) -> Unit,
) : GLSurfaceView.Renderer {

    @Volatile var timeMode: Int = CoastalSettings.TIME_MODE_DEVICE
    @Volatile var timeOfDayHours: Float = 12f
    @Volatile var weatherMode: Int = CoastalSettings.WEATHER_AUTO
    @Volatile var speed: Float = 20f
    @Volatile var heightOffset: Float = 50f
    @Volatile var autoHeight: Boolean = true
    @Volatile var steepness: Float = -1f
        set(value) {
            if (field != value) {
                field = value
                needsRebuild = true
            }
        }
    @Volatile var roadMode: Int = CoastalSettings.ROAD_VARYING
        set(value) {
            if (field != value) {
                field = value
                needsRebuild = true
            }
        }
    @Volatile var sunOverWater: Int = CoastalSettings.SUN_BOTH
    @Volatile var renderScale: Float = 0.70f
    @Volatile var drawChunks: Int = CoastalSettings.DEFAULT_DRAW_CHUNKS
    @Volatile var driveMode: Boolean = false
        set(value) {
            if (field != value) {
                val hadRoad = includeRoad
                field = value
                if (hadRoad != includeRoad) needsRebuild = true
            }
        }
    @Volatile var safeRoads: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                com.joko.coastalhighway.math.RoadSpline.safeRoads = value
                needsRebuild = true
            }
        }
    @Volatile var includeHouses: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                needsRebuild = true
            }
        }
    private val includeRoad: Boolean get() = driveMode || roadMode != CoastalSettings.ROAD_OFF
    private val varyingRoad: Boolean get() = roadMode == CoastalSettings.ROAD_VARYING
    @Volatile var isPaused: Boolean = false
    @Volatile var parallaxInput: Float = 0f
    @Volatile var targetFps: Int = 45 // 0 = uncapped, 30, 45, or 60 = paced
    @Volatile var externalPacing: Boolean = false // true when Choreographer drives RENDERMODE_WHEN_DIRTY

    @Volatile private var needsRebuild = false

    fun resetFrameTimer() {
        lastFrameNanos = 0L
    }

    private var cachedSunDay = -1
    private var cachedSunHasReal = false
    private var cachedSunTimes = com.joko.coastalhighway.math.SolarCalculator.SunTimes(6f, 18f)

    private fun refreshSunTimesIfNeeded(nowMs: Long) {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
        val day = cal.get(java.util.Calendar.DAY_OF_YEAR)
        val hasPerm = com.joko.coastalhighway.location.LocationHelper.hasCoarseLocationPermission(appContext)
        if (day != cachedSunDay || hasPerm != cachedSunHasReal) {
            val coords = com.joko.coastalhighway.location.LocationHelper.getBestCoords(appContext)
            cachedSunTimes = com.joko.coastalhighway.math.SolarCalculator.calculate(
                coords.latitude,
                coords.longitude,
                calendar = cal,
            )
            cachedSunDay = day
            cachedSunHasReal = hasPerm
        }
    }

    private var worldZ = kotlin.random.Random.nextInt(0, 200) * 120f
    private var originZ = floor(worldZ / 600f) * 600f
    private var simTime = kotlin.random.Random.nextFloat() * 180f
    private var weatherTime = 0f // Starts at 0 so Auto (Varying) always opens with clear skies
    private var parallaxSmooth = 0f
    private var sunPanSmooth = 0f
    private var snowIntensitySmooth = 0f
    private var effectiveDrawDistSmooth = 0f
    private var lastFrameNanos = 0L

    private var fpsAcc = 0f
    private var fpsFrames = 0

    private val chunkLength = 120f
    private val chunksBehind = 1
    private val rebaseThreshold = 600f

    private var surfaceW = 1
    private var surfaceH = 1
    private var fboId = 0
    private var fboColorTex = 0
    private var fboDepthRbo = 0
    private var fboW = 0
    private var fboH = 0
    private var shadowFbo = 0
    private var shadowDepthTex = 0
    private val shadowSize = 1024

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
        val uSunOrbVis = GLES30.glGetUniformLocation(prog, "uSunOrbVis")
        val uSkySunDir = GLES30.glGetUniformLocation(prog, "uSkySunDir")
        val uTimeOfDay = GLES30.glGetUniformLocation(prog, "uTimeOfDay")
        val uSunColor = GLES30.glGetUniformLocation(prog, "uSunColor")
        val uAmbientColor = GLES30.glGetUniformLocation(prog, "uAmbientColor")
        val uSkyTop = GLES30.glGetUniformLocation(prog, "uSkyTop")
        val uSkyHorizon = GLES30.glGetUniformLocation(prog, "uSkyHorizon")
        val uFogColor = GLES30.glGetUniformLocation(prog, "uFogColor")
        val uFogDensity = GLES30.glGetUniformLocation(prog, "uFogDensity")
        val uDrawDist = GLES30.glGetUniformLocation(prog, "uDrawDist")
        val uWaterShallow = GLES30.glGetUniformLocation(prog, "uWaterShallow")
        val uWaterDeep = GLES30.glGetUniformLocation(prog, "uWaterDeep")
        val uIncludeRoad = GLES30.glGetUniformLocation(prog, "uIncludeRoad")
        val uSteepness = GLES30.glGetUniformLocation(prog, "uSteepness")
        val uShadowMatrix = GLES30.glGetUniformLocation(prog, "uShadowMatrix")
        val uShadowStrength = GLES30.glGetUniformLocation(prog, "uShadowStrength")
        val uSnowMode = GLES30.glGetUniformLocation(prog, "uSnowMode")
        val uSnowIntensity = GLES30.glGetUniformLocation(prog, "uSnowIntensity")
        val uScreenH = GLES30.glGetUniformLocation(prog, "uScreenH")
        val uBeachStrips = GLES30.glGetUniformLocation(prog, "uBeachStrips[0]")
        val uBeachStripCount = GLES30.glGetUniformLocation(prog, "uBeachStripCount")
        val uHouseFootprints = GLES30.glGetUniformLocation(prog, "uHouseFootprints[0]")
        val uHouseFootprintCount = GLES30.glGetUniformLocation(prog, "uHouseFootprintCount")
    }

    private val beachStripBuf = FloatArray(16)
    private val houseFootprintBuf = FloatArray(64)
    private var cachedFpChunkIdx = Int.MIN_VALUE
    private var cachedFpGenId = -1
    private var cachedFpRoad = false
    private var cachedFpHouses = false
    private var cachedBeachStripCount = 0
    private var cachedHouseFootprintCount = 0
    private var cachedFpOriginZ = Float.NaN

    private lateinit var terrainU: ProgramUniforms
    private lateinit var oceanU: ProgramUniforms
    private lateinit var skyU: ProgramUniforms
    private lateinit var roadU: ProgramUniforms
    private lateinit var guardrailU: ProgramUniforms
    private lateinit var bridgeU: ProgramUniforms
    private lateinit var foliageU: ProgramUniforms
    private lateinit var canopyU: ProgramUniforms
    private lateinit var seaStackU: ProgramUniforms
    private lateinit var shadowU: ProgramUniforms
    private lateinit var shadowInstU: ProgramUniforms
    private lateinit var archU: ProgramUniforms
    private lateinit var drivewayU: ProgramUniforms
    private lateinit var snowU: ProgramUniforms
    private lateinit var rainU: ProgramUniforms

    private var skyVao = 0
    private var skyIdxCount = 0
    private var oceanVao = 0
    private var snowVao = 0
    private val snowParticleCount = 1400
    private var rainVao = 0
    private val rainParticleCount = 1200

    // Shared seamless 512x512 PBR textures bound to texture units 0..10
    private var texRock = 0
    private var texRockN = 0
    private var texGrass = 0
    private var texGrassN = 0
    private var texAsphalt = 0
    private var texAsphaltN = 0
    private var texFoam = 0
    private var texFoliage = 0
    private var texFoliageN = 0
    private var texBranchCard = 0
    private var texWaterN = 0
    private var texArchAtlas = 0
    private var texArchNormal = 0
    private var texArchRough = 0
    private var texFoliageAtlas = 0

    private class StaticMeshGpu(
        val posVbo: Int,
        val normVbo: Int,
        val uvVbo: Int,
        val aoVbo: Int,
        val idxVbo: Int,
    )

    private class ArchMeshGpu(
        val posVbo: Int,
        val normVbo: Int,
        val uvVbo: Int,
        val matVbo: Int,
        val idxVbo: Int,
    )

    private val scrubMesh = VegetationBuilder.createScrubClusterMesh()
    private val groveMesh = VegetationBuilder.createTreeGroveMesh()
    private val billboardLodMesh = VegetationBuilder.createBillboardLodMesh()
    private val seaStackMesh = VegetationBuilder.createSeaStackMesh()
    private val archMeshes = ArchitectureBuilder.createAllVariantMeshes()
    private var scrubGpu: StaticMeshGpu? = null
    private var groveGpu: StaticMeshGpu? = null
    private var billboardLodGpu: StaticMeshGpu? = null
    private var seaStackGpu: StaticMeshGpu? = null
    private var archGpus: Array<ArchMeshGpu>? = null

    private class CpuChunkPayload(
        val genId: Int,
        val terrain: TerrainChunkData,
        val road: RoadChunkData?,
        val guardrail: GuardrailChunkData?,
        val bridge: GuardrailChunkData?,
        val canopy: CanopyShellData?,
        val scrub: InstanceBatch,
        val grove: InstanceBatch,
        val seaStack: InstanceBatch,
        val houses: Array<InstanceBatch>?,
        val driveway: DrivewayChunkData?,
    )

    private class GpuChunk(
        val terrainVao: Int,
        val terrainIdxCount: Int,
        val roadVao: Int,
        val roadIdxCount: Int,
        val guardrailVao: Int,
        val guardrailIdxCount: Int,
        val bridgeVao: Int,
        val bridgeIdxCount: Int,
        val canopyVao: Int,
        val canopyIdxCount: Int,
        val scrubVao: Int,
        val scrubCount: Int,
        val groveVao: Int,
        val groveLodVao: Int,
        val groveCount: Int,
        val seaStackVao: Int,
        val seaStackCount: Int,
        val houseVaos: IntArray,
        val houseCounts: IntArray,
        val drivewayVao: Int,
        val drivewayIdxCount: Int,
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
    private val shadowProjMat = FloatArray(16)
    private val shadowViewMat = FloatArray(16)
    private val shadowViewProjMat = FloatArray(16)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)

        terrainU = ProgramUniforms(createProgram(Shaders.TERRAIN_VERT, Shaders.TERRAIN_FRAG))
        oceanU = ProgramUniforms(createProgram(Shaders.OCEAN_VERT, Shaders.OCEAN_FRAG))
        skyU = ProgramUniforms(createProgram(Shaders.SKY_VERT, Shaders.SKY_FRAG))
        roadU = ProgramUniforms(createProgram(Shaders.ROAD_VERT, Shaders.ROAD_FRAG))
        guardrailU = ProgramUniforms(createProgram(Shaders.GUARDRAIL_VERT, Shaders.GUARDRAIL_FRAG))
        bridgeU = ProgramUniforms(createProgram(Shaders.GUARDRAIL_VERT, Shaders.BRIDGE_FRAG))
        foliageU = ProgramUniforms(createProgram(Shaders.FOLIAGE_VERT, Shaders.TREE_CARD_FRAG))
        canopyU = ProgramUniforms(createProgram(Shaders.CANOPY_VERT, Shaders.FOLIAGE_FRAG))
        seaStackU = ProgramUniforms(createProgram(Shaders.FOLIAGE_VERT, Shaders.SEA_STACK_FRAG))
        shadowU = ProgramUniforms(createProgram(Shaders.SHADOW_DEPTH_VERT, Shaders.SHADOW_DEPTH_FRAG))
        shadowInstU = ProgramUniforms(createProgram(Shaders.SHADOW_INST_VERT, Shaders.SHADOW_DEPTH_FRAG))
        archU = ProgramUniforms(createProgram(Shaders.ARCH_VERT, Shaders.ARCH_FRAG))
        drivewayU = ProgramUniforms(createProgram(Shaders.DRIVEWAY_VERT, Shaders.DRIVEWAY_FRAG))
        snowU = ProgramUniforms(createProgram(Shaders.SNOW_VERT, Shaders.SNOW_FRAG))
        rainU = ProgramUniforms(createProgram(Shaders.RAIN_VERT, Shaders.RAIN_FRAG))

        texRock = loadAssetTexture("textures/cliff_rock.jpg")
        texRockN = loadAssetTexture("textures/cliff_rock_n.jpg")
        texGrass = loadAssetTexture("textures/coastal_grass.jpg")
        texGrassN = loadAssetTexture("textures/coastal_grass_n.jpg")
        texAsphalt = loadAssetTexture("textures/asphalt.jpg")
        texAsphaltN = loadAssetTexture("textures/asphalt_n.jpg")
        texFoam = loadAssetTexture("textures/ocean_foam.jpg")
        texFoliage = loadAssetTexture("textures/cypress_foliage.jpg")
        texFoliageN = loadAssetTexture("textures/cypress_foliage_n.jpg")
        texBranchCard = loadAssetTexture("textures/cypress_branch_card.png", clampToEdge = true)
        texWaterN = loadAssetTexture("textures/water_normal.jpg")
        val atlas = ArchAtlasGenerator.createAtlasTextures()
        texArchAtlas = atlas.albedo
        texArchNormal = atlas.normal
        texArchRough = atlas.roughness
        texFoliageAtlas = FoliageAtlasGenerator.createFoliageAtlasTexture()

        bindStaticSamplers(terrainU.prog)
        bindStaticSamplers(roadU.prog)
        bindStaticSamplers(oceanU.prog)
        bindStaticSamplers(canopyU.prog)
        bindStaticSamplers(foliageU.prog)
        bindStaticSamplers(seaStackU.prog)
        bindStaticSamplers(archU.prog)
        bindStaticSamplers(drivewayU.prog)

        initSkyDome()
        initOceanPlane()
        initShadowFbo()
        initSnowParticles()
        initRainParticles()
        scrubGpu = uploadStaticMesh(scrubMesh)
        groveGpu = uploadStaticMesh(groveMesh)
        billboardLodGpu = uploadStaticMesh(billboardLodMesh)
        seaStackGpu = uploadStaticMesh(seaStackMesh)
        archGpus = Array(archMeshes.size) { v -> uploadArchMesh(archMeshes[v]) }
        fboId = 0
        fboColorTex = 0
        fboDepthRbo = 0
        fboW = 0
        fboH = 0
        activeChunks.clear()
        readyChunks.clear()
        pendingChunks.clear()
        generationId.incrementAndGet()
        lastFrameNanos = System.nanoTime()
    }

    fun release() {
        generationId.incrementAndGet()
        readyChunks.clear()
        pendingChunks.clear()
        chunkExecutor.shutdownNow()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceW = width.coerceAtLeast(1)
        surfaceH = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)
        val aspect = surfaceW.toFloat() / surfaceH.toFloat()
        val fovy = if (aspect < 1f) 66f else 58f
        Matrix.perspectiveM(projMat, 0, fovy, aspect, 2.0f, 3200f)
    }

    private fun ensureOffscreenFbo(targetW: Int, targetH: Int) {
        if (fboId != 0 && fboW == targetW && fboH == targetH) return
        deleteOffscreenFbo()

        val fbos = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        fboId = fbos[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboId)

        val texs = IntArray(1)
        GLES30.glGenTextures(1, texs, 0)
        fboColorTex = texs[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboColorTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, targetW, targetH, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, fboColorTex, 0)

        val rbos = IntArray(1)
        GLES30.glGenRenderbuffers(1, rbos, 0)
        fboDepthRbo = rbos[0]
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, fboDepthRbo)
        GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, targetW, targetH)
        GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, fboDepthRbo)

        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            deleteOffscreenFbo()
        } else {
            fboW = targetW
            fboH = targetH
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun initShadowFbo() {
        val fbos = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        shadowFbo = fbos[0]
        val texs = IntArray(1)
        GLES30.glGenTextures(1, texs, 0)
        shadowDepthTex = texs[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowDepthTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24, shadowSize, shadowSize, 0,
            GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_TEXTURE_2D, shadowDepthTex, 0,
        )
        GLES30.glDrawBuffers(1, intArrayOf(GLES30.GL_NONE), 0)
        GLES30.glReadBuffer(GLES30.GL_NONE)
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e("CoastalGL", "Shadow FBO incomplete; disabling directional shadows")
            GLES30.glDeleteTextures(1, intArrayOf(shadowDepthTex), 0)
            GLES30.glDeleteFramebuffers(1, intArrayOf(shadowFbo), 0)
            shadowFbo = 0
            shadowDepthTex = 0
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun deleteOffscreenFbo() {
        if (fboDepthRbo != 0) {
            GLES30.glDeleteRenderbuffers(1, intArrayOf(fboDepthRbo), 0)
            fboDepthRbo = 0
        }
        if (fboColorTex != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(fboColorTex), 0)
            fboColorTex = 0
        }
        if (fboId != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
            fboId = 0
        }
        fboW = 0
        fboH = 0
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
            weatherTime += dt
            val effectiveSpeed = if (driveMode) 11f else speed
            worldZ += effectiveSpeed * dt
            if (timeMode == CoastalSettings.TIME_MODE_CYCLE) {
                timeOfDayHours = (timeOfDayHours + dt * 0.20f) % 24f
            }
            if (autoHeight && !driveMode) {
                heightOffset = 72f + 22f * sin(simTime * 0.06f)
            }
        }
        if (timeMode == CoastalSettings.TIME_MODE_DEVICE) {
            val nowMs = System.currentTimeMillis()
            refreshSunTimesIfNeeded(nowMs)
            val localMs = nowMs + TimeZone.getDefault().getOffset(nowMs)
            val msInDay = ((localMs % 86_400_000L) + 86_400_000L) % 86_400_000L
            val realClockHour = msInDay / 3_600_000f
            timeOfDayHours = com.joko.coastalhighway.math.SolarCalculator.mapClockHourToSolarHour(
                realClockHour,
                cachedSunTimes,
            )
        }
        parallaxSmooth += (parallaxInput - parallaxSmooth) * min(1f, dt * 5f)

        val effectiveWeatherMode = if (weatherMode == CoastalSettings.WEATHER_LIVE) {
            com.joko.coastalhighway.weather.OpenMeteoWeatherManager.refreshIfNeeded(appContext)
            com.joko.coastalhighway.weather.OpenMeteoWeatherManager.getCachedWeatherMode(appContext)
        } else {
            weatherMode
        }
        val snowMode = when (effectiveWeatherMode) {
            CoastalSettings.WEATHER_LIGHT_SNOW -> 1
            CoastalSettings.WEATHER_HEAVY_SNOW -> 2
            else -> 0
        }
        val targetSnow = when (snowMode) {
            1 -> 0.25f
            2 -> 1.0f
            else -> 0f
        }
        snowIntensitySmooth += (targetSnow - snowIntensitySmooth) * min(1f, dt * 2.5f)

        val (rawCover, stormAmount, fogAmount) = when (effectiveWeatherMode) {
            CoastalSettings.WEATHER_CLEAR -> Triple(0.16f, 0f, 0f)
            CoastalSettings.WEATHER_PARTLY_CLOUDY -> Triple(0.48f, 0f, 0f)
            CoastalSettings.WEATHER_OVERCAST -> Triple(0.84f, 0.10f, 0.15f)
            CoastalSettings.WEATHER_FOGGY -> Triple(0.72f, 0f, 1.0f)
            CoastalSettings.WEATHER_STORMY -> Triple(0.98f, 1.0f, 0.25f)
            CoastalSettings.WEATHER_LIGHT_SNOW -> Triple(0.96f, 0f, 0.08f)
            CoastalSettings.WEATHER_HEAVY_SNOW -> Triple(1.0f, 0f, 0.28f)
            else -> {
                // Auto (Varying): starts clear (weatherTime = 0 -> phase = 0) and cycles Clear -> Partly Cloudy -> Fog -> Overcast -> Stormy
                val phase = 0.5f - 0.5f * kotlin.math.cos(weatherTime * 0.045f)
                val cover = 0.16f + phase * 0.78f
                val storm = ((phase - 0.74f) / 0.26f).coerceIn(0f, 1f)
                val fogWave = kotlin.math.max(0f, sin(weatherTime * 0.031f - 1.2f))
                val fog = ((fogWave - 0.58f) / 0.42f).coerceIn(0f, 1f) * (1f - storm * 0.7f)
                Triple(cover, storm, fog)
            }
        }
        val cloudCover = kotlin.math.max(rawCover, snowIntensitySmooth * 0.92f)
        val p = AtmosphereModel.evaluate(timeOfDayHours, fogAmount, cloudCover, stormAmount, sunOverWater, snowIntensitySmooth)

        updateChunksAsync()

        val panSpeed = if (timeMode == CoastalSettings.TIME_MODE_CYCLE) 2.2f else 0.65f
        val panRate = if (isPaused) 1f else min(1f, dt * panSpeed)
        sunPanSmooth += (p.sunFocusWeight - sunPanSmooth) * panRate

        val camWorldX: Float
        val camWorldY: Float
        val camWorldZ = worldZ
        val lookDist: Float
        var targetWorldX: Float
        var targetWorldY: Float
        var targetWorldZ: Float

        if (driveMode) {
            val roadSp = RoadSpline.evalRoadSpline(worldZ, varyingRoad, steepness)
            lookDist = 52f
            val lookSp = RoadSpline.evalRoadSpline(worldZ + lookDist, varyingRoad, steepness)
            camWorldX = roadSp.x + 1.85f + parallaxSmooth * 1.2f
            camWorldY = roadSp.y + 2.4f
            targetWorldX = lookSp.x + 1.5f + parallaxSmooth * 2.2f
            targetWorldY = lookSp.y + 1.9f
            targetWorldZ = camWorldZ + lookDist
        } else {
            val frame = RoadSpline.evalCoastSplineFrame(worldZ)
            val farTrendX =
                (RoadSpline.evalCoastSpline(worldZ + 180f).x +
                    RoadSpline.evalCoastSpline(worldZ + 300f).x +
                    RoadSpline.evalCoastSpline(worldZ + 440f).x) / 3f
            camWorldX = frame.x + 8f + parallaxSmooth * 20f
            camWorldY = frame.y + heightOffset
            lookDist = 380f
            targetWorldX = farTrendX + 12f + parallaxSmooth * 8f
            targetWorldY = camWorldY - 40f
            targetWorldZ = camWorldZ + lookDist
        }

        if (sunPanSmooth > 0.001f) {
            val sd = p.sunDir
            val sunTargetX = camWorldX + sd[0] * lookDist
            val sunTargetY = camWorldY + if (driveMode) {
                kotlin.math.max(0.5f, sd[1] * lookDist * 0.90f)
            } else {
                kotlin.math.max(-14f, sd[1] * lookDist * 0.85f)
            }
            val sunTargetZ = camWorldZ + kotlin.math.max(lookDist * 0.48f, sd[2] * lookDist)
            val blend = sunPanSmooth * (if (driveMode) 0.58f else 0.62f)
            targetWorldX += (sunTargetX - targetWorldX) * blend
            targetWorldY += (sunTargetY - targetWorldY) * (blend * 0.85f)
            targetWorldZ += (sunTargetZ - targetWorldZ) * blend
        }

        val camLocalZ = camWorldZ - originZ
        Matrix.setLookAtM(
            viewMat, 0,
            camWorldX, camWorldY, camLocalZ,
            targetWorldX, targetWorldY, targetWorldZ - originZ,
            0f, 1f, 0f,
        )
        Matrix.multiplyMM(viewProjMat, 0, projMat, 0, viewMat, 0)

        // Chunk model matrix
        Matrix.setIdentityM(modelMat, 0)
        Matrix.translateM(modelMat, 0, 0f, 0f, -originZ)
        val currentIdx = floor(worldZ / chunkLength).toInt()

        // Smoothly expand horizon mist as initial chunks finish loading so generation never pops in
        val maxChunks = drawChunks.coerceIn(CoastalSettings.MIN_DRAW_CHUNKS, CoastalSettings.MAX_DRAW_CHUNKS)
        var contiguousAhead = 0
        while (contiguousAhead <= maxChunks && activeChunks.containsKey(currentIdx + contiguousAhead)) {
            contiguousAhead++
        }
        val configuredDrawDist = maxChunks * chunkLength
        val loadedDrawDist = kotlin.math.min(configuredDrawDist, kotlin.math.max(1.8f, contiguousAhead - 0.15f) * chunkLength)
        effectiveDrawDistSmooth = if (effectiveDrawDistSmooth <= 0f || loadedDrawDist < effectiveDrawDistSmooth) {
            loadedDrawDist
        } else {
            effectiveDrawDistSmooth + (loadedDrawDist - effectiveDrawDistSmooth) * min(1f, dt * 4.5f)
        }

        // 0. Lightweight 1024x1024 directional shadow depth pass (skipped at night & softly faded at low sun)
        val lowSunFade = ((p.lightDir[1] - 0.12f) / 0.28f).coerceIn(0f, 1f)
        val shadowStrength = if (shadowFbo == 0 || p.nightAmount > 0.85f || lowSunFade <= 0.01f) {
            0f
        } else {
            ((1f - p.stormAmount * 0.85f) * (1f - p.nightAmount) * lowSunFade).coerceIn(0f, 1f)
        }
        if (shadowStrength > 0.01f) {
            val snap = 440f / shadowSize.toFloat()
            val scx = floor((camWorldX - 24f) / snap) * snap
            val scy = 26f
            val scz = floor((camLocalZ + 165f) / snap) * snap
            val ld = p.lightDir
            Matrix.orthoM(shadowProjMat, 0, -220f, 220f, -220f, 220f, 10f, 920f)
            Matrix.setLookAtM(
                shadowViewMat, 0,
                scx + ld[0] * 380f, scy + ld[1] * 380f, scz + ld[2] * 380f,
                scx, scy, scz,
                0f, 1f, 0f,
            )
            Matrix.multiplyMM(shadowViewProjMat, 0, shadowProjMat, 0, shadowViewMat, 0)

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
            GLES30.glViewport(0, 0, shadowSize, shadowSize)
            GLES30.glColorMask(false, false, false, false)
            GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
            GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glPolygonOffset(2.0f, 4.0f)
            GLES30.glUseProgram(shadowU.prog)
            GLES30.glUniformMatrix4fv(shadowU.uModel, 1, false, modelMat, 0)
            GLES30.glUniformMatrix4fv(shadowU.uViewProj, 1, false, shadowViewProjMat, 0)
            for ((idx, chunk) in activeChunks) {
                if (idx < currentIdx || idx > currentIdx + 4) continue
                GLES30.glBindVertexArray(chunk.terrainVao)
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.terrainIdxCount, GLES30.GL_UNSIGNED_INT, 0)
                if (includeRoad && chunk.bridgeVao != 0) {
                    GLES30.glBindVertexArray(chunk.bridgeVao)
                    GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.bridgeIdxCount, GLES30.GL_UNSIGNED_INT, 0)
                }
            }
            if (includeHouses) {
                GLES30.glUseProgram(shadowInstU.prog)
                GLES30.glUniformMatrix4fv(shadowInstU.uModel, 1, false, modelMat, 0)
                GLES30.glUniformMatrix4fv(shadowInstU.uViewProj, 1, false, shadowViewProjMat, 0)
                for ((idx, chunk) in activeChunks) {
                    if (idx < currentIdx || idx > currentIdx + 4) continue
                    for (v in chunk.houseVaos.indices) {
                        val cnt = chunk.houseCounts[v]
                        if (cnt > 0 && chunk.houseVaos[v] != 0) {
                            GLES30.glBindVertexArray(chunk.houseVaos[v])
                            GLES30.glDrawElementsInstanced(
                                GLES30.GL_TRIANGLES,
                                archMeshes[v].indices.size,
                                GLES30.GL_UNSIGNED_INT,
                                0,
                                cnt,
                            )
                        }
                    }
                }
            }
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glColorMask(true, true, true, true)
        }

        val scale = renderScale.coerceIn(0.50f, 1.0f)
        val useFbo = scale < 0.99f && surfaceW > 64 && surfaceH > 64
        if (useFbo) {
            val tw = (surfaceW * scale).toInt().coerceAtLeast(64)
            val th = (surfaceH * scale).toInt().coerceAtLeast(64)
            ensureOffscreenFbo(tw, th)
        }
        if (useFbo && fboId != 0) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboId)
            GLES30.glViewport(0, 0, fboW, fboH)
        } else {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, surfaceW, surfaceH)
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        bindPbrTextures()

        // 1. Terrain Chunks (opaque foreground first for Early-Z rejection; skip behind-camera chunks)
        GLES30.glUseProgram(terrainU.prog)
        GLES30.glUniformMatrix4fv(terrainU.uModel, 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(terrainU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(terrainU.uWorldOffset, 0f, 0f, originZ)
        GLES30.glUniform1f(terrainU.uIncludeRoad, if (includeRoad) 1f else 0f)
        if (terrainU.uSteepness >= 0) GLES30.glUniform1f(terrainU.uSteepness, steepness)
        GLES30.glUniformMatrix4fv(terrainU.uShadowMatrix, 1, false, shadowViewProjMat, 0)
        GLES30.glUniform1f(terrainU.uShadowStrength, shadowStrength)
        val curGen = generationId.get()
        if (currentIdx != cachedFpChunkIdx || curGen != cachedFpGenId ||
            includeRoad != cachedFpRoad || includeHouses != cachedFpHouses ||
            originZ != cachedFpOriginZ
        ) {
            cachedFpChunkIdx = currentIdx
            cachedFpGenId = curGen
            cachedFpRoad = includeRoad
            cachedFpHouses = includeHouses
            cachedFpOriginZ = originZ
            java.util.Arrays.fill(beachStripBuf, 0f)
            var bCount = 0
            if (includeRoad && includeHouses) {
                for (idx in currentIdx..currentIdx + 16) {
                    if (bCount >= 4) break
                    val bounds = ArchitectureBuilder.computeBeachStripBounds(
                        chunkIdx = idx,
                        zStart = idx * chunkLength,
                        chunkLength = chunkLength,
                        steepness = steepness,
                        includeRoad = includeRoad,
                        varyingRoad = varyingRoad,
                    )
                    if (bounds != null) {
                        val off = bCount * 4
                        beachStripBuf[off] = bounds.zMin - originZ
                        beachStripBuf[off + 1] = bounds.zMax - originZ
                        beachStripBuf[off + 2] = 0f
                        beachStripBuf[off + 3] = 1f
                        bCount++
                    }
                }
            }
            cachedBeachStripCount = bCount

            java.util.Arrays.fill(houseFootprintBuf, 0f)
            var fpCount = 0
            if (includeHouses) {
                for (idx in currentIdx..currentIdx + 8) {
                    if (fpCount >= 16) break
                    val zS = idx * chunkLength
                    if (includeRoad) {
                        val bh = ArchitectureBuilder.computeBeachPlacements(
                            chunkIdx = idx,
                            zStart = zS,
                            chunkLength = chunkLength,
                            steepness = steepness,
                            includeRoad = includeRoad,
                            varyingRoad = varyingRoad,
                        )
                        for (b in bh) {
                            if (fpCount >= 16) break
                            val off = fpCount * 4
                            houseFootprintBuf[off] = b.x
                            houseFootprintBuf[off + 1] = b.z - originZ
                            houseFootprintBuf[off + 2] = b.halfD
                            houseFootprintBuf[off + 3] = b.halfW
                            fpCount++
                        }
                    }
                    val hh = ArchitectureBuilder.computeHillsidePlacements(
                        chunkIdx = idx,
                        zStart = zS,
                        chunkLength = chunkLength,
                        steepness = steepness,
                        includeRoad = includeRoad,
                        varyingRoad = varyingRoad,
                    )
                    for (h in hh) {
                        if (fpCount >= 16) break
                        val off = fpCount * 4
                        houseFootprintBuf[off] = h.x
                        houseFootprintBuf[off + 1] = h.z - originZ
                        houseFootprintBuf[off + 2] = 5.0f * h.scale
                        houseFootprintBuf[off + 3] = 6.5f * h.scale
                        fpCount++
                    }
                }
            }
            cachedHouseFootprintCount = fpCount
        }
        if (terrainU.uBeachStripCount >= 0) GLES30.glUniform1i(terrainU.uBeachStripCount, cachedBeachStripCount)
        if (cachedBeachStripCount > 0) GLES30.glUniform4fv(terrainU.uBeachStrips, 4, beachStripBuf, 0)
        if (terrainU.uHouseFootprintCount >= 0) GLES30.glUniform1i(terrainU.uHouseFootprintCount, cachedHouseFootprintCount)
        if (cachedHouseFootprintCount > 0) GLES30.glUniform4fv(terrainU.uHouseFootprints, 16, houseFootprintBuf, 0)
        setAtmosphereUniforms(terrainU, p, camWorldX, camWorldY, camWorldZ)
        for ((idx, chunk) in activeChunks) {
            if (idx < currentIdx) continue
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
            GLES30.glUniformMatrix4fv(roadU.uShadowMatrix, 1, false, shadowViewProjMat, 0)
            GLES30.glUniform1f(roadU.uShadowStrength, shadowStrength)
            setAtmosphereUniforms(roadU, p, camWorldX, camWorldY, camWorldZ)
            for ((idx, chunk) in activeChunks) {
                if (idx < currentIdx || chunk.roadVao == 0) continue
                GLES30.glBindVertexArray(chunk.roadVao)
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.roadIdxCount, GLES30.GL_UNSIGNED_INT, 0)
            }
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)

            GLES30.glUseProgram(guardrailU.prog)
            GLES30.glUniformMatrix4fv(guardrailU.uModel, 1, false, modelMat, 0)
            GLES30.glUniformMatrix4fv(guardrailU.uViewProj, 1, false, viewProjMat, 0)
            GLES30.glUniform3f(guardrailU.uWorldOffset, 0f, 0f, originZ)
            setAtmosphereUniforms(guardrailU, p, camWorldX, camWorldY, camWorldZ)
            for ((idx, chunk) in activeChunks) {
                if (idx < currentIdx || idx > currentIdx + 5 || chunk.guardrailVao == 0) continue
                GLES30.glBindVertexArray(chunk.guardrailVao)
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.guardrailIdxCount, GLES30.GL_UNSIGNED_INT, 0)
            }

            GLES30.glUseProgram(bridgeU.prog)
            GLES30.glUniformMatrix4fv(bridgeU.uModel, 1, false, modelMat, 0)
            GLES30.glUniformMatrix4fv(bridgeU.uViewProj, 1, false, viewProjMat, 0)
            GLES30.glUniform3f(bridgeU.uWorldOffset, 0f, 0f, originZ)
            setAtmosphereUniforms(bridgeU, p, camWorldX, camWorldY, camWorldZ)
            for ((idx, chunk) in activeChunks) {
                if (idx < currentIdx || chunk.bridgeVao == 0) continue
                GLES30.glBindVertexArray(chunk.bridgeVao)
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.bridgeIdxCount, GLES30.GL_UNSIGNED_INT, 0)
            }
        }

        // 4b. Terrain-conforming feathered driveways & under-car contact shadow AO (before opaque cars)
        if (includeRoad && includeHouses) {
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glPolygonOffset(-2f, -2f)
            GLES30.glUseProgram(drivewayU.prog)
            GLES30.glUniformMatrix4fv(drivewayU.uModel, 1, false, modelMat, 0)
            GLES30.glUniformMatrix4fv(drivewayU.uViewProj, 1, false, viewProjMat, 0)
            GLES30.glUniform3f(drivewayU.uWorldOffset, 0f, 0f, originZ)
            setAtmosphereUniforms(drivewayU, p, camWorldX, camWorldY, camWorldZ)
            for ((idx, chunk) in activeChunks) {
                if (idx < currentIdx || idx > currentIdx + 8 || chunk.drivewayVao == 0) continue
                GLES30.glBindVertexArray(chunk.drivewayVao)
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.drivewayIdxCount, GLES30.GL_UNSIGNED_INT, 0)
            }
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glDepthMask(true)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
        }

        val ahead = drawChunks.coerceIn(CoastalSettings.MIN_DRAW_CHUNKS, CoastalSettings.MAX_DRAW_CHUNKS)
        // 5a. Hybrid Distance-Morphed Canopy Carpet (0-180m low scrub mat, swelling to 3.5-5m forest at 180-420m+)
        GLES30.glUseProgram(canopyU.prog)
        GLES30.glUniformMatrix4fv(canopyU.uModel, 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(canopyU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(canopyU.uWorldOffset, 0f, 0f, originZ)
        setAtmosphereUniforms(canopyU, p, camWorldX, camWorldY, camWorldZ)
        for ((idx, chunk) in activeChunks) {
            if (idx < currentIdx || idx > currentIdx + (ahead - 1) || chunk.canopyVao == 0) continue
            GLES30.glBindVertexArray(chunk.canopyVao)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, chunk.canopyIdxCount, GLES30.GL_UNSIGNED_INT, 0)
        }

        // 5b. Instanced Scrub & Monterey Cypress Trees (0-480m full 3D cards, smoothly tucking into distant canopy)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glUseProgram(foliageU.prog)
        GLES30.glUniformMatrix4fv(foliageU.uModel, 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(foliageU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(foliageU.uWorldOffset, 0f, 0f, originZ)
        setAtmosphereUniforms(foliageU, p, camWorldX, camWorldY, camWorldZ)
        for ((idx, chunk) in activeChunks) {
            if (idx < currentIdx || idx > currentIdx + 4) continue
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
        GLES30.glEnable(GLES30.GL_CULL_FACE)

        // 6. Instanced Coastal Sea Stacks (<= 720m ahead)
        GLES30.glUseProgram(seaStackU.prog)
        GLES30.glUniformMatrix4fv(seaStackU.uModel, 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(seaStackU.uViewProj, 1, false, viewProjMat, 0)
        GLES30.glUniform3f(seaStackU.uWorldOffset, 0f, 0f, originZ)
        GLES30.glUniform1f(seaStackU.uTime, simTime)
        setAtmosphereUniforms(seaStackU, p, camWorldX, camWorldY, camWorldZ)
        for ((idx, chunk) in activeChunks) {
            if (idx < currentIdx || idx > currentIdx + 6) continue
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

        // 6b. Sparse Procedural Coastal Architecture (Big Sur hillside homes + Malibu beach houses)
        if (includeHouses) {
            GLES30.glUseProgram(archU.prog)
            GLES30.glUniformMatrix4fv(archU.uModel, 1, false, modelMat, 0)
            GLES30.glUniformMatrix4fv(archU.uViewProj, 1, false, viewProjMat, 0)
            GLES30.glUniform3f(archU.uWorldOffset, 0f, 0f, originZ)
            GLES30.glUniformMatrix4fv(archU.uShadowMatrix, 1, false, shadowViewProjMat, 0)
            GLES30.glUniform1f(archU.uShadowStrength, shadowStrength)
            setAtmosphereUniforms(archU, p, camWorldX, camWorldY, camWorldZ)
            for ((idx, chunk) in activeChunks) {
                if (idx < currentIdx) continue
                for (v in chunk.houseVaos.indices) {
                    val cnt = chunk.houseCounts[v]
                    if (cnt > 0 && chunk.houseVaos[v] != 0) {
                        GLES30.glBindVertexArray(chunk.houseVaos[v])
                        GLES30.glDrawElementsInstanced(
                            GLES30.GL_TRIANGLES,
                            archMeshes[v].indices.size,
                            GLES30.GL_UNSIGNED_INT,
                            0,
                            cnt,
                        )
                    }
                }
            }
        }

        // 5. Ocean Plane (after opaque terrain/road so Early-Z skips ocean hidden behind cliffs)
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

        // 6. Sky Dome LAST with GL_LEQUAL + clip.xyww so Early-Z skips ~60% of 6-octave cloud shading!
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDepthMask(false)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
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
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_CULL_FACE)

        // 7. Single-draw-call GPU falling snow particles (zero CPU per-frame overhead)
        if (snowIntensitySmooth > 0.01f && snowVao != 0) {
            val activePoints = if (snowIntensitySmooth < 0.5f) 520 else snowParticleCount
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            GLES30.glUseProgram(snowU.prog)
            GLES30.glUniformMatrix4fv(snowU.uViewProj, 1, false, viewProjMat, 0)
            GLES30.glUniform3f(snowU.uCamLocalPos, camWorldX, camWorldY, camLocalZ)
            GLES30.glUniform3f(snowU.uCameraWorldPos, camWorldX, camWorldY, camWorldZ)
            GLES30.glUniform1f(snowU.uTime, simTime)
            GLES30.glUniform1f(snowU.uSnowIntensity, snowIntensitySmooth)
            GLES30.glUniform1f(snowU.uScreenH, if (useFbo && fboH > 0) fboH.toFloat() else surfaceH.toFloat())
            GLES30.glUniform3fv(snowU.uSkyHorizon, 1, p.skyHorizon, 0)
            GLES30.glUniform1f(snowU.uNightAmount, p.nightAmount)
            GLES30.glBindVertexArray(snowVao)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, activePoints)
            GLES30.glDepthMask(true)
            GLES30.glDisable(GLES30.GL_BLEND)
        } else if (p.stormAmount > 0.12f && rainVao != 0) {
            // 7b. Single-draw-call GPU wind-slanted rain streaks during stormy weather
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            GLES30.glLineWidth(2.0f)
            GLES30.glUseProgram(rainU.prog)
            GLES30.glUniformMatrix4fv(rainU.uViewProj, 1, false, viewProjMat, 0)
            GLES30.glUniform3f(rainU.uCamLocalPos, camWorldX, camWorldY, camLocalZ)
            GLES30.glUniform3f(rainU.uCameraWorldPos, camWorldX, camWorldY, camWorldZ)
            GLES30.glUniform1f(rainU.uTime, simTime)
            GLES30.glUniform1f(rainU.uStormAmount, p.stormAmount)
            GLES30.glUniform3fv(rainU.uSkyHorizon, 1, p.skyHorizon, 0)
            GLES30.glUniform1f(rainU.uNightAmount, p.nightAmount)
            GLES30.glBindVertexArray(rainVao)
            GLES30.glDrawArrays(GLES30.GL_LINES, 0, rainParticleCount * 2)
            GLES30.glLineWidth(1.0f)
            GLES30.glDepthMask(true)
            GLES30.glDisable(GLES30.GL_BLEND)
        }

        GLES30.glBindVertexArray(0)

        // Hardware bilinear upscale blit from offscreen scaled FBO to display surface
        if (useFbo && fboId != 0) {
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, fboId)
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
            GLES30.glBlitFramebuffer(
                0, 0, fboW, fboH,
                0, 0, surfaceW, surfaceH,
                GLES30.GL_COLOR_BUFFER_BIT,
                GLES30.GL_LINEAR,
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        }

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

    private fun bindStaticSamplers(prog: Int) {
        GLES30.glUseProgram(prog)
        val names = arrayOf(
            "uRockTex", "uRockNormal", "uGrassTex", "uGrassNormal",
            "uAsphaltTex", "uAsphaltNormal", "uFoamTex",
            "uFoliageTex", "uFoliageNormal", "uBranchCardTex", "uWaterNormal", "uShadowMap",
            "uArchAtlas", "uArchNormal", "uArchRoughness", "uFoliageAtlas",
        )
        for (unit in names.indices) {
            val loc = GLES30.glGetUniformLocation(prog, names[unit])
            if (loc >= 0) GLES30.glUniform1i(loc, unit)
        }
    }

    private fun bindPbrTextures() {
        val ids = intArrayOf(
            texRock, texRockN, texGrass, texGrassN,
            texAsphalt, texAsphaltN, texFoam,
            texFoliage, texFoliageN, texBranchCard, texWaterN, shadowDepthTex,
            texArchAtlas, texArchNormal, texArchRough, texFoliageAtlas,
        )
        for (unit in ids.indices) {
            if (ids[unit] != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[unit])
            }
        }
    }

    private fun loadAssetTexture(assetPath: String, clampToEdge: Boolean = false): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0
        try {
            val bmp = appContext.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: return 0
            val wrap = if (clampToEdge) GLES30.GL_CLAMP_TO_EDGE else GLES30.GL_REPEAT
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, wrap)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            // Enable 8x anisotropic filtering when supported so grazing ocean waves & cliff rock stay crisp like WebGL
            val exts = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
            if (exts.contains("GL_EXT_texture_filter_anisotropic")) {
                val maxAniso = FloatArray(1)
                GLES30.glGetFloatv(0x84FF, maxAniso, 0) // GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT
                GLES30.glTexParameterf(GLES30.GL_TEXTURE_2D, 0x84FE, min(8f, maxAniso[0].coerceAtLeast(1f)))
            }
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            bmp.recycle()
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        } catch (e: Exception) {
            Log.e("CoastalGL", "Failed to load texture $assetPath: ${e.message}")
        }
        return texId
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
        GLES30.glUniform1f(u.uTime, simTime)
        GLES30.glUniform1f(u.uNightAmount, p.nightAmount)
        GLES30.glUniform1f(u.uCloudCover, p.cloudCover)
        GLES30.glUniform1f(u.uStormAmount, p.stormAmount)
        GLES30.glUniform3f(u.uCameraWorldPos, cx, cy, cz)
        GLES30.glUniform3fv(u.uSunDir, 1, dir, 0)
        if (u.uSunOrbVis >= 0) GLES30.glUniform1f(u.uSunOrbVis, p.sunOrbVis)
        if (u.uSkySunDir >= 0) GLES30.glUniform3fv(u.uSkySunDir, 1, p.sunDir, 0)
        if (u.uTimeOfDay >= 0) GLES30.glUniform1f(u.uTimeOfDay, ((timeOfDayHours % 24f) + 24f) % 24f)
        GLES30.glUniform3fv(u.uSunColor, 1, p.sunColor, 0)
        GLES30.glUniform3fv(u.uAmbientColor, 1, p.ambientColor, 0)
        GLES30.glUniform3fv(u.uSkyTop, 1, p.skyTop, 0)
        GLES30.glUniform3fv(u.uSkyHorizon, 1, p.skyHorizon, 0)
        GLES30.glUniform3fv(u.uFogColor, 1, p.fogColor, 0)
        GLES30.glUniform1f(u.uFogDensity, p.fogDensity)
        val drawDistMeters = if (effectiveDrawDistSmooth > 1f) effectiveDrawDistSmooth else {
            drawChunks.coerceIn(CoastalSettings.MIN_DRAW_CHUNKS, CoastalSettings.MAX_DRAW_CHUNKS) * chunkLength
        }
        GLES30.glUniform1f(u.uDrawDist, drawDistMeters)
        GLES30.glUniform3fv(u.uWaterShallow, 1, p.waterShallow, 0)
        GLES30.glUniform3fv(u.uWaterDeep, 1, p.waterDeep, 0)
        val effWeather = if (weatherMode == CoastalSettings.WEATHER_LIVE) {
            com.joko.coastalhighway.weather.OpenMeteoWeatherManager.getCachedWeatherMode(appContext)
        } else {
            weatherMode
        }
        val snowModeVal = when (effWeather) {
            CoastalSettings.WEATHER_LIGHT_SNOW -> 1
            CoastalSettings.WEATHER_HEAVY_SNOW -> 2
            else -> 0
        }
        if (u.uSnowMode >= 0) GLES30.glUniform1i(u.uSnowMode, snowModeVal)
        if (u.uSnowIntensity >= 0) GLES30.glUniform1f(u.uSnowIntensity, snowIntensitySmooth)
    }

    private fun initSnowParticles() {
        val rng = kotlin.random.Random(1337)
        val seeds = FloatArray(snowParticleCount * 4)
        for (i in 0 until snowParticleCount) {
            seeds[i * 4 + 0] = rng.nextFloat()
            seeds[i * 4 + 1] = rng.nextFloat()
            seeds[i * 4 + 2] = rng.nextFloat()
            seeds[i * 4 + 3] = rng.nextFloat()
        }
        snowVao = createVao()
        bindFloatVbo(0, 4, seeds)
        GLES30.glBindVertexArray(0)
    }

    private fun initRainParticles() {
        val rng = kotlin.random.Random(4242)
        val seeds = FloatArray(rainParticleCount * 2 * 4)
        for (i in 0 until rainParticleCount) {
            val rx = rng.nextFloat()
            val ry = rng.nextFloat()
            val rz = rng.nextFloat()
            val spd = rng.nextFloat() * 0.48f // < 0.5 for top, +0.5 for tip
            val base = i * 8
            seeds[base + 0] = rx; seeds[base + 1] = ry; seeds[base + 2] = rz; seeds[base + 3] = spd
            seeds[base + 4] = rx; seeds[base + 5] = ry; seeds[base + 6] = rz; seeds[base + 7] = spd + 0.5f
        }
        rainVao = createVao()
        bindFloatVbo(0, 4, seeds)
        GLES30.glBindVertexArray(0)
    }

    private fun updateChunksAsync() {
        if (worldZ - originZ > rebaseThreshold) {
            originZ += rebaseThreshold
        }

        val currentIdx = floor(worldZ / chunkLength).toInt()
        val ahead = drawChunks.coerceIn(CoastalSettings.MIN_DRAW_CHUNKS, CoastalSettings.MAX_DRAW_CHUNKS)
        val minIdx = currentIdx - chunksBehind
        val maxIdx = currentIdx + ahead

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
        val varyingSnap = varyingRoad
        val housesSnap = includeHouses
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
                        varyingRoad = varyingSnap,
                    )
                    val rData = if (roadSnap) RoadSpline.buildRoadChunkData(zStart = zStart, chunkLength = chunkLength, varyingRoad = varyingSnap, steepness = steepSnap) else null
                    val beachStrip = if (roadSnap && housesSnap) {
                        ArchitectureBuilder.computeBeachStripBounds(
                            chunkIdx = idx,
                            zStart = zStart,
                            chunkLength = chunkLength,
                            steepness = steepSnap,
                            includeRoad = roadSnap,
                            varyingRoad = varyingSnap,
                        )
                    } else {
                        null
                    }
                    val skipGuardrail = beachStrip?.let { Pair(it.zMin - 2f, it.zMax + 2f) }
                    val gData = if (roadSnap) RoadSpline.buildGuardrailChunkData(zStart = zStart, chunkLength = chunkLength, varyingRoad = varyingSnap, steepness = steepSnap, skipZRange = skipGuardrail) else null
                    val bData = if (roadSnap) RoadSpline.buildBridgeChunkData(zStart = zStart, chunkLength = chunkLength, varyingRoad = varyingSnap, steepness = steepSnap) else null
                    val canopyData = CanopyShellBuilder.buildCanopyChunkData(
                        zStart = zStart,
                        chunkLength = chunkLength,
                        steepness = steepSnap,
                        includeRoad = roadSnap,
                        varyingRoad = varyingSnap,
                        includeHouses = housesSnap,
                    )
                    val (scrub, grove, stack) = VegetationBuilder.buildChunkInstances(
                        zStart = zStart,
                        chunkLength = chunkLength,
                        steepness = steepSnap,
                        includeRoad = roadSnap,
                        varyingRoad = varyingSnap,
                        includeHouses = housesSnap,
                    )
                    val houses = if (housesSnap) {
                        ArchitectureBuilder.buildChunkHouseInstances(
                            zStart = zStart,
                            chunkLength = chunkLength,
                            steepness = steepSnap,
                            includeRoad = roadSnap,
                            varyingRoad = varyingSnap,
                        )
                    } else {
                        null
                    }
                    val driveway = if (housesSnap && roadSnap) {
                        ArchitectureBuilder.buildChunkDrivewayData(
                            zStart = zStart,
                            chunkLength = chunkLength,
                            steepness = steepSnap,
                            includeRoad = roadSnap,
                            varyingRoad = varyingSnap,
                        )
                    } else {
                        null
                    }
                    if (generationId.get() == gen) {
                        readyChunks[idx] = CpuChunkPayload(gen, tData, rData, gData, bData, canopyData, scrub, grove, stack, houses, driveway)
                    }
                }
            }
        }
    }

    private fun clearAllChunks() {
        generationId.incrementAndGet()
        effectiveDrawDistSmooth = 0f
        readyChunks.clear()
        pendingChunks.clear()
        for (chunk in activeChunks.values) {
            deleteChunk(chunk)
        }
        activeChunks.clear()
    }

    private fun deleteChunk(chunk: GpuChunk) {
        val vaos = IntArray(10 + chunk.houseVaos.size)
        var n = 0
        if (chunk.terrainVao != 0) vaos[n++] = chunk.terrainVao
        if (chunk.roadVao != 0) vaos[n++] = chunk.roadVao
        if (chunk.guardrailVao != 0) vaos[n++] = chunk.guardrailVao
        if (chunk.bridgeVao != 0) vaos[n++] = chunk.bridgeVao
        if (chunk.canopyVao != 0) vaos[n++] = chunk.canopyVao
        if (chunk.scrubVao != 0) vaos[n++] = chunk.scrubVao
        if (chunk.groveVao != 0) vaos[n++] = chunk.groveVao
        if (chunk.groveLodVao != 0) vaos[n++] = chunk.groveLodVao
        if (chunk.seaStackVao != 0) vaos[n++] = chunk.seaStackVao
        if (chunk.drivewayVao != 0) vaos[n++] = chunk.drivewayVao
        for (hv in chunk.houseVaos) {
            if (hv != 0) vaos[n++] = hv
        }
        if (n > 0) GLES30.glDeleteVertexArrays(n, vaos, 0)
        if (chunk.vbos.isNotEmpty()) GLES30.glDeleteBuffers(chunk.vbos.size, chunk.vbos, 0)
    }

    private fun uploadCpuChunk(p: CpuChunkPayload): GpuChunk {
        val vboList = ArrayList<Int>(24)

        val tVao = createVao()
        vboList.add(bindFloatVbo(0, 3, p.terrain.positions))
        vboList.add(bindFloatVbo(1, 3, p.terrain.normals))
        vboList.add(bindFloatVbo(2, 1, p.terrain.ao))
        vboList.add(bindIndexVbo(p.terrain.indices))

        var rVao = 0
        var rIdxCount = 0
        var gVao = 0
        var gIdxCount = 0
        var bVao = 0
        var bIdxCount = 0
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

            if (p.bridge != null) {
                bVao = createVao()
                vboList.add(bindFloatVbo(0, 3, p.bridge.positions))
                vboList.add(bindFloatVbo(1, 3, p.bridge.normals))
                vboList.add(bindIndexVbo(p.bridge.indices))
                bIdxCount = p.bridge.indices.size
            }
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

        val sVao = if (p.scrub.count > 0) buildInstancedVao(scrubGpu!!, p.scrub, vboList) else 0
        val grVao = if (p.grove.count > 0) buildInstancedVao(groveGpu!!, p.grove, vboList) else 0
        val grLodVao = if (p.grove.count > 0) buildInstancedVao(billboardLodGpu!!, p.grove, vboList) else 0
        val stVao = if (p.seaStack.count > 0) buildInstancedVao(seaStackGpu!!, p.seaStack, vboList) else 0

        val hVaos = IntArray(ArchitectureBuilder.VARIANT_COUNT)
        val hCounts = IntArray(ArchitectureBuilder.VARIANT_COUNT)
        val houseBatches = p.houses
        val gpus = archGpus
        if (houseBatches != null && gpus != null) {
            for (v in 0 until ArchitectureBuilder.VARIANT_COUNT) {
                val batch = houseBatches[v]
                if (batch.count > 0) {
                    hVaos[v] = buildArchInstancedVao(gpus[v], batch, vboList)
                    hCounts[v] = batch.count
                }
            }
        }

        var dVao = 0
        var dIdxCount = 0
        val dData = p.driveway
        if (dData != null && dData.indices.isNotEmpty()) {
            dVao = createVao()
            vboList.add(bindFloatVbo(0, 3, dData.positions))
            vboList.add(bindFloatVbo(1, 3, dData.normals))
            vboList.add(bindFloatVbo(2, 2, dData.uvs))
            vboList.add(bindIndexVbo(dData.indices))
            dIdxCount = dData.indices.size
        }

        GLES30.glBindVertexArray(0)
        return GpuChunk(
            terrainVao = tVao,
            terrainIdxCount = p.terrain.indices.size,
            roadVao = rVao,
            roadIdxCount = rIdxCount,
            guardrailVao = gVao,
            guardrailIdxCount = gIdxCount,
            bridgeVao = bVao,
            bridgeIdxCount = bIdxCount,
            canopyVao = cVao,
            canopyIdxCount = cIdxCount,
            scrubVao = sVao,
            scrubCount = p.scrub.count,
            groveVao = grVao,
            groveLodVao = grLodVao,
            groveCount = p.grove.count,
            seaStackVao = stVao,
            seaStackCount = p.seaStack.count,
            houseVaos = hVaos,
            houseCounts = hCounts,
            drivewayVao = dVao,
            drivewayIdxCount = dIdxCount,
            vbos = vboList.toIntArray(),
        )
    }

    private fun uploadArchMesh(mesh: ArchMeshData): ArchMeshGpu {
        val posVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, posVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.positions.size * 4, toFloatBuffer(mesh.positions), GLES30.GL_STATIC_DRAW)

        val normVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, normVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.normals.size * 4, toFloatBuffer(mesh.normals), GLES30.GL_STATIC_DRAW)

        val uvVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, uvVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.uvs.size * 4, toFloatBuffer(mesh.uvs), GLES30.GL_STATIC_DRAW)

        val matVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, matVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.matIds.size * 4, toFloatBuffer(mesh.matIds), GLES30.GL_STATIC_DRAW)

        val idxVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, idxVbo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 4, toIntBuffer(mesh.indices), GLES30.GL_STATIC_DRAW)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        return ArchMeshGpu(posVbo, normVbo, uvVbo, matVbo, idxVbo)
    }

    private fun buildArchInstancedVao(archGpu: ArchMeshGpu, batch: InstanceBatch, vboList: MutableList<Int>): Int {
        val vao = createVao()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, archGpu.posVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, archGpu.normVbo)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, archGpu.uvVbo)
        GLES30.glEnableVertexAttribArray(7)
        GLES30.glVertexAttribPointer(7, 2, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, archGpu.matVbo)
        GLES30.glEnableVertexAttribArray(8)
        GLES30.glVertexAttribPointer(8, 1, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, archGpu.idxVbo)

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
        GLES30.glVertexAttribPointer(6, 3, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glVertexAttribDivisor(6, 1)

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        return vao
    }

    private fun uploadStaticMesh(mesh: MeshData): StaticMeshGpu {
        val posVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, posVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.positions.size * 4, toFloatBuffer(mesh.positions), GLES30.GL_STATIC_DRAW)

        val normVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, normVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.normals.size * 4, toFloatBuffer(mesh.normals), GLES30.GL_STATIC_DRAW)

        val uvVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, uvVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.uvs.size * 4, toFloatBuffer(mesh.uvs), GLES30.GL_STATIC_DRAW)

        val aoArr = if (mesh.ao.isNotEmpty()) mesh.ao else FloatArray(mesh.positions.size / 3) { 1f }
        val aoVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, aoVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, aoArr.size * 4, toFloatBuffer(aoArr), GLES30.GL_STATIC_DRAW)

        val idxVbo = createBuffer()
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, idxVbo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 4, toIntBuffer(mesh.indices), GLES30.GL_STATIC_DRAW)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        return StaticMeshGpu(posVbo, normVbo, uvVbo, aoVbo, idxVbo)
    }

    private fun buildInstancedVao(staticGpu: StaticMeshGpu, batch: InstanceBatch, vboList: MutableList<Int>): Int {
        val vao = createVao()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, staticGpu.posVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, staticGpu.normVbo)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, staticGpu.uvVbo)
        GLES30.glEnableVertexAttribArray(7)
        GLES30.glVertexAttribPointer(7, 2, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, staticGpu.aoVbo)
        GLES30.glEnableVertexAttribArray(8)
        GLES30.glVertexAttribPointer(8, 1, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, staticGpu.idxVbo)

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
            -2200f, 0f, -2100f,
             2200f, 0f, -2100f,
            -2200f, 0f,  2100f,
             2200f, 0f,  2100f,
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
