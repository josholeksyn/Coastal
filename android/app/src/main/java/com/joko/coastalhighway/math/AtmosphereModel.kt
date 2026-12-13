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
        // 0:00 Midnight
        Keyframe(
            hour = 0f,
            sunColor = floatArrayOf(0.28f, 0.36f, 0.56f), // moonlight
            ambientColor = floatArrayOf(0.08f, 0.11f, 0.20f),
            skyTop = floatArrayOf(0.015f, 0.025f, 0.065f),
            skyHorizon = floatArrayOf(0.045f, 0.075f, 0.145f),
            fogColor = floatArrayOf(0.04f, 0.065f, 0.125f),
            waterShallow = floatArrayOf(0.02f, 0.14f, 0.20f),
            waterDeep = floatArrayOf(0.008f, 0.04f, 0.10f),
        ),
        // 5:30 Pre-dawn
        Keyframe(
            hour = 5.5f,
            sunColor = floatArrayOf(0.95f, 0.52f, 0.36f),
            ambientColor = floatArrayOf(0.24f, 0.22f, 0.34f),
            skyTop = floatArrayOf(0.10f, 0.14f, 0.34f),
            skyHorizon = floatArrayOf(0.82f, 0.44f, 0.38f),
            fogColor = floatArrayOf(0.62f, 0.42f, 0.44f),
            waterShallow = floatArrayOf(0.05f, 0.34f, 0.38f),
            waterDeep = floatArrayOf(0.02f, 0.10f, 0.22f),
        ),
        // 7:30 Morning
        Keyframe(
            hour = 7.5f,
            sunColor = floatArrayOf(1.0f, 0.90f, 0.78f),
            ambientColor = floatArrayOf(0.32f, 0.40f, 0.52f),
            skyTop = floatArrayOf(0.08f, 0.34f, 0.74f),
            skyHorizon = floatArrayOf(0.64f, 0.78f, 0.90f),
            fogColor = floatArrayOf(0.68f, 0.79f, 0.89f),
            waterShallow = floatArrayOf(0.04f, 0.58f, 0.56f),
            waterDeep = floatArrayOf(0.01f, 0.19f, 0.34f),
        ),
        // 12:00 Midday
        Keyframe(
            hour = 12f,
            sunColor = floatArrayOf(1.0f, 0.97f, 0.91f),
            ambientColor = floatArrayOf(0.35f, 0.45f, 0.57f),
            skyTop = floatArrayOf(0.05f, 0.38f, 0.80f),
            skyHorizon = floatArrayOf(0.56f, 0.79f, 0.96f),
            fogColor = floatArrayOf(0.64f, 0.82f, 0.95f),
            waterShallow = floatArrayOf(0.04f, 0.66f, 0.62f),
            waterDeep = floatArrayOf(0.01f, 0.22f, 0.38f),
        ),
        // 17:15 Golden Hour
        Keyframe(
            hour = 17.25f,
            sunColor = floatArrayOf(1.0f, 0.72f, 0.42f),
            ambientColor = floatArrayOf(0.34f, 0.30f, 0.40f),
            skyTop = floatArrayOf(0.14f, 0.28f, 0.56f),
            skyHorizon = floatArrayOf(0.94f, 0.62f, 0.38f),
            fogColor = floatArrayOf(0.84f, 0.58f, 0.44f),
            waterShallow = floatArrayOf(0.06f, 0.48f, 0.48f),
            waterDeep = floatArrayOf(0.03f, 0.15f, 0.28f),
        ),
        // 18:30 Sunset / Dusk
        Keyframe(
            hour = 18.5f,
            sunColor = floatArrayOf(0.98f, 0.46f, 0.28f),
            ambientColor = floatArrayOf(0.26f, 0.20f, 0.34f),
            skyTop = floatArrayOf(0.10f, 0.14f, 0.34f),
            skyHorizon = floatArrayOf(0.92f, 0.42f, 0.32f),
            fogColor = floatArrayOf(0.66f, 0.38f, 0.36f),
            waterShallow = floatArrayOf(0.06f, 0.30f, 0.34f),
            waterDeep = floatArrayOf(0.03f, 0.10f, 0.20f),
        ),
        // 19:45 Twilight
        Keyframe(
            hour = 19.75f,
            sunColor = floatArrayOf(0.34f, 0.38f, 0.58f),
            ambientColor = floatArrayOf(0.11f, 0.14f, 0.24f),
            skyTop = floatArrayOf(0.025f, 0.04f, 0.11f),
            skyHorizon = floatArrayOf(0.12f, 0.14f, 0.26f),
            fogColor = floatArrayOf(0.09f, 0.11f, 0.20f),
            waterShallow = floatArrayOf(0.025f, 0.16f, 0.23f),
            waterDeep = floatArrayOf(0.01f, 0.05f, 0.12f),
        ),
        // 24:00 Wrap to Midnight
        Keyframe(
            hour = 24f,
            sunColor = floatArrayOf(0.28f, 0.36f, 0.56f),
            ambientColor = floatArrayOf(0.08f, 0.11f, 0.20f),
            skyTop = floatArrayOf(0.015f, 0.025f, 0.065f),
            skyHorizon = floatArrayOf(0.045f, 0.075f, 0.145f),
            fogColor = floatArrayOf(0.04f, 0.065f, 0.125f),
            waterShallow = floatArrayOf(0.02f, 0.14f, 0.20f),
            waterDeep = floatArrayOf(0.008f, 0.04f, 0.10f),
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
        isFoggy: Boolean = false,
        cloudCover: Float = 0.45f,
        stormAmount: Float = 0f,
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

        // Solar arc: 6:00 sunrise (+X oceanward/horizon), 12:00 high, 18:00 sunset
        val angle = ((hour - 6f) / 24f) * (2.0 * PI)
        val sunElev = sin(angle).toFloat()
        val sunHoriz = cos(angle).toFloat()
        val sunDir = norm3(sunHoriz * 0.85f, sunElev, 0.45f)
        val moonDir = norm3(-sunHoriz * 0.72f, max(0.18f, -sunElev * 0.85f), 0.55f)
        val lightDir = if (sunElev > -0.04f) sunDir else moonDir

        val nightAmount = smoothstep(0.05f, -0.22f, sunElev)

        var sunColor = lerp3(k0.sunColor, k1.sunColor, t)
        var ambientColor = lerp3(k0.ambientColor, k1.ambientColor, t)
        var skyTop = lerp3(k0.skyTop, k1.skyTop, t)
        var skyHorizon = lerp3(k0.skyHorizon, k1.skyHorizon, t)
        var fogColor = lerp3(k0.fogColor, k1.fogColor, t)
        var waterShallow = lerp3(k0.waterShallow, k1.waterShallow, t)
        var waterDeep = lerp3(k0.waterDeep, k1.waterDeep, t)
        var fogDensity = 0.00072f

        // Overcast / Stormy lighting & palette modulation
        val overcastT = smoothstep(0.50f, 0.95f, cloudCover)
        if (overcastT > 0.01f || stormAmount > 0.01f) {
            val slateDay = lerp3(floatArrayOf(0.55f, 0.60f, 0.66f), floatArrayOf(0.24f, 0.28f, 0.34f), stormAmount)
            val slateNight = floatArrayOf(0.04f, 0.055f, 0.09f)
            val overcastTint = lerp3(slateDay, slateNight, nightAmount)
            val skyBlend = max(overcastT * 0.65f, stormAmount * 0.85f)
            skyTop = lerp3(skyTop, overcastTint, skyBlend)
            skyHorizon = lerp3(skyHorizon, overcastTint * 1.08f, skyBlend * 0.85f)
            fogColor = lerp3(fogColor, overcastTint * 1.05f, skyBlend * 0.80f)
            sunColor = sunColor * (1f - skyBlend * 0.62f)
            ambientColor = lerp3(ambientColor, overcastTint * 0.72f, skyBlend * 0.55f)
            waterShallow = lerp3(waterShallow, overcastTint * 0.55f, skyBlend * 0.55f)
            waterDeep = lerp3(waterDeep, overcastTint * 0.30f, skyBlend * 0.45f)
            fogDensity += overcastT * 0.00035f + stormAmount * 0.00055f
        }

        if (isFoggy) {
            val mist = lerp3(floatArrayOf(0.74f, 0.79f, 0.83f), floatArrayOf(0.09f, 0.12f, 0.18f), nightAmount)
            skyTop = lerp3(skyTop, mist, 0.65f)
            skyHorizon = lerp3(skyHorizon, mist, 0.75f)
            fogColor = lerp3(fogColor, mist, 0.80f)
            sunColor = lerp3(sunColor, mist, 0.35f)
            ambientColor = lerp3(ambientColor, mist * 0.65f, 0.40f)
            waterShallow = lerp3(waterShallow, mist * 0.6f, 0.35f)
            fogDensity = 0.0024f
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
        )
    }

    private operator fun FloatArray.times(s: Float): FloatArray =
        floatArrayOf(this[0] * s, this[1] * s, this[2] * s)

    val MIDDAY: AtmospherePreset get() = evaluate(12f, false)
}
