package dev.zremote.sony

import dev.zremote.camera.CameraController
import dev.zremote.camera.ControllerState
import dev.zremote.ptp.NikonOp
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.Resp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Commandes du RX10 IV au-delà de l'exposition : mise au point, vidéo, retardateur, balance « K », AF au toucher. */
class SonyControlsTest {
    private val sim = Rx10Simulator(warmup = 1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @AfterTest fun stop() { scope.cancel(); sim.stop() }

    private fun bridge() = SonyPtpBridge(SonyCamera(SonyHttp(sim.base)), fetch = { ByteArray(0) }, model = "DSC-RX10M4", pollMs = 100)
    private fun num(v: PtpValue?) = (v as PtpValue.Num).value

    private suspend fun connected(): CameraController {
        val ctl = CameraController(scope, { bridge().also { it.connect() } })
        ctl.connect()
        withTimeout(10_000) { ctl.state.first { it is ControllerState.Connected } }
        return ctl
    }

    @Test fun `mise au point - demi-appui, verdict de l'appareil, relache a la prise de vue`() = runBlocking {
        val ctl = connected()
        assertTrue(ctl.autofocus())
        assertTrue(sim.calls.any { it.startsWith("actHalfPressShutter") })
        sim.focusFails = true
        assertFalse(ctl.autofocus())                     // « Failed » : point non trouvé
        ctl.capture(autofocus = false)
        assertTrue(sim.calls.last { it.startsWith("actTakePicture") || it.startsWith("cancelHalfPressShutter") }.startsWith("cancelHalfPressShutter"))
        ctl.disconnect()
    }

    @Test fun `video - enregistrement lance et arrete sur l'appareil`() = runBlocking {
        val ctl = connected()
        ctl.startRecording(); assertTrue(sim.movie); assertNotNull(ctl.recording.value)
        ctl.stopRecording(); assertFalse(sim.movie)
        ctl.disconnect()
    }

    @Test fun `retardateur de l'appareil - delai mis, une vue, cadence remise`() = runBlocking {
        val ctl = connected()
        withTimeout(5_000) { ctl.properties.first { Prop.STILL_CAPTURE_MODE in it } }
        val p = ctl.properties.value
        assertTrue(PtpValue.Num(SonyPtpBridge.SELF_TIMER_DRIVE) in (p[Prop.STILL_CAPTURE_MODE]!!.form as PropForm.Enumeration).values)
        assertNotNull(ctl.captureWithCameraTimer(10))
        val timer = sim.calls.filter { it.startsWith("setSelfTimer") || it.startsWith("actTakePicture") }
        assertEquals(listOf("setSelfTimer(10)", "actTakePicture()", "setSelfTimer(0)"), timer)
        assertEquals(0, sim.selfTimer); assertEquals("Single", sim.drive)
        ctl.disconnect()
    }

    @Test fun `balance K - temperature gardee hors K, appliquee en passant en K`() = runBlocking {
        val ctl = connected()
        val k = ctl.properties.value[NikonProp.WB_COLOR_TEMPERATURE]!!
        val r = k.form as PropForm.Range
        assertEquals(listOf(2500L, 9900L, 100L), listOf(num(r.min), num(r.max), num(r.step)))
        ctl.setProperty(NikonProp.WB_COLOR_TEMPERATURE, PtpValue.Num(6480))   // arrondi au pas de 100 K
        assertEquals("Auto WB", sim.wb)
        ctl.setProperty(Prop.WHITE_BALANCE, PtpValue.Num(0x8012))
        assertEquals("Color Temperature", sim.wb); assertEquals(6500, sim.wbK)
        ctl.setProperty(NikonProp.WB_COLOR_TEMPERATURE, PtpValue.Num(4000)); assertEquals(4000, sim.wbK)
        ctl.disconnect()
    }

    @Test fun `AF au toucher - point de la visee en pour-cent, annonce seulement si l'appareil l'a`() = runBlocking {
        val absent = bridge().also { it.connect() }
        assertFalse(NikonOp.CHANGE_AF_AREA in absent.deviceInfo().operationsSupported)
        absent.close()
        sim.touch = true
        val b = bridge().also { it.connect() }
        assertTrue(NikonOp.CHANGE_AF_AREA in b.deviceInfo().operationsSupported)
        assertEquals(Resp.OK, b.transaction(NikonOp.CHANGE_AF_AREA, listOf(160, 360), null).code)   // repère 640 × 480 sans visée
        assertEquals(25.0 to 75.0, sim.touched)
        assertEquals(listOf(0L, 2L, 5L, 10L), (b.props()[SonyPtpBridge.SELF_TIMER_DELAY]!!.form as PropForm.Enumeration).values.map { num(it) })
        b.close()
    }
}
