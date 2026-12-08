package dev.zremote.camera

import dev.zremote.ptp.Prop
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.sim.FakeCamera
import dev.zremote.sim.PtpIpSimulator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Priorité des commandes automatique (0x90C2, bloc 12.1) : le boîtier garde ses molettes ; le téléphone la prend pour
 * imposer un réglage et la rend après un délai, ou à la fin d'une série.
 */
class ControlModeTest {
    private fun controller(scope: CoroutineScope, sim: PtpIpSimulator) = CameraController(scope, {
        PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, readTimeoutMs = 5_000)).also { c -> try { c.connect() } catch (t: Throwable) { c.close(); throw t } }
    }, ReconnectPolicy(5, 20, 100), heartbeatMs = 200)

    private suspend fun CameraController.awaitControl(v: Boolean) = withTimeout(5_000) { control.first { it == v } }

    @Test
    fun `priorite prise pour un reglage puis rendue au boitier`() {
        val cam = FakeCamera(bodyPriority = true)
        PtpIpSimulator(cam).use { sim ->
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val ctl = controller(scope, sim).apply { controlLingerMs = 150 }
                try {
                    ctl.connect()
                    withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
                    // Lecture des réglages avec la priorité, puis rendue : molettes libres, réglages montrés modifiables
                    assertEquals(listOf(1, 0), cam.cameraModes)
                    assertEquals(false, ctl.control.value)
                    assertTrue(ctl.properties.value.getValue(Prop.F_NUMBER).writable)
                    // Un réglage imposé : priorité prise, écriture acceptée, puis rendue après le délai
                    ctl.setProperty(Prop.F_NUMBER, dev.zremote.ptp.PtpValue.Num(560))
                    assertEquals(dev.zremote.ptp.PtpValue.Num(560), cam.current(Prop.F_NUMBER))
                    assertEquals(listOf(1, 0, 1), cam.cameraModes)
                    ctl.awaitControl(false)
                    assertEquals(listOf(1, 0, 1, 0), cam.cameraModes)
                    assertTrue(ctl.properties.value.getValue(Prop.F_NUMBER).writable)
                    // Pendant une série, la priorité reste au téléphone ; rendue à la fin
                    ctl.beginSeries()
                    ctl.setProperty(Prop.F_NUMBER, dev.zremote.ptp.PtpValue.Num(800))
                    delay(400)
                    assertEquals(true, ctl.control.value)
                    ctl.endSeries()
                    ctl.awaitControl(false)
                    assertEquals(dev.zremote.ptp.PtpValue.Num(800), cam.current(Prop.F_NUMBER))
                    ctl.disconnect()
                    assertEquals(null, ctl.control.value)
                } finally { ctl.disconnect(); scope.cancel() }
            }
        }
    }

    @Test
    fun `priorite gardee par le telephone hors automatique`() {
        val cam = FakeCamera(bodyPriority = true)
        PtpIpSimulator(cam).use { sim ->
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val ctl = controller(scope, sim).apply { autoControl = false }
                try {
                    ctl.connect()
                    withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
                    assertEquals(listOf(1), cam.cameraModes)
                    assertEquals(true, ctl.control.value)
                    ctl.disconnect()
                    assertEquals(listOf(1, 0), cam.cameraModes)
                } finally { ctl.disconnect(); scope.cancel() }
            }
        }
    }

    @Test
    fun `reglages Nikon sans GetVendorPropCodes - Z6 III`() {
        val cam = FakeCamera(vendorCodesOp = true)
        PtpIpSimulator(cam).use { sim ->
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val ctl = CameraController(scope, {
                    PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, readTimeoutMs = 5_000)).also { c -> try { c.connect() } catch (t: Throwable) { c.close(); throw t } }
                }, ReconnectPolicy(5, 20, 100), heartbeatMs = 200)
                try {
                    ctl.connect()
                    withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
                    val p = ctl.properties.value
                    // Vitesse, asservissement et zone AF : codes Nikon absents de DeviceInfo, lus quand même
                    for (c in listOf(dev.zremote.ptp.NikonProp.SHUTTER_SPEED, dev.zremote.ptp.NikonProp.STILL_FOCUS_MODE, dev.zremote.ptp.NikonProp.AF_AREA_MODE))
                        assertTrue(c in p, "%X absent".format(c))
                    val r = ctl.report()
                    assertTrue("D100" in r.substringAfter("Codes annoncés"), r)
                    assertTrue("Réglages lus : " in r, r)
                    assertTrue("GetVendorCodes : (0) 16 o 03000000" in r, r)
                    assertTrue("Réglages refusés : " in r, r)
                } finally {
                    ctl.disconnect(); scope.cancel()
                }
            }
        }
    }
}
