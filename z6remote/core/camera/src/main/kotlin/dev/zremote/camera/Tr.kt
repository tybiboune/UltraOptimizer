package dev.zremote.camera

import java.util.Locale

/**
 * Textes du cœur en français et en anglais, choisis selon la langue courante (celle de
 * l'application sur Android). Les arguments suivent la syntaxe de String.format (%1$s, %1$d).
 */
object Tr {
    /** Langue imposée (tests) ; null = langue du système, réévaluée à chaque appel. */
    @Volatile var override: String? = null

    val language: String get() = override ?: Locale.getDefault().language
    private val locale: Locale get() = if (language == "fr") Locale.FRENCH else Locale.ENGLISH

    fun t(key: String, vararg args: Any?): String {
        val table = if (language == "fr") FR else EN
        val pattern = table[key] ?: EN[key] ?: return key
        return if (args.isEmpty()) pattern else String.format(locale, pattern, *args)
    }

    val FR: Map<String, String> = mapOf(
        "label.mode" to "Mode", "label.aperture" to "Ouverture", "label.shutter" to "Vitesse", "label.iso" to "ISO",
        "label.bias" to "Correction", "label.wb" to "Balance", "label.focus" to "Mise au point", "label.battery" to "Batterie",
        "wb.manual" to "Manuelle", "wb.auto" to "Auto", "wb.measure" to "Mesure", "wb.daylight" to "Soleil", "wb.fluorescent" to "Fluorescent",
        "wb.tungsten" to "Incandescent", "wb.flash" to "Flash", "wb.cloudy" to "Nuageux", "wb.shade" to "Ombre", "wb.kelvin" to "Kelvin", "wb.preset" to "Pré-réglage",
        "scene.auto" to "Auto", "scene.auto.hint" to "Le boîtier décide",
        "scene.portrait" to "Portrait", "scene.portrait.hint" to "Arrière-plan flou",
        "scene.landscape" to "Paysage", "scene.landscape.hint" to "Netteté maximale",
        "scene.sport" to "Sport", "scene.sport.hint" to "Figer le mouvement",
        "scene.lowlight" to "Basse lumière", "scene.lowlight.hint" to "Sans flash, à main levée",
        "scene.applied" to "%1\$s appliqué", "scene.partial" to "%1\$s : %2\$s",
        "skip.unavailable" to "non disponible", "skip.no_value" to "valeur indisponible", "skip.on_camera" to "réglé sur le boîtier",
        "skip.refused" to "refusé (%1\$s)", "skip.absent" to "absente sur ce boîtier", "skip.read_only" to "en lecture seule", "skip.refused_msg" to "refusée (%1\$s)",
        "restore.title" to "Restauration %1\$s",
        "err.not_connected" to "Appareil non connecté", "err.connect" to "Connexion impossible", "err.link_lost" to "Liaison perdue",
        "err.closed" to "Connexion fermée", "err.no_shutter" to "Vitesse non disponible",
        "err.bulb_needs_m" to "Pose B indisponible : passez le boîtier en mode M", "warn.liveview" to "Visée : %1\$s",
        "err.prop_unavailable" to "%1\$s non disponible", "err.prop_on_camera" to "%1\$s réglé sur le boîtier",
        "err.bad_start_value" to "Valeur de départ inutilisable (%1\$s)", "err.no_value_for" to "Aucune valeur pour %1\$s IL",
        "bracket.frames" to "3, 5, 7 ou 9 vues", "bracket.step" to "Écart entre 0,3 et 3 IL",
        "bracket.limited" to "%1\$s IL limité à %2\$s", "bracket.summary" to "%1\$d vues via %2\$s : %3\$s",
        "stack.frames" to "2 à 500 vues", "stack.step" to "Pas entre 1 et 10 000", "stack.settle" to "Stabilisation entre 0 et 10 s",
        "stack.summary" to "%1\$d vue(s)", "stack.limit" to ", butée de mise au point atteinte", "stack.returned" to ", retour au point de départ",
        "interval.min" to "Intervalle minimal : 0,5 s", "interval.count" to "Nombre de vues invalide", "interval.delay" to "Délai invalide",
        "interval.bulb_min" to "Pose B minimale : 1 s", "interval.bulb_long" to "La pose doit être plus courte que l'intervalle d'au moins 1 s",
        "interval.ramp" to "Une rampe d'exposition demande un nombre de vues fixé (≥ 2)", "interval.missed" to "Vue %1\$d manquée : appareil indisponible",
        "interval.shot_error" to "Vue %1\$d : %2\$s",
        "seq.starting" to "Démarrage…", "seq.stopped" to "Arrêtée", "seq.stopped_after" to "Arrêtée après %1\$d vue(s)",
        "group.summary" to "%1\$d/%2\$d boîtier(s), écart %3\$s ms",
        "lut.size" to "Taille de LUT invalide : %1\$d", "lut.incomplete" to "Données de LUT incomplètes", "lut.number" to "Ligne %1\$d : nombre attendu",
        "lut.bad_size" to "Ligne %1\$d : taille invalide", "lut.1d" to "LUT 1D non prise en charge", "lut.three" to "Ligne %1\$d : 3 valeurs attendues",
        "lut.no_size" to "LUT_3D_SIZE manquant", "lut.count" to "%1\$d entrées pour %2\$d attendues",
        "file.format" to "Format %1\$d non pris en charge", "file.backup" to "Sauvegarde illisible : %1\$s", "file.presets" to "Fichier de presets illisible : %1\$s",
        "file.script" to "Scénario illisible : %1\$s", "preset.no_name" to "Preset sans nom", "preset.empty" to "Preset « %1\$s » vide",
        "preset.nothing" to "Aucun réglage modifiable à mémoriser",
        "step.capture" to "Déclencher", "step.capture_n" to "Déclencher %1\$d fois (toutes les %2\$s s)", "step.wait" to "Attendre %1\$s",
        "step.sunrise" to "Lever du soleil", "step.sunset" to "Coucher du soleil", "step.motion" to "Attendre un mouvement (sensibilité %1\$d %%)",
        "step.flash" to "Attendre un éclair", "step.bracket" to "Bracketing %1\$d vues ±%2\$s IL", "step.stack" to "Empilement %1\$d vues, pas %2\$d",
        "step.repeat_inf" to "Répéter sans fin (%1\$d étape(s))", "step.repeat_n" to "Répéter %1\$d fois (%2\$d étape(s))",
        "step.error" to "Étape %1\$s (%2\$s) : %3\$s", "step.no_sun" to "Pas de « %1\$s » dans les 3 jours (latitude polaire ?)",
        "ble.very_near" to "très proche", "ble.near" to "proche", "ble.range" to "à portée", "ble.far" to "éloigné",
        "ptp.unsupported_op" to "Opération 0x%1\$04X non annoncée par l'appareil", "ptp.empty_block" to "Bloc vide à l'offset %1\$d",
        "ptp.no_jpeg" to "Aucun JPEG dans l'image de visée (%1\$d octets)",
        "studio.pattern_empty" to "Modèle vide", "studio.pattern_unique" to "Le modèle doit contenir {n} ou {name} pour des noms uniques",
        "studio.jpeg_invalid" to "JPEG invalide", "studio.xmp_big" to "XMP trop volumineux pour un segment", "studio.jpeg_corrupt" to "JPEG tronqué ou corrompu (segment 0x%1\$02X)",
        "studio.bad_name" to "Nom invalide : %1\$s", "studio.rename" to "Renommage impossible : %1\$s → %2\$s",
        "studio.integrity" to "%1\$s : %2\$d octets reçus sur %3\$d",
        "ftp.refused" to "FTP refusé : %1\$s", "ftp.login" to "Identifiants FTP refusés", "ftp.dir" to "Dossier FTP inaccessible : %1\$s",
        "ftp.store" to "Envoi FTP refusé : %1\$s", "ftp.rename" to "Renommage FTP refusé : %1\$s",
    )

    val EN: Map<String, String> = mapOf(
        "label.mode" to "Mode", "label.aperture" to "Aperture", "label.shutter" to "Shutter", "label.iso" to "ISO",
        "label.bias" to "Exp. comp.", "label.wb" to "White bal.", "label.focus" to "Focus", "label.battery" to "Battery",
        "wb.manual" to "Manual", "wb.auto" to "Auto", "wb.measure" to "Measured", "wb.daylight" to "Daylight", "wb.fluorescent" to "Fluorescent",
        "wb.tungsten" to "Incandescent", "wb.flash" to "Flash", "wb.cloudy" to "Cloudy", "wb.shade" to "Shade", "wb.kelvin" to "Kelvin", "wb.preset" to "Preset",
        "scene.auto" to "Auto", "scene.auto.hint" to "The camera decides",
        "scene.portrait" to "Portrait", "scene.portrait.hint" to "Blurred background",
        "scene.landscape" to "Landscape", "scene.landscape.hint" to "Maximum sharpness",
        "scene.sport" to "Sport", "scene.sport.hint" to "Freeze the motion",
        "scene.lowlight" to "Low light", "scene.lowlight.hint" to "No flash, handheld",
        "scene.applied" to "%1\$s applied", "scene.partial" to "%1\$s: %2\$s",
        "skip.unavailable" to "unavailable", "skip.no_value" to "no matching value", "skip.on_camera" to "set on the camera",
        "skip.refused" to "refused (%1\$s)", "skip.absent" to "not on this camera", "skip.read_only" to "read-only", "skip.refused_msg" to "refused (%1\$s)",
        "restore.title" to "Restore %1\$s",
        "err.not_connected" to "Camera not connected", "err.connect" to "Connection failed", "err.link_lost" to "Link lost",
        "err.closed" to "Connection closed", "err.no_shutter" to "Shutter speed unavailable",
        "err.bulb_needs_m" to "Bulb unavailable: set the camera to M mode", "warn.liveview" to "Live view: %1\$s",
        "err.prop_unavailable" to "%1\$s unavailable", "err.prop_on_camera" to "%1\$s is set on the camera",
        "err.bad_start_value" to "Unusable starting value (%1\$s)", "err.no_value_for" to "No value for %1\$s EV",
        "bracket.frames" to "3, 5, 7 or 9 shots", "bracket.step" to "Step between 0.3 and 3 EV",
        "bracket.limited" to "%1\$s EV limited to %2\$s", "bracket.summary" to "%1\$d shots via %2\$s: %3\$s",
        "stack.frames" to "2 to 500 shots", "stack.step" to "Step between 1 and 10,000", "stack.settle" to "Settle time between 0 and 10 s",
        "stack.summary" to "%1\$d shot(s)", "stack.limit" to ", focus limit reached", "stack.returned" to ", returned to the start",
        "interval.min" to "Minimum interval: 0.5 s", "interval.count" to "Invalid number of shots", "interval.delay" to "Invalid delay",
        "interval.bulb_min" to "Minimum bulb exposure: 1 s", "interval.bulb_long" to "The exposure must be at least 1 s shorter than the interval",
        "interval.ramp" to "An exposure ramp needs a fixed number of shots (≥ 2)", "interval.missed" to "Shot %1\$d missed: camera unavailable",
        "interval.shot_error" to "Shot %1\$d: %2\$s",
        "seq.starting" to "Starting…", "seq.stopped" to "Stopped", "seq.stopped_after" to "Stopped after %1\$d shot(s)",
        "group.summary" to "%1\$d/%2\$d camera(s), skew %3\$s ms",
        "lut.size" to "Invalid LUT size: %1\$d", "lut.incomplete" to "Incomplete LUT data", "lut.number" to "Line %1\$d: number expected",
        "lut.bad_size" to "Line %1\$d: invalid size", "lut.1d" to "1D LUTs are not supported", "lut.three" to "Line %1\$d: 3 values expected",
        "lut.no_size" to "LUT_3D_SIZE missing", "lut.count" to "%1\$d entries for %2\$d expected",
        "file.format" to "Format %1\$d not supported", "file.backup" to "Unreadable backup: %1\$s", "file.presets" to "Unreadable presets file: %1\$s",
        "file.script" to "Unreadable script: %1\$s", "preset.no_name" to "Preset without a name", "preset.empty" to "Preset “%1\$s” is empty",
        "preset.nothing" to "No writable setting to save",
        "step.capture" to "Shoot", "step.capture_n" to "Shoot %1\$d times (every %2\$s s)", "step.wait" to "Wait %1\$s",
        "step.sunrise" to "Sunrise", "step.sunset" to "Sunset", "step.motion" to "Wait for motion (sensitivity %1\$d %%)",
        "step.flash" to "Wait for lightning", "step.bracket" to "Bracketing %1\$d shots ±%2\$s EV", "step.stack" to "Focus stack %1\$d shots, step %2\$d",
        "step.repeat_inf" to "Repeat forever (%1\$d step(s))", "step.repeat_n" to "Repeat %1\$d times (%2\$d step(s))",
        "step.error" to "Step %1\$s (%2\$s): %3\$s", "step.no_sun" to "No “%1\$s” within 3 days (polar latitude?)",
        "ble.very_near" to "very close", "ble.near" to "close", "ble.range" to "in range", "ble.far" to "far",
        "ptp.unsupported_op" to "Operation 0x%1\$04X not announced by the camera", "ptp.empty_block" to "Empty block at offset %1\$d",
        "ptp.no_jpeg" to "No JPEG in the live view image (%1\$d bytes)",
        "studio.pattern_empty" to "Empty pattern", "studio.pattern_unique" to "The pattern must contain {n} or {name} for unique names",
        "studio.jpeg_invalid" to "Invalid JPEG", "studio.xmp_big" to "XMP too large for one segment", "studio.jpeg_corrupt" to "Truncated or corrupt JPEG (segment 0x%1\$02X)",
        "studio.bad_name" to "Invalid name: %1\$s", "studio.rename" to "Cannot rename: %1\$s → %2\$s",
        "studio.integrity" to "%1\$s: %2\$d bytes received of %3\$d",
        "ftp.refused" to "FTP refused: %1\$s", "ftp.login" to "FTP credentials refused", "ftp.dir" to "FTP folder unavailable: %1\$s",
        "ftp.store" to "FTP upload refused: %1\$s", "ftp.rename" to "FTP rename refused: %1\$s",
    )
}
