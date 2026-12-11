package dev.zremote.camera

import kotlin.math.hypot
import kotlin.math.max

/** État du suivi de la lumière réelle pendant le guide du pinceau lumineux. */
enum class LpFollow { WARMING, ON_TRACK, OFF_TRACK, LOST }

/**
 * Suivi de la source lumineuse réelle, vue par la caméra du téléphone, comparée au tracé attendu ([plan]).
 *
 * Le téléphone ne voit pas la scène sous le même angle que le boîtier : aucun calibrage n'est demandé, la
 * correspondance (rotation, échelle, décalage, miroir éventuel) est recalculée à chaque relevé par moindres carrés
 * entre les positions vues lumière allumée et la position du guide au même instant (moins [lagMs], le temps de
 * réaction). L'écart est la distance des derniers relevés, recalés, au tracé autour de leur instant, en hauteur de
 * cadre ; au-delà de [tolerance] pendant [holdMs] : [LpFollow.OFF_TRACK]. Plus de lumière vue pendant un trait
 * depuis [lostMs] : [LpFollow.LOST]. Avant [warmupMs] de trait vu (ou un tracé trop court pour recaler) : [LpFollow.WARMING].
 *
 * Positions vues : 0..1 dans l'image du téléphone, de rapport largeur/hauteur [obsAspect].
 */
class LightFollower(
    private val plan: LightPlan,
    private val obsAspect: Float,
    val tolerance: Float,
    private val lagMs: Long = 250,
    private val warmupMs: Long = 1_500,
    private val lostMs: Long = 2_500,
    private val holdMs: Long = 600,
) {
    private class Obs(val t: Long, val x: Double, val y: Double)
    private class Pair2(val o: Obs, val ex: Double, val ey: Double)

    private val aspect = plan.drawing.aspect.toDouble()
    private val pairs = ArrayList<Pair2>()
    private val recent = ArrayDeque<Obs>()
    private var since: Long? = null
    private var offSince: Long? = null
    private var current: Fit? = null

    /** La lumière a été vue au moins une fois. */
    var seen = false; private set
    /** Dernier écart mesuré (hauteur de cadre), null avant recalage. */
    var deviation: Float? = null; private set
    /** Dernière position vue, recalée dans le cadre du boîtier (0..1), null avant recalage. */
    var position: FloatArray? = null; private set
    var state = LpFollow.WARMING; private set

    /**
     * Recalage courant de l'image du téléphone dans le cadre du boîtier, en coordonnées 0..1 des deux côtés :
     * X = m[0]·x + m[1]·y + m[2], Y = m[3]·x + m[4]·y + m[5] ; null avant le premier recalage.
     */
    fun warp(): FloatArray? = current?.let { f ->
        val oa = obsAspect.toDouble()
        val s = if (f.mirror) -1.0 else 1.0
        floatArrayOf(
            (f.ar * oa / aspect).toFloat(), (-f.ai * s / aspect).toFloat(), (f.br / aspect).toFloat(),
            (f.ai * oa).toFloat(), (f.ar * s).toFloat(), f.bi.toFloat(),
        )
    }

    /** Ajoute un relevé à [t] ms depuis l'ouverture ; [x], [y] null : pas de lumière vue. */
    fun add(t: Long, x: Float?, y: Float?): LpFollow {
        val cur = plan.at(t)
        if (since == null || !cur.on || x != null) since = t
        if (x != null && y != null) {
            seen = true
            val o = Obs(t, x * obsAspect.toDouble(), y.toDouble())
            recent.addLast(o)
            while (recent.size > 1 && t - recent.first().t > RECENT_MS) recent.removeFirst()
            val e = plan.at(t - lagMs)
            // Une fois recalé, un relevé hors du motif ne fausse pas le recalage
            val off = current?.let { f -> nearest(f.map(o), t) > tolerance } ?: false
            if (e.on && t - lagMs >= 0 && !off) pairs += Pair2(o, e.x * aspect, e.y.toDouble())
        }
        state = judge(t, cur.on)
        return state
    }

    private fun judge(t: Long, on: Boolean): LpFollow {
        if (on && t - (since ?: t) > lostMs) return LpFollow.LOST
        if (pairs.size < MIN_PAIRS || pairs.last().o.t - pairs.first().o.t < warmupMs || spread() < MIN_SPREAD) return LpFollow.WARMING
        val fit = fit(pairs) ?: run { current = null; return hold(t, Float.MAX_VALUE) }
        val trimmed = if (pairs.size >= 15) {
            val keep = pairs.sortedBy { fit.err(it) }.take((pairs.size * 0.8).toInt())
            fit(keep) ?: fit
        } else fit
        current = trimmed
        val d = recent.filter { t - it.t <= RECENT_MS }.map { o -> nearest(trimmed.map(o), o.t) }.sorted()
        if (d.isEmpty()) return state.takeIf { it != LpFollow.WARMING } ?: LpFollow.ON_TRACK
        recent.lastOrNull()?.let { o -> trimmed.map(o).let { p -> position = floatArrayOf((p[0] / aspect).toFloat(), p[1].toFloat()) } }
        return hold(t, d[d.size / 2].toFloat())
    }

    private fun hold(t: Long, dev: Float): LpFollow {
        deviation = dev.takeIf { it != Float.MAX_VALUE }
        if (dev <= tolerance) { offSince = null; return LpFollow.ON_TRACK }
        val s = offSince ?: t.also { offSince = it }
        return if (t - s >= holdMs) LpFollow.OFF_TRACK else state.takeIf { it != LpFollow.LOST } ?: LpFollow.WARMING
    }

    /** Étendue du tracé attendu déjà couvert (écart type des positions), en hauteur de cadre. */
    private fun spread(): Double {
        val mx = pairs.sumOf { it.ex } / pairs.size; val my = pairs.sumOf { it.ey } / pairs.size
        return kotlin.math.sqrt(pairs.sumOf { (it.ex - mx) * (it.ex - mx) + (it.ey - my) * (it.ey - my) } / pairs.size)
    }

    /** Distance de [p] (cadre du boîtier) au guide entre t − 1,2 s et t + 0,4 s. */
    private fun nearest(p: DoubleArray, t: Long): Double {
        var best = Double.MAX_VALUE
        var k = t - lagMs - WINDOW_BEFORE_MS
        while (k <= t + WINDOW_AFTER_MS) {
            val c = plan.at(k)
            best = minOf(best, hypot(c.x * aspect - p[0], c.y - p[1]))
            k += 40
        }
        return best
    }

    /** Similitude (complexe) w = a·z + b, ou a·conj(z) + b si [mirror]. */
    private class Fit(val ar: Double, val ai: Double, val br: Double, val bi: Double, val mirror: Boolean) {
        fun map(o: Obs): DoubleArray {
            val zx = o.x; val zy = if (mirror) -o.y else o.y
            return doubleArrayOf(ar * zx - ai * zy + br, ar * zy + ai * zx + bi)
        }
        fun err(p: Pair2) = map(p.o).let { hypot(it[0] - p.ex, it[1] - p.ey) }
    }

    /** Moindres carrés (Procuste) avec et sans miroir ; garde le meilleur. Null si la lumière n'a pas bougé. */
    private fun fit(ps: List<Pair2>): Fit? = listOf(false, true).mapNotNull { m -> fit(ps, m) }.minByOrNull { f -> ps.sumOf { f.err(it).let { e -> e * e } } }

    private fun fit(ps: List<Pair2>, mirror: Boolean): Fit? {
        val n = ps.size.toDouble()
        val zx0 = ps.sumOf { it.o.x } / n; val zy0 = ps.sumOf { if (mirror) -it.o.y else it.o.y } / n
        val wx0 = ps.sumOf { it.ex } / n; val wy0 = ps.sumOf { it.ey } / n
        var szz = 0.0; var sr = 0.0; var si = 0.0
        for (p in ps) {
            val zx = p.o.x - zx0; val zy = (if (mirror) -p.o.y else p.o.y) - zy0
            val wx = p.ex - wx0; val wy = p.ey - wy0
            szz += zx * zx + zy * zy
            // w · conj(z)
            sr += wx * zx + wy * zy
            si += wy * zx - wx * zy
        }
        if (szz < STATIC * n) return null
        val ar = sr / szz; val ai = si / szz
        return Fit(ar, ai, wx0 - (ar * zx0 - ai * zy0), wy0 - (ar * zy0 + ai * zx0), mirror)
    }

    companion object {
        private const val MIN_PAIRS = 8
        private const val MIN_SPREAD = 0.04
        private const val RECENT_MS = 500L
        private const val WINDOW_BEFORE_MS = 1_000L
        private const val WINDOW_AFTER_MS = 400L
        /** En dessous (variance par relevé, image du téléphone) : la lumière est restée immobile. */
        private const val STATIC = 1e-5

        /** Tolérances (souple, normale, stricte) en part de la taille du dessin, en hauteur de cadre. */
        val LEVELS = floatArrayOf(0.45f, 0.3f, 0.18f)

        fun tolerance(drawing: LightDrawing, level: Int): Float =
            LEVELS[level.coerceIn(0, LEVELS.lastIndex)] * max(drawing.extent, 0.3f)
    }
}
