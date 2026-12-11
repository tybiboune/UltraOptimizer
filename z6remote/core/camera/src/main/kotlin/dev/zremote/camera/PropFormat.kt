package dev.zremote.camera

import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpNames
import dev.zremote.ptp.PtpValue
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Libellés et conversions des propriétés d'exposition pour l'affichage et les calculs. */
object PropFormat {
    const val BULB = 0xFFFF_FFFFL

    fun label(code: Int): String = when (code) {
        Prop.EXPOSURE_PROGRAM_MODE -> Tr.t("label.mode")
        Prop.F_NUMBER -> Tr.t("label.aperture")
        Prop.EXPOSURE_TIME, NikonProp.SHUTTER_SPEED -> Tr.t("label.shutter")
        Prop.EXPOSURE_INDEX -> Tr.t("label.iso")
        Prop.EXPOSURE_BIAS_COMPENSATION -> Tr.t("label.bias")
        Prop.WHITE_BALANCE -> Tr.t("label.wb")
        Prop.FOCUS_MODE -> Tr.t("label.focus")
        NikonProp.STILL_FOCUS_MODE -> Tr.t("label.af_servo")
        NikonProp.AF_AREA_MODE, Prop.FOCUS_METERING_MODE -> Tr.t("label.af_area")
        NikonProp.AF_SUBJECT_DETECTION -> Tr.t("label.af_subject")
        Prop.BATTERY_LEVEL -> Tr.t("label.battery")
        else -> PtpNames.prop(code)
    }

    private val programModes = mapOf(1L to "M", 2L to "P", 3L to "A", 4L to "S", 0x8010L to "AUTO")
    /** Programmes sujets (codes Nikon 0x8011… ; simulés sur Sony). */
    private val programScenes = mapOf(0x8011L to "scene.portrait", 0x8012L to "scene.landscape", 0x8013L to "prog.macro", 0x8014L to "scene.sport", 0x8015L to "prog.night")
    private val whiteBalances = mapOf(
        1L to "wb.manual", 2L to "wb.auto", 3L to "wb.measure", 4L to "wb.daylight", 5L to "wb.fluorescent",
        6L to "wb.tungsten", 7L to "wb.flash", 0x8010L to "wb.cloudy", 0x8011L to "wb.shade",
        0x8012L to "wb.kelvin", 0x8013L to "wb.preset",
    )
    private val focusModes = mapOf(1L to "MF", 2L to "AF", 3L to "Macro", 0x8010L to "AF-S", 0x8011L to "AF-C", 0x8012L to "AF-A")

    fun format(code: Int, value: PtpValue): String {
        val v = (value as? PtpValue.Num)?.value ?: return value.toString()
        return when (code) {
            Prop.F_NUMBER -> "f/" + decimal(v / 100.0)
            Prop.EXPOSURE_TIME -> if (v == BULB) "Bulb" else shutter(v / 10_000.0)
            NikonProp.SHUTTER_SPEED -> nikonShutter(v)
            Prop.EXPOSURE_INDEX -> "ISO $v"
            Prop.EXPOSURE_BIAS_COMPENSATION -> (v / 100.0).roundToLong().let { if (it == 0L) "±0" else String.format(Locale.ROOT, "%+.1f", it / 10.0) }
            Prop.EXPOSURE_PROGRAM_MODE -> programModes[v] ?: programScenes[v]?.let { Tr.t(it) } ?: hex(v)
            Prop.WHITE_BALANCE -> whiteBalances[v]?.let { Tr.t(it) } ?: hex(v)
            Prop.FOCUS_MODE -> focusModes[v] ?: hex(v)
            NikonProp.STILL_FOCUS_MODE -> Focus.servo(code, value)?.let(Focus::servoLabel) ?: hex(v)
            NikonProp.AF_AREA_MODE, Prop.FOCUS_METERING_MODE -> Focus.area(code, value)?.let(Focus::areaLabel) ?: hex(v)
            NikonProp.AF_SUBJECT_DETECTION -> Focus.subject(value)?.let(Focus::subjectLabel) ?: hex(v)
            Prop.BATTERY_LEVEL -> "$v %"
            else -> v.toString()
        }
    }

    /** Variante compacte pour les puces et sélecteurs, où le libellé est déjà affiché (« 100 » au lieu de « ISO 100 »). */
    fun compact(code: Int, value: PtpValue): String = when {
        code == Prop.EXPOSURE_INDEX -> (value as? PtpValue.Num)?.value?.toString() ?: value.toString()
        // Programmes sujets : forme courte (bande d'exposition, réglette)
        code == Prop.EXPOSURE_PROGRAM_MODE -> programScenes[(value as? PtpValue.Num)?.value]?.let { Tr.t("prog." + it.substringAfter('.') + ".short") } ?: format(code, value)
        else -> format(code, value)
    }

    /**
     * Grandeur physique (ouverture, secondes, ISO, IL) servant à choisir la valeur la plus proche
     * d'une cible. null si la propriété n'a pas d'échelle physique (modes, balance…).
     */
    fun physical(code: Int, value: PtpValue): Double? {
        val v = (value as? PtpValue.Num)?.value ?: return null
        return when (code) {
            Prop.F_NUMBER -> v / 100.0
            Prop.EXPOSURE_TIME -> if (v == BULB) null else v / 10_000.0
            NikonProp.SHUTTER_SPEED -> nikonSeconds(v)
            Prop.EXPOSURE_INDEX -> v.toDouble()
            Prop.EXPOSURE_BIAS_COMPENSATION -> v / 1000.0
            else -> null
        }
    }

    /** Échelle logarithmique (ouverture, vitesse, ISO) ou linéaire (correction d'exposition). */
    fun isLogScale(code: Int) = code != Prop.EXPOSURE_BIAS_COMPENSATION

    private fun nikonSeconds(v: Long): Double? {
        if (v == BULB || v == 0xFFFF_FFFEL) return null
        val num = (v ushr 16) and 0xFFFF
        val den = v and 0xFFFF
        return if (den == 0L) null else num.toDouble() / den
    }

    /** Vitesse codée sur 32 bits (numérateur << 16 | dénominateur), comme celle du boîtier. */
    fun nikonShutterCode(v: Long): String = nikonShutter(v)

    private fun nikonShutter(v: Long): String {
        if (v == BULB) return "Bulb"
        if (v == 0xFFFF_FFFEL) return "Time"
        val num = (v ushr 16) and 0xFFFF
        val den = v and 0xFFFF
        if (den == 0L) return hex(v)
        return if (num == 1L && den > 1) "1/$den" else shutter(num.toDouble() / den)
    }

    /** 1/x en dessous de 0,4 s, secondes au-delà (convention des boîtiers). */
    fun shutter(seconds: Double): String =
        if (seconds < 0.4) "1/" + decimal(1 / seconds) else decimal(seconds) + "\""

    private fun decimal(d: Double): String {
        val r = (d * 10).roundToLong() / 10.0
        return if (abs(r - r.roundToLong()) < 1e-9) r.roundToLong().toString() else String.format(Locale.ROOT, "%.1f", r)
    }

    private fun hex(v: Long) = "0x%X".format(v)
}
