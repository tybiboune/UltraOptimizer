package dev.zremote.sony

import dev.zremote.camera.CameraController
import dev.zremote.camera.ControllerState
import dev.zremote.camera.PropFormat
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Modes simulés sur un RX10 IV laissé en M : la visée (simulée selon la lumière et les réglages) sert de cellule. */
class SonyModesTest {
    private val lv = listOf(byteArrayOf(-1, -40, 1, -1, -39))
    private val sim = Rx10Simulator(warmup = 1, frames = lv, manual = true, liveRepeat = 100_000, frameGapMs = 15)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val notes = mutableListOf<String>()
    private val modes = mutableListOf<Long>()
    private var bridge: SonyPtpBridge? = null
    @AfterTest fun stop() { scope.cancel(); sim.stop() }

    private suspend fun connected(mode: Long = SonyExposure.P): CameraController {
        val ctl = CameraController(scope, {
            SonyPtpBridge(SonyCamera(SonyHttp(sim.base)), fetch = { ByteArray(0) }, model = "DSC-RX10M4", pollMs = 100,
                meter = { FloatArray(64) { sim.luminance() } }, initialMode = mode, onMode = { modes += it }, note = { synchronized(notes) { notes += it } })
                .also { bridge = it; it.connect() }
        })
        ctl.connect()
        try { withTimeout(10_000) { ctl.state.first { it is ControllerState.Connected } } } catch (e: Throwable) { throw AssertionError("état ${ctl.state.value}", e) }
        return ctl
    }

    private suspend fun until(what: String, ms: Long = 15_000, ok: () -> Boolean) {
        try { withTimeout(ms) { while (!ok()) delay(50) } } catch (e: Throwable) { throw AssertionError("$what : f/${sim.fNumber} ${sim.shutter} ISO ${sim.iso}, écart ${sim.settingsEv() - sim.sceneEv}", e) }
    }

    /** Exposition juste (à la correction près), visée stable. */
    private suspend fun exposed(bias: Double = 0.0) {
        var since = 0L
        until("exposition") {
            val ok = abs(sim.sceneEv - bias - sim.settingsEv()) < 0.4
            if (!ok) since = 0L else if (since == 0L) since = System.currentTimeMillis()
            ok && System.currentTimeMillis() - since > 1_200
        }
    }

    private fun num(v: PtpValue?) = (v as PtpValue.Num).value

    @Test fun `appareil en M - modes proposes, programme qui suit la lumiere`() = runBlocking {
        sim.sceneEv = 14.0
        val ctl = connected()
        val mode = ctl.properties.value[Prop.EXPOSURE_PROGRAM_MODE]!!
        assertTrue(mode.writable); assertEquals(SonyExposure.P, num(mode.current))
        assertEquals(SonyExposure.MODES, (mode.form as PropForm.Enumeration).values.map { num(it) })
        assertEquals(listOf("M", "P", "A", "S", "AUTO", "Portrait", "Paysage", "Macro", "Sport", "Nuit"),
            SonyExposure.MODES.map { PropFormat.format(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(it)) })
        exposed()
        assertEquals("100", sim.iso)   // ISO auto du boîtier remplacé par une valeur chiffrée
        assertTrue(notes.any { it.startsWith("Modes simulés : disponibles") }, notes.toString())
        // En P : ouverture et vitesse calculées (lecture seule), correction et ISO auto tenus par le pont
        val p = ctl.properties.value
        assertFalse(p[Prop.F_NUMBER]!!.writable); assertFalse(p[NikonProp.SHUTTER_SPEED]!!.writable)
        assertEquals(1L, num(p[NikonProp.ISO_AUTO]!!.current)); assertFalse(p[Prop.EXPOSURE_INDEX]!!.writable)
        // La nuit tombe : grande ouverture, puis l'ISO monte
        sim.sceneEv = 6.0
        exposed()
        assertEquals("2.4", sim.fNumber); assertTrue(sim.iso.toInt() > 100)
        // Correction +1 : une IL plus clair, sans toucher la correction de l'appareil
        ctl.setProperty(Prop.EXPOSURE_BIAS_COMPENSATION, PtpValue.Num(1000))
        exposed(bias = 1.0)
        assertEquals(0, sim.ev)
        ctl.disconnect()
    }

    @Test fun `A et S - la valeur choisie reste, le reste suit, M fige tout`() = runBlocking {
        sim.sceneEv = 12.0
        val ctl = connected(SonyExposure.A)
        assertTrue(ctl.properties.value[Prop.F_NUMBER]!!.writable); assertFalse(ctl.properties.value[NikonProp.SHUTTER_SPEED]!!.writable)
        ctl.setProperty(Prop.F_NUMBER, PtpValue.Num(800))
        exposed()
        assertEquals("8.0", sim.fNumber)
        // S : vitesse au 1/1000, ouverture puis ISO suivent
        ctl.setProperty(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(SonyExposure.S))
        assertTrue(ctl.properties.value[NikonProp.SHUTTER_SPEED]!!.writable); assertFalse(ctl.properties.value[Prop.F_NUMBER]!!.writable)
        ctl.setProperty(NikonProp.SHUTTER_SPEED, PtpValue.Num((1L shl 16) or 1000))
        exposed()
        assertEquals("1/1000", sim.shutter)
        assertEquals(listOf(SonyExposure.S), modes)
        // M : plus rien ne bouge, tout est réglable
        ctl.setProperty(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(SonyExposure.M))
        val before = Triple(sim.fNumber, sim.shutter, sim.iso)
        sim.sceneEv = 8.0
        delay(1_500)
        assertEquals(before, Triple(sim.fNumber, sim.shutter, sim.iso))
        assertTrue(ctl.properties.value[Prop.F_NUMBER]!!.writable && ctl.properties.value[NikonProp.SHUTTER_SPEED]!!.writable)
        // Visée affichée : la mesure devient le posemètre du mode M (4 IL trop sombre)
        bridge!!.transaction(dev.zremote.ptp.NikonOp.START_LIVE_VIEW, emptyList(), null)
        until("posemètre") { (dev.zremote.camera.CameraSettings.meterEv(ctl.properties.value) ?: 0.0) < -3.5 }
        assertEquals(before, Triple(sim.fNumber, sim.shutter, sim.iso))
        ctl.disconnect()
    }

    @Test fun `sport - AF-C, rafale et vitesse rapide, retour au vue par vue ensuite`() = runBlocking {
        sim.sceneEv = 13.0
        val ctl = connected()
        ctl.setProperty(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(SonyExposure.SPORT))
        exposed()
        assertEquals("AF-C", sim.focus); assertEquals("Continuous", sim.drive)
        assertTrue(SonyExposure.seconds(sim.shutter)!! <= 1 / 1000.0, sim.shutter)
        ctl.setProperty(Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(SonyExposure.LANDSCAPE))
        until("paysage à f/8") { sim.fNumber == "8.0" }
        exposed()
        assertEquals("AF-S", sim.focus); assertEquals("Single", sim.drive); assertEquals("8.0", sim.fNumber)
        ctl.disconnect()
    }

    @Test fun `visee sans effet des reglages - simulation suspendue et expliquee`() = runBlocking {
        sim.viewFollows = false
        val ctl = connected()
        until("suspension") { bridge?.blind == true }
        assertTrue(notes.any { it.contains("Effet des réglages") }, notes.toString())
        val before = Triple(sim.fNumber, sim.shutter, sim.iso)
        delay(1_000)
        assertEquals(before, Triple(sim.fNumber, sim.shutter, sim.iso))
        ctl.disconnect()
    }

    @Test fun `reglages retires un instant par l'appareil - simulation maintenue`() = runBlocking {
        val ctl = connected()
        exposed()
        sim.busy = true
        delay(600)
        assertTrue(ctl.properties.value[Prop.EXPOSURE_PROGRAM_MODE]!!.writable)
        sim.busy = false
        delay(300)
        assertTrue(ctl.properties.value[Prop.EXPOSURE_PROGRAM_MODE]!!.writable)
        assertFalse(notes.any { it.contains("indisponibles") }, notes.toString())
        ctl.disconnect()
    }

    @Test fun `appareil hors M - mode de l'appareil, rien de simule`() = runBlocking {
        sim.manual = false
        val ctl = connected()
        val mode = ctl.properties.value[Prop.EXPOSURE_PROGRAM_MODE]!!
        assertEquals(3L, num(mode.current)); assertFalse(mode.writable)
        assertTrue(notes.any { it.contains("indisponibles") && it.contains("Aperture") }, notes.toString())
        ctl.disconnect()
    }
}
