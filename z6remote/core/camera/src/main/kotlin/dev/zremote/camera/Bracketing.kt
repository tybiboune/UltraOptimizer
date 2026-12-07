package dev.zremote.camera

import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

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

data class BracketReport(val code: Int, val frames: List<BracketFrame>, val warnings: List<String>) {
    fun summary() = Tr.t("bracket.summary", frames.size, PropFormat.label(code), frames.joinToString(" ") { it.value }) +
        (if (warnings.isEmpty()) "" else " — " + warnings.joinToString("; "))
}

/**
 * Bracketing d'exposition. En mode M, il fait varier la vitesse ; sinon la correction d'exposition.
 * Le réglage d'origine est toujours restauré, même si la séquence est interrompue.
 */
suspend fun CameraController.bracket(plan: BracketPlan, autofocusFirst: Boolean = true, onFrame: (index: Int, total: Int) -> Unit = { _, _ -> }): BracketReport {
    plan.validate()?.let { throw IllegalArgumentException(it) }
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
