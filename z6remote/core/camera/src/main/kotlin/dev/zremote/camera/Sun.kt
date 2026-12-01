package dev.zremote.camera

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

enum class SunEvent { SUNRISE, SUNSET }

/**
 * Lever et coucher du soleil (algorithme du NOAA, zénith 90,833° : réfraction et disque solaire).
 * Précision de l'ordre de la minute aux latitudes habitées. null pendant le jour ou la nuit polaire.
 */
object Sun {
    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)

    fun eventUtc(date: LocalDate, latitude: Double, longitude: Double, event: SunEvent): ZonedDateTime? {
        val n = date.dayOfYear
        val gamma = 2 * Math.PI / 365 * (n - 1 + 0.5)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) - 0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma))
        val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) - 0.006758 * cos(2 * gamma) +
            0.000907 * sin(2 * gamma) - 0.002697 * cos(3 * gamma) + 0.00148 * sin(3 * gamma)
        val cosHa = cos(rad(90.833)) / (cos(rad(latitude)) * cos(decl)) - tan(rad(latitude)) * tan(decl)
        if (cosHa < -1 || cosHa > 1) return null
        val ha = deg(acos(cosHa))
        val minutes = when (event) {
            SunEvent.SUNRISE -> 720 - 4 * (longitude + ha) - eqTime
            SunEvent.SUNSET -> 720 - 4 * (longitude - ha) - eqTime
        }
        return date.atStartOfDay(ZoneOffset.UTC).plusSeconds((minutes * 60).toLong())
    }

    /** Hauteur du soleil (degrés) à un instant donné, pour information. */
    fun elevation(at: ZonedDateTime, latitude: Double, longitude: Double): Double {
        val utc = at.withZoneSameInstant(ZoneOffset.UTC)
        val gamma = 2 * Math.PI / 365 * (utc.dayOfYear - 1 + (utc.hour - 12) / 24.0)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) - 0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma))
        val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) - 0.006758 * cos(2 * gamma) +
            0.000907 * sin(2 * gamma) - 0.002697 * cos(3 * gamma) + 0.00148 * sin(3 * gamma)
        val tst = utc.hour * 60 + utc.minute + utc.second / 60.0 + eqTime + 4 * longitude
        val ha = rad(tst / 4 - 180)
        val cosZen = sin(rad(latitude)) * sin(decl) + cos(rad(latitude)) * cos(decl) * cos(ha)
        return 90 - deg(acos(cosZen.coerceIn(-1.0, 1.0)))
    }

}
