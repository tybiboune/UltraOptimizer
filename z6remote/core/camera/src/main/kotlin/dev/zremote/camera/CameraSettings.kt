package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue

/** Texte en deux langues, choisi comme ceux de [Tr]. */
class Txt(val fr: String, val en: String) {
    override fun toString() = if (Tr.language == "fr") fr else en
}

/** Sens d'une valeur d'un réglage : son nom, et ce qu'elle change. */
class SettingChoice(val label: Txt, val hint: Txt? = null)

/**
 * Réglage du boîtier à choix (propriété PTP énumérée), proposé dans le menu rapide.
 * [page] : mise au point (af), exposition (exp) ou image (img). [values] : sens des valeurs connues ; une valeur que
 * la table ignore s'affiche par son numéro. [numeric] : la valeur est le nombre affiché (curseurs du boîtier).
 * [fine] : réglage fin, réservé au niveau Pro.
 */
class CameraSetting(
    val key: String, val code: Int, val page: String, val label: Txt, val hint: Txt? = null,
    val values: Map<Long, SettingChoice> = emptyMap(), val numeric: Boolean = false, val fine: Boolean = false,
) {
    private fun num(v: PtpValue) = (v as? PtpValue.Num)?.value

    fun choice(v: PtpValue): SettingChoice? = num(v)?.let(values::get)

    fun label(v: PtpValue): String {
        val n = num(v) ?: return v.toString()
        return values[n]?.label?.toString() ?: if (numeric) (if (n > 0 && key == "vspeed") "+$n" else n.toString()) else "n° $n"
    }
}

/**
 * Réglages du boîtier proposés en tuiles.
 *
 * Hypothèse H24, à valider sur Z6 III avec l'inventaire (zbench) : les codes viennent de libgphoto2 (ptp.h) ; les tables
 * de valeurs sont celles des reflex récents (D850, D3s) ou du SDK Nikon, faute de table publiée pour le Z6 III.
 * Garde-fous : un réglage n'apparaît que si le boîtier l'annonce, seules les valeurs qu'il énumère sont proposées,
 * et une valeur de sens inconnu garde son numéro.
 */
object CameraSettings {
    private fun c(fr: String, en: String, hintFr: String? = null, hintEn: String? = null) =
        SettingChoice(Txt(fr, en), if (hintFr != null && hintEn != null) Txt(hintFr, hintEn) else null)

    private val off = c("Arrêt", "Off")
    private val on = c("Marche", "On")
    private val onOff = mapOf(0L to off, 1L to on)

    val ALL: List<CameraSetting> = listOf(
        // Mise au point
        CameraSetting("loupe", NikonProp.LV_ZOOM_RATIO, "af", Txt("FOCUS zoom", "FOCUS zoom"),
            Txt("agrandit la visée autour du point actif, pour vérifier la netteté", "magnifies the view around the active point, to check sharpness"),
            mapOf(0L to c("Vue entière", "Full view"), 2L to c("25 %", "25%"), 4L to c("50 %", "50%"),
                6L to c("100 %", "100%", "1 pixel image = 1 pixel écran : vérification critique", "1 image pixel = 1 screen pixel: critical check"),
                7L to c("200 %", "200%", "très fort agrandissement, pour la macro", "very strong magnification, for macro"))),
        CameraSetting("act", NikonProp.AF_ACTIVATION, "af", Txt("Activation AF", "AF activation"), fine = true, values = mapOf(
            0L to c("Déclencheur", "Shutter", "mi-course ou AF-ON lancent la mise au point", "half-press or AF-ON start focusing"),
            1L to c("AF-ON seul", "AF-ON only", "le déclencheur ne fait que déclencher", "the shutter button only releases"))),
        CameraSetting("prioC", NikonProp.AFC_PRIORITY, "af", Txt("Priorité AF-C", "AF-C priority"), fine = true, values = mapOf(
            0L to c("Déclenchement", "Release", "déclenche toujours, même si le point n'est pas acquis", "always releases, even out of focus"),
            1L to c("Décl. + MAP", "Release + focus", "déclenche toujours, mais ralentit pour laisser l'AF travailler", "always releases, but slows to help focus"),
            2L to c("Mise au point", "Focus", "ne déclenche que si le sujet est net", "releases only when in focus"))),
        CameraSetting("prioS", NikonProp.AFS_PRIORITY, "af", Txt("Priorité AF-S", "AF-S priority"), fine = true, values = mapOf(
            0L to c("Déclenchement", "Release", "déclenche toujours, même sans point acquis", "always releases, even out of focus"),
            1L to c("Mise au point", "Focus", "ne déclenche que si le sujet est net", "releases only when in focus"))),
        CameraSetting("lock", NikonProp.AF_LOCK_ON, "af", Txt("Lock-on", "Lock-on"),
            Txt("réaction de l'AF quand un obstacle passe devant le sujet", "how focus reacts when something passes in front of the subject"), fine = true, values = mapOf(
            0L to c("5 différé", "5 delayed", "l'AF reste longtemps sur le sujet d'origine", "focus stays long on the original subject"),
            1L to c("4", "4"), 2L to c("3 normal", "3 normal"), 3L to c("2", "2"),
            4L to c("1 rapide", "1 quick", "l'AF saute aussitôt sur l'obstacle", "focus jumps at once to the obstacle"), 5L to off)),
        CameraSetting("lockz", NikonProp.AF_LOCK_ON_ACROSS, "af", Txt("Lock-on : obstacle", "Lock-on: blocked shot"),
            Txt("1 rapide … 5 différé", "1 quick … 5 delayed"), numeric = true, fine = true),
        CameraSetting("motion", NikonProp.AF_LOCK_ON_MOVE, "af", Txt("Mouvement du sujet", "Subject motion"),
            Txt("d'erratique à régulier", "from erratic to steady"), numeric = true, fine = true),
        CameraSetting("low", NikonProp.LOW_LIGHT_AF, "af", Txt("AF faible lumière", "Low-light AF"),
            Txt("fait le point dans la pénombre, plus lentement", "focuses in dim light, more slowly"), onOff, fine = true),
        CameraSetting("lamp", NikonProp.AF_ASSIST, "af", Txt("Illuminateur AF", "AF-assist lamp"),
            Txt("la lampe du boîtier éclaire le sujet dans le noir", "the camera lamp lights the subject in the dark"), onOff, fine = true),
        CameraSetting("vspeed", NikonProp.MOVIE_AF_SPEED, "af", Txt("Vitesse AF vidéo", "Movie AF speed"),
            Txt("négatif : transitions de point lentes ; positif : rapides", "negative: slow focus pulls; positive: fast"), numeric = true, fine = true),
        CameraSetting("vsens", NikonProp.MOVIE_AF_TRACKING, "af", Txt("Suivi AF vidéo", "Movie AF tracking"),
            Txt("bas : change vite de sujet ; haut : reste sur le sujet d'origine", "low: switches subject quickly; high: stays on the original subject"), numeric = true, fine = true),
        // Exposition
        CameraSetting("meter", Prop.EXPOSURE_METERING_MODE, "exp", Txt("Mesure", "Metering"), values = mapOf(
            3L to c("Matricielle", "Matrix", "analyse toute la scène ; choix par défaut", "reads the whole scene; the default"),
            2L to c("Pondérée", "Centre-weighted", "privilégie le centre de l'image", "favours the centre of the frame"),
            4L to c("Spot", "Spot", "mesure seulement autour du point AF", "reads only around the AF point"),
            0x8010L to c("Hautes lumières", "Highlights", "protège les blancs (scène, mariée, néons)", "protects the whites (stage, bride, neon)"))),
        CameraSetting("cdrive", Prop.STILL_CAPTURE_MODE, "exp", Txt("Cadence du boîtier", "Camera drive"),
            Txt("mode de déclenchement réglé sur le boîtier", "release mode set on the camera"), mapOf(
            1L to c("Vue par vue", "Single frame"), 2L to c("Continu H", "Continuous H"), 0x8010L to c("Continu L", "Continuous L"),
            0x8011L to c("Retardateur", "Self-timer"))),
        CameraSetting("isoA", NikonProp.ISO_AUTO, "exp", Txt("ISO auto", "Auto ISO"),
            Txt("le boîtier monte la sensibilité si la vitesse devient trop lente", "the camera raises sensitivity when the shutter gets too slow"), onOff),
        CameraSetting("adl", NikonProp.ACTIVE_D_LIGHTING, "exp", Txt("D-Lighting", "D-Lighting"),
            Txt("débouche les ombres, retient les hautes lumières", "lifts shadows, holds highlights"), mapOf(
            1L to off, 2L to c("Faible", "Low"), 3L to c("Normal", "Normal"), 4L to c("Élevé", "High"), 5L to c("Très élevé", "Extra high"), 0L to c("Auto", "Auto"))),
        CameraSetting("flash", Prop.FLASH_MODE, "exp", Txt("Flash", "Flash"), values = mapOf(
            2L to off, 3L to c("Forcé", "Fill", "éclair à chaque vue", "fires on every shot"), 1L to c("Auto", "Auto"),
            4L to c("Yeux rouges auto", "Red-eye auto"), 5L to c("Yeux rouges", "Red-eye"), 6L to c("Synchro externe", "External sync"),
            0x8010L to c("Auto", "Auto"), 0x8011L to c("Synchro lente", "Slow sync", "éclair et pose longue : garde l'ambiance du fond", "flash and long exposure: keeps the background mood"),
            0x8012L to c("2e rideau", "Rear curtain", "éclair en fin de pose : traînées derrière le sujet", "flash at the end: trails behind the subject"),
            0x8013L to c("Yeux rouges + lente", "Red-eye + slow"))),
        // Image
        CameraSetting("qual", Prop.COMPRESSION_SETTING, "img", Txt("Qualité", "Quality"), values = mapOf(
            7L to c("RAW", "RAW", "toutes les données du capteur, à développer", "all sensor data, to be developed"),
            0x0CL to c("RAW + JPEG fin", "RAW + JPEG fine"), 0x0DL to c("RAW + JPEG fin★", "RAW + JPEG fine★"),
            0x0AL to c("RAW + JPEG normal", "RAW + JPEG normal"), 0x0BL to c("RAW + JPEG normal★", "RAW + JPEG normal★"),
            8L to c("RAW + JPEG basic", "RAW + JPEG basic"), 9L to c("RAW + JPEG basic★", "RAW + JPEG basic★"),
            4L to c("JPEG fin", "JPEG fine"), 5L to c("JPEG fin★", "JPEG fine★"), 2L to c("JPEG normal", "JPEG normal"), 3L to c("JPEG normal★", "JPEG normal★"),
            0L to c("JPEG basic", "JPEG basic"), 1L to c("JPEG basic★", "JPEG basic★"), 6L to c("TIFF", "TIFF"))),
        CameraSetting("pc", NikonProp.ACTIVE_PIC_CTRL, "img", Txt("Picture Control", "Picture Control"),
            Txt("rendu des couleurs et du contraste", "colour and contrast rendering"), mapOf(
            8L to c("Auto", "Auto"), 1L to c("Standard", "Standard"), 2L to c("Neutre", "Neutral"), 3L to c("Saturé", "Vivid"),
            4L to c("Monochrome", "Monochrome"), 5L to c("Portrait", "Portrait"), 6L to c("Paysage", "Landscape"),
            7L to c("Uniforme", "Flat", "image douce, pour l'étalonnage", "soft image, for grading"))),
        CameraSetting("crop", NikonProp.CAPTURE_AREA_CROP, "img", Txt("Zone d'image", "Image area"), values = mapOf(
            0L to c("FX", "FX", "capteur entier, 24 × 36", "full sensor, 24 × 36"), 1L to c("DX", "DX", "recadrage 1,5 ×", "1.5× crop"))),
        CameraSetting("vr", NikonProp.VIBRATION_REDUCTION, "img", Txt("Stabilisation", "Stabilisation"), values = mapOf(
            0L to c("Arrêt", "Off", "sur trépied", "on a tripod"), 1L to c("Normal", "Normal"),
            2L to c("Sport", "Sport", "pour suivre un sujet mobile", "to follow a moving subject"))),
        CameraSetting("silent", NikonProp.SILENT_PHOTOGRAPHY, "img", Txt("Silencieux", "Silent"),
            Txt("aucun bruit d'obturateur", "no shutter sound"), onOff),
    )

    val CODES: List<Int> = ALL.map { it.code }

    /** Valeurs proposées : celles que le boîtier énumère, dans l'ordre de la table puis les inconnues. */
    fun options(s: CameraSetting, d: DevicePropDesc): List<PtpValue> {
        val allowed = d.allowedValues().orEmpty().takeIf { it.size <= 40 }.orEmpty()
        val known = s.values.keys.map { PtpValue.Num(it) as PtpValue }.filter { it in allowed }
        return known + allowed.filter { it !in known }
    }

    /**
     * Écart d'exposition lu par le posemètre, en IL, ou null. Hors mode M : la correction d'exposition demandée.
     * En mode M : l'indicateur du boîtier (0xD1B1, supposé en sixièmes d'IL), s'il l'annonce.
     */
    fun meterEv(props: Map<Int, DevicePropDesc>): Double? {
        fun num(code: Int) = (props[code]?.current as? PtpValue.Num)?.value
        val manual = num(Prop.EXPOSURE_PROGRAM_MODE) == 1L
        return if (manual) num(NikonProp.EXPOSURE_INDICATE)?.let { it / 6.0 } else num(Prop.EXPOSURE_BIAS_COMPENSATION)?.let { it / 1000.0 }
    }
}
