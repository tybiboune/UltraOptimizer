package dev.zremote.camera

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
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
 * Comportement attendu du sujet, d'après la détection de sujet de l'AF du boîtier : inertie (une voiture ou un avion
 * garde sa trajectoire, un chien ou un oiseau en change sans prévenir), durée pendant laquelle sa trajectoire est
 * prolongée derrière un obstacle, vitesse de mise à jour de son apparence (un corps qui court se déforme, une
 * carrosserie non), poids de la couleur.
 */
enum class TrackProfile(
    /** Écart type de l'accélération (px/image² sur une visée de 160 px). */
    val accel: Float,
    /** Images prolongées sur la trajectoire prévue quand le sujet est masqué. */
    val coast: Int,
    /** Part de la nouvelle apparence intégrée au motif à chaque image sûre. */
    val learn: Float,
    /** Poids maximal de la couleur face au motif. */
    val colour: Float,
    /** Poids de la trajectoire prévue dans le choix entre candidats. */
    val gate: Float,
    /** Orientation suivie (sujet vu de dessous qui vire : avion, oiseau) ; les autres restent droits. */
    val rotates: Boolean = false,
    /** Ne s'immobilise jamais dans le décor (avion en vol) : une zone immobile n'est jamais lui. */
    val alwaysMoving: Boolean = false,
) {
    GENERIC(1.2f, 5, .15f, .3f, .2f),
    PERSON(1.0f, 6, .2f, .35f, .25f),
    ANIMAL(1.8f, 4, .25f, .35f, .2f),
    BIRD(2.2f, 4, .25f, .3f, .2f, rotates = true),
    VEHICLE(.7f, 10, .1f, .25f, .3f),
    AIRPLANE(.8f, 12, .15f, .25f, .3f, rotates = true, alwaysMoving = true);

    companion object {
        fun of(s: AfSubject?) = when (s) {
            AfSubject.PEOPLE -> PERSON
            AfSubject.ANIMALS -> ANIMAL
            AfSubject.BIRDS -> BIRD
            AfSubject.VEHICLES -> VEHICLE
            AfSubject.AIRPLANES -> AIRPLANE
            else -> GENERIC
        }
    }
}

/**
 * Suivi d'un sujet dans la visée réduite (~160 px de large), image après image. Assemble les briques des suivis
 * « classiques » les plus robustes, en version assez légère pour tourner à chaque image sur un téléphone :
 *  - **filtre de Kalman** (position, vitesse ; inertie selon [TrackProfile]) : prévoit où chercher, élargit la
 *    recherche avec l'incertitude, départage les candidats (« gating » à la SORT), prolonge la trajectoire derrière un
 *    obstacle ;
 *  - **corrélation normalisée pondérée** en gris et en couleur : insensible à l'exposition ; les pixels pondérés par
 *    une **carte de fiabilité** apprise (à la CSR-DCF) — le fond qui défile derrière le sujet et les membres qui
 *    bougent comptent peu, la forme stable du sujet beaucoup ;
 *  - **modèle de couleur discriminant** sujet / entourage (à la Staple / DAT), pondéré selon qu'il distingue
 *    vraiment le sujet de son fond ;
 *  - **recherche pyramidale** à plusieurs candidats, motif **flouté dans le sens du mouvement** pour le flou de bougé ;
 *  - **estimation d'échelle** (à la DSST) : le motif suit le sujet qui approche ou s'éloigne ;
 *  - **mémoire d'apparences** (motif d'origine + vues passées sûres, à la STARK / LTMU) pour retrouver le sujet qui a
 *    tourné ou disparu, et recaler un motif qui dérive ;
 *  - **leurres** : quand un autre candidat ressemble autant (deux visages, deux voitures), l'apparence n'est plus
 *    apprise et la trajectoire pèse davantage (à la DaSiamRPN).
 */
class SubjectTracker(profile: TrackProfile = TrackProfile.GENERIC) {
    /** Profil de mouvement ; peut changer en cours de suivi, quand le type du sujet est reconnu. */
    @Volatile var profile: TrackProfile = profile

    /**
     * [score] : écart au sujet (0 = identique, [LOST] = perdu). [predicted] : sujet masqué, position prolongée sur sa
     * trajectoire. [size] : rayon du motif, en part de la largeur.
     */
    data class Hit(val nx: Float, val ny: Float, val score: Float, val predicted: Boolean = false, val size: Float = 0f)

    private class Img(val w: Int, val h: Int, val pl: Array<IntArray>)

    /** Kalman sur un axe : position, vitesse (par image), covariance [[a, b], [b, c]]. */
    private class Axis {
        var p = 0f; var v = 0f; var a = 1f; var b = 0f; var c = 0f
        fun reset(p0: Float, vVar: Float) { p = p0; v = 0f; a = 1f; b = 0f; c = vVar }
        fun predict(q: Float) {
            val qq = q * q
            p += v
            val a2 = a + 2 * b + c + qq / 4; val b2 = b + c + qq / 2
            a = a2; b = b2; c += qq
        }
        fun update(z: Float, r: Float) {
            val s = a + r; val kp = a / s; val kv = b / s; val y = z - p
            p += kp * y; v += kv * y
            val c2 = c - kv * b; val a2 = (1 - kp) * a; val b2 = (1 - kp) * b
            a = a2; b = b2; c = c2
        }
    }

    /** Motif prêt à corréler, au rayon [r] : poids, valeurs pondérées centrées, somme des poids, énergie. */
    private class Work(val r: Int, val w: FloatArray, val wt: FloatArray, val ws: Float, val tt: Float)
    private class Cand(val x: Int, val y: Int, val score: Float)

    private var w = 0; private var h = 0; private var planes = 1
    /** Rayon du motif canonique (grille n × n) ; [scale] : taille actuelle du sujet par rapport au départ. */
    private var rc = 0; private var n = 0; private var scale = 1f
    /** Orientation du sujet par rapport au départ (radians). */
    private var ang = 0f
    private var cur = FloatArray(0); private var anchor = FloatArray(0)
    private val bank = ArrayList<FloatArray>()
    private var prior = FloatArray(0); private var resid = FloatArray(0)
    private val kx = Axis(); private val ky = Axis()
    private var missed = 0; private var sure = 0
    /** Facteur d'inertie appris : les écarts réels à la trajectoire prévue l'ajustent (Kalman adaptatif). */
    private var qs = 1f
    private var frames = 0
    /** Images où le sujet a bougé par rapport au fond ; [reanchored] : motif d'origine repris une fois ce mouvement établi. */
    private var moved = 0; private var reanchored = false
    private var obj = FloatArray(0); private var bgh = FloatArray(0); private var alpha = 0f
    /** Part « sujet » de chaque pixel du motif, apprise du mouvement : ce qui suit le fond n'est pas le sujet. */
    private var fg = FloatArray(0); private var fgN = IntArray(0)
    /** Image précédente (gris) et position du sujet, quand elle a été reconnue avec sûreté. */
    private var prev: Img? = null; private var prevHalf: IntArray? = null; private var qx = 0f; private var qy = 0f
    /** Image précédente, reconnue ou non : mouvement du fond, zones immobiles. */
    private var last: Img? = null; private var lastHalf: IntArray? = null

    private fun img(l: Luma) = Img(l.w, l.h, listOfNotNull(l.px, l.cb, l.cr).toTypedArray())
    private fun half(a: Img): Img {
        val w2 = a.w / 2; val h2 = a.h / 2
        return Img(w2, h2, Array(a.pl.size) { c -> val p = a.pl[c]; IntArray(w2 * h2) { k -> val sx = (k % w2) * 2; val sy = (k / w2) * 2; (p[sy * a.w + sx] + p[sy * a.w + sx + 1] + p[(sy + 1) * a.w + sx] + p[(sy + 1) * a.w + sx + 1]) shr 2 } })
    }
    private val rw get() = (rc * scale).roundToInt().coerceIn(3, minOf(w, h) / 4)

    /** Prend le sujet autour de ([nx], [ny]) ; false si l'image est trop petite. */
    fun start(img: Luma, nx: Float, ny: Float): Boolean {
        rc = maxOf(6, img.w / 20) / 2 * 2
        if (img.w < 2 * rc + 3 || img.h < 2 * rc + 3) return false
        w = img.w; h = img.h; n = 2 * rc + 1; scale = 1f; ang = 0f
        val a = img(img); planes = a.pl.size
        val x = (nx * w).coerceIn(rc.toFloat(), (w - rc - 1).toFloat()); val y = (ny * h).coerceIn(rc.toFloat(), (h - rc - 1).toFloat())
        val vVar = (w / 12f) * (w / 12f)
        kx.reset(x, vVar); ky.reset(y, vVar)
        missed = 0; sure = 0; qs = 1f; moved = 0; reanchored = false
        prior = FloatArray(n * n) { k -> val dx = k % n - rc; val dy = k / n - rc; maxOf(.2f, exp(-(dx * dx + dy * dy) / (2f * (.8f * rc) * (.8f * rc)))) }
        resid = FloatArray(n * n); fg = FloatArray(n * n) { 1f }; fgN = IntArray(n * n)
        cur = sample(a, x, y, rc.toFloat()); anchor = cur.copyOf(); bank.clear()
        obj = FloatArray(bins()); bgh = FloatArray(bins()); alpha = 0f
        learnColour(a, x, y, rc.toFloat(), 1f)
        prev = a; prevHalf = half(a).pl[0]; qx = x; qy = y; last = prev; lastHalf = prevHalf
        return true
    }

    /** Nouvelle position du sujet, prolongée sur sa trajectoire s'il est masqué, ou null s'il est perdu. */
    fun update(luma: Luma): Hit? {
        if (cur.isEmpty() || luma.w != w || luma.h != h) return null
        val a = img(luma); val b = half(a)
        // Mouvement du fond depuis l'image précédente (quand le sujet y était reconnu)
        val ph = lastHalf; val pv = last
        val shift = if (ph != null && pv != null) globalShift(ph, b.pl[0], b.w, b.h, kx.p / 2, ky.p / 2, rw / 2f) else null
        last = a; lastHalf = b.pl[0]
        val q = profile.accel * sqrt(qs); kx.predict(q); ky.predict(q)
        val lost = missed > profile.coast
        val r = rw; val r1 = maxOf(2, r / 2)
        val px = kx.p.coerceIn(r.toFloat(), (w - r - 1).toFloat()); val py = ky.p.coerceIn(r.toFloat(), (h - r - 1).toFloat())
        val rm = 1f + 6f * missed
        val sx = kx.a + rm; val sy = ky.a + rm
        val reach = 3f * sqrt(maxOf(sx, sy)) + w / 12f
        val full = lost || reach >= w / 2f
        // Motifs essayés : courant, flouté selon la vitesse, origine ; toute la mémoire quand le sujet a été perdu
        val speed = hypot(kx.v, ky.v)
        val srcs = ArrayList<FloatArray>()
        srcs += cur
        if (speed > BLUR_FROM) srcs += smear(cur, cvx(r), cvy(r))
        srcs += anchor
        if (missed > 0) srcs += bank
        val wc = weights()
        val fine = srcs.map { work(it, wc, r) }
        val coarse = srcs.take(if (missed > 0) srcs.size else 2).map { work(it, wc, r1) }
        val gate = profile.gate
        fun penalty(x: Float, y: Float): Float {
            if (lost) return 0f
            val d2 = (x - kx.p) * (x - kx.p) / sx + (y - ky.p) * (y - ky.p) / sy
            return gate * minOf(d2, 16f) / 8f
        }
        val lmap = if (alpha > 0f) likelihood(a) else null
        fun colourCost(x: Int, y: Int) = if (lmap == null) 0f else 1f - boxMean(lmap, x, y, maxOf(1, (r * .6f).toInt()))
        fun fused(app: Float, x: Int, y: Int) = if (lmap == null) app else (1 - alpha) * app + alpha * colourCost(x, y)
        // Passe grossière (demi-résolution) : meilleurs candidats espacés, trajectoire comprise
        val cands = ArrayList<Cand>()
        val cx1 = (px / 2).toInt(); val cy1 = (py / 2).toInt(); val rad1 = if (full) maxOf(b.w, b.h) else (reach / 2).toInt()
        for (yy in maxOf(r1, cy1 - rad1)..minOf(b.h - r1 - 1, cy1 + rad1)) for (xx in maxOf(r1, cx1 - rad1)..minOf(b.w - r1 - 1, cx1 + rad1)) {
            var best = Float.MAX_VALUE
            for (k in coarse) best = minOf(best, cost(b, k, xx, yy))
            val s = best + penalty(xx * 2f, yy * 2f)
            if (cands.size >= K && s >= cands.last().score) continue
            val near = cands.indexOfFirst { abs(it.x - xx) <= r1 && abs(it.y - yy) <= r1 }
            if (near >= 0) { if (cands[near].score > s) cands[near] = Cand(xx, yy, s) else continue } else cands += Cand(xx, yy, s)
            cands.sortBy { it.score }
            while (cands.size > K) cands.removeAt(cands.size - 1)
        }
        cands += Cand(px.toInt() / 2, py.toInt() / 2, 0f)
        // Passe fine : meilleure position de chaque candidat, apparence (motifs + couleur) et trajectoire
        var bx = -1; var by = -1; var bScore = Float.MAX_VALUE; var bCost = Float.MAX_VALUE
        val per = ArrayList<Triple<Int, Int, Float>>()
        for (c in cands) {
            var cbx = -1; var cby = -1; var cScore = Float.MAX_VALUE; var cCost = Float.MAX_VALUE
            for (fy in c.y * 2 - 2..c.y * 2 + 2) for (fx in c.x * 2 - 2..c.x * 2 + 2) {
                if (fx < r || fy < r || fx > w - r - 1 || fy > h - r - 1) continue
                var app = Float.MAX_VALUE
                for (k in fine) app = minOf(app, cost(a, k, fx, fy))
                val f = fused(app, fx, fy)
                val s = f + penalty(fx.toFloat(), fy.toFloat())
                if (s < cScore) { cScore = s; cbx = fx; cby = fy; cCost = f }
            }
            if (cbx < 0) continue
            per += Triple(cbx, cby, cCost)
            if (cScore < bScore) { bScore = cScore; bx = cbx; by = cby; bCost = cCost }
        }
        // Le sujet réapparaît (après un poteau, une hésitation) : une ressemblance franche, nettement meilleure que celle
        // du choix dicté par la trajectoire, l'emporte sur la trajectoire — un vrai leurre ressemble autant, pas mieux
        var switched = false
        per.minByOrNull { it.third }?.let { (x, y, c) ->
            if (c < STRONG && c < bCost - SWITCH) { bx = x; by = y; bCost = c; switched = true }
        }
        // Veille globale (à la TLD / LTMU) : quand le suivi local devient médiocre, toute l'image est réexaminée avec
        // le motif d'origine et la mémoire — le sujet a pu sortir de la fenêtre pendant que le suivi hésitait sur le décor
        frames++
        if (reanchored && !full && !switched && (bx < 0 || bCost > REFRESH) && frames % 3 == 0) {
            val refs = (listOf(anchor) + bank)
            val coarseRefs = refs.map { work(it, wc, r1) }; val fineRefs = refs.map { work(it, wc, r) }
            var gx = -1; var gy = -1; var gc = Float.MAX_VALUE
            for (yy in r1 until b.h - r1) for (xx in r1 until b.w - r1) {
                var c = Float.MAX_VALUE
                for (k in coarseRefs) c = minOf(c, cost(b, k, xx, yy))
                if (c < gc) { gc = c; gx = xx; gy = yy }
            }
            if (gx >= 0 && hypot(gx * 2f - bx, gy * 2f - by) > r) {
                var fx0 = -1; var fy0 = -1; var fc = Float.MAX_VALUE
                for (fy in gy * 2 - 2..gy * 2 + 2) for (fx in gx * 2 - 2..gx * 2 + 2) {
                    if (fx < r || fy < r || fx > w - r - 1 || fy > h - r - 1) continue
                    val c = fused(fineRefs.minOf { cost(a, it, fx, fy) }, fx, fy)
                    if (c < fc) { fc = c; fx0 = fx; fy0 = fy }
                }
                // Comparés sur le motif d'origine et la mémoire : le motif courant a pu apprendre le décor où il s'est fixé
                val here = if (bx < 0) Float.MAX_VALUE else fused(fineRefs.minOf { cost(a, it, bx, by) }, bx, by)
                // Le sujet se déplace par rapport au fond : une zone immobile (nuage, façade) n'est pas lui
                val moving = fx0 >= 0 && pv != null && shift != null && !still(pv, a, fx0, fy0, r, shift.first, shift.second)
                if (fx0 >= 0 && moving && fc < REFRESH + .05f && fc < here - .1f) { bx = fx0; by = fy0; bCost = fc; switched = true }
            }
        }
        // Exactement là où la trajectoire l'attend, une ressemblance moindre suffit (apparence qui change, motif pris
        // sur un fond trompeur) ; ailleurs, ou après une perte, il faut une ressemblance franche
        val d2best = if (bx < 0) Float.MAX_VALUE else (bx - kx.p) * (bx - kx.p) / sx + (by - ky.p) * (by - ky.p) / sy
        val limit = when {
            lost -> RELOCK
            sure >= 3 && d2best < 2f -> if (missed > 0) LOST else LOST + .1f
            missed > 0 -> RELOCK
            else -> LOST
        }
        if (bx < 0 || bCost > limit) return miss(bCost)
        // Reprise d'un sujet qui se déplace par rapport au fond : une zone immobile n'est pas lui
        if ((missed > 0 || profile.alwaysMoving) && moved >= 4 && pv != null && shift != null && still(pv, a, bx, by, r, shift.first, shift.second)) return miss(bCost)
        // Saut invraisemblable pour la trajectoire (> 4 écarts types) sans ressemblance franche : c'est le décor que le
        // sujet traverse (nuage, feuillage), pas le sujet — on prolonge la trajectoire
        if (!lost && sure >= 3 && !switched && d2best > 16f && bCost > STRONG) return miss(bCost)
        // Leurre : un autre candidat, ailleurs, ressemble presque autant
        val ambiguous = per.any { (x, y, c) -> hypot((x - bx).toFloat(), (y - by).toFloat()) > r && c < bCost + AMBIG && (lost || (x - kx.p) * (x - kx.p) / sx + (y - ky.p) * (y - ky.p) / sy < 9f) }
        // Recalage sur le motif d'origine : le motif appris dérive peu à peu derrière un sujet flou ou déformé
        val anchorW = work(anchor, wc, r)
        run {
            val at = arrayListOf(anchorW); if (speed > BLUR_FROM) at += work(smear(anchor, cvx(r), cvy(r)), wc, r)
            var best = Float.MAX_VALUE; var bestS = Float.MAX_VALUE; var ax = bx; var ay = by
            for (fy in by - 2..by + 2) for (fx in bx - 2..bx + 2) {
                if (fx < r || fy < r || fx > w - r - 1 || fy > h - r - 1) continue
                val pen = penalty(fx.toFloat(), fy.toFloat())
                for (k in at) { val c = fused(cost(a, k, fx, fy), fx, fy); if (c + pen < bestS) { bestS = c + pen; best = c; ax = fx; ay = fy } }
            }
            // Seulement s'il ne contredit pas la trajectoire : un fond pris avec le sujet au départ ne doit pas le retenir
            if (best < LOST && bestS <= bScore) { bx = ax; by = ay; bCost = minOf(bCost, best) }
        }
        // Accord avec la trajectoire prévue (à moins de 2 écarts types) : une preuve indépendante de l'apparence
        // Recentrage sur la couleur du sujet (mean-shift, à la CamShift) : le motif ne glisse pas vers un bord du sujet
        if (lmap != null && alpha > .15f) {
            repeat(2) {
                var sw = 0f; var mx = 0f; var my = 0f
                for (yy in maxOf(0, by - r)..minOf(h - 1, by + r)) for (xx in maxOf(0, bx - r)..minOf(w - 1, bx + r)) {
                    val l = lik(bin(a, yy * w + xx)) - .5f
                    if (l > 0f) { sw += l; mx += l * (xx - bx); my += l * (yy - by) }
                }
                if (sw > 0f) {
                    // Seulement si le motif y reconnaît encore le sujet aussi bien : la couleur seule peut tirer vers un
                    // fond de même teinte
                    val nx = (bx + (mx / sw * .5f).roundToInt()).coerceIn(r, w - r - 1); val ny = (by + (my / sw * .5f).roundToInt()).coerceIn(r, h - r - 1)
                    if (nx != bx || ny != by) {
                        val c = fine.minOf { cost(a, it, nx, ny) }; val c0 = fine.minOf { cost(a, it, bx, by) }
                        if (c <= c0 + .01f) { bx = nx; by = ny }
                    }
                }
            }
        }
        // Recentrage sur le sujet détouré par le mouvement : sur un sujet allongé (voiture, avion), le motif glisse
        // sinon peu à peu vers une extrémité
        if (moved >= 4) {
            var sw = 0f; var mx = 0f; var my = 0f
            for (k in 0 until n * n) if (fgN[k] >= 2 && fg[k] > .6f) { val wgt = fg[k] - .5f; sw += wgt; mx += wgt * (k % n - rc); my += wgt * (k / n - rc) }
            if (sw > n * .5f) {
                val f = rc * scale / rc * .5f; val ca = cos(ang); val sa = sin(ang)
                val ox = mx / sw * f; val oy = my / sw * f
                val nx = (bx + (ox * ca - oy * sa).roundToInt()).coerceIn(r, w - r - 1); val ny = (by + (ox * sa + oy * ca).roundToInt()).coerceIn(r, h - r - 1)
                if (nx != bx || ny != by) {
                    val c = fine.minOf { cost(a, it, nx, ny) }; val c0 = fine.minOf { cost(a, it, bx, by) }
                    if (c <= c0 + .05f) { bx = nx; by = ny }
                }
            }
        }
        // Inertie : écart normalisé à la prévision, moyenné ; > 1, le sujet est plus vif que prévu
        if (!lost && !switched && missed == 0 && sure >= 2) {
            val nis = ((bx - kx.p) * (bx - kx.p) / sx + (by - ky.p) * (by - ky.p) / sy) / 2f
            qs = (qs * exp(.25f * (minOf(nis, 6f) - 1f))).coerceIn(.5f, 30f)
        }
        val onTrack = !lost && sure >= 1 && (bx - kx.p) * (bx - kx.p) / sx + (by - ky.p) * (by - ky.p) / sy < 4f
        if (lost) { kx.reset(bx.toFloat(), (w / 12f) * (w / 12f)); ky.reset(by.toFloat(), (w / 12f) * (w / 12f)) }
        else { val rr = if (switched) 25f else 1f + 40f * bCost * bCost; kx.update(bx.toFloat(), rr); ky.update(by.toFloat(), rr) }
        val before = prev; val beforeHalf = prevHalf
        if (missed == 0 && before != null && beforeHalf != null) {
            val (gx, gy) = shift ?: (0f to 0f)
            learnForeground(before, a, gx, gy, bx.toFloat(), by.toFloat())
        }
        missed = 0
        prev = a; prevHalf = b.pl[0]; qx = bx.toFloat(); qy = by.toFloat()
        sure++
        // Garde-fou contre la dérive (à la LTMU) : une vue qui ne ressemble plus du tout au sujet d'origine n'est pas
        // apprise — sans quoi le motif glisse sur le décor (poteau, façade) et s'y installe
        val faithful = cost(a, anchorW, bx, by) < ANCHOR_KEEP
        // Sujet pris au départ sur un fond trompeur (avion devant un nuage, oiseau devant des branches) : une fois son
        // mouvement propre établi et la trajectoire suivie, la vue présente — détourée par le mouvement — devient la
        // référence ; l'ancienne, polluée par ce fond, est oubliée
        if (!reanchored && moved >= 4 && onTrack && !ambiguous && bCost < limit) {
            reanchored = true
            val p = sample(a, bx.toFloat(), by.toFloat(), rc * scale)
            anchor = p.copyOf()
            for (k in cur.indices) cur[k] = cur[k] * .5f + p[k] * .5f
        }
        if (faithful && !ambiguous && (bCost < REFRESH || (onTrack && bCost < limit))) {
            learn(a, bx.toFloat(), by.toFloat(), bCost < REFRESH)
        }
        return Hit(bx.toFloat() / w, by.toFloat() / h, bCost, size = rw.toFloat() / w)
    }

    private fun miss(c: Float): Hit? {
        missed++; prev = null
        if (missed > profile.coast || sure < 2) return null
        val x = kx.p.coerceIn(0f, w - 1f); val y = ky.p.coerceIn(0f, h - 1f)
        return Hit(x / w, y / h, minOf(c, 1f), predicted = true, size = rw.toFloat() / w)
    }

    /** Image sûre : apparence, fiabilité des pixels, couleur, mémoire et échelle mises à jour. */
    private fun learn(a: Img, x: Float, y: Float, sureView: Boolean) {
        // Échelle : le sujet a-t-il grandi ou rapetissé ?
        val wc0 = weights(); val k0 = canon(cur, wc0)
        var bestF = 1f; var bestC = zncc(k0, sample(a, x, y, rc * scale), wc0)
        for (f in floatArrayOf(.9f, 1.11f)) {
            val c = zncc(k0, sample(a, x, y, rc * scale * f), wc0)
            if (c < bestC - .01f) { bestC = c; bestF = f }
        }
        if (bestF != 1f) scale = (scale * Math.pow(bestF.toDouble(), .6).toFloat()).coerceIn(.4f, 3f)
        // Orientation : le sujet a-t-il viré ?
        if (profile.rotates) {
            var bestA = 0f; var bestR = zncc(k0, sample(a, x, y, rc * scale), wc0)
            for (d in floatArrayOf(-2.5f * ROT_STEP, -ROT_STEP, ROT_STEP, 2.5f * ROT_STEP)) {
                val c = zncc(k0, sample(a, x, y, rc * scale, ang + d), wc0)
                if (c < bestR - .01f) { bestR = c; bestA = d }
            }
            ang += bestA * .7f
        }
        val p = sample(a, x, y, rc * scale)
        // Fiabilité : écart résiduel par pixel entre la vue et le motif, à moyennes égalisées
        val nn = n * n
        val mps = FloatArray(planes) { mean(p, it) }; val mcs = FloatArray(planes) { mean(cur, it) }
        val err = FloatArray(nn)
        for (k in 0 until nn) {
            var e = 0f
            for (c in 0 until planes) { val d = (p[c * nn + k] - mps[c]) - (cur[c * nn + k] - mcs[c]); e += d * d }
            err[k] = e
            resid[k] = resid[k] * .85f + e * .15f
        }
        // Vue reconnue surtout par sa trajectoire : apprise à petite dose, ni couleur ni mémoire
        val l = profile.learn * (if (sureView) 1f else .3f)
        // Mise à jour robuste : un pixel très différent du motif (poteau, feuillage passé devant) n'est pas appris
        for (k in cur.indices) { val q = k % nn; val lk = l * exp(-err[q] / (4f * VAR0 * planes)); cur[k] = cur[k] * (1 - lk) + p[k] * lk }
        if (!sureView) return
        learnColour(a, x, y, rc * scale, .05f)
        // Mémoire : une vue nettement différente de toutes celles gardées
        if (sure % 4 == 0) {
            val kp = canon(p, wc0)
            val far = (listOf(anchor) + bank).all { zncc(kp, it, wc0) > .2f }
            if (far) { bank += p.copyOf(); if (bank.size > 4) bank.removeAt(0) }
        }
    }
    private fun mean(t: FloatArray, c: Int): Float { val nn = n * n; var s = 0f; for (k in 0 until nn) s += t[c * nn + k]; return s / nn }

    /** Poids canoniques : centre privilégié × fiabilité apprise. */
    private fun weights() = FloatArray(n * n) { k -> maxOf(.03f, prior[k] * (.1f + .9f * fg[k]) / (1f + resid[k] / (VAR0 * planes))) }

    /**
     * Mouvement du fond entre deux images (demi-résolution, gris) : décalage médian de blocs texturés pris hors du
     * sujet (centré en [ex], [ey], rayon [er]). (0, 0) si le fond est trop uni pour en juger.
     */
    private fun globalShift(p: IntArray, c: IntArray, w2: Int, h2: Int, ex: Float, ey: Float, er: Float): Pair<Float, Float> {
        val dxs = ArrayList<Int>(); val dys = ArrayList<Int>()
        val bs = 4; val sr = 5
        for (gy in 1..4) for (gx in 1..5) {
            val cx = gx * w2 / 6; val cy = gy * h2 / 5
            if (hypot(cx - ex, cy - ey) < er + bs + 4) continue
            if (cx - bs - sr < 0 || cy - bs - sr < 0 || cx + bs + sr >= w2 || cy + bs + sr >= h2) continue
            var sum = 0; var sq = 0
            for (j in -bs until bs) for (i in -bs until bs) { val v = p[(cy + j) * w2 + cx + i]; sum += v; sq += v * v }
            val nb = 4 * bs * bs
            if (sq - sum.toFloat() * sum / nb < 40f * nb) continue
            var best = Int.MAX_VALUE; var second = Int.MAX_VALUE; var bdx = 0; var bdy = 0
            for (dy in -sr..sr) for (dx in -sr..sr) {
                var sad = 0
                for (j in -bs until bs) for (i in -bs until bs) sad += abs(p[(cy + j) * w2 + cx + i] - c[(cy + j + dy) * w2 + cx + i + dx])
                if (sad < best) { if (abs(dx - bdx) + abs(dy - bdy) > 1) second = best; best = sad; bdx = dx; bdy = dy }
                else if (sad < second && abs(dx - bdx) + abs(dy - bdy) > 1) second = sad
            }
            if (second - best < nb) continue
            dxs += bdx; dys += bdy
        }
        if (dxs.size < 3) return 0f to 0f
        dxs.sort(); dys.sort()
        return dxs[dxs.size / 2] * 2f to dys[dys.size / 2] * 2f
    }

    /** La zone centrée en ([x], [y]) est-elle restée identique au fond décalé de ([gx], [gy]) depuis l'image [p] ? */
    private fun still(p: Img, c: Img, x: Int, y: Int, r: Int, gx: Float, gy: Float): Boolean {
        // Presque aucun pixel changé (au-delà du bruit) : même un sujet fin (avion) qui bouge en change bien plus
        val ox = gx.roundToInt(); val oy = gy.roundToInt(); var changed = 0; var nb = 0
        val g0 = p.pl[0]; val g1 = c.pl[0]
        for (j in -r..r) for (i in -r..r) {
            val px = x + i - ox; val py = y + j - oy
            if (px < 0 || py < 0 || px >= w || py >= h) continue
            if (abs(g1[(y + j) * w + x + i] - g0[py * w + px]) >= 14) changed++
            nb++
        }
        return nb > 0 && changed * 100 < nb * 6
    }

    /**
     * Chaque pixel du motif suit-il le sujet (de ([qx], [qy]) à ([x], [y])) ou le fond (décalé de [gx], [gy]) ?
     * Quand les deux mouvements diffèrent, le pixel le dit : un nuage ou un mur pris avec le sujet au départ cesse de
     * compter, au lieu de retenir le suivi sur place.
     */
    private fun learnForeground(p: Img, c: Img, gx: Float, gy: Float, x: Float, y: Float) {
        if (hypot(x - qx - gx, y - qy - gy) < 1.5f) return
        moved++
        val rad = rc * scale; val g0 = p.pl[0]; val g1 = c.pl[0]; val ca = cos(ang); val sa = sin(ang)
        fun at(pl: IntArray, im: Img, fx: Float, fy: Float): Float? {
            val ix = fx.roundToInt(); val iy = fy.roundToInt()
            return if (ix < 0 || iy < 0 || ix >= im.w || iy >= im.h) null else pl[iy * im.w + ix].toFloat()
        }
        for (j in 0 until n) for (i in 0 until n) {
            val ux = (i - rc) * rad / rc; val uy = (j - rc) * rad / rc
            val ox = ux * ca - uy * sa; val oy = ux * sa + uy * ca
            val v0 = at(g0, p, qx + ox, qy + oy) ?: continue
            val vs = at(g1, c, x + ox, y + oy) ?: continue
            val vb = at(g1, c, qx + ox + gx, qy + oy + gy) ?: continue
            val es = abs(v0 - vs); val eb = abs(v0 - vb)
            if (abs(es - eb) < 4f) continue
            val e = ((eb - es) / (eb + es + 4f)).coerceIn(-1f, 1f)
            val k = j * n + i
            fg[k] = (fg[k] * .5f + .5f * (e + 1) / 2).coerceIn(0f, 1f); fgN[k]++
        }
    }

    /** Motif prêt dans la grille du sujet (sans rotation), pour comparer à une vue échantillonnée par [sample]. */
    private fun canon(t: FloatArray, wc: FloatArray) = work(t, wc, rc, upright = true)

    /** 1 − corrélation pondérée entre un motif prêt et des valeurs canoniques brutes. */
    private fun zncc(k: Work, v: FloatArray, wc: FloatArray): Float {
        val nn = n * n; var dot = 0f; var aa = 0f
        for (c in 0 until planes) {
            var sw = 0f; var sww = 0f; var d = 0f
            for (i in 0 until nn) { val x = v[c * nn + i]; val wv = k.w[i] * x; sw += wv; sww += wv * x; d += k.wt[c * nn + i] * x }
            dot += d; aa += sww - sw * sw / k.ws
        }
        val eps = NOISE_VAR * k.ws * planes
        return 1f - dot / sqrt((aa + eps) * (k.tt + eps))
    }

    /** Valeurs (tous plans) autour de ([cx], [cy]), sur la grille canonique couvrant le rayon [rad] (bilinéaire). */
    private fun sample(im: Img, cx: Float, cy: Float, rad: Float, angle: Float = ang): FloatArray {
        val nn = n * n; val out = FloatArray(nn * im.pl.size)
        val ca = cos(angle); val sa = sin(angle)
        for (j in 0 until n) for (i in 0 until n) {
            val ux = (i - rc) * rad / rc; val uy = (j - rc) * rad / rc
            val x = (cx + ux * ca - uy * sa).coerceIn(0f, im.w - 1.001f); val y = (cy + ux * sa + uy * ca).coerceIn(0f, im.h - 1.001f)
            val x0 = x.toInt(); val y0 = y.toInt(); val fx = x - x0; val fy = y - y0
            val x1 = minOf(x0 + 1, im.w - 1); val y1 = minOf(y0 + 1, im.h - 1)
            for (c in im.pl.indices) {
                val p = im.pl[c]
                val top = p[y0 * im.w + x0] + (p[y0 * im.w + x1] - p[y0 * im.w + x0]) * fx
                val bot = p[y1 * im.w + x0] + (p[y1 * im.w + x1] - p[y1 * im.w + x0]) * fx
                out[c * nn + j * n + i] = top + (bot - top) * fy
            }
        }
        return out
    }

    /** Motif canonique brut ramené au rayon [r] (bilinéaire), pondéré et centré. */
    private fun work(src: FloatArray, wc: FloatArray, r: Int, upright: Boolean = false): Work {
        val m = 2 * r + 1; val mm = m * m; val nn = n * n
        val wv = FloatArray(mm); val vals = FloatArray(mm * planes)
        val step = (n - 1f) / (m - 1); val ca = if (upright) 1f else cos(ang); val sa = if (upright) 0f else sin(ang)
        for (j in 0 until m) for (i in 0 until m) {
            // Grille de l'image → grille du sujet (tournée de −[ang]) ; hors du motif, poids nul
            val di = (i - r).toFloat(); val dj = (j - r).toFloat()
            val ur = rc + (di * ca + dj * sa) * step; val vr = rc + (-di * sa + dj * ca) * step
            val inside = ur >= -.01f && vr >= -.01f && ur <= n - .99f && vr <= n - .99f
            val u = ur.coerceIn(0f, n - 1f); val v = vr.coerceIn(0f, n - 1f)
            val u0 = minOf(u.toInt(), n - 2); val v0 = minOf(v.toInt(), n - 2); val fu = u - u0; val fv = v - v0
            fun bil(arr: FloatArray, off: Int): Float {
                val t = arr[off + v0 * n + u0] + (arr[off + v0 * n + u0 + 1] - arr[off + v0 * n + u0]) * fu
                val bt = arr[off + (v0 + 1) * n + u0] + (arr[off + (v0 + 1) * n + u0 + 1] - arr[off + (v0 + 1) * n + u0]) * fu
                return t + (bt - t) * fv
            }
            wv[j * m + i] = if (inside) bil(wc, 0) else 0f
            for (c in 0 until planes) vals[c * mm + j * m + i] = bil(src, c * nn)
        }
        var ws = 0f; for (x in wv) ws += x
        val wt = FloatArray(mm * planes); var tt = 0f
        for (c in 0 until planes) {
            var mu = 0f; for (k in 0 until mm) mu += wv[k] * vals[c * mm + k]
            mu /= ws
            for (k in 0 until mm) { val d = vals[c * mm + k] - mu; wt[c * mm + k] = wv[k] * d; tt += wv[k] * d * d }
        }
        return Work(r, wv, wt, ws, tt)
    }

    /** Vitesse (Kalman) dans la grille du sujet, à l'échelle du rayon de travail [r]. */
    private fun cvx(r: Int) = (kx.v * cos(ang) + ky.v * sin(ang)) * rc / r
    private fun cvy(r: Int) = (-kx.v * sin(ang) + ky.v * cos(ang)) * rc / r

    /** Motif moyenné le long de la vitesse ([vx], [vy] en pixels canoniques par image) : le flou de bougé. */
    private fun smear(t: FloatArray, vx: Float, vy: Float): FloatArray {
        val nn = n * n; val out = FloatArray(t.size)
        for (c in 0 until planes) for (j in 0 until n) for (i in 0 until n) {
            var sum = 0f
            for (s in -2..2) {
                val ii = (i - (s * vx * .125f).roundToInt()).coerceIn(0, n - 1); val jj = (j - (s * vy * .125f).roundToInt()).coerceIn(0, n - 1)
                sum += t[c * nn + jj * n + ii]
            }
            out[c * nn + j * n + i] = sum / 5
        }
        return out
    }

    /** 1 − corrélation normalisée pondérée (tous plans) entre le motif [k] et l'image centrée en ([cx], [cy]). */
    private fun cost(im: Img, k: Work, cx: Int, cy: Int): Float {
        val r = k.r; val m = 2 * r + 1; val mm = m * m
        var dot = 0f; var aa = 0f
        for (c in im.pl.indices) {
            val pl = im.pl[c]; val base = c * mm
            var sw = 0f; var sww = 0f; var d = 0f
            for (j in 0 until m) {
                val o = (cy - r + j) * im.w + cx - r; val jo = j * m
                for (i in 0 until m) { val v = pl[o + i].toFloat(); val wv = k.w[jo + i] * v; sw += wv; sww += wv * v; d += k.wt[base + jo + i] * v }
            }
            dot += d; aa += sww - sw * sw / k.ws
        }
        val eps = NOISE_VAR * k.ws * im.pl.size
        return 1f - dot / sqrt((aa + eps) * (k.tt + eps))
    }

    // ---------- Couleur : probabilité « sujet » de chaque teinte, face à son entourage ----------

    private fun bins() = if (planes >= 3) 256 else 32
    private fun bin(im: Img, k: Int): Int {
        if (im.pl.size < 3) return (im.pl[0][k] shr 3).coerceIn(0, 31)
        val y = im.pl[0][k] + 20
        val cb = (im.pl[1][k] * 32 / y + 32).coerceIn(0, 63) shr 2; val cr = (im.pl[2][k] * 32 / y + 32).coerceIn(0, 63) shr 2
        return cb * 16 + cr
    }
    private fun learnColour(a: Img, x: Float, y: Float, rad: Float, rate: Float) {
        val nb = bins(); val o = FloatArray(nb); val g = FloatArray(nb)
        val ri = rad * .75f; val r0 = rad * 1.5f; val r1 = rad * 2.6f
        for (yy in maxOf(0, (y - r1).toInt())..minOf(a.h - 1, (y + r1).toInt())) for (xx in maxOf(0, (x - r1).toInt())..minOf(a.w - 1, (x + r1).toInt())) {
            val dx = abs(xx - x); val dy = abs(yy - y)
            if (hypot(dx, dy) <= ri) o[bin(a, yy * a.w + xx)] += 1f
            else if (maxOf(dx, dy) >= r0) g[bin(a, yy * a.w + xx)] += 1f
        }
        val so = o.sum(); val sg = g.sum()
        if (so <= 0f || sg <= 0f) return
        for (i in 0 until nb) { obj[i] = obj[i] * (1 - rate) + o[i] / so * rate; bgh[i] = bgh[i] * (1 - rate) + g[i] / sg * rate }
        // Pouvoir de distinction : probabilité moyenne « sujet » dans le sujet moins dans l'entourage
        var inS = 0f; var outS = 0f
        for (i in 0 until nb) { val l = lik(i); inS += obj[i] * l; outS += bgh[i] * l }
        alpha = profile.colour * ((inS - outS - .1f) / .4f).coerceIn(0f, 1f)
    }
    private fun lik(i: Int) = (obj[i] + 1e-3f) / (obj[i] + bgh[i] + 2e-3f)
    /** Image intégrale de la probabilité « sujet ». */
    private fun likelihood(a: Img): FloatArray {
        val W1 = a.w + 1; val s = FloatArray(W1 * (a.h + 1))
        for (y in 0 until a.h) {
            var row = 0f
            for (x in 0 until a.w) { row += lik(bin(a, y * a.w + x)); s[(y + 1) * W1 + x + 1] = s[y * W1 + x + 1] + row }
        }
        return s
    }
    private fun boxMean(s: FloatArray, x: Int, y: Int, r: Int): Float {
        val W1 = w + 1
        val x0 = maxOf(0, x - r); val y0 = maxOf(0, y - r); val x1 = minOf(w, x + r + 1); val y1 = minOf(h, y + r + 1)
        val area = (x1 - x0) * (y1 - y0)
        return (s[y1 * W1 + x1] - s[y0 * W1 + x1] - s[y1 * W1 + x0] + s[y0 * W1 + x0]) / area
    }

    companion object {
        /** Écart (1 − corrélation, couleur comprise) au-delà duquel le sujet n'est pas reconnu. */
        const val LOST = 0.5f
        /** En deçà, l'apparence est apprise. */
        private const val REFRESH = 0.3f
        /** Seuil de reprise après une perte : plus strict, pour ne pas s'accrocher à autre chose. */
        private const val RELOCK = 0.32f
        /** Variance du bruit de la visée (niveaux²) : un motif presque uni n'est jamais « sûr ». */
        private const val NOISE_VAR = 16f
        /** Écart résiduel (niveaux²) à partir duquel un pixel du motif compte moitié. */
        private const val VAR0 = 400f
        /** Candidats gardés de la passe grossière. */
        private const val K = 4
        /** Écart d'apparence en deçà duquel un autre candidat est un leurre. */
        private const val AMBIG = .06f
        /** Vitesse (pixels par image) au-delà de laquelle le motif flouté est essayé aussi. */
        private const val BLUR_FROM = 1.5f
        /** Ressemblance franche, et avance sur le choix de la trajectoire, qui font préférer l'apparence. */
        private const val STRONG = .25f
        private const val SWITCH = .2f
        /** Pas de l'essai d'orientation (radians). */
        private const val ROT_STEP = .12f
        /** Écart maximal au motif d'origine d'une vue apprise. */
        private const val ANCHOR_KEEP = .6f
    }
}
