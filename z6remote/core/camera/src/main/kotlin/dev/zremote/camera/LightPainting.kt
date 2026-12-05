package dev.zremote.camera

import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Point du dessin : position dans le cadre (0..1, y vers le bas) et instant où le doigt y passait (ms). */
data class LpPoint(val x: Float, val y: Float, val t: Long)

/** Rythme du guide : celui du doigt qui a dessiné, ou une vitesse régulière. */
enum class LpPace { DRAWN, EVEN }

/** Dessins tout faits. */
enum class LpPreset { HEART, STAR, SPIRAL, INFINITY, CIRCLE, FLOWER, WAVE, BOLT, SMILEY }

/**
 * Dessin du pinceau lumineux : traits successifs (lumière allumée), parcourus dans l'ordre ; entre deux traits le
 * modèle éteint et se déplace. [aspect] : largeur / hauteur du cadre, pour mesurer les longueurs sans déformer.
 */
class LightDrawing(strokes: List<List<LpPoint>>, val aspect: Float = 1.5f) {
    /** Traits d'au moins deux points. */
    val strokes: List<List<LpPoint>> = strokes.filter { it.size > 1 }
    val isEmpty get() = strokes.isEmpty()

    fun length(s: List<LpPoint>): Float { var l = 0f; for (i in 1 until s.size) l += dist(s[i - 1], s[i]); return l }
    internal fun dist(a: LpPoint, b: LpPoint) = hypot((a.x - b.x) * aspect, a.y - b.y)

    /** Boîte englobante (minX, minY, maxX, maxY, fractions du cadre), null sans trait. */
    fun bounds(): FloatArray? {
        if (strokes.isEmpty()) return null
        val b = floatArrayOf(1f, 1f, 0f, 0f)
        for (s in strokes) for (p in s) { b[0] = min(b[0], p.x); b[1] = min(b[1], p.y); b[2] = max(b[2], p.x); b[3] = max(b[3], p.y) }
        return b
    }

    /** Taille : part de la largeur ou de la hauteur du cadre occupée par la figure (la plus grande des deux), 0..1. */
    val extent: Float get() = bounds()?.let { max(it[2] - it[0], it[3] - it[1]) } ?: 0f

    /**
     * La figure agrandie ou réduite de [scale] autour de son centre, et déplacée de ([dx], [dy]) (fractions du cadre) ;
     * elle reste entière dans le cadre (échelle bornée, position ramenée) et garde une taille minimale. Les instants des
     * points ne changent pas : le rythme du dessin est gardé.
     */
    fun transformed(scale: Float, dx: Float = 0f, dy: Float = 0f): LightDrawing {
        val b = bounds() ?: return this
        val w = b[2] - b[0]; val h = b[3] - b[1]
        val big = max(w, h)
        if (big <= 0f) return this
        val most = min(if (w > 0f) 1f / w else Float.MAX_VALUE, if (h > 0f) 1f / h else Float.MAX_VALUE)
        val f = scale.coerceIn(min(MIN_EXTENT / big, 1f), most)
        val cx = (b[0] + b[2]) / 2; val cy = (b[1] + b[3]) / 2
        val hw = w * f / 2; val hh = h * f / 2
        val nx = (cx + dx).coerceIn(hw, 1f - hw); val ny = (cy + dy).coerceIn(hh, 1f - hh)
        return LightDrawing(strokes.map { s ->
            s.map { p -> LpPoint((nx + (p.x - cx) * f).coerceIn(0f, 1f), (ny + (p.y - cy) * f).coerceIn(0f, 1f), p.t) }
        }, aspect)
    }

    /**
     * Minutage du guide (et de la pose) : chaque trait reçoit une part du temps de tracé selon [pace] (durée au doigt,
     * ou longueur) ; entre deux traits, le temps de se déplacer lumière éteinte (selon la distance, borné). [durationMs] :
     * durée totale voulue (0 : automatique, d'après la longueur du dessin). Null s'il n'y a rien à tracer.
     */
    fun plan(pace: LpPace, durationMs: Long = 0): LightPlan? {
        if (strokes.isEmpty()) return null
        val gaps = (1 until strokes.size).map { i -> (dist(strokes[i - 1].last(), strokes[i].first()) * GAP_PER_UNIT).toLong().coerceIn(MIN_GAP, MAX_GAP) }
        val lens = strokes.map(::length)
        val weights = strokes.mapIndexed { i, s -> if (pace == LpPace.DRAWN) (s.last().t - s.first().t).coerceAtLeast(1).toDouble() else lens[i].toDouble().coerceAtLeast(1e-6) }
        val wSum = weights.sum()
        val wanted = if (durationMs > 0) durationMs - gaps.sum() - TAIL else (lens.sum() * AUTO_PER_UNIT).toLong()
        val drawTime = wanted.coerceAtLeast(strokes.size * MIN_STROKE)
        val segs = ArrayList<LightPlan.Segment>()
        var t = 0L
        var given = 0L
        strokes.forEachIndexed { i, s ->
            // Le dernier trait reçoit le reste : la durée totale tombe juste
            val d = (if (i == strokes.lastIndex) drawTime - given else (drawTime * weights[i] / wSum).toLong()).coerceAtLeast(1)
            given += d
            segs += LightPlan.Segment(i, t, d, s, lens[i]); t += d
            if (i < gaps.size) { segs += LightPlan.Segment(i, t, gaps[i], listOf(s.last(), strokes[i + 1].first()), 0f, on = false); t += gaps[i] }
        }
        return LightPlan(this, segs, t + TAIL, pace)
    }

    /** Texte compact pour garder le dessin (préférences) : « aspect#x,y,t x,y,t;… ». */
    fun encode(): String = String.format(Locale.ROOT, "%.3f", aspect) + "#" +
        strokes.joinToString(";") { s -> s.joinToString(" ") { p -> String.format(Locale.ROOT, "%.4f,%.4f,%d", p.x, p.y, p.t) } }

    companion object {
        /** Pause lumière éteinte entre deux traits : 2 s par hauteur de cadre, entre 0,8 et 2,5 s. */
        const val MIN_GAP = 800L
        const val MAX_GAP = 2_500L
        const val GAP_PER_UNIT = 2_000f
        /** Durée automatique : 4 s par hauteur de cadre tracée ; au moins 0,4 s par trait. */
        const val AUTO_PER_UNIT = 4_000f
        const val MIN_STROKE = 400L
        /** Marge en fin de pose, lumière éteinte. */
        const val TAIL = 300L
        /** Taille minimale d'une figure réduite (part du cadre). */
        const val MIN_EXTENT = .08f

        fun decode(text: String): LightDrawing? = runCatching {
            val (a, body) = text.split('#', limit = 2)
            val strokes = if (body.isBlank()) emptyList() else body.split(';').map { s ->
                s.trim().split(' ').map { p -> val (x, y, t) = p.split(','); LpPoint(x.toFloat(), y.toFloat(), t.toLong()) }
            }
            LightDrawing(strokes, a.toFloat())
        }.getOrNull()

        /** Dessin tout fait, centré dans un cadre de proportions [aspect]. */
        fun preset(p: LpPreset, aspect: Float = 1.5f): LightDrawing {
            fun curve(n: Int, f: (Double) -> Pair<Double, Double>) = (0..n).map { i ->
                val (x, y) = f(i.toDouble() / n); LpPoint(x.toFloat(), y.toFloat(), i * 30L)
            }
            val k = 1.0 / aspect   // une même taille en largeur et en hauteur
            fun ring(cx: Double, cy: Double, r: Double, n: Int = 60) = curve(n) { u -> val a = -PI / 2 + u * 2 * PI; (cx + r * k * cos(a)) to (cy + r * sin(a)) }
            val strokes = when (p) {
                LpPreset.HEART -> listOf(curve(80) { u ->
                    val a = u * 2 * PI
                    (.5 + .24 * k * sin(a).pow(3)) to (.47 - (.13 * cos(a) - .05 * cos(2 * a) - .02 * cos(3 * a) - .01 * cos(4 * a)) * 1.35)
                })
                LpPreset.STAR -> listOf(curve(100) { u ->
                    fun pt(j: Int) = (-PI / 2 + j * 4 * PI / 5).let { a -> (.5 + .3 * k * cos(a)) to (.5 + .3 * sin(a)) }
                    val i = (u * 5).toInt().coerceAtMost(4); val f = u * 5 - i
                    val a = pt(i); val b = pt(i + 1)
                    (a.first + (b.first - a.first) * f) to (a.second + (b.second - a.second) * f)
                })
                LpPreset.SPIRAL -> listOf(curve(120) { u -> val a = u * 6 * PI; val r = .02 + u * .28; (.5 + r * k * cos(a)) to (.5 + r * sin(a)) })
                // Lemniscate de Bernoulli, parcourue d'un seul trait depuis le croisement
                LpPreset.INFINITY -> listOf(curve(120) { u ->
                    val a = PI / 2 + u * 2 * PI; val d = 1 + sin(a) * sin(a)
                    (.5 + .42 * k * cos(a) / d) to (.5 + .42 * sin(a) * cos(a) / d)
                })
                LpPreset.CIRCLE -> listOf(ring(.5, .5, .3, 90))
                // Rose à cinq pétales, l'un vers le haut
                LpPreset.FLOWER -> listOf(curve(160) { u -> val a = u * PI; val r = .3 * cos(5 * (a + PI / 2)); (.5 + r * k * cos(a)) to (.5 + r * sin(a)) })
                LpPreset.WAVE -> listOf(curve(100) { u -> (.5 + (u - .5) * .9 * k) to (.5 - .14 * sin(u * 4 * PI)) })
                LpPreset.BOLT -> listOf(listOf(.58 to .18, .4 to .52, .54 to .5, .42 to .84, .64 to .44, .5 to .46, .62 to .18).let { c ->
                    curve(96) { u ->
                        val i = (u * (c.size - 1)).toInt().coerceAtMost(c.size - 2); val f = u * (c.size - 1) - i
                        val (ax, ay) = c[i]; val (bx, by) = c[i + 1]
                        (.5 + (ax + (bx - ax) * f - .5) * 1.4 * k) to (ay + (by - ay) * f)
                    }
                })
                // Visage souriant : contour, deux yeux, sourire (quatre traits, lumière éteinte entre eux)
                LpPreset.SMILEY -> listOf(
                    ring(.5, .5, .3, 72),
                    ring(.5 - .1 * k, .42, .03, 16), ring(.5 + .1 * k, .42, .03, 16),
                    curve(30) { u -> val a = PI * (.15 + .7 * u); (.5 - .17 * k * cos(a)) to (.53 + .12 * sin(a)) },
                )
            }
            return LightDrawing(strokes, aspect)
        }
    }
}

/** Où en est le guide : position (0..1), lumière allumée ou non, trait et point atteints, temps restant avant le trait suivant. */
data class LpCursor(val x: Float, val y: Float, val on: Boolean, val stroke: Int, val index: Int, val end: Boolean = false, val moveLeftMs: Long = 0)

/** Minutage d'un dessin : segments allumés (traits) et éteints (déplacements), bout à bout, durée totale [totalMs]. */
class LightPlan internal constructor(val drawing: LightDrawing, val segments: List<Segment>, val totalMs: Long, val pace: LpPace) {
    /** [stroke] : trait (ou trait qui précède le déplacement) ; [points] : le trait, ou départ et arrivée du déplacement. */
    class Segment(val stroke: Int, val t0: Long, val d: Long, val points: List<LpPoint>, val length: Float, val on: Boolean = true)

    /** Position du guide à [ms] depuis l'ouverture (avant 0 : au départ, éteint). */
    fun at(ms: Long): LpCursor {
        val first = segments.first()
        if (ms < 0) return LpCursor(first.points[0].x, first.points[0].y, false, 0, 0)
        for (g in segments) {
            if (ms >= g.t0 + g.d) continue
            val f = ((ms - g.t0).toDouble() / g.d).coerceIn(0.0, 1.0)
            if (!g.on) {
                val a = g.points[0]; val b = g.points[1]
                return LpCursor((a.x + (b.x - a.x) * f).toFloat(), (a.y + (b.y - a.y) * f).toFloat(), false, g.stroke, g.points.size - 1, moveLeftMs = g.t0 + g.d - ms)
            }
            return along(g, f)
        }
        val s = segments.last().points
        return LpCursor(s.last().x, s.last().y, false, segments.last().stroke, s.size - 1, end = true)
    }

    /** Sur un trait : au rythme du doigt (instants relevés) ou à vitesse régulière (longueur parcourue). */
    private fun along(g: Segment, f: Double): LpCursor {
        val s = g.points
        if (pace == LpPace.DRAWN) {
            val ta = s.first().t + f * (s.last().t - s.first().t)
            var i = 1
            while (i < s.size - 1 && s[i].t < ta) i++
            val a = s[i - 1]; val b = s[i]
            val k = if (b.t > a.t) ((ta - a.t) / (b.t - a.t)).coerceIn(0.0, 1.0) else 1.0
            return LpCursor((a.x + (b.x - a.x) * k).toFloat(), (a.y + (b.y - a.y) * k).toFloat(), true, g.stroke, i - 1)
        }
        var goal = f * g.length
        for (i in 1 until s.size) {
            val d = drawing.dist(s[i - 1], s[i])
            if (goal <= d || i == s.size - 1) {
                val k = if (d > 0) (goal / d).coerceIn(0.0, 1.0) else 1.0
                return LpCursor((s[i - 1].x + (s[i].x - s[i - 1].x) * k).toFloat(), (s[i - 1].y + (s[i].y - s[i - 1].y) * k).toFloat(), true, g.stroke, i - 1)
            }
            goal -= d
        }
        return LpCursor(s.last().x, s.last().y, true, g.stroke, s.size - 2)
    }
}
