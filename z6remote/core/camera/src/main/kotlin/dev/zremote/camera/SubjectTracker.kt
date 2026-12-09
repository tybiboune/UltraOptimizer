package dev.zremote.camera

import kotlin.math.abs

/**
 * Image en niveaux de gris (0–255), ligne par ligne. [cb] et [cr] (bleu et rouge moins le gris, −255..255), quand ils
 * existent, permettent de distinguer deux zones de même luminosité mais de couleurs différentes.
 */
class Luma(val w: Int, val h: Int, val px: IntArray, val cb: IntArray? = null, val cr: IntArray? = null) {
    init { require(w > 0 && h > 0 && px.size >= w * h) }

    companion object {
        private fun grey(c: Int) = (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8

        /** Depuis des pixels ARGB (gris et couleur). */
        fun ofArgb(w: Int, h: Int, argb: IntArray): Luma {
            val y = IntArray(w * h) { grey(argb[it]) }
            return Luma(w, h, y, IntArray(w * h) { (argb[it] and 0xFF) - y[it] }, IntArray(w * h) { ((argb[it] shr 16) and 0xFF) - y[it] })
        }
    }
}

/**
 * Suivi d'un sujet dans la visée, image après image : un motif (gris et couleur) est pris autour du point touché, puis
 * cherché autour de sa position prévue (vitesse comprise) en comparant les écarts à la moyenne (insensible aux
 * variations d'exposition). Le motif se met à jour lentement quand la correspondance est bonne (le sujet tourne,
 * change d'échelle). Le sujet est perdu quand l'écart dépasse une part du relief du motif lui-même : sans cela, un
 * sujet peu contrasté en gris (une balle orange sur un ciel bleu) se confondait avec n'importe quelle zone unie et le
 * suivi dérivait sans jamais dire qu'il avait perdu le sujet.
 * À utiliser sur une visée réduite (~160 px de large) : quelques millisecondes par image.
 */
class SubjectTracker {
    /** [score] : écart relatif au relief du motif (0 = identique, [LOST] = perdu). */
    data class Hit(val nx: Float, val ny: Float, val score: Float)

    private var r = 0
    private var tpl = FloatArray(0)
    private var energy = 0f
    /** Images de suite sans retrouver le sujet : après une perte, seule une correspondance nette le fait reprendre. */
    private var missed = 0
    private var x = 0f; private var y = 0f
    private var vx = 0f; private var vy = 0f
    private var w = 0; private var h = 0

    /** Prend le motif autour de ([nx], [ny]) ; false si l'image est trop petite. */
    fun start(img: Luma, nx: Float, ny: Float): Boolean {
        r = maxOf(5, img.w / 20)
        if (img.w < 2 * r + 3 || img.h < 2 * r + 3) return false
        w = img.w; h = img.h
        x = (nx * w).coerceIn(r.toFloat(), (w - r - 1).toFloat()); y = (ny * h).coerceIn(r.toFloat(), (h - r - 1).toFloat())
        vx = 0f; vy = 0f; missed = 0
        tpl = patch(img, x.toInt(), y.toInt())
        energy = relief()
        return true
    }

    /** Nouvelle position du sujet, ou null s'il n'est pas retrouvé dans cette image. */
    fun update(img: Luma): Hit? {
        if (tpl.isEmpty() || img.w != w || img.h != h) return null
        // Fenêtre de recherche élargie à chaque image sans sujet : il a continué sur sa lancée
        val search = minOf(maxOf(8, w / 8) + missed * 3, w / 2)
        val px = (x + vx).toInt().coerceIn(r, w - r - 1); val py = (y + vy).toInt().coerceIn(r, h - r - 1)
        var best = Float.MAX_VALUE; var bx = px; var by = py
        // Recherche au pixel, la plus proche de la position prévue d'abord (l'abandon anticipé y gagne)
        for (d in 0..search) for (sy in py - d..py + d) for (sx in px - d..px + d) {
            if (maxOf(abs(sx - px), abs(sy - py)) != d || sx < r || sy < r || sx > w - r - 1 || sy > h - r - 1) continue
            val s = score(img, sx, sy, best); if (s < best) { best = s; bx = sx; by = sy }
        }
        val scale = energy + NOISE
        if (best > (if (missed > 0) RELOCK else LOST) * scale) {
            missed++; x = (x + vx).coerceIn(r.toFloat(), (w - r - 1).toFloat()); y = (y + vy).coerceIn(r.toFloat(), (h - r - 1).toFloat()); vx *= .9f; vy *= .9f
            return null
        }
        missed = 0
        vx = .6f * vx + .4f * (bx - x); vy = .6f * vy + .4f * (by - y)
        x = bx.toFloat(); y = by.toFloat()
        if (best < REFRESH * scale) {
            val p = patch(img, bx, by); for (i in tpl.indices) tpl[i] = tpl[i] * .75f + p[i] * .25f
            energy = relief()
        }
        return Hit(x / w, y / h, best / scale)
    }

    private fun relief(): Float = tpl.sumOf { abs(it).toDouble() }.toFloat() / tpl.size

    private fun planes(img: Luma): List<IntArray> = listOfNotNull(img.px, img.cb, img.cr)

    /** Motif centré, écarts à sa moyenne, pour chaque plan (gris, puis couleur s'il y en a). */
    private fun patch(img: Luma, cx: Int, cy: Int): FloatArray {
        val n = 2 * r + 1
        val ps = planes(img)
        val out = FloatArray(n * n * ps.size)
        ps.forEachIndexed { c, pl ->
            val base = c * n * n
            var sum = 0f
            for (j in 0 until n) for (i in 0 until n) { val v = pl[(cy - r + j) * img.w + cx - r + i].toFloat(); out[base + j * n + i] = v; sum += v }
            val m = sum / (n * n)
            for (k in 0 until n * n) out[base + k] -= m
        }
        return out
    }

    /** Écart moyen (après retrait des moyennes, tous plans) entre le motif et l'image centrée en ([cx], [cy]) ; abandon au-delà de [cut]. */
    private fun score(img: Luma, cx: Int, cy: Int, cut: Float): Float {
        val n = 2 * r + 1
        val ps = planes(img)
        val limit = cut * n * n * ps.size
        var d = 0f
        for ((c, pl) in ps.withIndex()) {
            var sum = 0
            for (j in 0 until n) { val o = (cy - r + j) * img.w + cx - r; for (i in 0 until n) sum += pl[o + i] }
            val m = sum.toFloat() / (n * n)
            val base = c * n * n
            for (j in 0 until n) {
                val o = (cy - r + j) * img.w + cx - r
                for (i in 0 until n) d += abs(pl[o + i] - m - tpl[base + j * n + i])
                if (d > limit) return Float.MAX_VALUE
            }
        }
        return d / (n * n * ps.size)
    }

    companion object {
        /** Écart relatif (écart moyen / relief du motif) au-delà duquel le sujet est perdu. */
        const val LOST = 0.75f
        /** En deçà, le motif est mis à jour. */
        private const val REFRESH = 0.62f
        /** Seuil de reprise après une perte : plus strict, pour ne pas s'accrocher à autre chose. */
        private const val RELOCK = 0.45f
        /** Bruit de la visée (niveaux) : un motif presque uni n'est jamais « sûr ». */
        private const val NOISE = 6f
    }
}
