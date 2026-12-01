package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue

/** Étape de scène : première propriété disponible parmi [codes], valeur choisie par [pick]. */
class SceneStep(val codes: List<Int>, val pick: (DevicePropDesc) -> PtpValue?)

/** Réglage prêt à l'emploi du mode Simple. */
class Scene(val id: String, val name: String, val hint: String, val steps: List<SceneStep>)

sealed interface StepOutcome {
    val code: Int?
    data class Applied(override val code: Int, val value: String) : StepOutcome
    data class Skipped(override val code: Int?, val reason: String) : StepOutcome
}

data class SceneReport(val scene: Scene, val outcomes: List<StepOutcome>) {
    val fullyApplied get() = outcomes.all { it is StepOutcome.Applied }

    fun summary(): String {
        val skipped = outcomes.filterIsInstance<StepOutcome.Skipped>()
        return if (skipped.isEmpty()) "${scene.name} appliqué"
        else "${scene.name} : " + skipped.joinToString("; ") { s -> (s.code?.let { PropFormat.label(it) + " " } ?: "") + s.reason }
    }
}

object Scenes {
    private val SHUTTER = listOf(NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_TIME)

    private fun mode(m: Long) = SceneStep(listOf(Prop.EXPOSURE_PROGRAM_MODE)) { d -> PtpValue.Num(m).takeIf { it in d.allowedValues().orEmpty() } }
    private fun near(codes: List<Int>, target: Double) = SceneStep(codes) { it.nearest(target) }
    private fun widest() = SceneStep(listOf(Prop.F_NUMBER)) { it.minPhysical() }
    private fun lowestIso() = SceneStep(listOf(Prop.EXPOSURE_INDEX)) { it.minPhysical() }
    private fun noBias() = near(listOf(Prop.EXPOSURE_BIAS_COMPENSATION), 0.0)

    val AUTO = Scene("auto", "Auto", "Le boîtier décide", listOf(mode(2), noBias()))
    val PORTRAIT = Scene("portrait", "Portrait", "Arrière-plan flou", listOf(mode(3), widest(), noBias()))
    val LANDSCAPE = Scene("landscape", "Paysage", "Netteté maximale", listOf(mode(3), near(listOf(Prop.F_NUMBER), 8.0), lowestIso(), noBias()))
    val SPORT = Scene("sport", "Sport", "Figer le mouvement", listOf(mode(4), near(SHUTTER, 1 / 1000.0), noBias()))
    val LOW_LIGHT = Scene("lowlight", "Basse lumière", "Sans flash, à main levée", listOf(mode(3), widest(), near(listOf(Prop.EXPOSURE_INDEX), 3200.0)))

    val all = listOf(AUTO, PORTRAIT, LANDSCAPE, SPORT, LOW_LIGHT)
}
