package dev.zremote.camera

import kotlin.math.abs

/** Histogrammes 256 classes ; [luma] pondère R, G, B selon Rec. 601. */
class Histogram(val r: IntArray, val g: IntArray, val b: IntArray, val luma: IntArray, val total: Int) {
    /** Part des pixels écrêtés dans les hautes lumières (luminance ≥ 250). */
    val clippedHigh: Float get() = if (total == 0) 0f else luma.sliceArray(250..255).sum().toFloat() / total
    /** Part des pixels bouchés dans les ombres (luminance ≤ 5). */
    val clippedLow: Float get() = if (total == 0) 0f else luma.sliceArray(0..5).sum().toFloat() / total
}

/** Sensibilité du focus peaking : seuil sur la norme du gradient de Sobel (|Gx| + |Gy|, max 2040). */
enum class PeakingLevel(val threshold: Int) { LOW(420), MEDIUM(280), HIGH(180) }

/**
 * Aides à l'exposition et à la mise au point calculées sur les pixels de visée (ARGB),
 * en pur Kotlin pour être testées sur JVM et exécutées telles quelles sur Android.
 */
object ImageAnalysis {
    fun luma(c: Int): Int = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000

    fun histogram(px: IntArray): Histogram {
        val r = IntArray(256); val g = IntArray(256); val b = IntArray(256); val l = IntArray(256)
        for (c in px) {
            r[(c shr 16) and 0xFF]++; g[(c shr 8) and 0xFF]++; b[c and 0xFF]++; l[luma(c)]++
        }
        return Histogram(r, g, b, l, px.size)
    }

    /**
     * Calque ARGB (0 = transparent) : contours nets en [peakingColor], zones ≥ [zebraThreshold]
     * hachurées en [zebraColor] (sombre : visible sur une zone blanche). null si aucune aide n'est demandée.
     */
    fun overlay(
        px: IntArray, w: Int, h: Int,
        peaking: PeakingLevel? = null, peakingColor: Int = 0xFFFF3B30.toInt(),
        zebraThreshold: Int? = null, zebraColor: Int = 0xB4000000.toInt(),
    ): IntArray? {
        if (peaking == null && zebraThreshold == null) return null
        require(px.size == w * h) { "Taille ${px.size} ≠ $w×$h" }
        val l = IntArray(px.size) { luma(px[it]) }
        val out = IntArray(px.size)
        if (zebraThreshold != null) {
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                if (l[i] >= zebraThreshold && ((x + y) / 4) % 2 == 0) out[i] = zebraColor
            }
        }
        if (peaking != null && w >= 3 && h >= 3) {
            val t = peaking.threshold
            for (y in 1 until h - 1) {
                val up = (y - 1) * w; val mid = y * w; val dn = (y + 1) * w
                for (x in 1 until w - 1) {
                    val gx = (l[up + x + 1] + 2 * l[mid + x + 1] + l[dn + x + 1]) - (l[up + x - 1] + 2 * l[mid + x - 1] + l[dn + x - 1])
                    val gy = (l[dn + x - 1] + 2 * l[dn + x] + l[dn + x + 1]) - (l[up + x - 1] + 2 * l[up + x] + l[up + x + 1])
                    if (abs(gx) + abs(gy) >= t) out[mid + x] = peakingColor
                }
            }
        }
        return out
    }
}
