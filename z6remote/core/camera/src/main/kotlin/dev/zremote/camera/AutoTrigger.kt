package dev.zremote.camera

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Ce qui déclenche : mouvement dans la visée, éclair (saut de luminosité), bruit (micro du téléphone) ; visages
 * (sourire, yeux ouverts) et geste, reconnus par le téléphone ([SmartTrigger]).
 */
enum class TriggerKind { MOTION, LIGHTNING, SOUND, FACE, GESTURE }

/**
 * Déclencheur automatique, analysé sur le téléphone : visée réduite (~160 px) pour le mouvement et l'éclair, niveau du
 * micro pour le son. [sensitivity] de 1 (peu sensible) à 5 (très sensible). Chaque `feed` dit s'il faut déclencher ;
 * [level] (0–100) donne la mesure courante rapportée au seuil (100 = seuil atteint), pour l'afficher.
 * Le fond de référence s'adapte lentement (lumière qui change, bruit ambiant), jamais pendant un déclenchement.
 */
class AutoTrigger(val kind: TriggerKind, sensitivity: Int) {
    init { require(kind == TriggerKind.MOTION || kind == TriggerKind.LIGHTNING || kind == TriggerKind.SOUND) }
    private val s = sensitivity.coerceIn(1, 5)
    private var bg: FloatArray? = null
    private var base = Float.NaN
    var level = 0
        private set

    /** Seuils : écart de luminance d'un pixel, part de l'image qui bouge, saut de luminosité, marge sonore (dB). */
    private val pixelDelta = 40f - s * 5f          // 35 → 15
    private val area = .06f / (1 shl (s - 1))      // 6 % → 0,4 %
    private val flashDelta = 30f - s * 4f          // 26 → 10 niveaux
    private val soundMargin = 30f - s * 4f         // 26 → 10 dB au-dessus du bruit ambiant

    /** Image de la visée (luminance). */
    fun feed(img: Luma): Boolean {
        require(kind != TriggerKind.SOUND)
        val n = img.w * img.h
        var mean = 0f; for (i in 0 until n) mean += img.px[i]; mean /= n
        return if (kind == TriggerKind.LIGHTNING) flash(mean) else motion(img, mean)
    }

    private fun motion(img: Luma, mean: Float): Boolean {
        val n = img.w * img.h
        val b = bg
        if (b == null || b.size != n) { bg = FloatArray(n) { img.px[it].toFloat() }; base = mean; level = 0; return false }
        // Variation d'ensemble (exposition automatique) retranchée : seul ce qui change localement compte
        val shift = mean - base
        var moved = 0
        for (i in 0 until n) if (abs(img.px[i] - b[i] - shift) > pixelDelta) moved++
        val frac = moved.toFloat() / n
        level = (frac / area * 100).toInt().coerceAtMost(999)
        val hit = frac > area
        if (!hit) { for (i in 0 until n) b[i] += (img.px[i] - b[i]) * .1f; base += (mean - base) * .1f }
        return hit
    }

    private fun flash(mean: Float): Boolean {
        if (base.isNaN()) { base = mean; level = 0; return false }
        val jump = mean - base
        level = (jump / flashDelta * 100).toInt().coerceIn(0, 999)
        val hit = jump > flashDelta && mean > base * 1.2f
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
        level = ((db - base) / soundMargin * 100).toInt().coerceIn(0, 999)
        val hit = db - base > soundMargin
        if (!hit) base += (db - base) * .05f
        return hit
    }

    companion object {
        /** Niveau en dB par rapport à la pleine échelle (silence numérique : −90). */
        fun dbfs(rms: Double): Float = if (rms < 1.0) -90f else (20 * log10(rms / 32_768.0)).toFloat()
    }
}
