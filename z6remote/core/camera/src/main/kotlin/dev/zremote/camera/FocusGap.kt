package dev.zremote.camera

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Écart auto de l'empilement (bloc 9.2) : avant la série, la mise au point avance par petits pas et l'appli regarde, sur
 * des images de visée, de combien de pas il faut aller pour que ce qui était net ne le soit plus. Cette profondeur de
 * champ (en pas moteur) donne l'écart entre deux vues, avec un recouvrement ; la mise au point revient ensuite au départ.
 *
 * [drive] : déplacement de [steps] pas (signe : sens) ; false en butée. [cells] : netteté de chaque case d'une image de
 * visée prise après le déplacement ([FocusGap.cells]) ; null si illisible.
 */
class FocusGap(
    private val drive: suspend (steps: Int) -> Boolean,
    private val cells: suspend () -> DoubleArray?,
    /** Sens de la série : +1 vers l'infini, -1 vers le proche. */
    private val sign: Int,
    private val probe: Int = PROBE_STEP,
) {
    /** [stepPerShot] : écart retenu (pas) ; [depth] : profondeur mesurée (pas). */
    data class Result(val depth: Int, val stepPerShot: Int)

    /** Mesure ; null si la visée n'a rien de net à suivre (scène unie) ou reste nette tout du long. */
    suspend fun run(progress: (Float) -> Unit = {}): Result? {
        val ref = cells() ?: return null
        val sharp = sharpCells(ref)
        if (sharp.isEmpty()) return null
        val base = sharp.sumOf { ref[it] }
        var d = probe
        var moved = 0
        var prevAt = 0
        var prevRatio = 1.0
        var depth: Double? = null
        try {
            for (k in 1..MAX_PROBES) {
                if (k == PROBES_BEFORE_DOUBLING + 1) d *= 2          // toujours net : pas plus grands
                if (!drive(sign * d)) break
                moved += d
                progress(k.toFloat() / MAX_PROBES)
                val now = cells() ?: continue
                val ratio = sharp.sumOf { now[it] } / base
                if (ratio < LOST) {
                    // Interpolé entre les deux mesures qui encadrent le seuil
                    val t = ((prevRatio - LOST) / (prevRatio - ratio).coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)
                    depth = prevAt + t * (moved - prevAt)
                    break
                }
                prevAt = moved; prevRatio = ratio
            }
        } finally {
            if (moved > 0) drive(-sign * moved)
        }
        val dp = depth ?: return null
        return Result(dp.roundToInt().coerceAtLeast(1), (dp * OVERLAP).roundToInt().coerceIn(1, 10_000))
    }

    companion object {
        /** Pas de sonde, puis doublé si la zone reste nette. */
        const val PROBE_STEP = 20
        const val PROBES_BEFORE_DOUBLING = 6
        const val MAX_PROBES = 14
        /** Netteté résiduelle (part de celle du départ) sous laquelle la zone n'est plus nette. */
        const val LOST = 0.5
        /** Écart retenu : part de la profondeur, pour que deux vues voisines se recouvrent. */
        const val OVERLAP = 0.7
        const val COLS = 8
        const val ROWS = 6

        /** Netteté (énergie du laplacien) de chaque case d'une grille [COLS] × [ROWS]. */
        fun cells(img: Luma, cols: Int = COLS, rows: Int = ROWS): DoubleArray {
            val sum = DoubleArray(cols * rows)
            val n = IntArray(cols * rows)
            for (y in 1 until img.h - 1) {
                val r = y * img.w
                val cy = y * rows / img.h
                for (x in 1 until img.w - 1) {
                    val i = r + x
                    val l = 4 * img.px[i] - img.px[i - 1] - img.px[i + 1] - img.px[i - img.w] - img.px[i + img.w]
                    val c = cy * cols + x * cols / img.w
                    sum[c] += l.toDouble() * l; n[c]++
                }
            }
            return DoubleArray(sum.size) { if (n[it] > 0) sum[it] / n[it] else 0.0 }
        }

        /** Cases nettes au départ : au moins la moitié de la plus nette, et au-dessus du bruit. */
        fun sharpCells(c: DoubleArray): List<Int> {
            val max = c.maxOrNull() ?: return emptyList()
            if (max < MIN_SHARP) return emptyList()
            return c.indices.filter { c[it] >= max * 0.5 }
        }

        /** Énergie sous laquelle une case est du bruit ou un aplat. */
        const val MIN_SHARP = 30.0

        /** Vues pour couvrir [range] pas avec un écart de [step] (la première et la dernière comprises), 2 à 500. */
        fun frames(range: Int, step: Int): Int = (ceil(kotlin.math.abs(range).toDouble() / step.coerceAtLeast(1)).toInt() + 1).coerceIn(2, 500)
    }
}
