package dev.zremote.camera

import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PresetValue(val code: Int, val value: Long)

/** Jeu de réglages nommé, enregistrable, partageable (JSON) et réapplicable. */
@Serializable
data class Preset(val name: String, val values: List<PresetValue>) {
    fun describe(): String = values.joinToString(" · ") { PropFormat.format(it.code, PtpValue.Num(it.value)) }
}

@Serializable
private data class PresetFile(val format: Int, val app: String = "ZRemote", val presets: List<Preset>)

object PresetCodec {
    const val FORMAT = 1
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(presets: List<Preset>): String = json.encodeToString(PresetFile.serializer(), PresetFile(FORMAT, presets = presets))

    /** Décode et valide un fichier de presets ; lève IllegalArgumentException avec un message lisible. */
    fun decode(text: String): List<Preset> {
        val file = try {
            json.decodeFromString(PresetFile.serializer(), text)
        } catch (e: Exception) {
            throw IllegalArgumentException(Tr.t("file.presets", e.message?.lineSequence()?.first()))
        }
        require(file.format == FORMAT) { Tr.t("file.format", file.format) }
        file.presets.forEach { p ->
            require(p.name.isNotBlank()) { Tr.t("preset.no_name") }
            require(p.values.isNotEmpty()) { Tr.t("preset.empty", p.name) }
        }
        return file.presets
    }

    /**
     * Réglages mémorisés dans un preset, mode d'exposition en premier (il conditionne les autres), ISO auto avant ses
     * limites. Bloc 10.4 : + ISO auto et limites, asservissement, zone AF, détection du sujet, cadence, mesure,
     * Picture Control, qualité d'image, stabilisation.
     */
    val CODES = listOf(
        Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED, Prop.EXPOSURE_TIME,
        NikonProp.ISO_AUTO, Prop.EXPOSURE_INDEX, NikonProp.ISO_AUTO_HI_LIMIT, NikonProp.ISO_AUTO_SHUTTER_TIME,
        Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE, NikonProp.STILL_FOCUS_MODE,
        NikonProp.AF_AREA_MODE, Prop.FOCUS_METERING_MODE, NikonProp.AF_SUBJECT_DETECTION, Prop.STILL_CAPTURE_MODE,
        Prop.EXPOSURE_METERING_MODE, NikonProp.ACTIVE_PIC_CTRL, Prop.COMPRESSION_SETTING, NikonProp.VIBRATION_REDUCTION,
    )
}

/** Capture les réglages modifiables actuels sous forme de preset. */
fun CameraController.capturePreset(name: String): Preset {
    val props = properties.value
    val shutter = shutterCode
    val values = PresetCodec.CODES
        .filter { it in props && (it == shutter || it !in CameraController.SHUTTER_CODES) }
        .mapNotNull { code -> props.getValue(code).takeIf { it.writable }?.let { d -> (d.current as? PtpValue.Num)?.let { PresetValue(code, it.value) } } }
    require(values.isNotEmpty()) { Tr.t("preset.nothing") }
    return Preset(name.trim(), values)
}

/**
 * Réapplique un preset. Une valeur absente du boîtier (autre objectif, autre mode) est remplacée
 * par la plus proche quand la grandeur a une échelle physique ; sinon l'étape est signalée.
 */
suspend fun CameraController.applyPreset(preset: Preset): SceneReport {
    val ordered = preset.values.sortedBy { PresetCodec.CODES.indexOf(it.code).let { i -> if (i < 0) Int.MAX_VALUE else i } }
    val steps = ordered.map { pv ->
        // Vitesse : toujours la propriété préférée du boîtier (Nikon d'abord), avec conversion si besoin
        val codes = if (pv.code in CameraController.SHUTTER_CODES) CameraController.SHUTTER_CODES else listOf(pv.code)
        SceneStep(codes) { d ->
            // Conversion entre propriétés de vitesse seulement (le descripteur ne garde que 16 bits du code : 0x1D005 → 0xD005)
            val same = pv.code !in CameraController.SHUTTER_CODES || d.code == pv.code
            val wanted = PtpValue.Num(if (same) pv.value else convertShutter(pv.code, pv.value, d.code) ?: return@SceneStep null)
            val allowed = d.allowedValues()
            when {
                allowed == null || wanted in allowed -> wanted
                else -> PropFormat.physical(d.code, wanted)?.let { d.nearest(it) }
            }
        }
    }
    return applyScene(Scene("preset", preset.name, "", steps))
}

/** Conversion de vitesse entre propriété Nikon (fraction) et standard (1/10 000 s). */
private fun convertShutter(from: Int, value: Long, to: Int): Long? {
    val seconds = PropFormat.physical(from, PtpValue.Num(value)) ?: return null
    return when (to) {
        Prop.EXPOSURE_TIME -> Math.round(seconds * 10_000)
        NikonProp.SHUTTER_SPEED -> if (seconds < 1) (1L shl 16) or Math.round(1 / seconds) else (Math.round(seconds) shl 16) or 1L
        else -> null
    }
}
