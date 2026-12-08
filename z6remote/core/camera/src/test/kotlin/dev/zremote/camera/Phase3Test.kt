package dev.zremote.camera

import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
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
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase3Test {
    private fun n(v: Long) = PtpValue.Num(v)

    private suspend fun connect(scope: CoroutineScope, sim: PtpIpSimulator): CameraController {
        val ctl = CameraController(scope, {
            PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, readTimeoutMs = 5_000)).also { c -> try { c.connect() } catch (t: Throwable) { c.close(); throw t } }
        }, ReconnectPolicy(5, 20, 100), heartbeatMs = 200)
        ctl.connect()
        withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
        return ctl
    }

    private fun run(sim: PtpIpSimulator = PtpIpSimulator(), block: suspend CoroutineScope.(CameraController, PtpIpSimulator) -> Unit) = sim.use {
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val ctl = connect(scope, sim)
            try { withTimeout(30_000) { block(ctl, sim) } } finally { ctl.disconnect(); scope.cancel() }
        }
    }

    @Test
    fun `video - la visee est activee au besoin, fichier MOV cree`() = run { ctl, sim ->
        assertNull(ctl.recording.value)
        ctl.startRecording()
        assertTrue(sim.camera.recording && sim.camera.liveView)
        assertNotNull(ctl.recording.value)
        ctl.stopRecording()
        assertNull(ctl.recording.value)
        val mov = ctl.objectHandles().map { ctl.objectInfo(it) }.filter { it.format == ObjectFormat.MOV }
        assertEquals(1, mov.size)
    }

    @Test
    fun `empilement de mises au point, retour au depart`() = run { ctl, sim ->
        val r = ctl.focusStack(FocusStackPlan(frames = 5, step = 500, settleMs = 0))
        assertEquals(listOf(5000, 5500, 6000, 6500, 7000), sim.camera.focusAtCapture)
        assertEquals(5, r.frames)
        assertTrue(r.returned && !r.reachedLimit)
        assertEquals(5000, sim.camera.focusPosition)
    }

    @Test
    fun `empilement en AF-C avec visee coupee apres chaque vue (Z6 III)`() = run { ctl, sim ->
        sim.camera.mfDriveNeedsAfs = true; sim.camera.liveViewStopsOnCapture = true; sim.camera.afsFocusPriorityRefuses = true
        sim.camera.silentRelease = true
        ctl.setServo(AfServo.CONTINUOUS)
        val r = ctl.focusStack(FocusStackPlan(frames = 4, step = 500, settleMs = 0))
        assertEquals(listOf(5000, 5500, 6000, 6500), sim.camera.focusAtCapture)
        assertTrue(r.returned && !r.reachedLimit, r.summary())
        assertEquals(5000, sim.camera.focusPosition)
        assertEquals(AfServo.CONTINUOUS, Focus.snapshot(ctl.properties.value).servo) // AF-C rétabli
        assertTrue(ctl.report().contains("AF-S"), ctl.report())
        assertEquals(n(1), sim.camera.current(NikonProp.AFS_PRIORITY)) // priorité AF-S rétablie
    }

    @Test
    fun `empilement en AF-S avec priorite a la mise au point (0xA002)`() = run { ctl, sim ->
        sim.camera.afsFocusPriorityRefuses = true; sim.camera.liveViewStopsOnCapture = true
        val r = ctl.focusStack(FocusStackPlan(frames = 3, step = 500, settleMs = 0))
        assertEquals(listOf(5000, 5500, 6000), sim.camera.focusAtCapture, ctl.report())
        assertTrue(r.returned)
        assertEquals(n(1), sim.camera.current(NikonProp.AFS_PRIORITY))
        assertEquals(AfServo.SINGLE, Focus.snapshot(ctl.properties.value).servo)
    }

    @Test
    fun `empilement interrompu par la butee`() = run { ctl, sim ->
        ctl.focusStack(FocusStackPlan(frames = 2, step = 4000, settleMs = 0, returnToStart = false)) // 5000 → 9000
        val r = ctl.focusStack(FocusStackPlan(frames = 6, step = 600, settleMs = 0))
        assertTrue(r.reachedLimit, r.summary())
        assertEquals(3, r.frames) // 9000, 9600, 10000 puis butée
        assertTrue(sim.camera.focusPosition < 10_000) // retour effectué
        assertFailsWith<IllegalArgumentException> { ctl.focusStack(FocusStackPlan(1, 10)) }
    }

    @Test
    fun `sauvegarde et restauration de la configuration`() = run { ctl, sim ->
        ctl.setProperty(Prop.F_NUMBER, n(800)); ctl.setProperty(Prop.WHITE_BALANCE, n(0x8010))
        val backup = ConfigBackup.decode(ctl.backupConfig().encode())
        assertEquals("Z6III-SIM", backup.model)
        assertTrue(backup.properties.any { it.code == NikonProp.SHUTTER_SPEED }) // propriétés Nikon incluses
        assertTrue(backup.properties.none { it.code == Prop.BATTERY_LEVEL })    // lecture seule exclue
        ctl.applyScene(Scenes.SPORT); ctl.setProperty(Prop.WHITE_BALANCE, n(4))
        // Aperçu : la balance des blancs changée apparaît (actuel → sauvegardé), le mode en tête s'il diffère
        val diff = ctl.restoreDiff(backup)
        assertTrue(diff.any { it.code == Prop.WHITE_BALANCE && it.saved == PropFormat.format(Prop.WHITE_BALANCE, n(0x8010)) }, diff.toString())
        assertTrue(diff.none { it.code == Prop.BATTERY_LEVEL })
        diff.indexOfFirst { it.code == Prop.EXPOSURE_PROGRAM_MODE }.let { assertTrue(it <= 0, diff.toString()) }
        val report = ctl.restoreConfig(backup)
        assertTrue(ctl.restoreDiff(backup).none { it.code == Prop.WHITE_BALANCE })
        assertTrue(report.fullyApplied, report.summary())
        assertEquals(n(800), sim.camera.current(Prop.F_NUMBER))
        assertEquals(n(0x8010), sim.camera.current(Prop.WHITE_BALANCE))
        assertEquals(n(800), ctl.properties.value[Prop.F_NUMBER]?.current) // miroir rechargé
        assertFailsWith<IllegalArgumentException> { ConfigBackup.decode("{}") }
    }

    @Test
    fun `plusieurs boitiers declenches ensemble`() {
        val sims = List(3) { PtpIpSimulator(FakeCamera(model = "SIM-$it")) }
        try {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val ctls = sims.map { connect(scope, it) }
                val group = CameraGroup(ctls.mapIndexed { i, c -> "Boîtier ${i + 1}" to c })
                val r = group.captureAll()
                assertTrue(r.ok, r.summary())
                assertTrue(r.skewMs < 200, r.summary()) // écart mesuré à l'accusé de chaque boîtier
                assertEquals(listOf(1, 1, 1), sims.map { it.camera.captures })
                // Réglages du principal copiés sur les autres avant de déclencher (bloc 11.4)
                ctls[0].setProperty(Prop.F_NUMBER, n(800)); ctls[0].setProperty(Prop.WHITE_BALANCE, n(0x8010))
                val missing = group.copyFromMain()
                assertTrue(missing.isEmpty(), missing.toString())
                assertEquals(List(3) { n(800) }, sims.map { it.camera.current(Prop.F_NUMBER) })
                assertEquals(List(3) { n(0x8010) }, sims.map { it.camera.current(Prop.WHITE_BALANCE) })
                assertTrue(group.setAll(Prop.EXPOSURE_INDEX, n(800)).values.all { it == null })
                assertEquals(List(3) { n(800) }, sims.map { it.camera.current(Prop.EXPOSURE_INDEX) })
                sims[1].close() // un boîtier perdu : les autres déclenchent quand même
                delay(300)
                val partial = group.captureAll()
                assertEquals(2, partial.shots.count { it.error == null }, partial.summary())
                ctls.forEach { it.disconnect() }
                scope.cancel()
            }
        } finally {
            sims.forEach { it.close() }
        }
    }
}
