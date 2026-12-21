package com.joko.coastalhighway.math

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class AtmospherePreset(
    val name: String,
    val sunDir: FloatArray,
    val lightDir: FloatArray,
    val moonDir: FloatArray,
    val sunColor: FloatArray,
    val ambientColor: FloatArray,
    val skyTop: FloatArray,
    val skyHorizon: FloatArray,
    val fogColor: FloatArray,
    val fogDensity: Float,
    val waterShallow: FloatArray,
    val waterDeep: FloatArray,
    val nightAmount: Float,
    val cloudCover: Float,
    val stormAmount: Float,
    val sunFocusWeight: Float,
    val snowIntensity: Float = 0f,
    val sunOrbVis: Float = 1f,
)

object AtmosphereModel {
    private data class Keyframe(
        val hour: Float,
        val sunColor: FloatArray,
        val ambientColor: FloatArray,
        val skyTop: FloatArray,
        val skyHorizon: FloatArray,
        val fogColor: FloatArray,
        val waterShallow: FloatArray,
        val waterDeep: FloatArray,
    )

    private val KEYFRAMES = listOf(
        // 0:00 Midnight (linear-HDR calibrated invisible overhead silver-blue moonlight: clear coastal relief, zero water glare)
        Keyframe(
            hour = 0f,
            sunColor = floatArrayOf(0.64f, 0.74f, 0.94f),
            ambientColor = floatArrayOf(0.30f, 0.36f, 0.52f),
            skyTop = floatArrayOf(0.06f, 0.095f, 0.20f),
            skyHorizon = floatArrayOf(0.15f, 0.21f, 0.35f),
            fogColor = floatArrayOf(0.12f, 0.17f, 0.30f),
            waterShallow = floatArrayOf(0.08f, 0.28f, 0.38f),
            waterDeep = floatArrayOf(0.035f, 0.10f, 0.22f),
        ),
        // 5:15 Pre-dawn indigo & magenta-rose twilight
        Keyframe(
            hour = 5.25f,
            sunColor = floatArrayOf(0.92f, 0.46f, 0.52f),
            ambientColor = floatArrayOf(0.22f, 0.19f, 0.34f),
            skyTop = floatArrayOf(0.07f, 0.09f, 0.28f),
            skyHorizon = floatArrayOf(0.78f, 0.38f, 0.50f),
            fogColor = floatArrayOf(0.66f, 0.40f, 0.50f),
            waterShallow = floatArrayOf(0.06f, 0.26f, 0.34f),
            waterDeep = floatArrayOf(0.02f, 0.08f, 0.20f),
        ),
        // 6:15 Sunrise: soft violet zenith, rose-pink & coral-peach horizon, warm golden-coral sun
        Keyframe(
            hour = 6.25f,
            sunColor = floatArrayOf(1.0f, 0.72f, 0.54f),
            ambientColor = floatArrayOf(0.34f, 0.28f, 0.42f),
            skyTop = floatArrayOf(0.16f, 0.24f, 0.56f),
            skyHorizon = floatArrayOf(0.98f, 0.56f, 0.58f),
            fogColor = floatArrayOf(0.90f, 0.60f, 0.60f),
            waterShallow = floatArrayOf(0.08f, 0.44f, 0.48f),
            waterDeep = floatArrayOf(0.03f, 0.14f, 0.28f),
        ),
        // 7:45 Morning (crisp cerulean blue sky)
        Keyframe(
            hour = 7.75f,
            sunColor = floatArrayOf(1.0f, 0.92f, 0.82f),
            ambientColor = floatArrayOf(0.32f, 0.42f, 0.56f),
            skyTop = floatArrayOf(0.14f, 0.40f, 0.80f),
            skyHorizon = floatArrayOf(0.74f, 0.84f, 0.94f),
            fogColor = floatArrayOf(0.76f, 0.84f, 0.93f),
            waterShallow = floatArrayOf(0.025f, 0.25f, 0.36f),
            waterDeep = floatArrayOf(0.010f, 0.075f, 0.22f),
        ),
        // 12:00 Midday (rich natural cerulean zenith -> warm-white coastal horizon haze, Pacific navy ocean)
        Keyframe(
            hour = 12f,
            sunColor = floatArrayOf(1.0f, 0.98f, 0.93f),
            ambientColor = floatArrayOf(0.34f, 0.46f, 0.60f),
            skyTop = floatArrayOf(0.16f, 0.44f, 0.84f),
            skyHorizon = floatArrayOf(0.74f, 0.86f, 0.96f),
            fogColor = floatArrayOf(0.76f, 0.86f, 0.95f),
            waterShallow = floatArrayOf(0.028f, 0.28f, 0.38f),
            waterDeep = floatArrayOf(0.010f, 0.085f, 0.24f),
        ),
        // 16:45 Late afternoon warm golden light (linear-HDR calibrated)
        Keyframe(
            hour = 16.75f,
            sunColor = floatArrayOf(1.0f, 0.80f, 0.50f),
            ambientColor = floatArrayOf(0.28f, 0.35f, 0.48f),
            skyTop = floatArrayOf(0.18f, 0.34f, 0.58f),
            skyHorizon = floatArrayOf(1.0f, 0.68f, 0.40f),
            fogColor = floatArrayOf(0.92f, 0.66f, 0.40f),
            waterShallow = floatArrayOf(0.03f, 0.20f, 0.29f),
            waterDeep = floatArrayOf(0.012f, 0.065f, 0.17f),
        ),
        // 17:40 Golden-Hour Sunset: warm golden-amber horizon -> dusty apricot -> muted slate-blue zenith
        Keyframe(
            hour = 17.65f,
            sunColor = floatArrayOf(1.0f, 0.70f, 0.38f),
            ambientColor = floatArrayOf(0.26f, 0.30f, 0.44f),
            skyTop = floatArrayOf(0.22f, 0.34f, 0.54f),
            skyHorizon = floatArrayOf(1.0f, 0.64f, 0.34f),
            fogColor = floatArrayOf(0.96f, 0.60f, 0.32f),
            waterShallow = floatArrayOf(0.06f, 0.24f, 0.26f),
            waterDeep = floatArrayOf(0.035f, 0.09f, 0.13f),
        ),
        // 18:10 Sun kissing/slipping below horizon: warm coral-amber horizon & cool slate-indigo upper sky
        Keyframe(
            hour = 18.17f,
            sunColor = floatArrayOf(1.0f, 0.58f, 0.28f),
            ambientColor = floatArrayOf(0.18f, 0.22f, 0.34f),
            skyTop = floatArrayOf(0.16f, 0.24f, 0.42f),
            skyHorizon = floatArrayOf(0.96f, 0.52f, 0.28f),
            fogColor = floatArrayOf(0.80f, 0.46f, 0.28f),
            waterShallow = floatArrayOf(0.045f, 0.18f, 0.22f),
            waterDeep = floatArrayOf(0.025f, 0.075f, 0.11f),
        ),
        // 18:55 Deep slate-blue dusk fading into moonlit night
        Keyframe(
            hour = 18.92f,
            sunColor = floatArrayOf(0.60f, 0.58f, 0.76f),
            ambientColor = floatArrayOf(0.26f, 0.30f, 0.44f),
            skyTop = floatArrayOf(0.085f, 0.12f, 0.25f),
            skyHorizon = floatArrayOf(0.30f, 0.26f, 0.38f),
            fogColor = floatArrayOf(0.22f, 0.20f, 0.32f),
            waterShallow = floatArrayOf(0.065f, 0.24f, 0.32f),
            waterDeep = floatArrayOf(0.03f, 0.09f, 0.19f),
        ),
        // 19:45 Moonlit Twilight
        Keyframe(
            hour = 19.75f,
            sunColor = floatArrayOf(0.62f, 0.70f, 0.90f),
            ambientColor = floatArrayOf(0.28f, 0.34f, 0.50f),
            skyTop = floatArrayOf(0.065f, 0.10f, 0.21f),
            skyHorizon = floatArrayOf(0.17f, 0.22f, 0.36f),
            fogColor = floatArrayOf(0.14f, 0.18f, 0.31f),
            waterShallow = floatArrayOf(0.075f, 0.26f, 0.36f),
            waterDeep = floatArrayOf(0.032f, 0.095f, 0.21f),
        ),
        // 24:00 Wrap to Midnight
        Keyframe(
            hour = 24f,
            sunColor = floatArrayOf(0.64f, 0.74f, 0.94f),
            ambientColor = floatArrayOf(0.30f, 0.36f, 0.52f),
            skyTop = floatArrayOf(0.06f, 0.095f, 0.20f),
            skyHorizon = floatArrayOf(0.15f, 0.21f, 0.35f),
            fogColor = floatArrayOf(0.12f, 0.17f, 0.30f),
            waterShallow = floatArrayOf(0.08f, 0.28f, 0.38f),
            waterDeep = floatArrayOf(0.035f, 0.10f, 0.22f),
        ),
    )

    private fun norm3(x: Float, y: Float, z: Float): FloatArray {
        val l = hypot(x, hypot(y, z)).coerceAtLeast(1e-5f)
        return floatArrayOf(x / l, y / l, z / l)
    }

    private fun lerp3(a: FloatArray, b: FloatArray, t: Float): FloatArray =
        floatArrayOf(
            a[0] + (b[0] - a[0]) * t,
            a[1] + (b[1] - a[1]) * t,
            a[2] + (b[2] - a[2]) * t,
        )

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = max(0f, min(1f, (x - edge0) / (edge1 - edge0)))
        return t * t * (3f - 2f * t)
    }

    fun evaluate(
        hourInput: Float,
        fogAmount: Float = 0f,
        cloudCover: Float = 0.45f,
        stormAmount: Float = 0f,
        sunOverWater: Int = 0, // 0 = both, 1 = sunrise, 2 = sunset
        snowIntensity: Float = 0f,
    ): AtmospherePreset {
        val hour = ((hourInput % 24f) + 24f) % 24f

        var k0 = KEYFRAMES[0]
        var k1 = KEYFRAMES[1]
        for (i in 0 until KEYFRAMES.lastIndex) {
            if (hour >= KEYFRAMES[i].hour && hour <= KEYFRAMES[i + 1].hour) {
                k0 = KEYFRAMES[i]
                k1 = KEYFRAMES[i + 1]
                break
            }
        }
        val span = (k1.hour - k0.hour).coerceAtLeast(0.001f)
        val t = smoothstep(0f, 1f, (hour - k0.hour) / span)

        // Solar arc: 6:00 sunrise, 12:00 high, 18:00 sunset (+X is oceanward, +Z is forward)
        // Azimuth ~25 deg oceanward (+0.43, +0.90) keeps BOTH the rising/setting sun orb
        // and the coastal highway/cliffs framed inside tall portrait phone screens (~16 deg half-FOV).
        val angle = ((hour - 6f) / 24f) * (2.0 * PI)
        val sunElev = sin(angle).toFloat()
        val sunHoriz = cos(angle).toFloat()
        val sunX = when (sunOverWater) {
            2 -> -sunHoriz * 0.34f
            0 -> (0.18f + 0.82f * sunHoriz * sunHoriz) * 0.34f
            else -> sunHoriz * 0.34f
        }
        val sunDir = norm3(sunX, sunElev, 0.94f)
        val moonDir = norm3(0f, -1f, 0f)

        // Tighter real-time horizon bell curve [0..1] (~17:23..18:28 / ~05:32..06:37),
        // peaking right as the sun approaches and crosses the ocean waterline (~17:51..18:02)
        val isMorning = hour in 3.0f..11.0f
        val isEvening = hour in 14.0f..22.0f
        val eventOverWater = sunOverWater == 0 || (sunOverWater == 1 && isMorning) || (sunOverWater == 2 && isEvening)
        // Smoothly hide the solar disc/corona in the sky when the user turned off that event (keeps warm sky lighting)
        val sunOrbVis = when (sunOverWater) {
            1 -> smoothstep(-0.15f, 0.15f, sunHoriz)
            2 -> smoothstep(-0.15f, 0.15f, -sunHoriz)
            else -> 1f
        }
        val horizonBand = smoothstep(-0.12f, -0.01f, sunElev) * (1f - smoothstep(0.04f, 0.16f, sunElev))
        val sunFocusWeight = if (eventOverWater) horizonBand else 0f

        // Direct solar light fades cleanly to 0 at sunElev = -0.10, then hands off silently to a soft
        // high-angle cool silver-blue night key light (sculpts cliffs, road & surf with zero water glare)
        val isSunLight = sunElev >= -0.10f
        val nightLightDir = norm3(-0.32f, 0.64f, 0.70f)
        val lightDir = if (isSunLight) sunDir else nightLightDir
        val dayKeyGain = smoothstep(-0.10f, 0.03f, sunElev)
        val nightKeyGain = smoothstep(-0.12f, -0.26f, sunElev) * 0.76f
        val keyGain = if (isSunLight) dayKeyGain else nightKeyGain

        val nightAmount = smoothstep(0.02f, -0.22f, sunElev)

        var sunColor = lerp3(k0.sunColor, k1.sunColor, t) * keyGain
        var ambientColor = lerp3(k0.ambientColor, k1.ambientColor, t)
        var skyTop = lerp3(k0.skyTop, k1.skyTop, t)
        var skyHorizon = lerp3(k0.skyHorizon, k1.skyHorizon, t)
        var fogColor = lerp3(k0.fogColor, k1.fogColor, t)
        var waterShallow = lerp3(k0.waterShallow, k1.waterShallow, t)
        var waterDeep = lerp3(k0.waterDeep, k1.waterDeep, t)
        var fogDensity = 0.00032f

        // Overcast / Stormy lighting & palette modulation
        val overcastT = smoothstep(0.50f, 0.95f, cloudCover)
        if (overcastT > 0.01f || stormAmount > 0.01f) {
            val slateDay = lerp3(floatArrayOf(0.55f, 0.60f, 0.66f), floatArrayOf(0.24f, 0.27f, 0.31f), stormAmount)
            // Keep stormy/overcast nights clearly legible (lifted cool storm-slate instead of crushed black)
            val slateNight = lerp3(floatArrayOf(0.14f, 0.17f, 0.24f), floatArrayOf(0.11f, 0.135f, 0.19f), stormAmount)
            val overcastTint = lerp3(slateDay, slateNight, nightAmount)
            val skyBlend = max(overcastT * 0.75f, stormAmount)
            skyTop = lerp3(skyTop, overcastTint * (1f - nightAmount * 0.18f), skyBlend)
            skyHorizon = lerp3(skyHorizon, overcastTint * (1.06f + nightAmount * 0.24f), skyBlend * 0.92f)
            fogColor = lerp3(fogColor, overcastTint * (1.04f + nightAmount * 0.18f), skyBlend * 0.88f)
            // During the day clouds block direct sun strongly; at night preserve artificial moonlight for scene legibility
            val sunAtten = 1f - skyBlend * (0.78f - nightAmount * 0.50f)
            sunColor = sunColor * sunAtten
            val nightAmbTarget = lerp3(floatArrayOf(0.31f, 0.36f, 0.48f), floatArrayOf(0.28f, 0.32f, 0.42f), stormAmount)
            val ambTarget = lerp3(slateDay * 0.72f, nightAmbTarget, nightAmount)
            ambientColor = lerp3(ambientColor, ambTarget, skyBlend * 0.65f)
            val waterBlend = skyBlend * (1f - nightAmount * 0.50f)
            waterShallow = lerp3(waterShallow, overcastTint * 0.55f, waterBlend * 0.55f)
            waterDeep = lerp3(waterDeep, overcastTint * 0.30f, waterBlend * 0.45f)
            fogDensity += overcastT * 0.00035f + stormAmount * 0.00055f
        }

        val fogAmt = fogAmount.coerceIn(0f, 1f)
        if (fogAmt > 0.01f) {
            // Keep night fog moody without crushing foreground legibility or making mountains glow ghostly grey
            val mist = lerp3(floatArrayOf(0.74f, 0.79f, 0.83f), floatArrayOf(0.085f, 0.115f, 0.18f), nightAmount)
            skyTop = lerp3(skyTop, mist, 0.62f * fogAmt)
            skyHorizon = lerp3(skyHorizon, mist * (1f + nightAmount * 0.20f), 0.78f * fogAmt)
            fogColor = lerp3(fogColor, mist * (1f + nightAmount * 0.15f), 0.85f * fogAmt)
            sunColor = lerp3(sunColor, mist, 0.42f * fogAmt * (1f - nightAmount * 0.70f))
            val fogAmbTarget = lerp3(mist * 0.65f, floatArrayOf(0.25f, 0.30f, 0.42f), nightAmount)
            ambientColor = lerp3(ambientColor, fogAmbTarget, 0.40f * fogAmt)
            waterShallow = lerp3(waterShallow, mist * 0.6f, 0.35f * fogAmt * (1f - nightAmount * 0.50f))
            fogDensity += (0.00235f - fogDensity) * fogAmt
        }

        val snowT = snowIntensity.coerceIn(0f, 1f)
        if (snowT > 0.01f) {
            val snowSkyBlend = smoothstep(0.01f, 0.22f, snowT)
            // Snowy nights reflect skyglow off the snowpack: keep winter night sky & lighting crisp and legible
            val winterSky = lerp3(floatArrayOf(0.62f, 0.65f, 0.70f), floatArrayOf(0.14f, 0.175f, 0.25f), nightAmount)
            val winterFog = lerp3(floatArrayOf(0.72f, 0.75f, 0.80f), floatArrayOf(0.18f, 0.22f, 0.31f), nightAmount)
            skyTop = lerp3(skyTop, winterSky, snowSkyBlend)
            skyHorizon = lerp3(skyHorizon, winterFog, snowSkyBlend * 0.96f)
            fogColor = lerp3(fogColor, winterFog, snowSkyBlend * 0.94f)
            // Do not double-crush moonlight on snowy nights; lift gently so snow, terrain, and road read clearly
            val snowSunAtten = 1f - snowT * 0.75f * (1f - nightAmount)
            sunColor = sunColor * (snowSunAtten * (1f + nightAmount * 0.28f))
            val snowAmbTarget = lerp3(winterSky * 0.76f, floatArrayOf(0.34f, 0.39f, 0.50f), nightAmount)
            ambientColor = lerp3(ambientColor, snowAmbTarget, snowSkyBlend * 0.78f)
            val snowWaterBlend = snowT * (1f - nightAmount * 0.55f)
            waterShallow = lerp3(waterShallow, winterSky * 0.42f, snowWaterBlend * 0.45f)
            waterDeep = lerp3(waterDeep, winterSky * 0.22f, snowWaterBlend * 0.40f)
            fogDensity += snowT * 0.00072f
        }

        return AtmospherePreset(
            name = "Dynamic",
            sunDir = sunDir,
            lightDir = lightDir,
            moonDir = moonDir,
            sunColor = sunColor,
            ambientColor = ambientColor,
            skyTop = skyTop,
            skyHorizon = skyHorizon,
            fogColor = fogColor,
            fogDensity = fogDensity,
            waterShallow = waterShallow,
            waterDeep = waterDeep,
            nightAmount = nightAmount,
            cloudCover = cloudCover,
            stormAmount = stormAmount,
            sunFocusWeight = sunFocusWeight,
            snowIntensity = snowT,
            sunOrbVis = sunOrbVis,
        )
    }

    private operator fun FloatArray.times(s: Float): FloatArray =
        floatArrayOf(this[0] * s, this[1] * s, this[2] * s)

    val MIDDAY: AtmospherePreset get() = evaluate(12f, 0f)
}
