package dev.zremote.camera

import dev.zremote.ptp.DataType
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PropFormatTest {
    private fun n(v: Long) = PtpValue.Num(v)
    private fun frac(a: Long, b: Long) = n((a shl 16) or b)
    private fun f(code: Int, v: Long) = PropFormat.format(code, n(v))

    @Test
    fun `ouvertures`() {
        assertEquals("f/1.8", f(Prop.F_NUMBER, 180))
        assertEquals("f/4", f(Prop.F_NUMBER, 400))
        assertEquals("f/5.6", f(Prop.F_NUMBER, 560))
        assertEquals("f/11", f(Prop.F_NUMBER, 1100))
    }

    @Test
    fun `vitesses standard et Nikon`() {
        assertEquals("1/125", f(Prop.EXPOSURE_TIME, 80))
        assertEquals("1/1000", f(Prop.EXPOSURE_TIME, 10))
        assertEquals("1\"", f(Prop.EXPOSURE_TIME, 10_000))
        assertEquals("Bulb", f(Prop.EXPOSURE_TIME, 0xFFFF_FFFFL))
        assertEquals("1/8000", PropFormat.format(NikonProp.SHUTTER_SPEED, frac(1, 8000)))
        assertEquals("30\"", PropFormat.format(NikonProp.SHUTTER_SPEED, frac(30, 1)))
        assertEquals("1.3\"", PropFormat.format(NikonProp.SHUTTER_SPEED, frac(13, 10)))
        assertEquals("1/3", PropFormat.format(NikonProp.SHUTTER_SPEED, frac(10, 30)))
        assertEquals("0.4\"", PropFormat.format(NikonProp.SHUTTER_SPEED, frac(10, 25)))
        assertEquals("Bulb", f(NikonProp.SHUTTER_SPEED, 0xFFFF_FFFFL))
        assertEquals(1 / 250.0, PropFormat.physical(NikonProp.SHUTTER_SPEED, frac(1, 250)))
        assertNull(PropFormat.physical(NikonProp.SHUTTER_SPEED, n(0xFFFF_FFFFL)))
    }

    @Test
    fun `ISO, correction, modes, balance, batterie`() {
        assertEquals("ISO 3200", f(Prop.EXPOSURE_INDEX, 3200))
        assertEquals("3200", PropFormat.compact(Prop.EXPOSURE_INDEX, n(3200)))
        assertEquals("f/4", PropFormat.compact(Prop.F_NUMBER, n(400)))
        assertEquals("±0", f(Prop.EXPOSURE_BIAS_COMPENSATION, 0))
        assertEquals("+0.3", f(Prop.EXPOSURE_BIAS_COMPENSATION, 333))
        assertEquals("-1.7", f(Prop.EXPOSURE_BIAS_COMPENSATION, -1667))
        assertEquals("±0", f(Prop.EXPOSURE_BIAS_COMPENSATION, -3)) // pas de « -0.0 »
        assertEquals("A", f(Prop.EXPOSURE_PROGRAM_MODE, 3))
        assertEquals("0x8050", f(Prop.EXPOSURE_PROGRAM_MODE, 0x8050))
        assertEquals("Nuageux", f(Prop.WHITE_BALANCE, 0x8010))
        assertEquals("AF-C", f(Prop.FOCUS_MODE, 0x8011))
        assertEquals("87 %", f(Prop.BATTERY_LEVEL, 87))
    }

    private val aperture = DevicePropDesc(Prop.F_NUMBER, DataType.UINT16, true, n(400), n(400),
        PropForm.Enumeration(listOf(180L, 280, 400, 560, 800, 1100).map { n(it) }))

    @Test
    fun `pas a pas borne`() {
        assertEquals(n(560), aperture.stepped(1))
        assertEquals(n(280), aperture.stepped(-1))
        assertEquals(n(1100), aperture.stepped(10))
        assertNull(aperture.copy(current = n(1100)).stepped(1))
        // Valeur courante hors liste : on part de la plus proche
        assertEquals(n(560), aperture.copy(current = n(450)).stepped(1))
    }

    @Test
    fun `plage depliee et correction lineaire`() {
        val bias = DevicePropDesc(Prop.EXPOSURE_BIAS_COMPENSATION, DataType.INT16, true, n(0), n(0),
            PropForm.Range(n(-1000), n(1000), n(333)))
        // Grille min + k × pas, plus la valeur courante (0) qui n'y tombe pas
        assertEquals(listOf(-1000L, -667, -334, -1, 0, 332, 665, 998), bias.allowedValues()!!.map { (it as PtpValue.Num).value })
        assertEquals(n(0), bias.nearest(0.0))
        assertEquals(n(332), bias.copy(current = n(-1)).stepped(1))
        // Valeur courante hors grille : insérée dans les valeurs proposées
        assertEquals(n(0), bias.copy(current = n(0)).allowedValues()!![4])
    }

    @Test
    fun `valeur physique la plus proche (echelle log)`() {
        assertEquals(n(800), aperture.nearest(8.0))
        assertEquals(n(800), aperture.nearest(7.1))
        assertEquals(n(180), aperture.minPhysical())
        assertEquals(n(1100), aperture.maxPhysical())
        val shutter = DevicePropDesc(NikonProp.SHUTTER_SPEED, DataType.UINT32, true, frac(1, 125), frac(1, 125),
            PropForm.Enumeration(listOf(frac(1, 2000), frac(1, 1000), frac(1, 500), n(0xFFFF_FFFFL))))
        assertEquals(frac(1, 1000), shutter.nearest(1 / 900.0))
    }

    @Test
    fun `dimensions JPEG lues dans le SOF`() {
        val out = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(321, 123, BufferedImage.TYPE_INT_RGB), "jpg", out)
        assertEquals(321 to 123, JpegInfo.size(out.toByteArray()))
        assertNull(JpegInfo.size(byteArrayOf(0, 1, 2, 3)))
        assertNull(JpegInfo.size(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())))
    }
}
