package dev.zremote.camera

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Netteté des étoiles sur une image de visée (ARGB) : pour les points les plus brillants (maxima locaux séparés), écart
 * entre le pic et la moyenne de son voisinage. Une étoile nette est petite et brillante : pic haut, voisinage sombre ;
 * floue, elle s'étale. 0 sans point lumineux.
 */
object StarSharpness {
    private const val STARS = 6
    private const val R = 4

    fun score(px: IntArray, w: Int, h: Int): Double {
        if (w <= 2 * R || h <= 2 * R) return 0.0
        val l = IntArray(w * h) { ImageAnalysis.luma(px[it]) }
        // Candidats : maxima locaux (3 × 3) au-dessus du fond, du plus brillant au moins brillant
        val sorted = l.sortedArray()
        val floor = sorted[sorted.size / 2] + 12
        val peaks = mutableListOf<Int>()
        for (y in R until h - R) for (x in R until w - R) {
            val i = y * w + x; val v = l[i]
            if (v < floor) continue
            var top = true
            for (dy in -1..1) for (dx in -1..1) if ((dx != 0 || dy != 0) && l[i + dy * w + dx] > v) top = false
            if (top) peaks += i
        }
        peaks.sortByDescending { l[it] }
        val kept = mutableListOf<Int>()
        for (p in peaks) {
            if (kept.size == STARS) break
            if (kept.none { k -> abs(k % w - p % w) <= 2 * R && abs(k / w - p / w) <= 2 * R }) kept += p
        }
        if (kept.isEmpty()) return 0.0
        return kept.sumOf { p ->
            var sum = 0; var n = 0
            for (dy in -R..R) for (dx in -R..R) { sum += l[p + dy * w + dx]; n++ }
            (l[p] - sum.toDouble() / n).coerceAtLeast(0.0)
        } / kept.size
    }
}

/**
 * Point sur l'infini de nuit (bloc 4.2) : butée infini ([drive] en pas, positif vers l'infini ; faux en butée), puis
 * réglage fin vers le proche, pas à pas, en mesurant la netteté des étoiles ([sharpness], null si la visée manque) ;
 * l'objectif revient au meilleur pas. Beaucoup d'objectifs vont au-delà de l'infini : la butée n'est pas le point.
 */
class InfinityFocus(
    private val drive: suspend (steps: Int) -> Boolean,
    private val sharpness: suspend () -> Double?,
    private val coarse: Int = 2_000,
    private val fine: Int = 40,
    private val maxFine: Int = 40,
) {
    /** Issue : [found] si une étoile a été mesurée, [best] sa netteté, [stepsFromEnd] pas fins depuis la butée. */
    data class Result(val found: Boolean, val best: Double, val stepsFromEnd: Int)

    /** [progress] : part faite (0..1) et netteté relative au meilleur (0..1), null pendant la butée. */
    suspend fun run(progress: (Float, Double?) -> Unit = { _, _ -> }): Result {
        progress(0f, null)
        var k = 0
        while (k < 50 && drive(coarse)) k++
        var best = sharpness() ?: 0.0
        var bestAt = 0
        var at = 0
        var falling = 0
        while (at < maxFine) {
            if (!drive(-fine)) break
            at++
            val s = sharpness() ?: continue
            if (s > best) { best = s; bestAt = at; falling = 0 } else if (best > 0 && s < best * 0.9) falling++
            progress(at.toFloat() / maxFine, if (best > 0) s / best else null)
            if (falling >= 4 && at - bestAt >= 4) break
        }
        if (at > bestAt) drive((at - bestAt) * fine)
        progress(1f, 1.0)
        return Result(best > 0, best, bestAt)
    }
}

/**
 * Test haute ISO de nuit (bloc 4.3) : une vue d'essai courte à très haute ISO, même ouverture ; son écart au bon
 * niveau d'exposition (médiane de luminance) corrige la règle ISO × durée constante pour donner la durée à chaque ISO.
 */
object IsoTest {
    const val TEST_ISO = 51_200
    const val TEST_S = 4.0
    val ISOS = listOf(100, 200, 400, 800, 1600, 3200, 6400)
    /** Médiane visée pour un ciel de nuit (luminance 0..255, un peu sous le milieu). */
    const val TARGET = 96

    private fun lin(l: Double): Double { val v = l / 255.0; return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }

    /** Écart d'exposition de la vue d'essai (IL, positif : trop claire), borné à ±5. */
    fun errorEv(h: Histogram): Double {
        if (h.total == 0) return 0.0
        var acc = 0; var med = 0
        for (i in 0..255) { acc += h.luma[i]; if (acc * 2 >= h.total) { med = i; break } }
        return log2(lin(maxOf(med, 2).toDouble()) / lin(TARGET.toDouble())).coerceIn(-5.0, 5.0)
    }

    /** Durée (s) à [iso] d'après l'essai ([testIso], [testS]) et son écart [errEv]. */
    fun seconds(testIso: Int, testS: Double, iso: Int, errEv: Double): Int =
        LongExposure.whole(testS * testIso / iso / 2.0.pow(errEv))

    /** Lignes du tableau : ISO et durée, jusqu'à [LongExposure.MAX_S]. */
    fun rows(testIso: Int, testS: Double, errEv: Double): List<Pair<Int, Int>> =
        ISOS.map { it to seconds(testIso, testS, it, errEv) }.filter { it.second < LongExposure.MAX_S }

    /** Verdict de l'essai : bien exposé, ou trop sombre / trop clair de tant d'IL (compensé). */
    fun verdict(errEv: Double): String = when {
        abs(errEv) < 0.5 -> Tr.t("iso.ok")
        errEv < 0 -> Tr.t("iso.dark", LongExposure.ev(-errEv))
        else -> Tr.t("iso.bright", LongExposure.ev(errEv))
    }
}

/** Nuit (bloc 4.2) : visée sombre, et soleil sous l'horizon civil quand la position est connue. */
object Night {
    /** Médiane de luminance de la visée sous laquelle elle est jugée sombre. */
    const val DARK = 40

    fun median(h: Histogram): Int {
        var acc = 0
        for (i in 0..255) { acc += h.luma[i]; if (acc * 2 >= h.total) return i }
        return 255
    }

    fun isNight(h: Histogram?, sunElevation: Double?): Boolean =
        h != null && h.total > 0 && median(h) < DARK && (sunElevation == null || sunElevation < -6.0)

    /**
     * Ligne de nuit du contrôle avant départ (orange) : l'autofocus risque d'échouer, l'appli propose le point sur
     * l'infini ([fix]). Rien en MF.
     */
    fun check(night: Boolean, manualFocus: Boolean, sunElevation: Double?): List<PreflightCheck> =
        if (!night || manualFocus) emptyList() else listOf(PreflightCheck("long_night", CheckLevel.ADJUSTED, Tr.t("pf.night"),
            Tr.t("pf.night_detail", sunElevation?.let { Tr.t("pf.night_sun", it.roundToInt()) } ?: ""), fix = Tr.t("pf.night_fix")))
}
