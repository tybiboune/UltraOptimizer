package dev.zremote.camera

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

enum class SunEvent { SUNRISE, SUNSET }

/** Moments du jour pour la photo ; null quand le soleil ne passe pas la hauteur voulue (été ou hiver polaires). */
data class SunDay(
    val sunrise: ZonedDateTime?, val sunset: ZonedDateTime?,
    val goldenMorningEnd: ZonedDateTime?, val goldenEveningStart: ZonedDateTime?,
    val blueMorningStart: ZonedDateTime?, val blueMorningEnd: ZonedDateTime?,
    val blueEveningStart: ZonedDateTime?, val blueEveningEnd: ZonedDateTime?,
    /** Jour civil du calendrier. */
    val date: LocalDate? = null,
)

/** [age] 0 → 1 sur un cycle (0,5 : pleine lune) ; [lit] part éclairée du disque. */
data class MoonPhase(val age: Double, val lit: Double) {
    val waxing get() = age < .5
}

/**
 * Lever et coucher du soleil (algorithme du NOAA, zénith 90,833° : réfraction et disque solaire).
 * Précision de l'ordre de la minute aux latitudes habitées. null pendant le jour ou la nuit polaire.
 */
object Sun {
    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)

    fun eventUtc(date: LocalDate, latitude: Double, longitude: Double, event: SunEvent): ZonedDateTime? =
        crossing(date, latitude, longitude, -0.833, event == SunEvent.SUNRISE)

    /**
     * Instant (UTC) où le soleil passe la hauteur [altitude] (degrés) en montant ([rising]) ou en descendant, le jour
     * [date] (jour solaire autour du midi local). Deux passes : déclinaison et équation du temps recalculées à l'heure
     * trouvée. null si le soleil ne passe pas cette hauteur ce jour-là.
     */
    fun crossing(date: LocalDate, latitude: Double, longitude: Double, altitude: Double, rising: Boolean): ZonedDateTime? {
        var minutes = 720 - 4 * longitude
        repeat(2) {
            val gamma = 2 * Math.PI / 365 * (date.dayOfYear - 1 + (minutes / 60 - 12) / 24)
            val eqTime = 229.18 * (0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) - 0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma))
            val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) - 0.006758 * cos(2 * gamma) +
                0.000907 * sin(2 * gamma) - 0.002697 * cos(3 * gamma) + 0.00148 * sin(3 * gamma)
            val cosHa = cos(rad(90 - altitude)) / (cos(rad(latitude)) * cos(decl)) - tan(rad(latitude)) * tan(decl)
            if (cosHa < -1 || cosHa > 1) return null
            val ha = deg(acos(cosHa))
            minutes = 720 - 4 * (longitude + if (rising) ha else -ha) - eqTime
        }
        return date.atStartOfDay(ZoneOffset.UTC).plusSeconds((minutes * 60).toLong())
    }

    /**
     * Calendrier photo d'un jour : lever et coucher, heures dorées (soleil sous 6°) et heures bleues (de −4° à −8°),
     * dans le fuseau [zone].
     */
    fun day(date: LocalDate, latitude: Double, longitude: Double, zone: java.time.ZoneId): SunDay {
        fun at(alt: Double, rising: Boolean) = crossing(date, latitude, longitude, alt, rising)?.withZoneSameInstant(zone)
        return SunDay(
            sunrise = at(-0.833, true), sunset = at(-0.833, false),
            goldenMorningEnd = at(GOLDEN, true), goldenEveningStart = at(GOLDEN, false),
            blueMorningStart = at(BLUE_LOW, true), blueMorningEnd = at(BLUE_HIGH, true),
            blueEveningStart = at(BLUE_HIGH, false), blueEveningEnd = at(BLUE_LOW, false), date = date,
        )
    }

    /** Phase de la lune : âge (0 = nouvelle, 0,5 = pleine, 1 = nouvelle) et part éclairée (0–1). */
    fun moon(at: java.time.Instant): MoonPhase {
        val days = (at.epochSecond - KNOWN_NEW_MOON) / 86_400.0
        val age = ((days / SYNODIC) % 1 + 1) % 1
        return MoonPhase(age, (1 - cos(2 * Math.PI * age)) / 2)
    }

    private const val GOLDEN = 6.0
    private const val BLUE_HIGH = -4.0
    private const val BLUE_LOW = -8.0
    private const val SYNODIC = 29.530588853
    /** Nouvelle lune du 6 janvier 2000 à 18 h 14 UTC. */
    private const val KNOWN_NEW_MOON = 947_182_440L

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
