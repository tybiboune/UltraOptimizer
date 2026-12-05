package dev.zremote.camera

import kotlin.math.abs

/** Image en niveaux de gris (0–255), ligne par ligne. */
class Luma(val w: Int, val h: Int, val px: IntArray) {
    init { require(w > 0 && h > 0 && px.size >= w * h) }

    companion object {
        /** Depuis des pixels ARGB. */
        fun ofArgb(w: Int, h: Int, argb: IntArray) = Luma(w, h, IntArray(w * h) { i ->
            val c = argb[i]; (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
        })
    }
}

/**
 * Suivi d'un sujet dans la visée, image après image : un motif est pris autour du point touché, puis cherché autour de
 * sa position prévue (vitesse comprise) en comparant les écarts à la moyenne (insensible aux variations d'exposition).
 * Le motif se met à jour lentement quand la correspondance est bonne (le sujet tourne, change d'échelle).
 * À utiliser sur une visée réduite (~160 px de large) : quelques millisecondes par image.
 */
class SubjectTracker {
    data class Hit(val nx: Float, val ny: Float, val score: Float)

    private var r = 0
    private var tpl = FloatArray(0)
    private var x = 0f; private var y = 0f
    private var vx = 0f; private var vy = 0f
    private var w = 0; private var h = 0

    /** Prend le motif autour de ([nx], [ny]) ; false si l'image est trop petite. */
    fun start(img: Luma, nx: Float, ny: Float): Boolean {
        r = maxOf(5, img.w / 20)
        if (img.w < 2 * r + 3 || img.h < 2 * r + 3) return false
        w = img.w; h = img.h
        x = (nx * w).coerceIn(r.toFloat(), (w - r - 1).toFloat()); y = (ny * h).coerceIn(r.toFloat(), (h - r - 1).toFloat())
        vx = 0f; vy = 0f
        tpl = patch(img, x.toInt(), y.toInt())
        return true
    }

    /** Nouvelle position du sujet, ou null s'il n'est pas retrouvé dans cette image. */
    fun update(img: Luma): Hit? {
        if (tpl.isEmpty() || img.w != w || img.h != h) return null
        val search = maxOf(8, w / 8)
        val px = (x + vx).toInt().coerceIn(r, w - r - 1); val py = (y + vy).toInt().coerceIn(r, h - r - 1)
        var best = Float.MAX_VALUE; var bx = px; var by = py
        // Recherche au pixel, la plus proche de la position prévue d'abord (l'abandon anticipé y gagne)
        for (d in 0..search) for (sy in py - d..py + d) for (sx in px - d..px + d) {
            if (maxOf(abs(sx - px), abs(sy - py)) != d || sx < r || sy < r || sx > w - r - 1 || sy > h - r - 1) continue
            val s = score(img, sx, sy, best); if (s < best) { best = s; bx = sx; by = sy }
        }
        if (best > LOST) { vx *= .5f; vy *= .5f; return null }
        vx = .6f * vx + .4f * (bx - x); vy = .6f * vy + .4f * (by - y)
        x = bx.toFloat(); y = by.toFloat()
        if (best < REFRESH) { val p = patch(img, bx, by); for (i in tpl.indices) tpl[i] = tpl[i] * .85f + p[i] * .15f }
        return Hit(x / w, y / h, best)
    }

    /** Motif centré, écarts à sa moyenne. */
    private fun patch(img: Luma, cx: Int, cy: Int): FloatArray {
        val n = 2 * r + 1
        val out = FloatArray(n * n)
        var sum = 0f
        for (j in 0 until n) for (i in 0 until n) { val v = img.px[(cy - r + j) * img.w + cx - r + i].toFloat(); out[j * n + i] = v; sum += v }
        val m = sum / out.size
        for (k in out.indices) out[k] -= m
        return out
    }

    /** Écart moyen (après retrait des moyennes) entre le motif et l'image centrée en ([cx], [cy]) ; abandon au-delà de [cut]. */
    private fun score(img: Luma, cx: Int, cy: Int, cut: Float): Float {
        val n = 2 * r + 1
        var sum = 0
        for (j in 0 until n) { val o = (cy - r + j) * img.w + cx - r; for (i in 0 until n) sum += img.px[o + i] }
        val m = sum.toFloat() / (n * n)
        val limit = cut * n * n
        var d = 0f
        for (j in 0 until n) {
            val o = (cy - r + j) * img.w + cx - r
            for (i in 0 until n) d += abs(img.px[o + i] - m - tpl[j * n + i])
            if (d > limit) return Float.MAX_VALUE
        }
        return d / (n * n)
    }

    companion object {
        /** Écart moyen au-delà duquel le sujet est perdu (niveaux de gris). */
        const val LOST = 24f
        private const val REFRESH = 12f
    }
}
