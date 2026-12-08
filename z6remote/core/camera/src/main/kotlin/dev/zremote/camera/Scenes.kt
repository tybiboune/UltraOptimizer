package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlin.math.abs
import kotlin.math.ln

/** Étape de scène : première propriété disponible parmi [codes], valeur choisie par [pick]. */
class SceneStep(val codes: List<Int>, val pick: (DevicePropDesc) -> PtpValue?)

/**
 * Réglage prêt à l'emploi du mode Simple. Un nom commençant par « @ » est une clé du catalogue
 * [Tr] (scènes intégrées, traduites) ; sinon il est affiché tel quel (presets, restaurations).
 * [preferredMode] et [forMode] (scènes intégrées, bloc 10.1) : le mode voulu est demandé, puis les réglages suivent le
 * mode réellement en place (le sélecteur du boîtier peut l'imposer) ; sinon [steps] tels quels.
 */
class Scene(
    val id: String, private val rawName: String, private val rawHint: String, val steps: List<SceneStep>,
    val preferredMode: Long? = null, val forMode: ((Long) -> List<SceneStep>)? = null,
) {
    val name: String get() = if (rawName.startsWith("@")) Tr.t(rawName.drop(1)) else rawName
    val hint: String get() = if (rawHint.startsWith("@")) Tr.t(rawHint.drop(1)) else rawHint
}

sealed interface StepOutcome {
    val code: Int?
    data class Applied(override val code: Int, val value: String) : StepOutcome
    data class Skipped(override val code: Int?, val reason: String) : StepOutcome
}

/** [adaptedMode] : mode du boîtier auquel la scène s'est adaptée, faute d'avoir pu imposer le sien (bloc 10.1). */
data class SceneReport(val scene: Scene, val outcomes: List<StepOutcome>, val adaptedMode: Long? = null) {
    val fullyApplied get() = outcomes.all { it is StepOutcome.Applied }

    fun summary(): String {
        val skipped = outcomes.filterIsInstance<StepOutcome.Skipped>()
        val head = adaptedMode?.let { Tr.t("scene.adapted", scene.name, PropFormat.format(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(it))) }
        return if (skipped.isEmpty()) head ?: Tr.t("scene.applied", scene.name)
        else Tr.t("scene.partial", head ?: scene.name, skipped.joinToString("; ") { s -> (s.code?.let { PropFormat.label(it) + " " } ?: "") + s.reason })
    }
}

object Scenes {
    const val MODE_M = 1L
    const val MODE_P = 2L
    const val MODE_A = 3L
    const val MODE_S = 4L
    private val SHUTTER = listOf(NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_TIME)

    fun modeStep(m: Long) = SceneStep(listOf(Prop.EXPOSURE_PROGRAM_MODE)) { d -> PtpValue.Num(m).takeIf { it in d.allowedValues().orEmpty() } }
    private fun near(codes: List<Int>, target: Double) = SceneStep(codes) { it.nearest(target) }
    private fun widest() = SceneStep(listOf(Prop.F_NUMBER)) { it.minPhysical() }
    private fun lowestIso() = SceneStep(listOf(Prop.EXPOSURE_INDEX)) { it.minPhysical() }
    private fun noBias() = near(listOf(Prop.EXPOSURE_BIAS_COMPENSATION), 0.0)
    /** Première des valeurs [prefs] que le boîtier propose. */
    private fun choice(code: Int, vararg prefs: Long) = SceneStep(listOf(code)) { d ->
        val allowed = d.allowedValues().orEmpty()
        prefs.map { PtpValue.Num(it) }.firstOrNull { it in allowed }
    }
    private fun isoAuto(on: Boolean) = choice(NikonProp.ISO_AUTO, if (on) 1 else 0)
    /** Plafond de l'ISO auto le plus proche de [iso]. */
    private fun isoMax(iso: Double) = SceneStep(listOf(NikonProp.ISO_AUTO_HI_LIMIT)) { d ->
        d.allowedValues().orEmpty().mapNotNull { v -> (v as? PtpValue.Num)?.value?.let(CameraSettings::isoAutoMax)?.let { v to it } }
            .minByOrNull { abs(ln(it.second / iso)) }?.first
    }
    /** Vitesse minimale de l'ISO auto la plus proche de [s] secondes. */
    private fun minShutter(s: Double) = SceneStep(listOf(NikonProp.ISO_AUTO_SHUTTER_TIME)) { d ->
        d.allowedValues().orEmpty().mapNotNull { v -> (v as? PtpValue.Num)?.value?.let(CameraSettings::minShutterSeconds)?.let { v to it } }
            .minByOrNull { abs(ln(it.second / s)) }?.first
    }

    // Contenu ajouté (bloc 10.3) : cadence, Picture Control, mesure, stabilisation
    private fun single() = choice(Prop.STILL_CAPTURE_MODE, 1)
    private fun burstHigh() = choice(Prop.STILL_CAPTURE_MODE, 2, 0x8010)
    private fun pictureControl(v: Long) = choice(NikonProp.ACTIVE_PIC_CTRL, v, 8)
    private fun matrix() = choice(Prop.EXPOSURE_METERING_MODE, 3)
    private fun centreWeighted() = choice(Prop.EXPOSURE_METERING_MODE, 2, 3)
    private fun vr(sport: Boolean) = if (sport) choice(NikonProp.VIBRATION_REDUCTION, 2, 1) else choice(NikonProp.VIBRATION_REDUCTION, 1)
    private const val PC_AUTO = 8L
    private const val PC_PORTRAIT = 5L
    private const val PC_LANDSCAPE = 6L

    // Mise au point de chaque scène : asservissement, zone AF et détection du sujet (préférences dans l'ordre)
    private val AUTO_FOCUS = listOf(Focus.servoStep(AfServo.AUTO, AfServo.SINGLE), Focus.areaStep(AfArea.AUTO, AfArea.WIDE_L), Focus.subjectStep(AfSubject.AUTO))
    private val PORTRAIT_FOCUS = listOf(Focus.servoStep(AfServo.CONTINUOUS, AfServo.SINGLE), Focus.areaStep(AfArea.AUTO, AfArea.WIDE_L), Focus.subjectStep(AfSubject.PEOPLE, AfSubject.AUTO))
    private val LANDSCAPE_FOCUS = listOf(Focus.servoStep(AfServo.SINGLE), Focus.areaStep(AfArea.SINGLE, AfArea.WIDE_S), Focus.subjectStep(AfSubject.OFF))
    private val SPORT_FOCUS = listOf(Focus.servoStep(AfServo.CONTINUOUS), Focus.areaStep(AfArea.TRACKING_3D, AfArea.SUBJECT_TRACKING, AfArea.AUTO), Focus.subjectStep(AfSubject.AUTO))
    private val ANIMAL_FOCUS = listOf(Focus.servoStep(AfServo.CONTINUOUS), Focus.areaStep(AfArea.AUTO, AfArea.TRACKING_3D), Focus.subjectStep(AfSubject.ANIMALS, AfSubject.AUTO))
    private val LOW_LIGHT_FOCUS = listOf(Focus.servoStep(AfServo.SINGLE), Focus.areaStep(AfArea.WIDE_L, AfArea.AUTO), Focus.subjectStep(AfSubject.AUTO))

    /**
     * Intention d'une scène (bloc 10.1–10.3), traduite selon le mode en place : l'ouverture voulue en A et M, la
     * vitesse voulue en S et M (en M, avec l'ISO auto pour que l'exposition suive) ; en A, une vitesse voulue devient
     * la vitesse minimale de l'ISO auto. [baseIso] : ISO auto coupé, sensibilité la plus basse.
     */
    private class Intent(
        val mode: Long,
        val aperture: SceneStep? = null,
        val shutterS: Double? = null,
        val autoIso: Boolean? = null,
        val maxIso: Double? = null,
        val minShutterS: Double? = null,
        val baseIso: Boolean = false,
        val bias: Boolean = true,
        val extra: List<SceneStep> = emptyList(),
    ) {
        fun steps(m: Long): List<SceneStep> {
            val out = mutableListOf<SceneStep>()
            if (m == MODE_A || m == MODE_M) aperture?.let(out::add)
            if (m == MODE_S || m == MODE_M) shutterS?.let { out += near(SHUTTER, it) }
            if (baseIso) { out += isoAuto(false); out += lowestIso() }
            else {
                val auto = autoIso ?: (m == MODE_M && shutterS != null).takeIf { it }
                auto?.let { out += isoAuto(it) }
                if (auto == true) {
                    maxIso?.let { out += isoMax(it) }
                    (minShutterS ?: shutterS?.takeIf { m == MODE_A || m == MODE_P })?.let { out += minShutter(it) }
                }
            }
            if (bias) out += noBias()
            return out + extra
        }
    }

    private fun scene(id: String, intent: Intent) =
        Scene(id, "@scene.$id", "@scene.$id.hint", listOf(modeStep(intent.mode)) + intent.steps(intent.mode), intent.mode, intent::steps)

    val AUTO = scene("auto", Intent(MODE_P, extra = listOf(single(), pictureControl(PC_AUTO), matrix(), vr(false)) + AUTO_FOCUS))
    val PORTRAIT = scene("portrait", Intent(MODE_A, aperture = widest(),
        extra = listOf(single(), pictureControl(PC_PORTRAIT), centreWeighted(), vr(false)) + PORTRAIT_FOCUS))
    val LANDSCAPE = scene("landscape", Intent(MODE_A, aperture = near(listOf(Prop.F_NUMBER), 8.0), baseIso = true,
        extra = listOf(single(), pictureControl(PC_LANDSCAPE), matrix(), vr(false)) + LANDSCAPE_FOCUS))
    val SPORT = scene("sport", Intent(MODE_S, aperture = widest(), shutterS = 1 / 1000.0, autoIso = true, minShutterS = 1 / 1000.0,
        extra = listOf(burstHigh(), pictureControl(PC_AUTO), matrix(), vr(true)) + SPORT_FOCUS))
    val ANIMALS = scene("animals", Intent(MODE_S, aperture = widest(), shutterS = 1 / 1000.0, autoIso = true, minShutterS = 1 / 1000.0,
        extra = listOf(burstHigh(), pictureControl(PC_AUTO), matrix(), vr(true)) + ANIMAL_FOCUS))
    val LOW_LIGHT = scene("lowlight", Intent(MODE_A, aperture = widest(), autoIso = true, maxIso = 12800.0, minShutterS = 1 / 60.0, bias = false,
        extra = listOf(single(), pictureControl(PC_AUTO), matrix(), vr(false)) + LOW_LIGHT_FOCUS))

    val all = listOf(AUTO, PORTRAIT, LANDSCAPE, SPORT, ANIMALS, LOW_LIGHT)
}
