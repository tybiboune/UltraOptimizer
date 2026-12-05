package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue

/** Asservissement : ce que fait l'autofocus quand le sujet bouge. */
enum class AfServo { SINGLE, CONTINUOUS, FULL_TIME, AUTO, MANUAL }

/** Zone AF : où et comment le boîtier cherche le point. */
enum class AfArea { PINPOINT, SINGLE, DYNAMIC_S, DYNAMIC_M, DYNAMIC_L, WIDE_S, WIDE_L, WIDE_C1, WIDE_C2, TRACKING_3D, SUBJECT_TRACKING, AUTO;
    /** Le collimateur suit le sujet de lui-même (en AF-C). */
    val tracks get() = this == TRACKING_3D || this == SUBJECT_TRACKING || this == AUTO
    /** Le collimateur est placé par l'utilisateur (le toucher le déplace). */
    val movable get() = this != AUTO
}

/** Détection du sujet : ce que le boîtier reconnaît en priorité. */
enum class AfSubject { AUTO, PEOPLE, ANIMALS, BIRDS, VEHICLES, AIRPLANES, OFF }

/**
 * Correspondances entre les réglages de mise au point et les valeurs PTP.
 *
 * Hypothèse H23, à valider sur Z6 III avec l'inventaire (zbench) :
 * - 0xD061 suit la table libgphoto2 « LiveViewAFFocus » (0 AF-S, 1 AF-C, 2 AF-F, 3-4 MF) ;
 * - 0xD05D prolonge la table libgphoto2 « LiveViewAFArea » (0 à 4) avec les zones des hybrides Z ;
 * - 0x1D005 suit l'ordre du menu du boîtier.
 * Repli sur la propriété standard 0x500A (MF, AF-S, AF-C, AF-A) si 0xD061 est absente.
 * Seules les valeurs énumérées par le boîtier sont proposées ; une valeur inconnue reste affichée telle quelle.
 */
object Focus {
    val SERVO_CODES = listOf(NikonProp.STILL_FOCUS_MODE, Prop.FOCUS_MODE)
    val CODES = SERVO_CODES + listOf(NikonProp.AF_AREA_MODE, NikonProp.AF_SUBJECT_DETECTION)

    private val nikonServo = mapOf(0L to AfServo.SINGLE, 1L to AfServo.CONTINUOUS, 2L to AfServo.FULL_TIME, 3L to AfServo.MANUAL, 4L to AfServo.MANUAL)
    private val stdServo = mapOf(1L to AfServo.MANUAL, 0x8010L to AfServo.SINGLE, 0x8011L to AfServo.CONTINUOUS, 0x8012L to AfServo.AUTO)
    private val areas = mapOf(
        0L to AfArea.AUTO, 1L to AfArea.WIDE_L, 2L to AfArea.SINGLE, 3L to AfArea.SUBJECT_TRACKING, 4L to AfArea.PINPOINT,
        5L to AfArea.WIDE_S, 6L to AfArea.DYNAMIC_S, 7L to AfArea.DYNAMIC_M, 8L to AfArea.DYNAMIC_L, 9L to AfArea.TRACKING_3D,
        10L to AfArea.WIDE_C1, 11L to AfArea.WIDE_C2,
    )
    private val subjects = mapOf(
        0L to AfSubject.AUTO, 1L to AfSubject.PEOPLE, 2L to AfSubject.ANIMALS, 3L to AfSubject.VEHICLES,
        4L to AfSubject.AIRPLANES, 5L to AfSubject.BIRDS, 6L to AfSubject.OFF,
    )

    private fun num(v: PtpValue) = (v as? PtpValue.Num)?.value

    /** Code de l'asservissement disponible (propriété Nikon de préférence). */
    fun servoCode(props: Map<Int, DevicePropDesc>): Int? = SERVO_CODES.firstOrNull { it in props }

    fun servo(code: Int, v: PtpValue): AfServo? = num(v)?.let { if (code == Prop.FOCUS_MODE) stdServo[it] else nikonServo[it] }
    fun area(v: PtpValue): AfArea? = num(v)?.let(areas::get)
    fun subject(v: PtpValue): AfSubject? = num(v)?.let(subjects::get)

    private fun <T> valueOf(table: Map<Long, T>, item: T, d: DevicePropDesc): PtpValue? {
        val allowed = d.allowedValues()
        return table.filterValues { it == item }.keys.map { PtpValue.Num(it) }.firstOrNull { allowed == null || it in allowed }
    }

    fun servoValue(code: Int, s: AfServo, d: DevicePropDesc) = valueOf(if (code == Prop.FOCUS_MODE) stdServo else nikonServo, s, d)
    fun areaValue(a: AfArea, d: DevicePropDesc) = valueOf(areas, a, d)
    fun subjectValue(s: AfSubject, d: DevicePropDesc) = valueOf(subjects, s, d)

    /** Choix proposés par le boîtier, dans l'ordre de l'énumération, sans doublon de sens. */
    fun servoOptions(code: Int, d: DevicePropDesc): List<AfServo> = d.allowedValues().orEmpty().mapNotNull { servo(code, it) }.distinct()
    fun areaOptions(d: DevicePropDesc): List<AfArea> = d.allowedValues().orEmpty().mapNotNull(::area).distinct().sortedBy { it.ordinal }
    fun subjectOptions(d: DevicePropDesc): List<AfSubject> = d.allowedValues().orEmpty().mapNotNull(::subject).distinct().sortedBy { it.ordinal }

    fun servoLabel(s: AfServo) = when (s) { AfServo.SINGLE -> "AF-S"; AfServo.CONTINUOUS -> "AF-C"; AfServo.FULL_TIME -> "AF-F"; AfServo.AUTO -> "AF-A"; AfServo.MANUAL -> "MF" }
    fun areaLabel(a: AfArea) = Tr.t("af.area." + a.name.lowercase())
    fun subjectLabel(s: AfSubject) = Tr.t("af.subject." + s.name.lowercase())

    /** État courant lisible depuis le miroir des propriétés. */
    data class Snapshot(val servo: AfServo?, val area: AfArea?, val subject: AfSubject?)

    fun snapshot(props: Map<Int, DevicePropDesc>): Snapshot {
        val sc = servoCode(props)
        return Snapshot(
            sc?.let { servo(it, props.getValue(it).current) },
            props[NikonProp.AF_AREA_MODE]?.let { area(it.current) },
            props[NikonProp.AF_SUBJECT_DETECTION]?.let { subject(it.current) },
        )
    }

    // --- Étapes de scène : première préférence acceptée par le boîtier ---

    fun servoStep(vararg prefs: AfServo) = SceneStep(SERVO_CODES) { d -> prefs.firstNotNullOfOrNull { servoValue(codeOf(d), it, d) } }
    fun areaStep(vararg prefs: AfArea) = SceneStep(listOf(NikonProp.AF_AREA_MODE)) { d -> prefs.firstNotNullOfOrNull { areaValue(it, d) } }
    fun subjectStep(vararg prefs: AfSubject) = SceneStep(listOf(NikonProp.AF_SUBJECT_DETECTION)) { d -> prefs.firstNotNullOfOrNull { subjectValue(it, d) } }

    /** Le descripteur décodé ne garde que 16 bits du code : 0x500A reste reconnaissable, le reste est Nikon. */
    private fun codeOf(d: DevicePropDesc) = if (d.code == Prop.FOCUS_MODE) Prop.FOCUS_MODE else NikonProp.STILL_FOCUS_MODE
}

/**
 * Repère de la visée Nikon, lu dans l'en-tête (hypothèse H28, SDK Nikon, gros-boutiste) : taille de l'image entière en
 * 4..7 — repère de la zone AF et de ChangeAfArea, bien plus grand que le JPEG de visée — puis zone affichée (largeur,
 * hauteur, centre x, y) en 8..15, plus petite quand la loupe agrandit. Un point touché sur l'écran (0..1 dans la
 * zone affichée) se traduit ainsi dans le repère du boîtier.
 */
data class LvSpace(val w: Int, val h: Int, val dw: Int, val dh: Int, val dcx: Int, val dcy: Int) {
    /** Point de l'écran (0..1 dans la zone affichée) → coordonnées du boîtier, bornées à l'image entière. */
    fun toCamera(nx: Float, ny: Float): Pair<Int, Int> =
        (dcx - dw / 2f + nx * dw).toInt().coerceIn(0, w - 1) to (dcy - dh / 2f + ny * dh).toInt().coerceIn(0, h - 1)

    /** Point du boîtier → 0..1 dans la zone affichée. */
    fun toScreen(x: Int, y: Int): Pair<Float, Float> = (x - (dcx - dw / 2f)) / dw to (y - (dcy - dh / 2f)) / dh

    companion object {
        fun parse(header: ByteArray): LvSpace? {
            if (header.size < 16) return null
            fun u16(o: Int) = ((header[o].toInt() and 0xFF) shl 8) or (header[o + 1].toInt() and 0xFF)
            val w = u16(4); val h = u16(6)
            if (w < 64 || h < 64) return null
            val dw = u16(8); val dh = u16(10); val dcx = u16(12); val dcy = u16(14)
            // Zone affichée absente ou incohérente : l'image entière
            val ok = dw in 16..w && dh in 16..h && dcx - dw / 2 >= -1 && dcx + dw / 2 <= w + 1 && dcy - dh / 2 >= -1 && dcy + dh / 2 <= h + 1
            return if (ok) LvSpace(w, h, dw, dh, dcx, dcy) else LvSpace(w, h, w, h, w / 2, h / 2)
        }
    }
}

/**
 * Zone AF rapportée par l'en-tête de l'image de visée, en coordonnées normalisées (0..1) dans la zone affichée.
 *
 * Hypothèse H24, à valider sur Z6 III : en-tête Nikon gros-boutiste, comme sur les reflex
 * (SDK Nikon) — taille de l'image entière en 4..7, zone AF (largeur, hauteur, centre x, y) en 16..23,
 * mise au point en cours en 30. Une valeur incohérente rend null : rien n'est alors affiché.
 */
data class AfFrame(val cx: Float, val cy: Float, val w: Float, val h: Float, val driving: Boolean) {
    companion object {
        fun parse(header: ByteArray): AfFrame? {
            if (header.size < 31) return null
            fun u16(o: Int) = ((header[o].toInt() and 0xFF) shl 8) or (header[o + 1].toInt() and 0xFF)
            val ww = u16(4); val wh = u16(6)
            val aw = u16(16); val ah = u16(18); val cx = u16(20); val cy = u16(22)
            if (ww < 64 || wh < 64 || aw == 0 || ah == 0 || aw > ww || ah > wh || cx > ww || cy > wh) return null
            val s = LvSpace.parse(header) ?: return null
            val (x, y) = s.toScreen(cx, cy)
            return AfFrame(x, y, aw.toFloat() / s.dw, ah.toFloat() / s.dh, header[30].toInt() != 0)
        }
    }
}
