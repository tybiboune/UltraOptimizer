package dev.zremote.camera

import kotlin.math.abs

/**
 * Fusion d'un empilement de mises au point, image par image (mémoire constante, quel que soit le nombre de vues) :
 * 1. alignement sur la première vue : échelle (« respiration » de l'objectif quand la mise au point change) et
 *    décalage, cherchés sur des versions réduites ;
 * 2. netteté locale de chaque pixel : laplacien de la luminance, moyenné sur un petit voisinage ;
 * 3. chaque pixel du résultat vient de la vue où il est le plus net.
 * Pixels ARGB, [w] × [h] pour toutes les vues.
 */
class FocusFusion(val w: Int, val h: Int) {
    init { require(w >= 16 && h >= 16) }

    /** Alignement d'une vue : point de la vue = centre + échelle × (point de la première − centre) + décalage. */
    data class Align(val scale: Float, val dx: Float, val dy: Float)

    private val n = w * h
    private val result = IntArray(n)
    private val best = ShortArray(n)
    private val warped = IntArray(n)
    private val a = FloatArray(n)
    private val b = FloatArray(n)
    private val radius = maxOf(2, maxOf(w, h) / 600)
    private var ref: Small? = null
    var count = 0
        private set
    val aligns = mutableListOf<Align>()

    /** Ajoute une vue ; renvoie son alignement sur la première. */
    fun add(px: IntArray): Align {
        require(px.size >= n)
        val small = Small.of(px, w, h, SMALL)
        val r = ref
        val al = if (r == null) { ref = small; ref2 = Small.of(px, w, h, SMALL * 2); Align(1f, 0f, 0f) } else align(r, small, px)
        aligns += al
        warp(px, al)
        measure()
        val first = count == 0
        for (i in 0 until n) {
            val m = b[i]
            if (m < 0f) continue // hors de la vue après alignement
            val q = minOf(32_767f, m * 64f).toInt().toShort()
            if (first || q > best[i]) { best[i] = q; result[i] = warped[i] }
        }
        count++
        return al
    }

    fun result(): IntArray = result

    /** Recherche grossière (échelle seule, puis décalage), puis affinage de l'échelle et du décalage. */
    private fun align(r: Small, s: Small, px: IntArray): Align {
        var scale = 1f; var dx = 0f; var dy = 0f
        var bestCost = Float.MAX_VALUE
        for (k in -SCALE_STEPS..SCALE_STEPS) {
            val sc = 1f + k * SCALE_STEP
            val c = cost(r, s, sc, 0f, 0f); if (c < bestCost) { bestCost = c; scale = sc }
        }
        for (ty in -SHIFT..SHIFT) for (tx in -SHIFT..SHIFT) {
            val c = cost(r, s, scale, tx.toFloat(), ty.toFloat()); if (c < bestCost) { bestCost = c; dx = tx.toFloat(); dy = ty.toFloat() }
        }
        // Affinage sur une version deux fois plus grande, au demi-pixel
        val r2 = ref2 ?: return Align(scale, dx * r.f, dy * r.f)
        val s2 = Small.of(px, w, h, SMALL * 2)
        var sc2 = scale; var x2 = dx * r.f / r2.f; var y2 = dy * r.f / r2.f
        var c2 = cost(r2, s2, sc2, x2, y2)
        repeat(3) { pass ->
            val st = SCALE_STEP / (2 shl pass); val sh = 1f / (1 shl pass)
            for (ks in -2..2) for (ky in -1..1) for (kx in -1..1) {
                val sc = sc2 + ks * st; val tx = x2 + kx * sh; val ty = y2 + ky * sh
                val c = cost(r2, s2, sc, tx, ty); if (c < c2) { c2 = c; sc2 = sc; x2 = tx; y2 = ty }
            }
        }
        return Align(sc2, x2 * r2.f, y2 * r2.f)
    }

    private var ref2: Small? = null

    /** Écart moyen entre la première vue et la vue alignée, sur la partie centrale (80 %), sur des images adoucies. */
    private fun cost(r: Small, s: Small, scale: Float, dx: Float, dy: Float): Float {
        val cx = r.w / 2f; val cy = r.h / 2f
        val x0 = r.w / 10; val x1 = r.w - r.w / 10; val y0 = r.h / 10; val y1 = r.h - r.h / 10
        var sum = 0f; var cnt = 0
        var y = y0
        while (y < y1) {
            val sy = cy + scale * (y - cy) + dy
            var x = x0
            while (x < x1) {
                val sx = cx + scale * (x - cx) + dx
                val v = s.sample(sx, sy)
                if (v >= 0f) { sum += abs(r.px[y * r.w + x] - v); cnt++ }
                x++
            }
            y++
        }
        return if (cnt < (x1 - x0) * (y1 - y0) / 2) Float.MAX_VALUE else sum / cnt
    }

    /** Vue alignée sur la première (bilinéaire) ; la netteté des pixels venus de hors champ est marquée négative. */
    private fun warp(px: IntArray, al: Align) {
        if (al.scale == 1f && al.dx == 0f && al.dy == 0f) { px.copyInto(warped, 0, 0, n); outside = null; return }
        val cx = w / 2f; val cy = h / 2f
        val out = BooleanArray(n)
        for (y in 0 until h) {
            val sy = cy + al.scale * (y - cy) + al.dy
            for (x in 0 until w) {
                val sx = cx + al.scale * (x - cx) + al.dx
                val i = y * w + x
                if (sx < 0f || sy < 0f || sx > w - 1f || sy > h - 1f) { warped[i] = 0; out[i] = true; continue }
                warped[i] = bilinear(px, sx, sy)
            }
        }
        outside = out
    }

    private var outside: BooleanArray? = null

    private fun bilinear(px: IntArray, sx: Float, sy: Float): Int {
        val x0 = sx.toInt().coerceAtMost(w - 2); val y0 = sy.toInt().coerceAtMost(h - 2)
        val fx = sx - x0; val fy = sy - y0
        val i = y0 * w + x0
        val p00 = px[i]; val p10 = px[i + 1]; val p01 = px[i + w]; val p11 = px[i + w + 1]
        fun ch(sh: Int): Int {
            val c00 = (p00 shr sh) and 0xFF; val c10 = (p10 shr sh) and 0xFF; val c01 = (p01 shr sh) and 0xFF; val c11 = (p11 shr sh) and 0xFF
            val top = c00 + (c10 - c00) * fx; val bot = c01 + (c11 - c01) * fx
            return (top + (bot - top) * fy + .5f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** Netteté locale de la vue alignée, dans [b] : |laplacien| de la luminance, moyenné sur ±[radius]. */
    private fun measure() {
        for (i in 0 until n) { val c = warped[i]; a[i] = ((c shr 16) and 0xFF) * .299f + ((c shr 8) and 0xFF) * .587f + (c and 0xFF) * .114f }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            b[i] = if (x == 0 || y == 0 || x == w - 1 || y == h - 1) 0f else abs(4 * a[i] - a[i - 1] - a[i + 1] - a[i - w] - a[i + w])
        }
        // Moyenne glissante séparable : lignes b → a, colonnes a → b
        val r = radius; val d = 2 * r + 1
        for (y in 0 until h) {
            val o = y * w; var s = 0f
            for (x in -r..r) s += b[o + x.coerceIn(0, w - 1)]
            for (x in 0 until w) { a[o + x] = s / d; s += b[o + (x + r + 1).coerceAtMost(w - 1)] - b[o + (x - r).coerceAtLeast(0)] }
        }
        for (x in 0 until w) {
            var s = 0f
            for (y in -r..r) s += a[y.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) { b[y * w + x] = s / d; s += a[(y + r + 1).coerceAtMost(h - 1) * w + x] - a[(y - r).coerceAtLeast(0) * w + x] }
        }
        outside?.let { o -> for (i in 0 until n) if (o[i]) b[i] = -1f }
    }

    /** Luminance réduite et adoucie (moyenne par blocs), pour l'alignement. */
    private class Small(val w: Int, val h: Int, val px: FloatArray, val f: Float) {
        fun sample(x: Float, y: Float): Float {
            if (x < 0f || y < 0f || x > w - 1f || y > h - 1f) return -1f
            val x0 = x.toInt().coerceAtMost(w - 2); val y0 = y.toInt().coerceAtMost(h - 2)
            val fx = x - x0; val fy = y - y0; val i = y0 * w + x0
            val top = px[i] + (px[i + 1] - px[i]) * fx; val bot = px[i + w] + (px[i + w + 1] - px[i + w]) * fx
            return top + (bot - top) * fy
        }

        companion object {
            /** Réduction à [target] px sur le grand côté, par moyenne de blocs. */
            fun of(px: IntArray, w: Int, h: Int, target: Int): Small {
                val k = maxOf(1, maxOf(w, h) / target)
                val sw = w / k; val sh = h / k
                val out = FloatArray(sw * sh)
                for (y in 0 until sh) for (x in 0 until sw) {
                    var s = 0f
                    for (j in 0 until k) { val o = (y * k + j) * w + x * k; for (i in 0 until k) { val c = px[o + i]; s += ((c shr 16) and 0xFF) * .299f + ((c shr 8) and 0xFF) * .587f + (c and 0xFF) * .114f } }
                    out[y * sw + x] = s / (k * k)
                }
                // Adoucissement (moyenne 5 × 5) : les vues diffèrent surtout par leur flou, l'alignement doit l'ignorer
                val tmp = FloatArray(sw * sh)
                for (y in 0 until sh) for (x in 0 until sw) {
                    var t = 0f; for (i in -2..2) t += out[y * sw + (x + i).coerceIn(0, sw - 1)]; tmp[y * sw + x] = t / 5
                }
                for (y in 0 until sh) for (x in 0 until sw) {
                    var t = 0f; for (j in -2..2) t += tmp[(y + j).coerceIn(0, sh - 1) * sw + x]; out[y * sw + x] = t / 5
                }
                return Small(sw, sh, out, k.toFloat())
            }
        }
    }

    companion object {
        /** Grand côté des images d'alignement grossier. */
        private const val SMALL = 200
        private const val SCALE_STEP = .002f
        private const val SCALE_STEPS = 20 // ±4 %
        private const val SHIFT = 4        // ±4 px à l'échelle réduite (±2 % de la largeur)
    }
}
