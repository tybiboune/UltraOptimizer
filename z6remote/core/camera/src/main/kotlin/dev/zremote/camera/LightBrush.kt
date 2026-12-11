package dev.zremote.camera

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/*
 * Pinceau lumineux, le téléphone pour lumière : tenu bras tendu, écran tourné vers l'appareil, il trace le dessin en
 * pivotant depuis l'épaule. Ses capteurs d'orientation disent où il pointe ([BrushAim]) ; [BrushTracker] compare ce
 * point au dessin, allume l'écran seulement sur le tracé (un écart ne marque pas la photo), et dit à chaque instant
 * l'écart au tracé (espace) et l'avance ou le retard (temps, rythme minuté) ; [BrushVoice] en fait un son.
 */

/**
 * Visée du téléphone : orientation de l'écran → point du cadre (0..1). [spanDeg] : angle du bras pour toute la largeur
 * du cadre ; [aspect] : largeur / hauteur du cadre. La normale de l'écran est donnée dans le repère du monde (x est,
 * y nord, z haut), comme la 3e colonne de la matrice de rotation d'Android.
 */
class BrushAim(spanDeg: Float, private val aspect: Float) {
    private val span = Math.toRadians(spanDeg.toDouble())
    private var yaw0 = 0.0
    private var pitch0 = 0.0
    var calibrated = false
        private set

    /** Le téléphone vise le centre du cadre. */
    fun calibrate(n: FloatArray) { yaw0 = yaw(n); pitch0 = pitch(n); calibrated = true }

    /**
     * Point visé. Face à l'appareil, le bras qui pivote vers la gauche du peintre amène la lumière à droite dans la photo
     * (l'appareil voit le peintre de face) : l'écran tourne alors vers la droite de l'appareil, l'angle de cap diminue.
     */
    fun point(n: FloatArray): Pair<Float, Float> {
        var dy = yaw(n) - yaw0
        while (dy > PI) dy -= 2 * PI
        while (dy < -PI) dy += 2 * PI
        val dp = pitch(n) - pitch0
        return (0.5 - dy / span).toFloat() to (0.5 - dp * aspect / span).toFloat()
    }

    private fun yaw(n: FloatArray) = atan2(n[0].toDouble(), n[1].toDouble())
    private fun pitch(n: FloatArray) = asin(n[2].toDouble().coerceIn(-1.0, 1.0))
}

/** Étape du geste : rejoindre le début d'un trait, le tracer, fini. */
enum class BrushPhase { REACH, DRAW, DONE }

/** Ce qui vient d'arriver (pour une vibration, un son bref). */
enum class BrushEvent { STROKE_START, STROKE_END, LEFT_PATH, BACK_ON_PATH, DONE }

/**
 * État du geste. [progress] : part du dessin tracée (0..1) ; [strokeProgress] : part du trait en cours ; [cross] : écart
 * au tracé (en hauteurs de cadre) ; [lateMs] : rythme minuté, retard (> 0) ou avance (< 0) sur le tempo ; [light] :
 * écran allumé ; ([tx], [ty]) : où aller (début du trait, ou point du tracé à rejoindre) ; [toTarget] : distance.
 */
data class BrushState(
    val phase: BrushPhase, val stroke: Int, val progress: Float, val strokeProgress: Float, val cross: Float, val lateMs: Long,
    val light: Boolean, val tx: Float, val ty: Float, val toTarget: Float, val event: BrushEvent? = null,
)

/** Bilan d'un geste : part du dessin couverte de lumière, écart moyen au tracé, retard moyen (rythme minuté). */
data class BrushScore(val coverage: Float, val meanCross: Float, val meanLateMs: Long?)

/**
 * Suivi du geste contre le dessin du [plan]. Rythme libre ([timed] faux) : on avance à son allure, le tracé suit le
 * pinceau (jamais en arrière) ; minuté : le tempo du plan donne où il faudrait être. [tolerance] : écart au tracé
 * au-delà duquel l'écran s'éteint (hauteurs de cadre).
 */
class BrushTracker(val plan: LightPlan, val timed: Boolean, val tolerance: Float = 0.05f) {
    private val aspect = plan.drawing.aspect
    private val strokes = plan.drawing.strokes
    private class Line(val x: FloatArray, val y: FloatArray, val cum: FloatArray) { val length get() = cum.last() }
    private val lines = strokes.map { s ->
        val x = FloatArray(s.size) { s[it].x * aspect }; val y = FloatArray(s.size) { s[it].y }
        val cum = FloatArray(s.size); for (i in 1 until s.size) cum[i] = cum[i - 1] + hypot(x[i] - x[i - 1], y[i] - y[i - 1])
        Line(x, y, cum)
    }
    private val total = lines.sumOf { it.length.toDouble() }.toFloat().coerceAtLeast(1e-6f)

    private var phase = if (strokes.isEmpty()) BrushPhase.DONE else BrushPhase.REACH
    private var stroke = 0
    private var s = 0f
    private var on = false
    private val samples = ArrayList<FloatArray>()   // x, y (cadre), allumé (1/0), retard (ms)

    val state: BrushPhase get() = phase

    /** Point du trait [k] à l'abscisse [at] (métrique). */
    private fun at(k: Int, at: Float): Pair<Float, Float> {
        val l = lines[k]
        var i = 1
        while (i < l.cum.size - 1 && l.cum[i] < at) i++
        val seg = l.cum[i] - l.cum[i - 1]
        val f = if (seg > 0) ((at - l.cum[i - 1]) / seg).coerceIn(0f, 1f) else 1f
        return (l.x[i - 1] + (l.x[i] - l.x[i - 1]) * f) to (l.y[i - 1] + (l.y[i] - l.y[i - 1]) * f)
    }

    /** Plus proche point du trait [k] entre les abscisses [lo] et [hi] : (abscisse, distance). */
    private fun project(k: Int, px: Float, py: Float, lo: Float, hi: Float): Pair<Float, Float> {
        val l = lines[k]
        var best = Float.MAX_VALUE; var bestS = lo.coerceIn(0f, l.length)
        for (i in 1 until l.cum.size) {
            if (l.cum[i] < lo || l.cum[i - 1] > hi) continue
            val ax = l.x[i - 1]; val ay = l.y[i - 1]; val dx = l.x[i] - ax; val dy = l.y[i] - ay
            val len2 = dx * dx + dy * dy
            var f = if (len2 > 0) ((px - ax) * dx + (py - ay) * dy) / len2 else 0f
            val seg = l.cum[i] - l.cum[i - 1]
            val fLo = if (seg > 0) (lo - l.cum[i - 1]) / seg else 0f
            val fHi = if (seg > 0) (hi - l.cum[i - 1]) / seg else 1f
            f = f.coerceIn(max(0f, fLo), min(1f, fHi))
            val d = hypot(px - (ax + dx * f), py - (ay + dy * f))
            if (d < best) { best = d; bestS = l.cum[i - 1] + seg * f }
        }
        return bestS to best
    }

    private fun done(k: Int) = lines.take(k).sumOf { it.length.toDouble() }.toFloat()

    /** Nouveau point visé ([x], [y] dans le cadre, 0..1) à l'instant [tMs] depuis l'ouverture. */
    fun update(x: Float, y: Float, tMs: Long): BrushState {
        val px = x * aspect
        val st = if (timed) timedStep(px, y, tMs) else freeStep(px, y)
        samples += floatArrayOf(x, y, if (st.light) 1f else 0f, st.lateMs.toFloat())
        return st
    }

    private fun freeStep(px: Float, py: Float): BrushState {
        var event: BrushEvent? = null
        if (phase == BrushPhase.REACH) {
            val (sx, sy) = at(stroke, 0f)
            val d = hypot(px - sx, py - sy)
            if (d <= tolerance) { phase = BrushPhase.DRAW; s = 0f; on = true; event = BrushEvent.STROKE_START }
            else return BrushState(BrushPhase.REACH, stroke, done(stroke) / total, 0f, d, 0, false, sx / aspect, sy, d)
        }
        if (phase == BrushPhase.DONE) return finished(null)
        val l = lines[stroke]
        val (sp, d) = project(stroke, px, py, s - BACK, s + AHEAD)
        val was = on
        on = if (on) d <= tolerance * HYSTERESIS else d <= tolerance
        if (was && !on) event = event ?: BrushEvent.LEFT_PATH
        if (!was && on && event == null) event = BrushEvent.BACK_ON_PATH
        if (on) s = max(s, sp)
        if (s >= l.length - END_SLACK) {
            stroke++; s = 0f; on = false
            if (stroke >= lines.size) { phase = BrushPhase.DONE; return finished(BrushEvent.DONE) }
            phase = BrushPhase.REACH
            val (sx, sy) = at(stroke, 0f)
            val dn = hypot(px - sx, py - sy)
            return BrushState(BrushPhase.REACH, stroke, done(stroke) / total, 0f, dn, 0, false, sx / aspect, sy, dn, BrushEvent.STROKE_END)
        }
        val (tx, ty) = at(stroke, s)
        return BrushState(BrushPhase.DRAW, stroke, (done(stroke) + s) / total, s / l.length.coerceAtLeast(1e-6f), d, 0, on,
            tx / aspect, ty, hypot(px - tx, py - ty), event)
    }

    private fun timedStep(px: Float, py: Float, tMs: Long): BrushState {
        val c = plan.at(tMs)
        var event: BrushEvent? = null
        if (c.end) {
            if (phase != BrushPhase.DONE) { phase = BrushPhase.DONE; return finished(BrushEvent.DONE) }
            return finished(null)
        }
        if (!c.on || tMs < 0) {
            // Lumière éteinte : rejoindre le début du trait qui vient
            if (phase == BrushPhase.DRAW) event = BrushEvent.STROKE_END
            phase = BrushPhase.REACH; on = false
            val next = if (tMs < 0) 0 else (c.stroke + 1).coerceAtMost(lines.lastIndex)
            stroke = next
            val (sx, sy) = at(next, 0f)
            val d = hypot(px - sx, py - sy)
            return BrushState(BrushPhase.REACH, next, done(next) / total, 0f, d, 0, false, sx / aspect, sy, d, event)
        }
        if (phase != BrushPhase.DRAW || stroke != c.stroke) { phase = BrushPhase.DRAW; stroke = c.stroke; event = BrushEvent.STROKE_START; on = false }
        val l = lines[stroke]
        val pts = strokes[stroke]
        val idx = c.index.coerceIn(0, pts.size - 2)
        val expected = (l.cum[idx] + hypot(c.x * aspect - l.x[idx], c.y - l.y[idx])).coerceAtMost(l.length)
        val (su, d) = project(stroke, px, py, expected - WINDOW, expected + WINDOW)
        val was = on
        on = if (on) d <= tolerance * HYSTERESIS else d <= tolerance
        if (was && !on && event == null) event = BrushEvent.LEFT_PATH
        if (!was && on && event == null) event = BrushEvent.BACK_ON_PATH
        val seg = plan.segments.firstOrNull { it.on && it.stroke == stroke }
        val speed = if (seg != null && seg.d > 0) l.length / seg.d else 1e-3f
        val late = ((expected - su) / speed).toLong()
        return BrushState(BrushPhase.DRAW, stroke, (done(stroke) + expected) / total, expected / l.length.coerceAtLeast(1e-6f), d, late, on,
            c.x, c.y, hypot(px - c.x * aspect, py - c.y), event)
    }

    private fun finished(e: BrushEvent?): BrushState {
        val last = lines.last()
        return BrushState(BrushPhase.DONE, lines.lastIndex, 1f, 1f, 0f, 0, false, last.x.last() / aspect, last.y.last(), 0f, e)
    }

    /** Trace relevée : (x, y, allumé), dans l'ordre. */
    fun trace(): List<Triple<Float, Float, Boolean>> = samples.map { Triple(it[0], it[1], it[2] > 0.5f) }

    /** Bilan : part du dessin passée sous une lumière allumée (à la tolérance près), écart et retard moyens. */
    fun score(): BrushScore {
        val lit = samples.filter { it[2] > 0.5f }
        if (lit.isEmpty()) return BrushScore(0f, 0f, if (timed) 0L else null)
        var covered = 0; var all = 0
        for (k in lines.indices) {
            val l = lines[k]
            var a = 0f
            while (a <= l.length) {
                val (x, y) = at(k, a)
                all++
                if (lit.any { hypot(it[0] * aspect - x, it[1] - y) <= tolerance * HYSTERESIS }) covered++
                a += STEP
            }
        }
        var cross = 0f
        for (p in lit) {
            var best = Float.MAX_VALUE
            for (k in lines.indices) best = min(best, project(k, p[0] * aspect, p[1], 0f, lines[k].length).second)
            cross += best
        }
        return BrushScore(covered.toFloat() / all.coerceAtLeast(1), cross / lit.size, if (timed) (lit.sumOf { abs(it[3].toDouble()) } / lit.size).toLong() else null)
    }

    private companion object {
        /** Fenêtre de recherche autour du point atteint (rythme libre) : un peu en arrière, plus en avant. */
        const val BACK = 0.03f
        const val AHEAD = 0.15f
        /** Fenêtre autour du point attendu (rythme minuté). */
        const val WINDOW = 0.3f
        /** Éteint au-delà de la tolérance × ce facteur, rallumé en deçà de la tolérance : pas de clignotement au bord. */
        const val HYSTERESIS = 1.3f
        /** Trait fini à cette distance de son bout. */
        const val END_SLACK = 0.012f
        const val STEP = 0.01f
    }
}

/**
 * Son du pinceau : [freq] (Hz), [gain] (0..1), [beepMs] (0 : son continu ; sinon un bip toutes les [beepMs] ms), [hollow]
 * (timbre creux : rejoindre un début de trait, lumière éteinte ; plein : sur le tracé).
 */
data class BrushTone(val freq: Float, val gain: Float, val beepMs: Int, val hollow: Boolean)

/**
 * Le geste en son, deux écarts distincts :
 *  - **espace** (écart au tracé, ou distance au début du trait) : son continu sur le tracé ; en s'écartant, il se
 *    hache en bips, d'autant plus espacés qu'on est loin (comme un radar de recul, à l'envers : le continu, c'est juste) ;
 *  - **temps** (rythme minuté) : la hauteur ; en retard, le son monte (pressez), en avance, il descend (ralentissez) ;
 *    à l'heure, la note de référence. Rythme libre : la note monte d'une octave le long de chaque trait (on entend
 *    l'avancée, et la fin approcher).
 */
object BrushVoice {
    const val BASE = 440f
    const val REACH = 330f

    fun of(s: BrushState, timed: Boolean, tolerance: Float): BrushTone {
        if (s.phase == BrushPhase.DONE) return BrushTone(BASE, 0f, 0, false)
        if (s.phase == BrushPhase.REACH) {
            val beep = if (s.toTarget <= tolerance) 0 else (90 + 700 * ((s.toTarget - tolerance) / 0.5f).coerceIn(0f, 1f)).toInt()
            return BrushTone(REACH, 0.5f, beep, true)
        }
        val freq = if (timed) BASE * 2f.pow((s.lateMs / MS_PER_SEMITONE).coerceIn(-12f, 12f) / 12f)
            else BASE * 2f.pow(s.strokeProgress.coerceIn(0f, 1f))
        val beep = if (s.light) 0 else (60 + 500 * ((s.cross - tolerance) / 0.25f).coerceIn(0f, 1f)).toInt()
        return BrushTone(freq, 0.6f, beep, false)
    }

    /** Écart de temps pour un demi-ton (ms). */
    private const val MS_PER_SEMITONE = 80f
}
