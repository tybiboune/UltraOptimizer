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
    /** Zone AF : propriété standard FocusMeteringMode (hybrides Z, libgphoto2 « on Z ») de préférence, sinon 0xD05D. */
    val AREA_CODES = listOf(Prop.FOCUS_METERING_MODE, NikonProp.AF_AREA_MODE)
    val CODES = SERVO_CODES + AREA_CODES + NikonProp.AF_SUBJECT_DETECTION

    private val nikonServo = mapOf(0L to AfServo.SINGLE, 1L to AfServo.CONTINUOUS, 2L to AfServo.FULL_TIME, 3L to AfServo.MANUAL, 4L to AfServo.MANUAL)
    /** Valeurs « standard » (0x500A, et 0xD061 des Z quand il les reprend : valeurs ≥ 0x8000). */
    private val stdServo = mapOf(1L to AfServo.MANUAL, 0x8010L to AfServo.SINGLE, 0x8011L to AfServo.CONTINUOUS, 0x8012L to AfServo.AUTO,
        0x8013L to AfServo.FULL_TIME)
    private val areas = mapOf(
        0L to AfArea.AUTO, 1L to AfArea.WIDE_L, 2L to AfArea.SINGLE, 3L to AfArea.SUBJECT_TRACKING, 4L to AfArea.PINPOINT,
        5L to AfArea.WIDE_S, 6L to AfArea.DYNAMIC_S, 7L to AfArea.DYNAMIC_M, 8L to AfArea.DYNAMIC_L, 9L to AfArea.TRACKING_3D,
        10L to AfArea.WIDE_C1, 11L to AfArea.WIDE_C2,
    )
    /** Zones AF des hybrides Z par 0x501C (table libgphoto2 nikon_d850_focus_metering, valeurs marquées « on Z »). */
    private val zAreas = mapOf(
        0x8017L to AfArea.PINPOINT, 0x8010L to AfArea.SINGLE, 0x8016L to AfArea.DYNAMIC_S, 0x0002L to AfArea.DYNAMIC_M,
        0x8013L to AfArea.DYNAMIC_M, 0x8014L to AfArea.DYNAMIC_L, 0x8018L to AfArea.WIDE_S, 0x8019L to AfArea.WIDE_L,
        0x801EL to AfArea.WIDE_C1, 0x801FL to AfArea.WIDE_C2, 0x8012L to AfArea.TRACKING_3D, 0x8011L to AfArea.AUTO,
    )
    /**
     * Sur les Z, 0xD05D est StillFocusMeteringMode et 0xD061 StillFocusMode (libgphoto2) : leurs valeurs peuvent suivre les
     * tables standard (0x80xx) plutôt que celles des reflex (0..n). La table se choisit donc sur les valeurs du boîtier.
     */
    private fun zStyle(d: DevicePropDesc) = (d.allowedValues().orEmpty() + d.current).any { (num(it) ?: 0) >= 0x8000 }
    private fun areaTable(code: Int, d: DevicePropDesc) = if (code == Prop.FOCUS_METERING_MODE || zStyle(d)) zAreas else areas
    private fun servoTable(code: Int, d: DevicePropDesc) = if (code == Prop.FOCUS_MODE || zStyle(d)) stdServo else nikonServo
    private val subjects = mapOf(
        0L to AfSubject.AUTO, 1L to AfSubject.PEOPLE, 2L to AfSubject.ANIMALS, 3L to AfSubject.VEHICLES,
        4L to AfSubject.AIRPLANES, 5L to AfSubject.BIRDS, 6L to AfSubject.OFF,
    )

    private fun num(v: PtpValue) = (v as? PtpValue.Num)?.value

    /** Code de l'asservissement disponible (propriété Nikon de préférence). */
    fun servoCode(props: Map<Int, DevicePropDesc>): Int? = SERVO_CODES.firstOrNull { it in props }

    /** Lecture sans descripteur (libellés) : une valeur ≥ 0x8000 relève de la table standard. */
    fun servo(code: Int, v: PtpValue): AfServo? = num(v)?.let { if (code == Prop.FOCUS_MODE || it >= 0x8000) stdServo[it] else nikonServo[it] }
    fun area(v: PtpValue): AfArea? = area(NikonProp.AF_AREA_MODE, v)
    fun area(code: Int, v: PtpValue): AfArea? = num(v)?.let { if (code == Prop.FOCUS_METERING_MODE || it >= 0x8000) zAreas[it] else areas[it] }
    /** Lecture selon le descripteur du boîtier (table choisie sur ses valeurs). */
    fun servoOf(code: Int, d: DevicePropDesc, v: PtpValue = d.current): AfServo? = num(v)?.let(servoTable(code, d)::get)
    fun areaOf(code: Int, d: DevicePropDesc, v: PtpValue = d.current): AfArea? = num(v)?.let(areaTable(code, d)::get)

    /** Code de la zone AF en usage : le premier dont le boîtier propose des zones connues, sinon le premier présent. */
    fun areaCode(props: Map<Int, DevicePropDesc>): Int? =
        AREA_CODES.firstOrNull { c -> props[c]?.let { areaOptions(c, it).isNotEmpty() } == true } ?: AREA_CODES.firstOrNull { it in props }
    fun subject(v: PtpValue): AfSubject? = num(v)?.let(subjects::get)

    private fun <T> valueOf(table: Map<Long, T>, item: T, d: DevicePropDesc): PtpValue? {
        val allowed = d.allowedValues()
        return table.filterValues { it == item }.keys.map { PtpValue.Num(it) }.firstOrNull { allowed == null || it in allowed }
    }

    fun servoValue(code: Int, s: AfServo, d: DevicePropDesc) = valueOf(servoTable(code, d), s, d)
    fun areaValue(a: AfArea, d: DevicePropDesc) = valueOf(areaTable(areaCodeOf(d), d), a, d)
    fun subjectValue(s: AfSubject, d: DevicePropDesc) = valueOf(subjects, s, d)

    /** Choix proposés par le boîtier, dans l'ordre de l'énumération, sans doublon de sens. */
    fun servoOptions(code: Int, d: DevicePropDesc): List<AfServo> = d.allowedValues().orEmpty().mapNotNull { servoOf(code, d, it) }.distinct()
    fun areaOptions(d: DevicePropDesc): List<AfArea> = areaOptions(areaCodeOf(d), d)
    fun areaOptions(code: Int, d: DevicePropDesc): List<AfArea> =
        d.allowedValues().orEmpty().mapNotNull { areaOf(code, d, it) }.distinct().sortedBy { it.ordinal }
    fun subjectOptions(d: DevicePropDesc): List<AfSubject> = d.allowedValues().orEmpty().mapNotNull(::subject).distinct().sortedBy { it.ordinal }

    fun servoLabel(s: AfServo) = when (s) { AfServo.SINGLE -> "AF-S"; AfServo.CONTINUOUS -> "AF-C"; AfServo.FULL_TIME -> "AF-F"; AfServo.AUTO -> "AF-A"; AfServo.MANUAL -> "MF" }
    fun areaLabel(a: AfArea) = Tr.t("af.area." + a.name.lowercase())
    fun subjectLabel(s: AfSubject) = Tr.t("af.subject." + s.name.lowercase())

    /** État courant lisible depuis le miroir des propriétés. */
    data class Snapshot(val servo: AfServo?, val area: AfArea?, val subject: AfSubject?)

    fun snapshot(props: Map<Int, DevicePropDesc>): Snapshot {
        val sc = servoCode(props)
        return Snapshot(
            sc?.let { servoOf(it, props.getValue(it)) },
            areaCode(props)?.let { c -> areaOf(c, props.getValue(c)) },
            props[NikonProp.AF_SUBJECT_DETECTION]?.let { subject(it.current) },
        )
    }

    // --- Étapes de scène : première préférence acceptée par le boîtier ---

    fun servoStep(vararg prefs: AfServo) = SceneStep(SERVO_CODES) { d -> prefs.firstNotNullOfOrNull { servoValue(codeOf(d), it, d) } }
    fun areaStep(vararg prefs: AfArea) = SceneStep(AREA_CODES) { d -> prefs.firstNotNullOfOrNull { areaValue(it, d) } }
    fun subjectStep(vararg prefs: AfSubject) = SceneStep(listOf(NikonProp.AF_SUBJECT_DETECTION)) { d -> prefs.firstNotNullOfOrNull { subjectValue(it, d) } }

    /** Le descripteur décodé ne garde que 16 bits du code : 0x500A reste reconnaissable, le reste est Nikon. */
    private fun codeOf(d: DevicePropDesc) = if (d.code == Prop.FOCUS_MODE) Prop.FOCUS_MODE else NikonProp.STILL_FOCUS_MODE
    private fun areaCodeOf(d: DevicePropDesc) = if (d.code == Prop.FOCUS_METERING_MODE) Prop.FOCUS_METERING_MODE else NikonProp.AF_AREA_MODE
}

/**
 * Début des champs de l'en-tête de visée Nikon (gros-boutiste) : 0 sur les reflex (SDK Nikon), 8 sur les hybrides Z,
 * dont l'en-tête commence par sa propre taille et celle des données (relevé sur Z6 III, firmware 2.00 : 00000178
 * 00012594 puis visée 640×424 et image entière 6048×4032). Les champs suivent dans le même ordre : taille du JPEG de
 * visée (+0), image entière (+4), zone affichée (+8..+15), zone AF (+16..+23), mise au point en cours (+30).
 * Un en-tête commençant par 0 (poids fort de sa taille) est d'abord lu comme celui d'un Z. Retient le premier début
 * où l'image entière est plausible et contient la visée ; null sinon.
 */
internal fun lvBase(h: ByteArray): Int? = (if (h.size >= 2 && lvU16(h, 0) == 0) listOf(8, 0) else listOf(0, 8)).firstOrNull { b ->
    if (h.size < b + 24) return@firstOrNull false
    val lw = lvU16(h, b); val lh = lvU16(h, b + 2); val w = lvU16(h, b + 4); val ht = lvU16(h, b + 6)
    w >= 64 && ht >= 64 && w >= lw && ht >= lh
}

internal fun lvU16(h: ByteArray, o: Int) = ((h[o].toInt() and 0xFF) shl 8) or (h[o + 1].toInt() and 0xFF)

/**
 * Repère de la visée Nikon, lu dans l'en-tête (hypothèse H28, vérifiée sur Z6 III) : taille de l'image entière —
 * repère de la zone AF et de ChangeAfArea, bien plus grand que le JPEG de visée — puis zone affichée (largeur, hauteur,
 * centre x, y), plus petite quand la loupe agrandit. Un point touché sur l'écran (0..1 dans la zone affichée) se
 * traduit ainsi dans le repère du boîtier. Positions : voir [lvBase].
 */
data class LvSpace(val w: Int, val h: Int, val dw: Int, val dh: Int, val dcx: Int, val dcy: Int) {
    /** Point de l'écran (0..1 dans la zone affichée) → coordonnées du boîtier, bornées à l'image entière. */
    fun toCamera(nx: Float, ny: Float): Pair<Int, Int> =
        (dcx - dw / 2f + nx * dw).toInt().coerceIn(0, w - 1) to (dcy - dh / 2f + ny * dh).toInt().coerceIn(0, h - 1)

    /** Point du boîtier → 0..1 dans la zone affichée. */
    fun toScreen(x: Int, y: Int): Pair<Float, Float> = (x - (dcx - dw / 2f)) / dw to (y - (dcy - dh / 2f)) / dh

    companion object {
        fun parse(header: ByteArray): LvSpace? {
            val b = lvBase(header) ?: return null
            val w = lvU16(header, b + 4); val h = lvU16(header, b + 6)
            val dw = lvU16(header, b + 8); val dh = lvU16(header, b + 10); val dcx = lvU16(header, b + 12); val dcy = lvU16(header, b + 14)
            // Zone affichée absente ou incohérente : l'image entière
            val ok = dw in 16..w && dh in 16..h && dcx - dw / 2 >= -1 && dcx + dw / 2 <= w + 1 && dcy - dh / 2 >= -1 && dcy + dh / 2 <= h + 1
            return if (ok) LvSpace(w, h, dw, dh, dcx, dcy) else LvSpace(w, h, w, h, w / 2, h / 2)
        }
    }
}

/**
 * Zone AF rapportée par l'en-tête de l'image de visée, en coordonnées normalisées (0..1) dans la zone affichée.
 *
 * Hypothèse H24 (positions vérifiées sur Z6 III, voir [lvBase]) : zone AF (largeur, hauteur, centre x, y) dans le repère
 * de l'image entière, mise au point en cours à +30. Une valeur incohérente rend null : rien n'est alors affiché.
 */
data class AfFrame(val cx: Float, val cy: Float, val w: Float, val h: Float, val driving: Boolean) {
    companion object {
        fun parse(header: ByteArray): AfFrame? {
            val b = lvBase(header) ?: return null
            if (header.size < b + 31) return null
            val ww = lvU16(header, b + 4); val wh = lvU16(header, b + 6)
            val aw = lvU16(header, b + 16); val ah = lvU16(header, b + 18); val cx = lvU16(header, b + 20); val cy = lvU16(header, b + 22)
            if (aw == 0 || ah == 0 || aw > ww || ah > wh || cx > ww || cy > wh) return null
            val s = LvSpace.parse(header) ?: return null
            val (x, y) = s.toScreen(cx, cy)
            return AfFrame(x, y, aw.toFloat() / s.dw, ah.toFloat() / s.dh, header[b + 30].toInt() != 0)
        }
    }
}
