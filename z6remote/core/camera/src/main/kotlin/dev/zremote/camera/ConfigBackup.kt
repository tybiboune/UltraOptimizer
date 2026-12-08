package dev.zremote.camera

import dev.zremote.ptp.NikonOp
import dev.zremote.ptp.PtpValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class SavedProperty(val code: Int, val type: Int, val value: Long)

/** Sauvegarde de configuration : toutes les propriétés modifiables numériques du boîtier. */
@Serializable
data class ConfigBackup(val format: Int = 1, val model: String, val firmware: String, val properties: List<SavedProperty>) {
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
        fun decode(text: String): ConfigBackup = try {
            json.decodeFromString(serializer(), text).also { require(it.format == 1) { Tr.t("file.format", it.format) } }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException(Tr.t("file.backup", e.message?.lineSequence()?.first()))
        }
    }
}

/** Lit toutes les propriétés modifiables (standard et Nikon) du boîtier. */
suspend fun CameraController.backupConfig(): ConfigBackup {
    val cam = cameraOrThrow()
    val codes = (cam.deviceInfo.devicePropertiesSupported +
        (if (cam.supports(NikonOp.GET_VENDOR_PROP_CODES)) runCatching { cam.vendorPropCodes() }.getOrDefault(emptyList()) else emptyList())).distinct()
    val saved = codes.mapNotNull { code ->
        runCatching { cam.propDesc(code) }.getOrNull()
            ?.takeIf { it.writable }
            ?.let { d -> (d.current as? PtpValue.Num)?.let { SavedProperty(code, d.dataType, it.value) } }
    }
    return ConfigBackup(model = cam.deviceInfo.model, firmware = cam.deviceInfo.deviceVersion, properties = saved)
}

/** Réglage que la restauration changerait (bloc 11.6) : libellé, valeur actuelle → valeur sauvegardée. */
data class RestoreDiff(val code: Int, val label: String, val current: String, val saved: String)

/**
 * Aperçu d'une restauration : les réglages de la sauvegarde qui diffèrent du boîtier, mode d'exposition d'abord puis les
 * réglages nommés. Absents ou en lecture seule exclus : la restauration ne les changera pas.
 */
suspend fun CameraController.restoreDiff(backup: ConfigBackup): List<RestoreDiff> {
    val cam = cameraOrThrow()
    return backup.properties.mapNotNull { sp ->
        val d = runCatching { cam.propDesc(sp.code) }.getOrNull() ?: return@mapNotNull null
        val v = PtpValue.Num(sp.value)
        if (d.current == v || !d.writable) null
        else RestoreDiff(sp.code, PropFormat.label(sp.code), PropFormat.format(sp.code, d.current), PropFormat.format(sp.code, v))
    }.sortedBy { if (it.code == dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE) 0 else if (it.label != dev.zremote.ptp.PtpNames.prop(it.code)) 1 else 2 }
}

/**
 * Restaure une sauvegarde : mode d'exposition d'abord, puis le reste. Les propriétés refusées
 * ou absentes (autre boîtier, autre firmware) sont listées dans le rapport.
 */
suspend fun CameraController.restoreConfig(backup: ConfigBackup): SceneReport {
    val ordered = backup.properties.sortedBy { if (it.code == dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE) 0 else 1 }
    val cam = cameraOrThrow()
    val outcomes = ordered.map { sp ->
        val d = runCatching { cam.propDesc(sp.code) }.getOrNull() ?: return@map StepOutcome.Skipped(sp.code, Tr.t("skip.absent"))
        val v = PtpValue.Num(sp.value)
        when {
            d.current == v -> StepOutcome.Applied(sp.code, PropFormat.format(sp.code, v))
            !d.writable -> StepOutcome.Skipped(sp.code, Tr.t("skip.read_only"))
            else -> runCatching { cam.setProp(sp.code, d.dataType, v) }.fold(
                { StepOutcome.Applied(sp.code, PropFormat.format(sp.code, it)) },
                { StepOutcome.Skipped(sp.code, Tr.t("skip.refused_msg", it.message)) },
            )
        }
    }
    setPropertyRefresh()
    return SceneReport(Scene("backup", Tr.t("restore.title", backup.model), "", emptyList()), outcomes)
}
