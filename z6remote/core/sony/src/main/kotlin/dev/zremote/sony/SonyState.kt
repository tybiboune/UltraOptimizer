package dev.zremote.sony

import kotlinx.serialization.json.JsonArray

/** Un réglage : valeur actuelle et valeurs permises (texte tel que l'appareil les donne : « 4.0 », « 1/100 », « AUTO »…). */
data class SonyParam(val current: String, val candidates: List<String>)

/** Réglage géré : [key] interne, type d'événement et champs du getEvent, méthode d'écriture, valeur numérique ou texte. */
data class SonyParamSpec(val key: String, val event: String, val current: String, val candidates: String, val setMethod: String, val numeric: Boolean = false,
    /** La valeur s'écrit dans un objet {[current]: valeur} (setContShootingMode), pas en texte seul. */
    val wrapped: Boolean = false)

/** État de l'appareil, tenu à jour par getEvent. */
data class SonyState(
    val status: String = "",
    val apis: Set<String> = emptySet(),
    val params: Map<String, SonyParam> = emptyMap(),
    val zoom: Int? = null,
    val batteryPercent: Int? = null,
    val liveview: Boolean = false,
    val shots: List<String> = emptyList(),
    val storage: String = "",
    /** Vues restantes sur la carte selon l'appareil (null : inconnu). */
    val recordable: Int? = null,
    /** L'appareil signale l'absence de carte (storageID « No Media »). */
    val noCard: Boolean = false,
    /** Mise au point du demi-appui : « Focusing », « Focused », « Failed » (null : rien de signalé depuis l'appui). */
    val focusStatus: String? = null,
    /** Température de couleur en cours (K) et plage permise [min, max, pas] (balance « Color Temperature »). */
    val kelvin: Int? = null,
    val kelvinRange: List<Int>? = null,
) {
    fun can(api: String) = api in apis
    fun param(key: String) = params[key]
}

object SonyParams {
    val SPECS = listOf(
        SonyParamSpec("shootMode", "shootMode", "currentShootMode", "shootModeCandidates", "setShootMode"),
        SonyParamSpec("exposureMode", "exposureMode", "currentExposureMode", "exposureModeCandidates", "setExposureMode"),
        SonyParamSpec("fNumber", "fNumber", "currentFNumber", "fNumberCandidates", "setFNumber"),
        SonyParamSpec("shutter", "shutterSpeed", "currentShutterSpeed", "shutterSpeedCandidates", "setShutterSpeed"),
        SonyParamSpec("iso", "isoSpeedRate", "currentIsoSpeedRate", "isoSpeedRateCandidates", "setIsoSpeedRate"),
        SonyParamSpec("focusMode", "focusMode", "currentFocusMode", "focusModeCandidates", "setFocusMode"),
        SonyParamSpec("selfTimer", "selfTimer", "currentSelfTimer", "selfTimerCandidates", "setSelfTimer", numeric = true),
        SonyParamSpec("stillSize", "stillSize", "currentSize", "candidates", "setStillSize"),
        SonyParamSpec("flashMode", "flashMode", "currentFlashMode", "flashModeCandidates", "setFlashMode"),
        SonyParamSpec("contShootingMode", "contShootingMode", "contShootingMode", "candidate", "setContShootingMode", wrapped = true),
    )
    val BY_KEY = SPECS.associateBy { it.key }
    const val EV = "exposureCompensation"
    const val WB = "whiteBalance"

    /** Résultat de getEvent → nouvel état. Chaque élément porte son « type » (certains sont des tableaux d'éléments) ; les absents laissent l'ancienne valeur. */
    fun apply(result: JsonArray, old: SonyState): SonyState {
        var s = old
        val params = old.params.toMutableMap()
        val items = result.flatMap { el -> if (el is JsonArray) el.mapNotNull { it.obj() } else listOfNotNull(el.obj()) }
        for (o in items) {
            when (val type = o["type"].text()) {
                "availableApiList" -> s = s.copy(apis = o["names"].strings().toSet())
                "cameraStatus" -> o["cameraStatus"].text()?.let { s = s.copy(status = it) }
                "zoomInformation" -> o["zoomPosition"].int()?.let { s = s.copy(zoom = it) }
                "liveviewStatus" -> s = s.copy(liveview = o["liveviewStatus"].text() == "true")
                "focusStatus" -> s = s.copy(focusStatus = o["focusStatus"].text())
                "takePicture" -> s = s.copy(shots = o["takePictureUrl"].strings())
                // À plat ou imbriqué (« batteryInfo »: [{levelNumer, levelDenom…}]) selon l'appareil ; -1 : niveau inconnu
                "batteryInfo" -> (o["batteryInfo"].list().firstOrNull()?.obj() ?: o).let { b ->
                    b["levelNumer"].int()?.takeIf { it >= 0 }?.let { n -> b["levelDenom"].int()?.takeIf { it > 0 }?.let { d -> s = s.copy(batteryPercent = n * 100 / d) } }
                }
                "storageInformation" -> s = s.copy(storage = o["storageDescription"].text() ?: o["recordTarget"].text().orEmpty(),
                    recordable = o["numberOfRecordableImages"].int()?.takeIf { it >= 0 }, noCard = o["storageID"].text() == "No Media")
                EV -> {
                    val cur = o["currentExposureCompensation"].int(); val min = o["minExposureCompensation"].int(); val max = o["maxExposureCompensation"].int()
                    if (cur != null && min != null && max != null) params[EV] = SonyParam(cur.toString(), (min..max).map { it.toString() })
                }
                WB -> o["currentWhiteBalanceMode"].text()?.let { cur ->
                    o["currentColorTemperature"].int()?.takeIf { it > 0 }?.let { s = s.copy(kelvin = it) }
                    params[WB] = SonyParam(cur, o["whiteBalanceCandidates"].list().mapNotNull { it.obj()?.get("whiteBalanceMode").text() }
                        .ifEmpty { params[WB]?.candidates.orEmpty() })
                }
                else -> BY_KEY.values.firstOrNull { it.event == type }?.let { spec ->
                    o[spec.current].text()?.let { cur -> params[spec.key] = SonyParam(cur, o[spec.candidates].strings().ifEmpty { params[spec.key]?.candidates.orEmpty() }) }
                }
            }
        }
        return s.copy(params = params)
    }
}
