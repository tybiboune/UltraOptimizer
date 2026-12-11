package dev.zremote.camera

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Réglage de la pose longue (bloc 4) : durées, saisie libre, aides (filtre ND), pose cumulée. */
object LongExposure {
    /** Crans de durée (s), jusqu'à 1 h (bloc 4.5). */
    val DURATIONS = listOf(1, 2, 4, 8, 15, 30, 60, 120, 240, 480, 900, 1800, 3600)
    /** Durée la plus longue acceptée en saisie libre (s). */
    const val MAX_S = 4 * 3600
    /** Au-delà, pose B (durée tenue par l'appli) ; en deçà, vitesse fixe du boîtier. */
    const val FIXED_MAX_S = 30

    /** Filtres ND courants : IL retirés, nom. */
    val NDS = listOf(3 to "ND8", 6 to "ND64", 10 to "ND1000", 13 to "ND8000", 15 to "ND32000")

    /** Pose cumulée : durées totales et pose de chaque vue (s). */
    val CUM_TOTALS = listOf(300, 600, 900, 1800, 3600, 7200)
    val CUM_SUBS = listOf(10, 15, 20, 30)

    /**
     * Saisie libre (bloc 4.5) : « 2:30 » (min:s), « 1:05:00 » (h:min:s), « 90 » (minutes) ; null si illisible, nulle ou
     * au-delà de [MAX_S].
     */
    fun parse(text: String): Int? {
        val parts = text.trim().split(':')
        if (parts.isEmpty() || parts.size > 3 || parts.any { it.isEmpty() || it.any { c -> !c.isDigit() } || it.length > 4 }) return null
        val n = parts.map { it.toInt() }
        if (n.size > 1 && n.drop(1).any { it >= 60 }) return null
        val s = when (n.size) { 1 -> n[0] * 60; 2 -> n[0] * 60 + n[1]; else -> n[0] * 3600 + n[1] * 60 + n[2] }
        return s.takeIf { it in 1..MAX_S }
    }

    /** « 45 s », « 4 min », « 2 min 13 », « 1 h », « 1 h 05 ». */
    fun text(seconds: Int): String = when {
        seconds >= 3600 -> (seconds / 3600).toString() + " h" + (seconds % 3600 / 60).let { if (it > 0) " %02d".format(it) else "" }
        seconds >= 60 -> (seconds / 60).toString() + " min" + (seconds % 60).let { if (it > 0) " %02d".format(it) else "" }
        else -> "$seconds s"
    }

    /** Compte à rebours « 1:23 ». */
    fun clock(seconds: Long): String = (seconds.coerceAtLeast(0)).let { s -> if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

    /** Pose B (durée tenue par l'appli) au-delà de 30 s. */
    fun bulb(seconds: Int) = seconds > FIXED_MAX_S

    /** Durée avec un filtre de [stops] IL, d'après la vitesse [measuredS] mesurée sans filtre (bloc 4.3). */
    fun withNd(measuredS: Double, stops: Int): Double = measuredS * 2.0.pow(stops)

    /** Durée de pose entière (s) pour [seconds], au moins 1 s. */
    fun whole(seconds: Double): Int = seconds.roundToInt().coerceIn(1, MAX_S)

    /** Vues de la pose cumulée : ≈ 1 s entre deux vues de [subS] s, pour [totalS] au total. */
    fun cumulativeCount(totalS: Int, subS: Int): Int = (totalS.toDouble() / (subS + 1)).roundToInt().coerceAtLeast(2)

    /** Assombrissement (IL) d'une pose arrêtée à [doneMs] au lieu de [plannedS] s. */
    fun shortfallEv(doneMs: Long, plannedS: Int): Double = if (doneMs <= 0) 0.0 else kotlin.math.log2(plannedS * 1000.0 / doneMs).coerceAtLeast(0.0)

    /**
     * Ligne propre à la pose longue dans le contrôle avant départ : mode M refusé à distance (rouge, « C'est fait » une
     * fois le sélecteur tourné ; bloc 4.1).
     */
    fun checks(needsDial: Boolean): List<PreflightCheck> =
        if (!needsDial) emptyList() else listOf(PreflightCheck("long_mode", CheckLevel.BLOCKING, Tr.t("pf.long_dial"), Tr.t("pf.long_dial_detail"), override = Tr.t("pf.done")))

    /** « 1.5 » (IL), une décimale. */
    fun ev(e: Double): String = if (abs(e - e.roundToInt()) < 0.05) e.roundToInt().toString() else String.format(java.util.Locale.ROOT, "%.1f", e)
}
