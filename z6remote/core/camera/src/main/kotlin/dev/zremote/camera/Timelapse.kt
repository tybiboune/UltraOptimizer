package dev.zremote.camera

import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Timelapse réglé par durées (bloc 2.1) : durée de l'événement ([eventMin], 0 : jusqu'à l'arrêt) et de la vidéo
 * ([videoS]) à [fps] images par seconde donnent l'intervalle et le nombre de vues ; [manualS] : intervalle choisi à la
 * main (la vidéo en découle).
 */
data class TimelapseSetup(val eventMin: Int = 60, val videoS: Int = 10, val fps: Int = 25, val manualS: Double? = null) {
    /** Intervalle (s) : événement ÷ images de la vidéo, au moins 1 s ; sans fin : 5 s, ou l'intervalle choisi. */
    val intervalS: Double get() = manualS ?: if (eventMin > 0) maxOf(1.0, eventMin * 60.0 / (videoS * fps)) else 5.0

    /** Vues (0 : jusqu'à l'arrêt). */
    val count: Int get() = if (eventMin > 0) (eventMin * 60 / intervalS).roundToInt().coerceAtLeast(2) else 0

    /** Durée de la vidéo obtenue (s), null sans fin. */
    val videoLengthS: Double? get() = count.takeIf { it > 0 }?.let { it.toDouble() / fps }

    fun plan(startDelayMs: Long = 0): IntervalPlan = IntervalPlan((intervalS * 1000).roundToLong(), count, startDelayMs)

    /** Intervalle d'un cran plus court ([dir] < 0) ou plus long, parmi [INTERVALS]. */
    fun nudged(dir: Int): TimelapseSetup {
        val cur = intervalS
        val next = if (dir > 0) INTERVALS.firstOrNull { it > cur + 1e-6 } ?: INTERVALS.last()
            else INTERVALS.lastOrNull { it < cur - 1e-6 } ?: INTERVALS.first()
        return copy(manualS = next.toDouble())
    }

    companion object {
        /** Durées d'événement (min), 0 : jusqu'à l'arrêt. */
        val EVENTS = listOf(10, 30, 60, 120, 240, 480, 0)
        val VIDEOS = listOf(5, 10, 15, 20, 30, 60)
        val FPS = listOf(24, 25, 30)
        val INTERVALS = listOf(1, 2, 3, 4, 5, 6, 8, 10, 12, 15, 20, 25, 30, 45, 60, 90, 120, 180, 300, 600)

        /** Intervalle minimal (s, entier) pour une pose de [exposureS] : pose + 1 s, pose doublée avec réduction du bruit (bloc 2.5). */
        fun minIntervalS(exposureS: Double, longNr: Boolean): Int = ceil(exposureS * (if (longNr) 2 else 1) + 1).toInt()

        /**
         * Lignes propres au timelapse dans le contrôle avant départ : pose plus longue que l'intervalle (rouge, avec
         * l'intervalle mini et sa correction) ; mode A, P ou S sans « suit la lumière » (orange : risque de
         * scintillement, avec la proposition) ; « suit la lumière » quand le boîtier refuse le mode M à distance (rouge).
         * [program] : mode du boîtier (1 M, 2 P, 3 A, 4 S) ; [exposureS] : vitesse réglée en M ou S, sinon null.
         */
        fun checks(intervalS: Double, exposureS: Double?, longNr: Boolean, program: Long?, follow: Boolean, canSetM: Boolean): List<PreflightCheck> {
            val out = mutableListOf<PreflightCheck>()
            if (exposureS != null) {
                val min = minIntervalS(exposureS, longNr)
                if (min > intervalS + 1e-6) out += PreflightCheck("tl_interval", CheckLevel.BLOCKING,
                    Tr.t("pf.tl_pose_long", secs(exposureS), secs(intervalS)),
                    Tr.t(if (longNr) "pf.tl_min_nr" else "pf.tl_min", min), fix = Tr.t("pf.tl_set_interval", min))
            }
            val manual = program == 1L
            if (!follow && program != null && !manual) out += PreflightCheck("tl_follow", CheckLevel.ADJUSTED,
                Tr.t("pf.tl_flicker", PropFormat.format(dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE, dev.zremote.ptp.PtpValue.Num(program))), Tr.t("pf.tl_flicker_detail"), fix = Tr.t("pf.tl_follow"))
            if (follow && !manual && !canSetM) out += PreflightCheck("tl_mode", CheckLevel.BLOCKING, Tr.t("pf.tl_m_refused"),
                Tr.t("pf.tl_m_refused_detail"), override = Tr.t("pf.done"))
            return out
        }

        /** « 15 », « 2.5 » (secondes). */
        fun secs(s: Double): String = if (kotlin.math.abs(s - s.roundToLong()) < 0.05) s.roundToLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", s)
    }
}
