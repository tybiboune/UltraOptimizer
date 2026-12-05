package dev.zremote.camera

import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/**
 * Timelapse jour → nuit (et nuit → jour) : après chaque vue, sa luminosité (médiane de la vignette) est comparée à celle
 * de la première, et l'exposition corrigée d'au plus [maxStepEv] par vue (transitions invisibles dans la vidéo).
 * Une part [keep] de l'assombrissement est gardée, pour que la nuit paraisse la nuit. Zone morte [deadbandEv].
 */
class DayNightRamp(private val maxStepEv: Double = 1.0 / 3, private val deadbandEv: Double = 1.0 / 6, private val keep: Double = .33) {
    private var reference: Double? = null
    /** Correction totale appliquée depuis la première vue (IL, positive : plus clair). */
    var applied = 0.0
        private set

    /** Correction à appliquer (IL) d'après la luminance médiane (0–255) de la dernière vue. */
    fun correction(median: Double): Double {
        val b = log2(linear(median))
        val ref = reference ?: run { reference = b; return 0.0 }
        val err = ref - keep * applied - b
        return if (abs(err) < deadbandEv) 0.0 else err.coerceIn(-maxStepEv, maxStepEv)
    }

    /** Correction réellement réglée (après arrondi aux crans du boîtier). */
    fun applied(ev: Double) { applied += ev }

    companion object {
        private fun log2(v: Double) = ln(v) / ln(2.0)
        /** sRGB → linéaire (approximation gamma 2,2), noir plancher. */
        fun linear(v: Double) = (v.coerceIn(1.0, 255.0) / 255.0).pow(2.2)

        /**
         * Nouvelle vitesse (s) et sensibilité pour une correction de [ev] : pour éclaircir, la pose s'allonge d'abord
         * (jusqu'à [maxShutter]), puis l'ISO monte (jusqu'à [maxIso]) ; pour assombrir, l'ISO redescend d'abord (vers
         * [baseIso], le fichier le plus propre), puis la pose raccourcit.
         */
        fun split(ev: Double, shutter: Double, iso: Double, maxShutter: Double, baseIso: Double, maxIso: Double): Pair<Double, Double> {
            var left = ev; var s = shutter; var i = iso
            fun shutterBy(e: Double) { val ns = (s * 2.0.pow(e)).coerceIn(1.0 / 8000, maxOf(maxShutter, s)); left -= log2(ns / s); s = ns }
            fun isoBy(e: Double) { val ni = (i * 2.0.pow(e)).coerceIn(minOf(baseIso, i), maxOf(maxIso, i)); left -= log2(ni / i); i = ni }
            if (ev > 0) { shutterBy(left); if (left > 1e-6) isoBy(left) }
            else if (ev < 0) {
                if (i > baseIso) { val ni = maxOf(baseIso, i * 2.0.pow(left)); left -= log2(ni / i); i = ni }
                if (left < -1e-6) shutterBy(left)
            }
            return s to i
        }
    }
}

/** Luminance médiane (0–255). */
fun Luma.median(): Double {
    val hist = IntArray(256)
    for (k in 0 until w * h) hist[px[k].coerceIn(0, 255)]++
    var acc = 0; val half = w * h / 2
    for (v in 0..255) { acc += hist[v]; if (acc > half) return v.toDouble() }
    return 255.0
}

/**
 * Correction d'exposition d'un timelapse jour → nuit (boîtier en mode M) : vitesse puis ISO, voir [DayNightRamp.split].
 * Renvoie la correction réellement réglée (IL), d'après les valeurs autorisées par le boîtier.
 */
suspend fun CameraController.rampExposure(ev: Double, maxShutter: Double, baseIso: Double, maxIso: Double): Double {
    val props = properties.value
    check((props[Prop.EXPOSURE_PROGRAM_MODE]?.current as? PtpValue.Num)?.value == 1L) { Tr.t("ramp.needs_m") }
    val sCode = shutterCode ?: error(Tr.t("err.no_shutter"))
    val sDesc = props[sCode] ?: error(Tr.t("err.no_shutter"))
    val iDesc = props[Prop.EXPOSURE_INDEX] ?: error(Tr.t("err.prop_unavailable", PropFormat.label(Prop.EXPOSURE_INDEX)))
    val s0 = PropFormat.physical(sCode, sDesc.current) ?: error(Tr.t("ramp.needs_m"))
    val i0 = PropFormat.physical(Prop.EXPOSURE_INDEX, iDesc.current) ?: error(Tr.t("ramp.needs_m"))
    val (s1, i1) = DayNightRamp.split(ev, s0, i0, maxShutter, baseIso, maxIso)
    val sv = sDesc.nearest(s1) ?: sDesc.current
    val iv = iDesc.nearest(i1) ?: iDesc.current
    if (sv != sDesc.current) setProperty(sCode, sv)
    if (iv != iDesc.current) setProperty(Prop.EXPOSURE_INDEX, iv)
    val s2 = PropFormat.physical(sCode, sv) ?: s0; val i2 = PropFormat.physical(Prop.EXPOSURE_INDEX, iv) ?: i0
    return ln(s2 / s0 * (i2 / i0)) / ln(2.0)
}
