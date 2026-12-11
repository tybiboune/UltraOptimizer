package dev.zremote.camera

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Ce qui déclenche : mouvement dans la visée, éclair (saut de luminosité), bruit (micro du téléphone) ; visages
 * (sourire, yeux ouverts) et geste, reconnus par le téléphone ([SmartTrigger]).
 */
enum class TriggerKind {
    MOTION, LIGHTNING, SOUND, FACE, GESTURE;

    /** Mesure montrée sur une jauge, seuil déplaçable (bloc 7.2) : mouvement, éclair, son. */
    val gauge get() = this == MOTION || this == LIGHTNING || this == SOUND
    /** Zone de détection dessinée sur la visée (bloc 7.1) : mouvement, éclair. */
    val zoned get() = this == MOTION || this == LIGHTNING
}

/**
 * Zone de détection (bloc 7.1), en fractions de l'image (0 : bord gauche ou haut, 1 : bord droit ou bas) ; le cadre
 * entier par défaut.
 */
data class TriggerZone(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val full get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f

    /** Bords remis dans l'ordre, dans l'image, et au moins [MIN] de côté. */
    fun normalized(): TriggerZone {
        var l = minOf(left, right).coerceIn(0f, 1f); var r = maxOf(left, right).coerceIn(0f, 1f)
        var t = minOf(top, bottom).coerceIn(0f, 1f); var b = maxOf(top, bottom).coerceIn(0f, 1f)
        if (r - l < MIN) { val c = ((l + r) / 2).coerceIn(MIN / 2, 1 - MIN / 2); l = c - MIN / 2; r = c + MIN / 2 }
        if (b - t < MIN) { val c = ((t + b) / 2).coerceIn(MIN / 2, 1 - MIN / 2); t = c - MIN / 2; b = c + MIN / 2 }
        return TriggerZone(l, t, r, b)
    }

    /** Pixels couverts dans une image [w] × [h] : colonnes [x0, x1[, lignes [y0, y1[ (au moins un pixel). */
    internal fun pixels(w: Int, h: Int): IntArray {
        val x0 = floor(left * w).toInt().coerceIn(0, w - 1); val x1 = ceil(right * w).toInt().coerceIn(x0 + 1, w)
        val y0 = floor(top * h).toInt().coerceIn(0, h - 1); val y1 = ceil(bottom * h).toInt().coerceIn(y0 + 1, h)
        return intArrayOf(x0, x1, y0, y1)
    }

    companion object {
        val FULL = TriggerZone()
        /** Côté le plus petit d'une zone. */
        const val MIN = 0.05f
    }
}

/**
 * Déclencheur automatique, analysé sur le téléphone : visée réduite (~160 px) pour le mouvement et l'éclair, niveau du
 * micro pour le son. [level] (0–100) place la mesure courante sur une jauge fixe ; une détection a lieu quand elle
 * atteint [threshold] (bloc 7.2, réglable pendant la surveillance). Mouvement et éclair ne regardent que [zone].
 * Le fond de référence s'adapte lentement (lumière qui change, bruit ambiant), jamais pendant un déclenchement.
 */
class AutoTrigger(val kind: TriggerKind, threshold: Int = DEFAULT_THRESHOLD, zone: TriggerZone = TriggerZone.FULL) {
    init { require(kind.gauge) }
    private var bg: FloatArray? = null
    private var base = Float.NaN

    /** Seuil sur la jauge (1–100). */
    @Volatile var threshold = threshold.coerceIn(1, 100)
        set(v) { field = v.coerceIn(1, 100) }

    /** Zone regardée ; la changer reprend une nouvelle référence. */
    @Volatile var zone = zone.normalized()
        set(v) { val z = v.normalized(); if (z != field) { field = z; reset() } }

    /** Mesure courante sur la jauge (0–100). */
    @Volatile var level = 0
        private set

    /** Nouvelle référence (après une vue, une visée retrouvée). */
    fun reset() { bg = null; base = Float.NaN; level = 0 }

    /** Image de la visée (luminance). */
    fun feed(img: Luma): Boolean {
        require(kind != TriggerKind.SOUND)
        val (x0, x1, y0, y1) = zone.pixels(img.w, img.h)
        var mean = 0f
        for (y in y0 until y1) { val row = y * img.w; for (x in x0 until x1) mean += img.px[row + x] }
        mean /= (x1 - x0) * (y1 - y0)
        return if (kind == TriggerKind.LIGHTNING) flash(mean) else motion(img, mean, x0, x1, y0, y1)
    }

    private fun motion(img: Luma, mean: Float, x0: Int, x1: Int, y0: Int, y1: Int): Boolean {
        val n = img.w * img.h
        val b = bg
        if (b == null || b.size != n) { bg = FloatArray(n) { img.px[it].toFloat() }; base = mean; level = 0; return false }
        // Variation d'ensemble (exposition automatique) retranchée : seul ce qui change localement compte
        val shift = mean - base
        var moved = 0
        for (y in y0 until y1) { val row = y * img.w; for (x in x0 until x1) if (abs(img.px[row + x] - b[row + x] - shift) > PIXEL_DELTA) moved++ }
        level = motionLevel(moved.toFloat() / ((x1 - x0) * (y1 - y0)))
        val hit = level >= threshold
        if (!hit) {
            for (y in y0 until y1) { val row = y * img.w; for (x in x0 until x1) { val i = row + x; b[i] += (img.px[i] - b[i]) * .1f } }
            base += (mean - base) * .1f
        }
        return hit
    }

    private fun flash(mean: Float): Boolean {
        if (base.isNaN()) { base = mean; level = 0; return false }
        val jump = mean - base
        level = stepLevel(jump)
        val hit = level >= threshold && mean > base * 1.2f
        if (!hit) base += (mean - base) * .05f
        return hit
    }

    /** Échantillons PCM 16 bits du micro. */
    fun feed(pcm: ShortArray, count: Int = pcm.size): Boolean {
        require(kind == TriggerKind.SOUND)
        if (count <= 0) return false
        var q = 0.0; for (i in 0 until count) q += pcm[i].toDouble() * pcm[i]
        val db = dbfs(sqrt(q / count))
        if (base.isNaN()) { base = db; level = 0; return false }
        level = stepLevel(db - base)
        val hit = level >= threshold
        if (!hit) base += (db - base) * .05f
        return hit
    }

    companion object {
        /** Seuil par défaut : mouvement sur 1,4 % de la zone, saut de 18 niveaux de luminosité, 18 dB au-dessus de l'ambiance. */
        const val DEFAULT_THRESHOLD = 50
        /** Écart de luminance d'un pixel compté comme mouvement. */
        const val PIXEL_DELTA = 25f
        /** Jauge du mouvement, logarithmique : 0 à 0,1 % de la zone qui bouge, 100 à 20 %. */
        private const val MOTION_MIN = 0.001f
        private const val MOTION_MAX = 0.2f
        /** Jauge de l'éclair (niveaux de luminosité) et du son (dB) : 100 à 36 au-dessus de la référence. */
        private const val STEP_MAX = 36f

        fun motionLevel(frac: Float): Int =
            if (frac <= MOTION_MIN) 0 else (100 * ln(frac / MOTION_MIN) / ln(MOTION_MAX / MOTION_MIN)).toInt().coerceIn(0, 100)

        fun stepLevel(delta: Float): Int = (delta / STEP_MAX * 100).toInt().coerceIn(0, 100)

        /** Niveau en dB par rapport à la pleine échelle (silence numérique : −90). */
        fun dbfs(rms: Double): Float = if (rms < 1.0) -90f else (20 * log10(rms / 32_768.0)).toFloat()
    }
}

/**
 * Éclair de nuit (bloc 7.6) : la visée ne voit rien, on enchaîne des poses courtes ([FRAMES_S]) et tout est gardé. Une
 * vue nettement plus claire que les précédentes sans éclair contient un éclair : elle est marquée dans la galerie.
 */
object NightFlash {
    /** Durées de pose proposées (s). */
    val FRAMES_S = listOf(1, 2, 3, 4)
    /** Vues calmes prises pour la référence. */
    private const val HISTORY = 5

    /** [mean] : luminosité moyenne (0–255) d'une vue ; [calm] : celles des vues précédentes sans éclair. */
    fun isFlash(mean: Double, calm: List<Double>): Boolean {
        if (calm.isEmpty()) return false
        val ref = calm.takeLast(HISTORY).sorted().let { it[it.size / 2] }
        return mean > ref * 1.3 && mean - ref > 8
    }
}
