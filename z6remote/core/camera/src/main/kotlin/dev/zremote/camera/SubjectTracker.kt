package dev.zremote.camera

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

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
 * Suivi d'un sujet dans la visée, image après image, conçu pour les sujets rapides :
 *  - **motif en gris et en couleur**, comparé par **corrélation normalisée** : insensible à l'exposition, et un fond
 *    uni ne ressemble à rien (une simple différence de pixels le confondait avec un sujet peu contrasté) ;
 *  - **recherche en pyramide** : large et grossière sur l'image réduite de moitié, puis affinée au pixel sur les
 *    meilleurs candidats ; la fenêtre grandit avec la vitesse et avec les images sans sujet, jusqu'à l'image entière ;
 *  - **plusieurs candidats** départagés par la trajectoire attendue (vitesse lissée), pas seulement par l'apparence ;
 *  - **motif flouté dans le sens du mouvement** quand le sujet va vite (le flou de bougé le déforme) ;
 *  - **motif d'origine gardé** à côté du motif mis à jour : après une disparition (poteau, hors cadre) ou une
 *    dérive, le sujet est retrouvé n'importe où dans l'image, sans s'accrocher à autre chose.
 * À utiliser sur une visée réduite (~160 px de large).
 */
class SubjectTracker {
    /** [score] : 1 − corrélation avec le motif (0 = identique, [LOST] = perdu). */
    data class Hit(val nx: Float, val ny: Float, val score: Float)

    private class Img(val w: Int, val h: Int, val pl: List<IntArray>)
    private class Tpl(val t0: FloatArray, val t1: FloatArray) { fun copy() = Tpl(t0.copyOf(), t1.copyOf()) }
    private class Cand(val x: Int, val y: Int, val cost: Float)

    private var r0 = 0; private var r1 = 0
    private var cur = Tpl(FloatArray(0), FloatArray(0)); private var anchor = cur
    private var x = 0f; private var y = 0f
    private var vx = 0f; private var vy = 0f
    private var w = 0; private var h = 0
    /** Images de suite sans retrouver le sujet : après une perte, seule une correspondance nette le fait reprendre. */
    private var missed = 0
    /** Images vues depuis le départ : tant que la vitesse n'est pas établie, la recherche porte sur toute l'image. */
    private var seen = 0

    private fun img(l: Luma) = Img(l.w, l.h, listOfNotNull(l.px, l.cb, l.cr))
    private fun half(a: Img): Img {
        val w2 = a.w / 2; val h2 = a.h / 2
        return Img(w2, h2, a.pl.map { p -> IntArray(w2 * h2) { k -> val sx = (k % w2) * 2; val sy = (k / w2) * 2; (p[sy * a.w + sx] + p[sy * a.w + sx + 1] + p[(sy + 1) * a.w + sx] + p[(sy + 1) * a.w + sx + 1]) shr 2 } })
    }

    /** Prend le motif autour de ([nx], [ny]) ; false si l'image est trop petite. */
    fun start(img: Luma, nx: Float, ny: Float): Boolean {
        r0 = maxOf(6, img.w / 20) / 2 * 2; r1 = r0 / 2
        if (img.w < 2 * r0 + 3 || img.h < 2 * r0 + 3) return false
        w = img.w; h = img.h
        x = (nx * w).coerceIn(r0.toFloat(), (w - r0 - 1).toFloat()); y = (ny * h).coerceIn(r0.toFloat(), (h - r0 - 1).toFloat())
        vx = 0f; vy = 0f; missed = 0; seen = 0
        val a = img(img); val b = half(a)
        cur = Tpl(patch(a, x.toInt(), y.toInt(), r0), patch(b, x.toInt() / 2, y.toInt() / 2, r1))
        anchor = cur.copy()
        return true
    }

    /** Nouvelle position du sujet, ou null s'il n'est pas retrouvé dans cette image. */
    fun update(luma: Luma): Hit? {
        if (cur.t0.isEmpty() || luma.w != w || luma.h != h) return null
        val a = img(luma); val b = half(a)
        val speed = hypot(vx, vy)
        // Fenêtre : base + vitesse + images perdues ; l'image entière après quelques images sans sujet
        val reach = w / 5f + 2.5f * speed + 6f * missed
        val full = missed >= 1 || seen < 3 || reach >= w / 2f
        val ppx = (x + vx).coerceIn(r0.toFloat(), (w - r0 - 1).toFloat()); val ppy = (y + vy).coerceIn(r0.toFloat(), (h - r0 - 1).toFloat())
        val tpls0 = ArrayList<FloatArray>(); val tpls1 = ArrayList<FloatArray>()
        fun add(t: Tpl) { tpls0 += t.t0; tpls1 += t.t1 }
        add(cur)
        if (speed > BLUR_FROM) { tpls0 += smear(cur.t0, r0, vx, vy); tpls1 += smear(cur.t1, r1, vx / 2, vy / 2) }
        if (missed > 0) add(anchor)
        val n0 = tpls0.map { energy(it) }; val n1 = tpls1.map { energy(it) }
        // Passe grossière (image réduite de moitié) : meilleurs candidats, espacés
        val w1 = b.w; val h1 = b.h
        val cx1 = (ppx / 2).toInt(); val cy1 = (ppy / 2).toInt(); val rad1 = if (full) maxOf(w1, h1) else (reach / 2).toInt()
        val cands = ArrayList<Cand>()
        for (sy in maxOf(r1, cy1 - rad1)..minOf(h1 - r1 - 1, cy1 + rad1)) for (sx in maxOf(r1, cx1 - rad1)..minOf(w1 - r1 - 1, cx1 + rad1)) {
            var best = Float.MAX_VALUE
            for (k in tpls1.indices) best = minOf(best, cost(b, tpls1[k], n1[k], sx, sy, r1))
            if (cands.size >= K && best >= cands.last().cost) continue
            val near = cands.indexOfFirst { abs(it.x - sx) <= 2 && abs(it.y - sy) <= 2 }
            if (near >= 0) { if (cands[near].cost > best) cands[near] = Cand(sx, sy, best) } else cands += Cand(sx, sy, best)
            cands.sortBy { it.cost }
            while (cands.size > K) cands.removeAt(cands.size - 1)
        }
        // Passe fine (pleine résolution) sur chaque candidat, départagés par la trajectoire attendue
        var bestScore = Float.MAX_VALUE; var bx = -1; var by = -1; var bCost = Float.MAX_VALUE; var anchorOk = false
        val prior = reach + 1f
        for (c in cands) for (fy in c.y * 2 - 3..c.y * 2 + 3) for (fx in c.x * 2 - 3..c.x * 2 + 3) {
            if (fx < r0 || fy < r0 || fx > w - r0 - 1 || fy > h - r0 - 1) continue
            var cs = Float.MAX_VALUE
            for (k in tpls0.indices) cs = minOf(cs, cost(a, tpls0[k], n0[k], fx, fy, r0))
            val score = cs + PRIOR * hypot(fx - ppx, fy - ppy) / prior
            if (score < bestScore) { bestScore = score; bx = fx; by = fy; bCost = cs }
        }
        if (bx < 0 || bCost > (if (missed > 0) RELOCK else LOST)) {
            missed++; seen++
            x = ppx; y = ppy; vx *= .92f; vy *= .92f
            return null
        }
        // Recalage sur le motif d'origine (net et flouté) : le motif adaptatif dérive peu à peu derrière un sujet flou,
        // l'origine, elle, ne bouge pas. On ne garde le recalage que s'il reconnaît encore le sujet.
        run {
            val at = arrayListOf(anchor.t0); if (speed > BLUR_FROM) at += smear(anchor.t0, r0, vx, vy)
            val an = at.map { energy(it) }
            var best = Float.MAX_VALUE; var ax = bx; var ay = by
            for (fy in by - ANCHOR_R..by + ANCHOR_R) for (fx in bx - ANCHOR_R..bx + ANCHOR_R) {
                if (fx < r0 || fy < r0 || fx > w - r0 - 1 || fy > h - r0 - 1) continue
                for (k in at.indices) { val c = cost(a, at[k], an[k], fx, fy, r0); if (c < best) { best = c; ax = fx; ay = fy } }
            }
            if (best < LOST) { bx = ax; by = ay; bCost = minOf(bCost, best) }
            anchorOk = best < REFRESH
        }
        // Trajectoire : la vitesse corrige l'écart à la position attendue, répartie sur les images écoulées
        val gap = (missed + 1).toFloat()
        vx += .6f * (bx - ppx) / gap; vy += .6f * (by - ppy) / gap
        x = bx.toFloat(); y = by.toFloat(); missed = 0; seen++
        if (bCost < REFRESH && anchorOk) {
            val p0 = patch(a, bx, by, r0); val p1 = patch(b, bx / 2, by / 2, r1)
            for (i in cur.t0.indices) cur.t0[i] = cur.t0[i] * .75f + p0[i] * .25f
            for (i in cur.t1.indices) cur.t1[i] = cur.t1[i] * .75f + p1[i] * .25f
        }
        return Hit(x / w, y / h, bCost)
    }

    private fun energy(t: FloatArray): Float { var e = 0f; for (v in t) e += v * v; return e }

    /** Motif moyenné le long de la vitesse ([vx], [vy] en pixels par image) : ce que donne le flou de bougé. */
    private fun smear(t: FloatArray, r: Int, vx: Float, vy: Float): FloatArray {
        val n = 2 * r + 1; val planes = t.size / (n * n)
        val out = FloatArray(t.size)
        for (p in 0 until planes) for (j in 0 until n) for (i in 0 until n) {
            var sum = 0f
            for (s in -2..2) {
                val ii = (i - Math.round(s * vx * .125f)).coerceIn(0, n - 1); val jj = (j - Math.round(s * vy * .125f)).coerceIn(0, n - 1)
                sum += t[p * n * n + jj * n + ii]
            }
            out[p * n * n + j * n + i] = sum / 5
        }
        // Les bords répétés décalent la moyenne : on la remet à zéro, sinon la corrélation favorise les zones claires
        for (p in 0 until planes) {
            var m = 0f; for (k in 0 until n * n) m += out[p * n * n + k]
            m /= n * n; for (k in 0 until n * n) out[p * n * n + k] -= m
        }
        return out
    }

    /** Motif centré en ([cx], [cy]), écarts à sa moyenne, pour chaque plan (gris, puis couleur s'il y en a). */
    private fun patch(im: Img, cx: Int, cy: Int, r: Int): FloatArray {
        val n = 2 * r + 1
        val out = FloatArray(n * n * im.pl.size)
        im.pl.forEachIndexed { c, pl ->
            val base = c * n * n
            var sum = 0f
            for (j in 0 until n) for (i in 0 until n) { val v = pl[(cy - r + j) * im.w + cx - r + i].toFloat(); out[base + j * n + i] = v; sum += v }
            val m = sum / (n * n)
            for (k in 0 until n * n) out[base + k] -= m
        }
        return out
    }

    /**
     * 1 − corrélation normalisée (à moyenne nulle, tous plans) entre le motif [t] (énergie [tt]) et l'image centrée en
     * ([cx], [cy]) : 0 = identique, 1 = sans rapport. Le bruit de la visée est ajouté aux énergies : un fond uni ou un
     * motif sans relief ne corrèle avec rien.
     */
    private fun cost(im: Img, t: FloatArray, tt: Float, cx: Int, cy: Int, r: Int): Float {
        val n = 2 * r + 1; val nn = n * n
        var dot = 0f; var aa = 0f
        for ((c, pl) in im.pl.withIndex()) {
            var sum = 0; var sq = 0
            val base = c * nn
            var d = 0f
            for (j in 0 until n) {
                val o = (cy - r + j) * im.w + cx - r
                for (i in 0 until n) { val v = pl[o + i]; sum += v; sq += v * v; d += v * t[base + j * n + i] }
            }
            // t est à moyenne nulle : Σ (v − m)·t = Σ v·t
            dot += d; aa += sq - sum.toFloat() * sum / nn
        }
        val eps = NOISE_VAR * nn * im.pl.size
        return 1f - dot / sqrt((aa + eps) * (tt + eps))
    }

    companion object {
        /** 1 − corrélation au-delà de laquelle le sujet est perdu. */
        const val LOST = 0.5f
        /** En deçà, le motif est mis à jour. */
        private const val REFRESH = 0.35f
        /** Seuil de reprise après une perte : plus strict, pour ne pas s'accrocher à autre chose. */
        private const val RELOCK = 0.3f
        /** Variance du bruit de la visée (niveaux²) par valeur : un motif presque uni n'est jamais « sûr ». */
        private const val NOISE_VAR = 16f
        /** Candidats gardés de la passe grossière. */
        private const val K = 3
        /** Poids de la trajectoire attendue dans le choix entre candidats. */
        private const val PRIOR = .12f
        /** Vitesse (pixels par image) au-delà de laquelle le motif flouté est essayé aussi. */
        private const val BLUR_FROM = 3f
        /** Rayon (pixels) du recalage sur le motif d'origine. */
        private const val ANCHOR_R = 3
    }
}
