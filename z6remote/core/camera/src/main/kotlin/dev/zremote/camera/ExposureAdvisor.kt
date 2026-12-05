package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlin.math.sqrt

/** Ce qui motive le conseil. */
enum class AdviceReason { HIGHLIGHTS, SHADOWS, SHAKE, NOISE }

/** Réglage proposé pour y répondre. */
enum class AdviceLever { COMPENSATION, ISO, SHUTTER, APERTURE }

/** Un conseil : pourquoi, quel réglage, et la valeur à appliquer d'un geste. */
data class ExposureAdvice(val reason: AdviceReason, val lever: AdviceLever, val code: Int, val target: PtpValue) {
    /** Clé stable (le conseil écarté ne revient pas tant qu'il reste le même). */
    val key get() = "$reason/$lever"
}

/**
 * Conseiller d'exposition, d'après les principes enseignés en école de photo (triangle d'exposition) :
 *
 * - **Modes automatiques (P, A, S, ou M avec ISO auto)** : le boîtier rattrape toute variation d'ISO, de vitesse ou
 *   d'ouverture ; un histogramme écrêté signifie que la mesure est trompée (neige, contre-jour, fond sombre). Le bon levier
 *   est alors la correction d'exposition (2/3 IL), comme le recommandent les manuels.
 * - **Mode M** : la correction n'agit pas ; on choisit le levier qui coûte le moins à l'image en respectant l'intention
 *   (l'ouverture choisie est un choix de profondeur de champ, la vitesse un choix de mouvement) :
 *   trop clair → d'abord redescendre vers l'ISO de base (qualité maximale), puis vitesse plus rapide, puis fermer
 *   (sans dépasser f/11, diffraction) ;
 *   trop sombre → vitesse plus lente tant qu'elle reste sûre à main levée (1/60 s), puis ISO (jusqu'à 3200, propre sur un
 *   plein format récent), puis ouvrir le diaphragme, puis ISO au-delà.
 * - **Sans écrêtage** : en A ou P sans ISO auto, une vitesse sous 1/60 s expose au flou de bougé → monter l'ISO ; un ISO
 *   élevé (≥ 1600) alors que la vitesse dépasse 1/1000 s ajoute du bruit pour rien → le baisser.
 *
 * Pur Kotlin, sans dépendance Android : le levier choisi doit être modifiable ; à défaut, le suivant.
 */
object ExposureAdvisor {
    /** Vitesse la plus lente jugée sûre à main levée, sujet peu mobile (règle des écoles, stabilisation comprise). */
    const val HANDHELD_S = 1.0 / 60
    private const val CLEAN_ISO = 3200.0
    private const val MAX_ISO = 12_800.0
    private const val DIFFRACTION_F = 11.0
    private val SHUTTER_CODES = listOf(NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_TIME)

    /** Direction suggérée par l'histogramme : −1 hautes lumières brûlées, +1 ombres bouchées sans écrêtage haut. */
    fun direction(h: Histogram?): Int? = when {
        h == null -> null
        h.clippedHigh > 0.04f -> -1
        h.clippedLow > 0.15f && h.clippedHigh < 0.005f -> +1
        else -> null
    }

    fun advise(h: Histogram?, props: Map<Int, DevicePropDesc>): ExposureAdvice? {
        val mode = (props[Prop.EXPOSURE_PROGRAM_MODE]?.current as? PtpValue.Num)?.value
        val autoIso = (props[NikonProp.ISO_AUTO]?.current as? PtpValue.Num)?.value == 1L
        val iso = props[Prop.EXPOSURE_INDEX]
        val f = props[Prop.F_NUMBER]
        val shutterCode = SHUTTER_CODES.firstOrNull { c -> props[c]?.let { phys(it) } != null }
        val shutter = shutterCode?.let { props[it] }
        val isoV = iso?.let(::phys); val fV = f?.let(::phys); val tV = shutter?.let(::phys)
        val manual = mode == 1L && !autoIso
        val dir = direction(h)

        fun lever(reason: AdviceReason, l: AdviceLever, d: DevicePropDesc?, target: Double?): ExposureAdvice? {
            if (d == null || !d.writable || target == null) return null
            val v = d.nearest(target) ?: return null
            return if (v == d.current) null else ExposureAdvice(reason, l, if (l == AdviceLever.SHUTTER) shutterCode!! else codeOf(l), v)
        }
        fun comp(reason: AdviceReason, ev: Double): ExposureAdvice? {
            val d = props[Prop.EXPOSURE_BIAS_COMPENSATION] ?: return null
            val cur = phys(d) ?: return null
            return lever(reason, AdviceLever.COMPENSATION, d, cur + ev)
        }

        when (dir) {
            -1 -> {
                val r = AdviceReason.HIGHLIGHTS
                if (!manual) return comp(r, -2.0 / 3)
                val baseIso = iso?.minPhysical()?.let { phys(iso, it) }
                return (if (isoV != null && baseIso != null && isoV > baseIso * 1.01) lever(r, AdviceLever.ISO, iso, maxOf(baseIso, isoV / 2)) else null)
                    ?: tV?.let { lever(r, AdviceLever.SHUTTER, shutter, it / 2) }
                    ?: fV?.takeIf { it < DIFFRACTION_F }?.let { lever(r, AdviceLever.APERTURE, f, minOf(DIFFRACTION_F, it * sqrt(2.0))) }
            }
            +1 -> {
                val r = AdviceReason.SHADOWS
                if (!manual) return comp(r, +2.0 / 3)
                return tV?.takeIf { it * 2 <= HANDHELD_S * 1.01 }?.let { lever(r, AdviceLever.SHUTTER, shutter, it * 2) }
                    ?: isoV?.takeIf { it * 2 <= CLEAN_ISO * 1.01 }?.let { lever(r, AdviceLever.ISO, iso, it * 2) }
                    ?: fV?.let { cur -> f.minPhysical()?.let { phys(f, it) }?.takeIf { cur > it * 1.05 }?.let { lever(r, AdviceLever.APERTURE, f, cur / sqrt(2.0)) } }
                    ?: isoV?.takeIf { it * 2 <= MAX_ISO * 1.01 }?.let { lever(r, AdviceLever.ISO, iso, it * 2) }
            }
        }
        // Pas d'écrêtage : bougé ou bruit, en A et P (le boîtier choisit la vitesse) sans ISO auto
        if ((mode == 2L || mode == 3L) && !autoIso && isoV != null && tV != null) {
            if (tV > HANDHELD_S * 1.01 && isoV * 2 <= MAX_ISO * 1.01) return lever(AdviceReason.SHAKE, AdviceLever.ISO, iso, isoV * 2)
            if (tV <= 1.0 / 1000 && isoV >= 1600) return lever(AdviceReason.NOISE, AdviceLever.ISO, iso, isoV / 2)
        }
        return null
    }

    private fun phys(d: DevicePropDesc) = PropFormat.physical(d.code, d.current)
    private fun phys(d: DevicePropDesc, v: PtpValue) = PropFormat.physical(d.code, v)

    private fun codeOf(l: AdviceLever) = when (l) {
        AdviceLever.COMPENSATION -> Prop.EXPOSURE_BIAS_COMPENSATION
        AdviceLever.ISO -> Prop.EXPOSURE_INDEX
        AdviceLever.APERTURE -> Prop.F_NUMBER
        AdviceLever.SHUTTER -> error("vitesse : code du boîtier")
    }
}
