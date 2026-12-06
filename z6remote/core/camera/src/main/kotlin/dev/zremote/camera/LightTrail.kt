package dev.zremote.camera

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Traînée lumineuse laissée dans une vue d'un pinceau lumineux en poses enchaînées : ses deux bouts ([sx], [sy] le
 * début, [ex], [ey] la fin, en pixels), sa couleur moyenne (RGB) et son épaisseur (px). [count] : pixels éclairés.
 */
data class Streak(
    val sx: Float, val sy: Float, val ex: Float, val ey: Float,
    val color: Int, val width: Float, val count: Int,
) {
    /** La même, parcourue dans l'autre sens. */
    fun reversed() = copy(sx = ex, sy = ey, ex = sx, ey = sy)
    val length get() = hypot(ex - sx, ey - sy)
}

/**
 * Pinceau lumineux en poses enchaînées : entre deux vues, l'obturateur reste fermé un instant et la lumière qui bouge
 * n'est pas enregistrée ; le trait sortirait en pointillés. Chaque vue est comparée au fond (la scène sans la lumière)
 * pour isoler sa traînée ; la fin d'une traînée et le début de la suivante sont reliés par un **pont** : la forme du
 * dessin modèle pendant le temps mort, recalée pour partir exactement du bout réel et arriver au début réel (la courbure
 * du geste est gardée) ; à défaut de dessin, une courbe d'Hermite qui prolonge les deux traînées.
 *
 * Images : pixels ARGB, [w] × [h] ; positions du dessin : 0..1 dans le cadre (le dessin a été tracé sur la visée).
 */
object LightTrail {
    /** Lumière nouvelle : nettement plus claire que le fond, et assez claire en soi. */
    private const val MIN_LEVEL = 110
    private const val MIN_RISE = 50
    /** En dessous (part de l'image), une vue est sans traînée (lumière éteinte, ou reflet). */
    private const val MIN_SHARE = 0.00004

    private fun level(c: Int) = max(c shr 16 and 0xFF, max(c shr 8 and 0xFF, c and 0xFF))

    /** Pixels de [px] éclairés par la lumière tracée (absente de [bg], le fond). */
    fun mask(px: IntArray, bg: IntArray?): BooleanArray = BooleanArray(px.size) { i ->
        val v = level(px[i])
        v >= MIN_LEVEL && (bg == null || v - level(bg[i]) >= MIN_RISE)
    }

    /**
     * Traînée de la vue : bouts = les deux pixels éclairés les plus éloignés (diamètre approché en deux passes),
     * couleur = moyenne des pixels les plus clairs, épaisseur = surface / longueur. Null : pas de traînée.
     * Orientée : son début est le bout le plus proche de ([fromX], [fromY]) quand il est donné.
     */
    fun streak(px: IntArray, mask: BooleanArray, w: Int, h: Int, fromX: Float? = null, fromY: Float? = null): Streak? {
        val idx = ArrayList<Int>()
        for (i in mask.indices) if (mask[i]) idx += i
        if (idx.size < max(3, (w.toLong() * h * MIN_SHARE).toInt())) return null
        fun far(fromI: Int): Int {
            val fx = fromI % w; val fy = fromI / w
            var best = fromI; var d = -1L
            for (i in idx) { val dx = (i % w - fx).toLong(); val dy = (i / w - fy).toLong(); val q = dx * dx + dy * dy; if (q > d) { d = q; best = i } }
            return best
        }
        val a = far(far(idx[0]))
        val b = far(a)
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        val top = idx.maxOf { level(px[it]) } * 0.8
        for (i in idx) { val c = px[i]; if (level(c) >= top) { r += c shr 16 and 0xFF; g += c shr 8 and 0xFF; bl += c and 0xFF; n++ } }
        val color = if (n == 0) 0xFFFFFF else ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (bl / n).toInt()
        val len = hypot((a % w - b % w).toFloat(), (a / w - b / w).toFloat())
        val width = (idx.size / max(len, 1f)).coerceIn(1f, max(1f, min(w, h) * 0.05f))
        var s = Streak((a % w).toFloat(), (a / w).toFloat(), (b % w).toFloat(), (b / w).toFloat(), color, width, idx.size)
        if (fromX != null && fromY != null && hypot(s.ex - fromX, s.ey - fromY) < hypot(s.sx - fromX, s.sy - fromY)) s = s.reversed()
        return s
    }

    /**
     * Traînée de la vue repérée le long du dessin : chaque pixel éclairé est rapporté à l'instant du tracé attendu le plus
     * proche (de [openMs] − 300 ms à [closeMs] + 300 ms) ; le début est la moyenne des pixels des premiers instants, la
     * fin celle des derniers. Un geste courbe (arc, boucle) garde ainsi ses vrais bouts, dans le sens du dessin ; les
     * pixels loin du tracé (reflet, lampe vue de face) ne comptent pas pour les bouts. Sans assez de pixels près du
     * tracé : [streak] (diamètre).
     */
    fun streakAlong(px: IntArray, mask: BooleanArray, w: Int, h: Int, plan: LightPlan, openMs: Long, closeMs: Long): Streak? {
        val base = streak(px, mask, w, h, plan.at(openMs).x * w, plan.at(openMs).y * h) ?: return null
        val samples = ArrayList<FloatArray>()
        var t = openMs - 300
        while (t <= closeMs + 300) { val c = plan.at(t); if (c.on && !c.end) samples += floatArrayOf(c.x * w, c.y * h, t.toFloat()); t += 10 }
        if (samples.isEmpty()) return base
        val reach = 0.15f * h
        val idx = ArrayList<Int>()
        for (i in mask.indices) if (mask[i]) idx += i
        val step = max(1, idx.size / 4000)
        val ts = ArrayList<FloatArray>()   // x, y, instant
        var k = 0
        while (k < idx.size) {
            val i = idx[k]; val x = (i % w).toFloat(); val y = (i / w).toFloat()
            var best = Float.MAX_VALUE; var bt = 0f
            for (sm in samples) { val d = hypot(sm[0] - x, sm[1] - y); if (d < best) { best = d; bt = sm[2] } }
            if (best <= reach) ts += floatArrayOf(x, y, bt)
            k += step
        }
        if (ts.size < 3) return base
        val t0 = ts.minOf { it[2] }; val t1 = ts.maxOf { it[2] }
        if (t1 - t0 < 20f) return base
        // Bouts : les pixels des tout premiers et tout derniers instants (40 ms au plus de geste)
        val cut = min((t1 - t0) * 0.1f, 40f)
        fun mean(sel: (FloatArray) -> Boolean): Pair<Float, Float> {
            val pts = ts.filter(sel)
            return pts.map { it[0] }.average().toFloat() to pts.map { it[1] }.average().toFloat()
        }
        val (sx, sy) = mean { it[2] <= t0 + cut }
        val (ex, ey) = mean { it[2] >= t1 - cut }
        return base.copy(sx = sx, sy = sy, ex = ex, ey = ey)
    }

    /**
     * Pont entre la fin de [prev] (fermeture de sa vue à [closeMs]) et le début de [next] (ouverture à [openMs]), en
     * pixels, ou null : pas de pont (lumière éteinte pendant le temps mort d'après le dessin, ou bouts trop éloignés
     * pour un seul geste). [plan] : le dessin modèle et son rythme (instants depuis l'ouverture de la première vue).
     */
    fun bridge(prev: Streak, next: Streak, closeMs: Long, openMs: Long, plan: LightPlan?, w: Int, h: Int): List<Pair<Float, Float>>? {
        val gap = hypot(next.sx - prev.ex, next.sy - prev.ey)
        if (gap < 1.5f) return null                                         // déjà jointives
        if (plan == null) {
            if (gap > 0.15f * h) return null
            return hermite(prev, next)
        }
        // Le dessin pendant le temps mort : lumière allumée d'un bout à l'autre, dans le même trait
        val a = plan.at(closeMs); val b = plan.at(openMs)
        if (!a.on || !b.on || a.stroke != b.stroke || a.end || b.end) return null
        // Bouts réels loin du dessin à ces instants : traînée mal lue ou geste égaré ; mieux vaut un trou qu'un faux trait
        val near = 0.12f * h
        if (hypot(prev.ex - a.x * w, prev.ey - a.y * h) > near || hypot(next.sx - b.x * w, next.sy - b.y * h) > near) return null
        val step = 15L
        val guide = ArrayList<Pair<Float, Float>>()
        var t = closeMs
        while (t < openMs) { val c = plan.at(t); if (!c.on) return null; guide += c.x * w to c.y * h; t += step }
        guide += b.x * w to b.y * h
        val travel = guide.zipWithNext { p, q -> hypot(q.first - p.first, q.second - p.second) }.sum()
        if (gap > 2.5f * travel + 0.06f * h) return null                   // pas le même geste
        if (guide.size < 3 || travel < 2f) return listOf(prev.ex to prev.ey, next.sx to next.sy)
        // Forme du dessin, recalée : décalage du départ réparti du début (bout réel) à la fin (début réel)
        val dx0 = prev.ex - guide.first().first; val dy0 = prev.ey - guide.first().second
        val dx1 = next.sx - guide.last().first; val dy1 = next.sy - guide.last().second
        val last = guide.lastIndex.toFloat()
        return guide.mapIndexed { i, (x, y) ->
            val s = i / last
            (x + (1 - s) * dx0 + s * dx1) to (y + (1 - s) * dy0 + s * dy1)
        }
    }

    /** Courbe d'Hermite de la fin de [a] au début de [b], tangentes dans le prolongement des deux traînées. */
    private fun hermite(a: Streak, b: Streak): List<Pair<Float, Float>> {
        fun unit(x: Float, y: Float): Pair<Float, Float> { val l = sqrt(x * x + y * y); return if (l < 1e-3f) 0f to 0f else x / l to y / l }
        val gap = hypot(b.sx - a.ex, b.sy - a.ey)
        val (t0x, t0y) = unit(a.ex - a.sx, a.ey - a.sy)
        val (t1x, t1y) = unit(b.ex - b.sx, b.ey - b.sy)
        val n = 12
        return List(n + 1) { i ->
            val s = i / n.toFloat()
            val h00 = 2 * s * s * s - 3 * s * s + 1; val h10 = s * s * s - 2 * s * s + s
            val h01 = -2 * s * s * s + 3 * s * s; val h11 = s * s * s - s * s
            (h00 * a.ex + h10 * gap * t0x + h01 * b.sx + h11 * gap * t1x) to (h00 * a.ey + h10 * gap * t0y + h01 * b.sy + h11 * gap * t1y)
        }
    }

    /**
     * Peint le pont [path] (pixels) dans [acc] (ARGB, [w] × [h]) comme une traînée de [color], épaisseur [width] :
     * plein au cœur, bord adouci sur 1,5 px, en « éclaircir » (comme la lumière sur le capteur).
     */
    fun paint(acc: IntArray, w: Int, h: Int, path: List<Pair<Float, Float>>, color: Int, width: Float) {
        if (path.size < 2) return
        val r = max(0.5f, width / 2); val soft = 1.5f; val reach = r + soft
        val cr = color shr 16 and 0xFF; val cg = color shr 8 and 0xFF; val cb = color and 0xFF
        // Distance de chaque pixel proche au chemin : la plus petite sur tous ses segments
        val x0 = max(0, (path.minOf { it.first } - reach).toInt()); val x1 = min(w - 1, (path.maxOf { it.first } + reach).toInt() + 1)
        val y0 = max(0, (path.minOf { it.second } - reach).toInt()); val y1 = min(h - 1, (path.maxOf { it.second } + reach).toInt() + 1)
        if (x0 > x1 || y0 > y1) return
        val segs = path.zipWithNext()
        for (y in y0..y1) for (x in x0..x1) {
            val px = x + 0.5f; val py = y + 0.5f
            var d = Float.MAX_VALUE
            for ((a, b) in segs) {
                val vx = b.first - a.first; val vy = b.second - a.second
                val l2 = vx * vx + vy * vy
                val u = if (l2 < 1e-6f) 0f else (((px - a.first) * vx + (py - a.second) * vy) / l2).coerceIn(0f, 1f)
                d = min(d, hypot(px - (a.first + u * vx), py - (a.second + u * vy)))
                if (d <= r) break
            }
            if (d >= reach) continue
            val f = if (d <= r) 1f else 1f - (d - r) / soft
            val i = y * w + x
            val c = acc[i]
            acc[i] = (0xFF shl 24) or (max(c shr 16 and 0xFF, (cr * f).toInt()) shl 16) or
                (max(c shr 8 and 0xFF, (cg * f).toInt()) shl 8) or max(c and 0xFF, (cb * f).toInt())
        }
    }

    /** « Éclaircir » : chaque pixel de [acc] garde la plus forte de ses composantes et de celles de [px]. */
    fun lighten(acc: IntArray, px: IntArray) {
        for (i in acc.indices) {
            val a = acc[i]; val c = px[i]
            acc[i] = (0xFF shl 24) or (max(a shr 16 and 0xFF, c shr 16 and 0xFF) shl 16) or
                (max(a shr 8 and 0xFF, c shr 8 and 0xFF) shl 8) or max(a and 0xFF, c and 0xFF)
        }
    }

    /** Fond : chaque pixel de [bg] garde le plus sombre (la lumière qui passe n'y reste pas). */
    fun darken(bg: IntArray, px: IntArray) {
        for (i in bg.indices) {
            val a = bg[i]; val c = px[i]
            bg[i] = (0xFF shl 24) or (min(a shr 16 and 0xFF, c shr 16 and 0xFF) shl 16) or
                (min(a shr 8 and 0xFF, c shr 8 and 0xFF) shl 8) or min(a and 0xFF, c and 0xFF)
        }
    }

    /**
     * Écart de la traînée au dessin pendant sa pose ([openMs], [closeMs]) : distance moyenne de ses deux bouts au tracé
     * attendu autour de ces instants, en hauteur de cadre. Null : pas de lumière attendue pendant la vue.
     */
    fun deviation(s: Streak, openMs: Long, closeMs: Long, plan: LightPlan, w: Int, h: Int): Float? {
        if (!plan.at(openMs).on && !plan.at(closeMs).on && !plan.at((openMs + closeMs) / 2).on) return null
        fun near(x: Float, y: Float): Float {
            var best = Float.MAX_VALUE
            var t = openMs - 400
            while (t <= closeMs + 400) {
                val c = plan.at(t)
                if (c.on) best = min(best, hypot(c.x * w - x, c.y * h - y) / h)
                t += 20
            }
            return best
        }
        return (near(s.sx, s.sy) + near(s.ex, s.ey)) / 2
    }
}

/**
 * Pose reconstituée à partir des vues enchaînées d'un pinceau lumineux, toutes de [w] × [h] : chaque vue s'ajoute en
 * « éclaircir » (la lumière s'accumule comme sur le capteur), et le temps mort qui la précède est comblé par un pont
 * entre la traînée de la vue d'avant et la sienne. La première vue sert de fond (lumière éteinte, pendant le compte à
 * rebours) ; le fond garde ensuite le plus sombre de chaque pixel. Instants : ms depuis le début du tracé ([plan]).
 */
class LightStack(private val plan: LightPlan?, val w: Int, val h: Int) {
    /** La pose reconstituée (ARGB). */
    val image = IntArray(w * h)
    private var bg: IntArray? = null
    private var last: Streak? = null
    private var lastClose = 0L
    var frames = 0; private set
    var bridges = 0; private set

    /** Ajoute une vue ([px], ARGB) posée de [openMs] à [closeMs] ; rend sa traînée (null : aucune). */
    fun add(px: IntArray, openMs: Long, closeMs: Long): Streak? {
        require(px.size == w * h) { "taille ${px.size} ≠ $w × $h" }
        val bg = bg
        if (bg == null) {
            px.copyInto(image); this.bg = px.copyOf(); frames++; lastClose = closeMs
            return null
        }
        val from = last?.let { it.ex to it.ey } ?: plan?.at(openMs)?.takeIf { it.on }?.let { it.x * w to it.y * h }
        val m = LightTrail.mask(px, bg)
        val s = if (plan != null) LightTrail.streakAlong(px, m, w, h, plan, openMs, closeMs)
            else LightTrail.streak(px, m, w, h, from?.first, from?.second)
        val prev = last
        if (prev != null && s != null) LightTrail.bridge(prev, s, lastClose, openMs, plan, w, h)?.let { path ->
            LightTrail.paint(image, w, h, path, mix(prev.color, s.color), (prev.width + s.width) / 2)
            bridges++
        }
        LightTrail.lighten(image, px)
        LightTrail.darken(bg, px)
        last = s; lastClose = closeMs; frames++
        return s
    }

    private fun mix(a: Int, b: Int) =
        (((a shr 16 and 0xFF) + (b shr 16 and 0xFF)) / 2 shl 16) or (((a shr 8 and 0xFF) + (b shr 8 and 0xFF)) / 2 shl 8) or (((a and 0xFF) + (b and 0xFF)) / 2)
}
