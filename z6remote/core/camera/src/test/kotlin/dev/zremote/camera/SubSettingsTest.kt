package dev.zremote.camera

import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Troisième niveau : sous-réglages de l'ISO auto, de l'éclair et de la balance « K ». */
class SubSettingsTest {
    private fun n(v: Long) = PtpValue.Num(v)
    private fun setting(key: String) = CameraSettings.ALL.single { it.key == key }

    @Test
    fun `sous-réglages proposés seulement quand le réglage est actif`() {
        val iso = setting("isoA")
        assertEquals(emptyList(), iso.subsFor(n(0)))
        assertEquals(listOf("isoMin", "isoMax", "isoShutter"), iso.subsFor(n(1)).map { it.key })
        val flash = setting("flash")
        assertEquals(emptyList(), flash.subsFor(n(2)))                       // éclair coupé
        assertEquals(listOf("flashComp"), flash.subsFor(n(3)).map { it.key })
    }

    @Test
    fun `codes lus au branchement`() {
        listOf(NikonProp.ISO_AUTO_HI_LIMIT, NikonProp.ISO_AUTO_SHUTTER_TIME, NikonProp.WB_COLOR_TEMPERATURE, NikonProp.FLASH_EXPOSURE_COMPENSATION)
            .forEach { assertTrue(it in CameraSettings.CODES, "0x%04X".format(it)) }
        assertEquals(CameraSettings.CODES.distinct(), CameraSettings.CODES)
    }

    @Test
    fun `libellés`() {
        assertEquals("ISO 100", CameraSettings.ISO_MIN.label(n(100)))
        assertEquals(100L, CameraSettings.ISO_MIN.iso(n(100)))
        assertEquals("ISO 6400", CameraSettings.ISO_MAX.label(n(16)))          // index de table
        assertEquals("ISO 3200", CameraSettings.ISO_MAX.label(n(3200)))        // valeur ISO directe
        assertEquals("n° 2", CameraSettings.ISO_MAX.label(n(2)))               // index inconnu : son numéro
        assertEquals(51200L, CameraSettings.ISO_MAX.iso(n(25)))
        assertEquals("1/4000", CameraSettings.ISO_SHUTTER.label(n(0)))
        assertEquals("1/60", CameraSettings.ISO_SHUTTER.label(n(0x12)))
        assertEquals("30 s", CameraSettings.ISO_SHUTTER.label(n(0x33)))
        assertEquals("Auto", CameraSettings.ISO_SHUTTER.label(n(0x34)))
        // Z6 III : vitesses codées sur 32 bits (comme D100), 0xFFFFFFFF = auto
        assertEquals("Auto", CameraSettings.ISO_SHUTTER.label(n(0xFFFF_FFFFL)))
        assertEquals("1/25", CameraSettings.ISO_SHUTTER.label(n(65561)))
        assertEquals("1/250", CameraSettings.ISO_SHUTTER.label(n(0x1_00FAL)))
        assertEquals("2\"", CameraSettings.ISO_SHUTTER.label(n(0x2_0001L)))
        assertEquals("±0 IL", CameraSettings.FLASH_COMP.label(n(0)))
        assertEquals("−0,3 IL", CameraSettings.FLASH_COMP.label(n(-2)))
        assertEquals("+1,0 IL", CameraSettings.FLASH_COMP.label(n(6)))
        assertEquals("−3,0 IL", CameraSettings.FLASH_COMP.label(n(-18)))
        assertEquals("5600 K", CameraSettings.WB_KELVIN.label(n(5600)))
        assertEquals(Prop.EXPOSURE_INDEX, CameraSettings.ISO_MIN.code)          // plancher de l'ISO auto = sensibilité réglée
    }
}
