package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Prop
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pose longue simulée (bloc 5, ex-« ND virtuel ») : une série de vues fusionnées sur le téléphone, réglée par l'effet
 * voulu (« comme une pose de » [EFFECTS]). La vitesse de chaque vue est allongée pour couvrir l'écart entre deux vues
 * (bloc 5.2), la lumière en trop retirée par l'ISO puis l'ouverture ; lumière encore trop forte : conseil d'un vrai
 * filtre ND.
 */
object SimulatedLong {
    /** Effets proposés (s) : « comme une pose de ». */
    val EFFECTS = listOf(1, 2, 5, 10, 30, 60, 120)
    /** Temps mort estimé entre deux vues (s) : fermeture, écriture, nouvelle commande. */
    const val GAP_S = 0.35
    /** Vues visées au moins, pour que la moyenne lisse ; jamais moins de 2. */
    const val MIN_FRAMES = 4
    /** Garde-fou (plus de plafond à 64, bloc 5.1). */
    const val MAX_FRAMES = 999
    /** Vitesse la plus longue d'une vue (vitesse fixe du boîtier). */
    const val MAX_FRAME_S = 30.0
    /** Ouverture la plus fermée utilisée (diffraction au-delà). */
    const val F_MAX = 16.0
    /** ISO la plus haute utilisée pour éclaircir une scène sombre. */
    const val ISO_MAX = 6400
    /** « Effacer les passants » : vues gardées pour la médiane (mémoire). */
    const val MEDIAN_FRAMES = 9
    /** En deçà de cette part de temps couverte, le rendu est haché : conseil d'un filtre ND. */
    const val COVERAGE_OK = 0.5

    /**
     * Plan : [frames] vues de [shutterS] s, à [iso] et [fNumber] (null : inchangés) ; [coverage] part du temps où
     * l'obturateur est ouvert ; [ndStops] IL qu'un vrai filtre ND retirerait pour un rendu continu (0 : inutile).
     */
    data class Plan(val effectS: Int, val frames: Int, val shutterS: Double?, val iso: Int?, val fNumber: Double?,
                    val coverage: Double?, val ndStops: Int) {
        /** Filtre conseillé : le plus faible des courants qui suffit (sinon le plus fort), null si inutile. */
        val nd: String? get() = if (ndStops <= 0) null
            else (LongExposure.NDS.firstOrNull { it.first >= ndStops } ?: LongExposure.NDS.last()).second
    }

    /** Vitesse voulue pour un effet : [MIN_FRAMES] vues qui couvrent l'effet, écarts compris (2 vues pour les plus courts). */
    fun wantedShutter(effectS: Int): Double {
        val four = (effectS - (MIN_FRAMES - 1) * GAP_S) / MIN_FRAMES
        val s = if (four >= 0.1) four else (effectS - GAP_S) / 2
        return min(MAX_FRAME_S, max(s, 1.0 / 8000))
    }

    /** Vues pour couvrir l'effet avec des vues de [shutterS] s. */
    fun frames(effectS: Int, shutterS: Double): Int =
        ((effectS + GAP_S) / (shutterS + GAP_S)).roundToInt().coerceIn(2, MAX_FRAMES)

    /**
     * Plan pour [effectS] à partir de l'exposition lue : vitesse [measuredS], [iso], ouverture [fNumber] (null :
     * inconnue, non réglable). On assombrit d'abord par l'ISO (jusqu'à [isoMin], gain en bruit), puis en fermant
     * (jusqu'à [fMax]) ; une scène sombre est éclaircie par l'ISO (jusqu'à [ISO_MAX]). Exposition illisible : réglages
     * du boîtier gardés, deux vues par seconde d'effet.
     */
    fun plan(effectS: Int, measuredS: Double?, iso: Int?, fNumber: Double?, isoMin: Int = 100, fMax: Double = F_MAX): Plan {
        if (measuredS == null || measuredS <= 0 || iso == null || iso <= 0)
            return Plan(effectS, (effectS * 2).coerceIn(MIN_FRAMES, MAX_FRAMES), null, null, null, null, 0)
        val wanted = wantedShutter(effectS)
        val isoDown = max(0.0, log2(iso.toDouble() / isoMin))
        val fDown = if (fNumber == null || fNumber <= 0) 0.0 else max(0.0, 2 * log2(fMax / fNumber))
        val needed = log2(wanted / measuredS)        // IL à retirer (négatif : à ajouter)
        // IL d'ISO (négatif : plus basse) et IL fermés
        val isoStops = if (needed >= 0) -min(needed, isoDown) else min(-needed, max(0.0, log2(ISO_MAX.toDouble() / iso)))
        val fStops = if (needed >= 0) min(needed + isoStops, fDown) else 0.0
        val shutter = measuredS * 2.0.pow(-isoStops + fStops)
        val s = min(shutter, MAX_FRAME_S)
        val coverage = s / (s + GAP_S)
        val nd = if (coverage < COVERAGE_OK && wanted > s) ceil(log2(wanted / s) - 1e-6).toInt() else 0
        return Plan(effectS, frames(effectS, s), s, (iso * 2.0.pow(isoStops)).roundToInt(),
            fNumber?.takeIf { it > 0 }?.let { it * 2.0.pow(fStops / 2) }, coverage, nd)
    }

    /**
     * Plan d'après les réglages lus du boîtier : vitesse (celle qu'il a choisie hors M), ISO, ouverture (si réglable),
     * bornes permises (ISO la plus basse, ouverture la plus fermée, au plus [F_MAX]).
     */
    fun plan(effectS: Int, props: Map<Int, DevicePropDesc>): Plan {
        val code = CameraController.SHUTTER_CODES.firstOrNull { props[it] != null }
        val measured = code?.let { c -> props[c]?.current?.let { PropFormat.physical(c, it) } }
        val isoD = props[Prop.EXPOSURE_INDEX]
        val iso = isoD?.current?.let { PropFormat.physical(Prop.EXPOSURE_INDEX, it) }?.roundToInt()
        val isoMin = isoD?.allowedValues().orEmpty().mapNotNull { PropFormat.physical(Prop.EXPOSURE_INDEX, it) }
            .filter { it > 0 }.minOrNull()?.roundToInt() ?: 100
        val fD = props[Prop.F_NUMBER]?.takeIf { it.writable }
        val f = fD?.current?.let { PropFormat.physical(Prop.F_NUMBER, it) }
        val fMax = fD?.allowedValues().orEmpty().mapNotNull { PropFormat.physical(Prop.F_NUMBER, it) }.maxOrNull()?.let { min(it, F_MAX) } ?: F_MAX
        return plan(effectS, measured, iso, f, min(isoMin, iso ?: isoMin), max(fMax, f ?: fMax))
    }

    /** Rangs des vues gardées pour la médiane : [keep] réparties sur les [n] prises (toutes si moins). */
    fun medianPick(n: Int, keep: Int = MEDIAN_FRAMES): List<Int> =
        if (n <= keep) List(n) { it } else List(keep) { i -> (i * (n - 1).toDouble() / (keep - 1)).roundToInt() }.distinct()

    private fun log2(x: Double) = ln(x) / ln(2.0)
}
