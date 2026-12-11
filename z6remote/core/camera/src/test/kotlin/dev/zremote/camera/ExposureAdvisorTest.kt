package dev.zremote.camera

import dev.zremote.ptp.DataType
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExposureAdvisorTest {
    private fun d(code: Int, cur: Long, values: List<Long>, writable: Boolean = true) =
        DevicePropDesc(code, DataType.UINT32, writable, PtpValue.Num(cur), PtpValue.Num(cur), PropForm.Enumeration(values.map { PtpValue.Num(it) }))

    private val isos = listOf(100L, 200, 400, 800, 1600, 3200, 6400, 12800)
    private val fs = listOf(180L, 280, 400, 560, 800, 1100, 1600)
    /** Vitesses Nikon (num << 16 | den) : 1/4000 … 1/8 s. */
    private val speeds = listOf(4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8).map { (1L shl 16) or it.toLong() }
    private fun s(den: Int) = (1L shl 16) or den.toLong()
    private val evs = (-15..15).map { it * 333L }

    private fun props(mode: Long, iso: Long, f: Long, den: Int, autoIso: Boolean = false, ev: Long = 0) = listOf(
        d(Prop.EXPOSURE_PROGRAM_MODE, mode, listOf(1, 2, 3, 4)),
        d(Prop.EXPOSURE_INDEX, iso, isos), d(Prop.F_NUMBER, f, fs), d(NikonProp.SHUTTER_SPEED, s(den), speeds),
        d(Prop.EXPOSURE_BIAS_COMPENSATION, ev, evs), d(NikonProp.ISO_AUTO, if (autoIso) 1 else 0, listOf(0, 1)),
    ).associateBy { it.code }

    private fun hist(high: Float, low: Float): Histogram {
        val luma = IntArray(256); val n = 10_000
        luma[255] = (high * n).toInt(); luma[0] = (low * n).toInt(); luma[128] = n - luma[255] - luma[0]
        return Histogram(IntArray(256), IntArray(256), IntArray(256), luma, n)
    }
    private val bright = hist(0.10f, 0f)
    private val dark = hist(0f, 0.30f)
    private val fine = hist(0f, 0f)

    private fun check(a: ExposureAdvice?, reason: AdviceReason, lever: AdviceLever, code: Int, value: Long) {
        assertEquals(reason, a?.reason); assertEquals(lever, a?.lever); assertEquals(code, a?.code); assertEquals(PtpValue.Num(value), a?.target)
    }

    @Test
    fun `modes automatiques - la correction d'exposition`() {
        check(ExposureAdvisor.advise(bright, props(3, 400, 560, 250)), AdviceReason.HIGHLIGHTS, AdviceLever.COMPENSATION, Prop.EXPOSURE_BIAS_COMPENSATION, -666)
        check(ExposureAdvisor.advise(dark, props(4, 400, 560, 250, ev = 333)), AdviceReason.SHADOWS, AdviceLever.COMPENSATION, Prop.EXPOSURE_BIAS_COMPENSATION, 999)
        // M + ISO auto : la correction pilote l'ISO auto
        check(ExposureAdvisor.advise(bright, props(1, 800, 560, 250, autoIso = true)), AdviceReason.HIGHLIGHTS, AdviceLever.COMPENSATION, Prop.EXPOSURE_BIAS_COMPENSATION, -666)
    }

    @Test
    fun `mode M trop clair - ISO de base, puis vitesse, puis diaphragme`() {
        check(ExposureAdvisor.advise(bright, props(1, 800, 560, 250)), AdviceReason.HIGHLIGHTS, AdviceLever.ISO, Prop.EXPOSURE_INDEX, 400)
        check(ExposureAdvisor.advise(bright, props(1, 100, 560, 250)), AdviceReason.HIGHLIGHTS, AdviceLever.SHUTTER, NikonProp.SHUTTER_SPEED, s(500))
        check(ExposureAdvisor.advise(bright, props(1, 100, 560, 4000)), AdviceReason.HIGHLIGHTS, AdviceLever.APERTURE, Prop.F_NUMBER, 800)
        assertNull(ExposureAdvisor.advise(bright, props(1, 100, 1100, 4000)))   // f/11 : pas de diffraction conseillée
    }

    @Test
    fun `mode M trop sombre - vitesse sure, puis ISO, puis ouverture`() {
        check(ExposureAdvisor.advise(dark, props(1, 400, 560, 250)), AdviceReason.SHADOWS, AdviceLever.SHUTTER, NikonProp.SHUTTER_SPEED, s(125))
        // 1/60 s : plus lent serait flou à main levée → ISO
        check(ExposureAdvisor.advise(dark, props(1, 400, 560, 60)), AdviceReason.SHADOWS, AdviceLever.ISO, Prop.EXPOSURE_INDEX, 800)
        // ISO 3200 atteint : ouvrir
        check(ExposureAdvisor.advise(dark, props(1, 3200, 560, 60)), AdviceReason.SHADOWS, AdviceLever.APERTURE, Prop.F_NUMBER, 400)
        // Pleine ouverture : ISO au-delà de 3200
        check(ExposureAdvisor.advise(dark, props(1, 3200, 180, 60)), AdviceReason.SHADOWS, AdviceLever.ISO, Prop.EXPOSURE_INDEX, 6400)
    }

    @Test
    fun `sans ecretage - bouge et bruit en A`() {
        check(ExposureAdvisor.advise(fine, props(3, 400, 560, 15)), AdviceReason.SHAKE, AdviceLever.ISO, Prop.EXPOSURE_INDEX, 800)
        check(ExposureAdvisor.advise(fine, props(3, 3200, 560, 2000)), AdviceReason.NOISE, AdviceLever.ISO, Prop.EXPOSURE_INDEX, 1600)
        assertNull(ExposureAdvisor.advise(fine, props(3, 400, 560, 250)))
        assertNull(ExposureAdvisor.advise(fine, props(3, 400, 560, 15, autoIso = true)))   // l'ISO auto s'en charge
        assertNull(ExposureAdvisor.advise(null, props(1, 800, 560, 250)))
    }

    @Test
    fun `levier en lecture seule - le suivant`() {
        val p = props(1, 800, 560, 250).toMutableMap()
        p[Prop.EXPOSURE_INDEX] = d(Prop.EXPOSURE_INDEX, 800, isos, writable = false)
        check(ExposureAdvisor.advise(bright, p), AdviceReason.HIGHLIGHTS, AdviceLever.SHUTTER, NikonProp.SHUTTER_SPEED, s(500))
    }
}
