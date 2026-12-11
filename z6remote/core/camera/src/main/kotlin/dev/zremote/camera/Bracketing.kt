package dev.zremote.camera

import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/** Bracketing d'exposition : [frames] vues (impair), écart [stepEv] IL. */
data class BracketPlan(val frames: Int, val stepEv: Double) {
    fun validate(): String? = when {
        frames < 3 || frames > 9 || frames % 2 == 0 -> Tr.t("bracket.frames")
        stepEv <= 0 || stepEv > 3 -> Tr.t("bracket.step")
        else -> null
    }

    /** Ordre de prise : 0, −1, +1, −2, +2… (la vue centrale d'abord). */
    fun offsets(): List<Double> = buildList {
        add(0.0)
        for (i in 1..frames / 2) { add(-i * stepEv); add(i * stepEv) }
    }
}

data class BracketFrame(val offsetEv: Double, val value: String)

/**
 * Point de départ du bracketing (bloc 3.3) : [manual] mode M (la vitesse varie, [shutterS] la vitesse réglée), sinon
 * la correction varie à partir de [compEv].
 */
data class BracketBase(val manual: Boolean, val shutterS: Double? = null, val compEv: Double = 0.0)

/** Réglage du bracketing : combinaisons possibles et conseil d'après la dynamique de la scène (blocs 3.3, 3.4). */
object BracketSetup {
    val FRAMES = listOf(3, 5, 7, 9)
    val STEPS = listOf(1.0 / 3, 0.5, 2.0 / 3, 1.0, 2.0, 3.0)
    /** Vitesse la plus rapide (obturateur électronique). */
    const val FASTEST_S = 1.0 / 16000
    /** Pose la plus longue (15 min, en pose B). */
    const val SLOWEST_S = 900.0
    /** Correction d'exposition maximale (±). */
    const val MAX_COMP = 5.0
    /** IL tenus par une seule vue. */
    const val ONE_SHOT_EV = 10.0
    /** Au-delà, la vue se fait en pose B à la durée exacte (bloc 3.7). */
    const val BULB_OVER_S = 30.5

    /** Demi-étendue (IL) : écart entre la vue centrale et les extrêmes. */
    fun half(frames: Int, stepEv: Double) = (frames - 1) / 2 * stepEv

    /** Raison pour laquelle [frames] vues à [stepEv] IL sont impossibles d'après le réglage actuel, null si possible. */
    fun invalid(frames: Int, stepEv: Double, base: BracketBase): String? {
        val h = half(frames, stepEv)
        if (!base.manual) return if (abs(base.compEv) + h > MAX_COMP + 1e-6)
            Tr.t(if (abs(base.compEv) > 1e-6) "brk.over_comp_set" else "brk.over_comp", MAX_COMP.roundToInt(), ev(base.compEv)) else null
        val s = base.shutterS ?: return null
        return when {
            s * 2.0.pow(-h) < FASTEST_S * 0.97 -> Tr.t("brk.too_fast")
            s * 2.0.pow(h) > SLOWEST_S * 1.03 -> Tr.t("brk.too_slow")
            else -> null
        }
    }

    /** Conseil voulu d'après la dynamique [sceneEv], avant les limites du réglage (table de la maquette). */
    private fun wishes(sceneEv: Double): List<Pair<Int, Double>> {
        val x = sceneEv - ONE_SHOT_EV
        return when {
            x <= 0 -> listOf(3 to 2.0 / 3)
            x <= 2 -> listOf(3 to 1.0)
            x <= 4 -> listOf(5 to 1.0, 3 to 2.0)
            x <= 6 -> listOf(7 to 1.0, 5 to 1.5)
            x <= 8 -> listOf(5 to 2.0, 9 to 1.0)
            else -> listOf(7 to 2.0, 5 to 3.0, 9 to 1.0)
        }
    }

    private fun isStep(s: Double) = STEPS.any { abs(it - s) < 1e-6 }

    /** HDR auto (bloc 3.4) : vues et écart conseillés pour une scène de [sceneEv] IL, dans les limites de [base]. */
    fun autoPick(sceneEv: Double, base: BracketBase): BracketPlan {
        val all = wishes(sceneEv) + listOf(9 to 1.0, 7 to 1.0, 5 to 1.0, 5 to 2.0 / 3, 3 to 1.0, 3 to 2.0 / 3, 3 to 1.0 / 3)
        val (n, s) = all.firstOrNull { (n, s) -> isStep(s) && invalid(n, s, base) == null } ?: (3 to 1.0 / 3)
        return BracketPlan(n, s)
    }

    /** Le conseil a dû être réduit à cause du réglage actuel (correction déjà réglée, butées de vitesse). */
    fun limited(sceneEv: Double, base: BracketBase): Boolean =
        wishes(sceneEv).first().let { (n, s) -> invalid(n, s, base) != null }

    /** Réglage manuel ramené dans le possible : écart réduit d'abord, puis moins de vues (bloc 3.3). */
    fun fit(plan: BracketPlan, base: BracketBase): BracketPlan {
        if (invalid(plan.frames, plan.stepEv, base) == null) return plan
        STEPS.reversed().firstOrNull { invalid(plan.frames, it, base) == null }?.let { return plan.copy(stepEv = it) }
        for (n in FRAMES.reversed()) for (s in STEPS.reversed()) if (invalid(n, s, base) == null) return BracketPlan(n, s)
        return BracketPlan(3, STEPS.first())
    }

    /**
     * Ligne propre au bracketing dans le contrôle avant départ : mode P ou S que le boîtier refuse de quitter à distance
     * (rouge, « C'est fait » une fois le sélecteur tourné ; bloc 3.2).
     */
    fun checks(needsDial: Boolean): List<PreflightCheck> =
        if (!needsDial) emptyList() else listOf(PreflightCheck("brk_mode", CheckLevel.BLOCKING, Tr.t("pf.brk_dial"), Tr.t("pf.brk_dial_detail"), override = Tr.t("pf.done")))

    /** IL couverts par la série (une vue en tient [ONE_SHOT_EV]). */
    fun coveredEv(plan: BracketPlan) = ONE_SHOT_EV + (plan.frames - 1) * plan.stepEv

    /**
     * Dynamique de la scène (IL) estimée sur l'histogramme de la visée : écart entre les tons sombres et clairs
     * (1er et 99e centiles, en lumière linéaire), plus ce qui dépasse quand des zones sont brûlées ou bouchées.
     */
    fun sceneEv(h: Histogram): Double {
        if (h.total == 0) return ONE_SHOT_EV
        fun centile(p: Double): Int {
            val target = h.total * p
            var acc = 0
            for (i in 0..255) { acc += h.luma[i]; if (acc >= target) return i }
            return 255
        }
        fun ev(l: Int): Double {
            val v = l / 255.0
            val lin = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
            return log2(lin)
        }
        val spread = ev(maxOf(centile(0.99), 4)) - ev(maxOf(centile(0.01), 4))
        val high = h.clippedHigh.toDouble(); val low = h.clippedLow.toDouble()
        val extra = (if (high > 0.005) 1 + 3 * minOf(1.0, high / 0.15) else 0.0) + (if (low > 0.02) 0.5 + 1.5 * minOf(1.0, low / 0.3) else 0.0)
        return (((spread + extra) * 2).roundToInt() / 2.0).coerceIn(1.0, 20.0)
    }

    /** « +3 », « −1 ⅓ », « 0 » (IL). */
    fun ev(e: Double): String {
        if (abs(e) < 1e-6) return "0"
        val a = abs(e); val whole = a.toInt(); val frac = a - whole
        val f = when { abs(frac - 1.0 / 3) < 0.02 -> "⅓"; abs(frac - 0.5) < 0.02 -> "½"; abs(frac - 2.0 / 3) < 0.02 -> "⅔"; else -> "" }
        val body = when { f.isEmpty() -> if (abs(frac) < 0.02) "$whole" else String.format(java.util.Locale.ROOT, "%.1f", a); whole == 0 -> f; else -> "$whole $f" }
        return (if (e > 0) "+" else "−") + body
    }
}

data class BracketReport(val code: Int, val frames: List<BracketFrame>, val warnings: List<String>) {
    fun summary() = Tr.t("bracket.summary", frames.size, PropFormat.label(code), frames.joinToString(" ") { it.value }) +
        (if (warnings.isEmpty()) "" else " — " + warnings.joinToString("; "))
}

/**
 * Bracketing d'exposition. En mode M, il fait varier la vitesse (pose B à la durée exacte au-delà de 30 s, bloc 3.7) ;
 * sinon la correction d'exposition. En mode P ou S, le boîtier passe en A le temps de la série (bloc 3.2), sans quoi
 * la correction ferait varier l'ouverture. Réglages d'origine toujours restaurés, même si la série est interrompue.
 */
suspend fun CameraController.bracket(plan: BracketPlan, autofocusFirst: Boolean = true, onFrame: (index: Int, total: Int) -> Unit = { _, _ -> }): BracketReport {
    plan.validate()?.let { throw IllegalArgumentException(it) }
    val modeDesc = properties.value[Prop.EXPOSURE_PROGRAM_MODE]
    val program = (modeDesc?.current as? PtpValue.Num)?.value
    val toA = (program == 2L || program == 4L) && modeDesc?.writable == true && modeDesc.allowedValues()?.contains(PtpValue.Num(3)) != false
    if (toA) setProperty(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(3))
    try {
        return bracketFrames(plan, autofocusFirst, onFrame)
    } finally {
        if (toA) withContext(NonCancellable) { runCatching { setProperty(Prop.EXPOSURE_PROGRAM_MODE, modeDesc!!.current) } }
    }
}

/** Le mode P ou S ne peut pas passer en A à distance : le bracketing ferait varier l'ouverture (bloc 3.2). */
fun CameraController.bracketNeedsDial(): Boolean {
    val d = properties.value[Prop.EXPOSURE_PROGRAM_MODE] ?: return false
    val p = (d.current as? PtpValue.Num)?.value
    return (p == 2L || p == 4L) && (!d.writable || d.allowedValues()?.contains(PtpValue.Num(3)) == false)
}

private suspend fun CameraController.bracketFrames(plan: BracketPlan, autofocusFirst: Boolean, onFrame: (index: Int, total: Int) -> Unit): BracketReport {
    val props = properties.value
    val manual = (props[Prop.EXPOSURE_PROGRAM_MODE]?.current as? PtpValue.Num)?.value == 1L
    val code = if (manual) shutterCode ?: error(Tr.t("err.no_shutter")) else Prop.EXPOSURE_BIAS_COMPENSATION
    val desc = props[code] ?: error(Tr.t("err.prop_unavailable", PropFormat.label(code)))
    check(desc.writable) { Tr.t("err.prop_on_camera", PropFormat.label(code)) }
    val original = desc.current
    val base = PropFormat.physical(code, original) ?: error(Tr.t("err.bad_start_value", PropFormat.format(code, original)))
    val frames = mutableListOf<BracketFrame>()
    val warnings = mutableListOf<String>()
    val offsets = plan.offsets()
    try {
        offsets.forEachIndexed { i, off ->
            onFrame(i, offsets.size)
            val target = if (manual) base * 2.0.pow(off) else base + off
            if (manual && target > BracketSetup.BULB_OVER_S && bulbAvailable()) {
                // Pose B à la durée exacte (bloc 3.7)
                retryOnce(i, offsets.size) { longExposure((target * 1000).toLong()) }
                frames += BracketFrame(off, "B " + TimelapseSetup.secs(target) + " s")
                return@forEachIndexed
            }
            val v = desc.nearest(target) ?: error(Tr.t("err.no_value_for", "%+.1f".format(java.util.Locale.ROOT, off)))
            val actual = PropFormat.physical(code, v)!!
            val deviation = if (manual) abs(ln(actual / target) / ln(2.0)) else abs(actual - target)
            if (deviation > 0.2) warnings += Tr.t("bracket.limited", "%+.1f".format(java.util.Locale.ROOT, off), PropFormat.format(code, v))
            if (properties.value[code]?.current != v) setProperty(code, v)
            retryOnce(i, offsets.size) { capture(autofocus = autofocusFirst && i == 0) }   // bloc 0.3 : un essai de plus, puis arrêt
            frames += BracketFrame(off, PropFormat.format(code, v))
        }
    } finally {
        withContext(NonCancellable) { runCatching { if (properties.value[code]?.current != original) setProperty(code, original) } }
    }
    return BracketReport(code, frames, warnings)
}

/** Série sur une propriété (ex. bracketing de balance des blancs), valeur d'origine restaurée. */
suspend fun CameraController.propertySeries(code: Int, values: List<PtpValue>, onFrame: (Int, Int) -> Unit = { _, _ -> }): List<String> {
    val desc = properties.value[code] ?: error(Tr.t("err.prop_unavailable", PropFormat.label(code)))
    check(desc.writable) { Tr.t("err.prop_on_camera", PropFormat.label(code)) }
    val original = desc.current
    val done = mutableListOf<String>()
    try {
        values.forEachIndexed { i, v ->
            onFrame(i, values.size)
            if (properties.value[code]?.current != v) setProperty(code, v)
            capture(autofocus = i == 0)
            done += PropFormat.format(code, v)
        }
    } finally {
        withContext(NonCancellable) { runCatching { if (properties.value[code]?.current != original) setProperty(code, original) } }
    }
    return done
}
