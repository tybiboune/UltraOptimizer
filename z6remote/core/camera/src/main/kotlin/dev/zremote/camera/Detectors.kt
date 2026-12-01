package dev.zremote.camera

import kotlin.math.abs

/**
 * Réduit une image ARGB à une grille de luminances moyennes (cols × rows) : base commune
 * des détecteurs, peu sensible au bruit et peu coûteuse.
 */
fun lumaGrid(px: IntArray, w: Int, h: Int, cols: Int = 32, rows: Int = 24): IntArray {
    val sums = LongArray(cols * rows)
    val counts = IntArray(cols * rows)
    for (y in 0 until h) {
        val gy = y * rows / h
        for (x in 0 until w) {
            val i = gy * cols + x * cols / w
            sums[i] += ImageAnalysis.luma(px[y * w + x]).toLong(); counts[i]++
        }
    }
    return IntArray(cols * rows) { if (counts[it] == 0) 0 else (sums[it] / counts[it]).toInt() }
}

/**
 * Détection de mouvement : part des cellules dont la luminance varie de plus de [cellDelta]
 * par rapport à l'image précédente. [sensitivity] 0..1 : 1 = la moindre cellule suffit.
 */
class MotionDetector(sensitivity: Float, private val cellDelta: Int = 18) {
    private val minFraction = (1f - sensitivity.coerceIn(0f, 1f)) * 0.25f + 0.002f
    private var previous: IntArray? = null

    /** Renvoie true si l'image [grid] diffère assez de la précédente. */
    fun feed(grid: IntArray): Boolean {
        val prev = previous
        previous = grid
        if (prev == null || prev.size != grid.size) return false
        val changed = grid.indices.count { abs(grid[it] - prev[it]) > cellDelta }
        return changed.toFloat() / grid.size >= minFraction
    }
}

/**
 * Détection d'éclair : saut de luminance moyenne au-dessus de la moyenne glissante
 * des images précédentes (orages, flashs déclencheurs).
 */
class FlashDetector(private val jump: Int = 40, private val window: Int = 10) {
    private val history = ArrayDeque<Int>()

    fun feed(grid: IntArray): Boolean {
        val mean = grid.average().toInt()
        val base = if (history.isEmpty()) mean else history.average().toInt()
        val hit = history.size >= 3 && mean - base >= jump
        if (!hit) { history.addLast(mean); if (history.size > window) history.removeFirst() }
        return hit
    }
}
