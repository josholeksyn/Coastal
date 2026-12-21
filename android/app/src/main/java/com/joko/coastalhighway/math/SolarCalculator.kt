package com.joko.coastalhighway.math

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * Pure Kotlin sunrise/sunset calculator (NOAA/Zenith 90.833 deg official sunrise/sunset).
 * Zero external dependencies.
 */
object SolarCalculator {
    data class SunTimes(
        val sunriseHour: Float,
        val sunsetHour: Float,
    )

    private const val OFFICIAL_ZENITH_DEG = 90.8333

    private fun deg2rad(d: Double) = d * PI / 180.0
    private fun rad2deg(r: Double) = r * 180.0 / PI

    private fun normalizeDeg(angle: Double): Double {
        var a = angle % 360.0
        if (a < 0.0) a += 360.0
        return a
    }

    private fun computeEventUtcHour(
        dayOfYear: Int,
        latitude: Double,
        longitude: Double,
        isSunrise: Boolean,
    ): Double? {
        val lngHour = longitude / 15.0
        val t = dayOfYear + ((if (isSunrise) 6.0 else 18.0) - lngHour) / 24.0
        val m = 0.9856 * t - 3.289
        var l = m + 1.916 * sin(deg2rad(m)) + 0.020 * sin(deg2rad(2.0 * m)) + 282.634
        l = normalizeDeg(l)

        var ra = rad2deg(atan(0.91764 * tan(deg2rad(l))))
        ra = normalizeDeg(ra)
        val lQuadrant = floor(l / 90.0) * 90.0
        val raQuadrant = floor(ra / 90.0) * 90.0
        ra = (ra + (lQuadrant - raQuadrant)) / 15.0

        val sinDec = 0.39782 * sin(deg2rad(l))
        val cosDec = cos(kotlin.math.asin(sinDec))
        val cosH = (cos(deg2rad(OFFICIAL_ZENITH_DEG)) - sinDec * sin(deg2rad(latitude))) /
            (cosDec * cos(deg2rad(latitude)))

        if (cosH > 1.0 || cosH < -1.0) return null // Polar night / midnight sun

        var h = if (isSunrise) 360.0 - rad2deg(acos(cosH)) else rad2deg(acos(cosH))
        h /= 15.0

        val localMeanTime = h + ra - 0.06571 * t - 6.622
        var utc = (localMeanTime - lngHour) % 24.0
        if (utc < 0.0) utc += 24.0
        return utc
    }

    fun calculate(
        latitude: Double,
        longitude: Double,
        timeZone: TimeZone = TimeZone.getDefault(),
        calendar: Calendar = Calendar.getInstance(timeZone),
    ): SunTimes {
        val dayOfYear = calendar.get(Calendar.DAY_OF_YEAR)
        val tzOffsetHours = timeZone.getOffset(calendar.timeInMillis) / 3_600_000.0
        val riseUtc = computeEventUtcHour(dayOfYear, latitude, longitude, isSunrise = true) ?: 6.0
        val setUtc = computeEventUtcHour(dayOfYear, latitude, longitude, isSunrise = false) ?: 18.0
        var riseLocal = (riseUtc + tzOffsetHours) % 24.0
        if (riseLocal < 0.0) riseLocal += 24.0
        var setLocal = (setUtc + tzOffsetHours) % 24.0
        if (setLocal < 0.0) setLocal += 24.0
        return SunTimes(riseLocal.toFloat(), setLocal.toFloat())
    }

    /**
     * Maps real local clock hour onto AtmosphereModel's canonical solar arc where:
     *   sunrise -> 6.0, solar noon -> 12.0, sunset -> 18.0, midnight -> 0.0/24.0
     */
    fun mapClockHourToSolarHour(clockHour: Float, sunTimes: SunTimes): Float {
        val h = ((clockHour % 24f) + 24f) % 24f
        val rise = sunTimes.sunriseHour.coerceIn(2f, 10.5f)
        val set = sunTimes.sunsetHour.coerceIn(13.5f, 22f)
        return if (h in rise..set) {
            6f + ((h - rise) / (set - rise).coerceAtLeast(0.1f)) * 12f
        } else {
            val nightLen = (24f - (set - rise)).coerceAtLeast(0.1f)
            val pastSet = if (h > set) h - set else (h + 24f) - set
            (18f + (pastSet / nightLen) * 12f) % 24f
        }
    }
}
