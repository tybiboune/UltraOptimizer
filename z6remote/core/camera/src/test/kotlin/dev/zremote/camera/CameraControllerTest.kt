package dev.zremote.camera

import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.sim.FakeCamera
import dev.zremote.sim.PtpIpSimulator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CameraControllerTest {
    private val fast = ReconnectPolicy(maxAttempts = 3, initialDelayMs = 20, maxDelayMs = 100)

    private fun run(
        sim: PtpIpSimulator = PtpIpSimulator(),
        policy: ReconnectPolicy = fast,
        block: suspend CoroutineScope.(CameraController, PtpIpSimulator) -> Unit,
    ) = sim.use {
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val ctl = CameraController(scope, {
                PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, readTimeoutMs = 3_000)).also { c ->
                    try { c.connect() } catch (t: Throwable) { c.close(); throw t }
                }
            }, policy, heartbeatMs = 100, eventPollMs = 50)
            try {
                withTimeout(20_000) { block(ctl, sim) }
            } finally {
                ctl.disconnect()
                scope.cancel()
            }
        }
    }

    private suspend fun CameraController.awaitConnected() =
        withTimeout(5_000) { state.filterIsInstance<ControllerState.Connected>().first() }

    private suspend fun CameraController.awaitProp(code: Int, v: Long) =
        withTimeout(5_000) { properties.first { it[code]?.current == PtpValue.Num(v) } }

    @Test
    fun `connexion et chargement des proprietes (dont Nikon)`() = run { ctl, _ ->
        ctl.connect()
        assertEquals("Z6III-SIM", ctl.awaitConnected().info.model)
        val props = ctl.properties.value
        assertTrue(Prop.F_NUMBER in props && NikonProp.SHUTTER_SPEED in props && Prop.BATTERY_LEVEL in props)
        assertEquals(NikonProp.SHUTTER_SPEED, ctl.shutterCode) // propriété Nikon préférée
    }

    @Test
    fun `reglage pas a pas, butee et miroir mis a jour`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        assertEquals(PtpValue.Num(560), ctl.step(Prop.F_NUMBER, +1))
        assertEquals(PtpValue.Num(560), ctl.properties.value[Prop.F_NUMBER]?.current)
        assertEquals(PtpValue.Num(560), sim.camera.current(Prop.F_NUMBER))
        assertEquals(PtpValue.Num(2200), ctl.step(Prop.F_NUMBER, +99))
        assertNull(ctl.step(Prop.F_NUMBER, +1))
        assertNull(ctl.step(Prop.BATTERY_LEVEL, +1)) // lecture seule
    }

    @Test
    fun `loupe - zoom de visee par crans, cran inconnu refuse`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        assertTrue(Loupe.CHECK in ctl.loupeLevels())
        assertTrue(ctl.setLoupe(Loupe.CHECK))
        assertEquals(PtpValue.Num(Loupe.CHECK), sim.camera.current(NikonProp.LV_ZOOM_RATIO))
        assertFalse(ctl.setLoupe(9L))
        assertTrue(ctl.setLoupe(0L))
        assertEquals(PtpValue.Num(0), sim.camera.current(NikonProp.LV_ZOOM_RATIO))
    }

    @Test
    fun `changement fait sur le boitier - canal d'evenements`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        sim.changeFromCamera(Prop.EXPOSURE_INDEX, PtpValue.Num(1600))
        ctl.awaitProp(Prop.EXPOSURE_INDEX, 1600)
    }

    @Test
    fun `changement fait sur le boitier - interrogation GetEvent`() =
        run(sim = PtpIpSimulator(FakeCamera(eventsViaGetEvent = true))) { ctl, sim ->
            ctl.connect(); ctl.awaitConnected()
            sim.changeFromCamera(Prop.EXPOSURE_INDEX, PtpValue.Num(6400))
            ctl.awaitProp(Prop.EXPOSURE_INDEX, 6400)
        }

    @Test
    fun `reconnexion automatique apres perte Wi-Fi`() = run { ctl, sim ->
        ctl.connect()
        val first = ctl.awaitConnected()
        sim.dropConnections()
        withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Reconnecting>().first() }
        val second = ctl.awaitConnected()
        assertTrue(second.session > first.session)
        assertEquals(PtpValue.Num(560), ctl.step(Prop.F_NUMBER, +1)) // commandes de nouveau possibles
    }

    @Test
    fun `boitier en veille - attente sans limite puis reprise au reveil`() =
        run(policy = ReconnectPolicy(2, 10, 20, standbyDelayMs = 30)) { ctl, sim ->
            ctl.connect()
            val first = ctl.awaitConnected()
            sim.sleep()
            withTimeout(5_000) { ctl.state.first { it is ControllerState.Reconnecting && it.standby } }
            kotlinx.coroutines.delay(400) // une dizaine d'essais en veille : pas d'abandon
            assertIs<ControllerState.Reconnecting>(ctl.state.value)
            sim.wake()
            val second = ctl.awaitConnected()
            assertTrue(second.session > first.session)
            assertEquals(PtpValue.Num(560), ctl.step(Prop.F_NUMBER, +1))
        }

    @Test
    fun `abandon apres le nombre maximal de tentatives`() = run(policy = ReconnectPolicy(2, 10, 20)) { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        sim.close()
        withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Failed>().first() }
    }

    @Test
    fun `echec de la premiere connexion sans nouvelle tentative`() {
        val port = java.net.ServerSocket(0).use { it.localPort }
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val ctl = CameraController(scope, { PtpIpClient(PtpIpConfig("127.0.0.1", port, connectTimeoutMs = 500)).also { it.connect() } }, fast)
            ctl.connect()
            withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Failed>().first() }
            scope.cancel()
        }
    }

    @Test
    fun `visee - images, dimensions, arret a l'annulation`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        // Cadence mesurée après 5 images de chauffe (JIT, démarrage de la visée)
        var t0 = 0L
        val frames = ctl.liveView().take(35).toList()
        ctl.liveView().take(35).collectIndexed { i, _ -> if (i == 4) t0 = System.nanoTime() }
        val fps = 30 / ((System.nanoTime() - t0) / 1e9)
        assertEquals(640 to 426, frames.last().size)
        assertEquals(640 to 426, ctl.lastFrameSize)
        assertTrue(fps >= 15, "cadence $fps images/s")
        withTimeout(2_000) { while (sim.camera.liveView) kotlinx.coroutines.delay(20) }
    }

    @Test
    fun `visee - reprise apres reconnexion`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        var count = 0
        var dropped = false
        ctl.liveView().first {
            count++
            if (count == 5 && !dropped) { dropped = true; sim.dropConnections() }
            count >= 15
        }
        assertTrue(dropped)
    }

    @Test
    fun `mise au point par toucher`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        ctl.liveView().first() // fixe le repère de coordonnées
        assertTrue(ctl.focusAt(0.5f, 0.25f))
        assertEquals(3024 to 1008, sim.camera.lastAfArea) // repère de l'image entière, pas celui du JPEG de visée
        sim.camera.focusSucceeds = false
        assertFalse(ctl.focusAt(1f, 1f))
        assertEquals(6047 to 4031, sim.camera.lastAfArea) // bornée à l'image
    }

    @Test
    fun `toucher - collimateur refuse, autofocus quand meme, rapport`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        ctl.liveView().first()
        sim.camera.afAreaRefused = true
        assertTrue(ctl.focusAt(0.5f, 0.5f))
        val r = ctl.report()
        assertTrue("0xA002" in r, r)
        assertTrue("(3024, 2016)" in r, r)
        assertTrue("90C2" in r, r)
        assertTrue("Priorité : automatique, actuelle " in r, r)
        assertTrue("En-tête (384 o) : 0000018000" in r, r)
    }

    @Test
    fun `recherche de reglage - le changement fait sur le boitier ressort de la comparaison`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        val before = ctl.snapshotProps()
        val noisy = SettingFinder.noisy(before, ctl.snapshotProps(before.keys))
        ctl.setProperty(Prop.F_NUMBER, PtpValue.Num(560))               // « changement à la main sur le boîtier »
        val after = ctl.snapshotProps()
        val changes = SettingFinder.diff(before, after, noisy)
        assertTrue(changes.any { it.code == Prop.F_NUMBER && it.kind == ChangeKind.CHANGED }, changes.toString())
        assertEquals(PtpValue.Num(560), sim.camera.current(Prop.F_NUMBER))
    }

    @Test
    fun `declenchement, latence et notifications`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        val done = async { ctl.notices.filterIsInstance<CameraNotice.CaptureDone>().first() }
        val added = async { ctl.notices.filterIsInstance<CameraNotice.ObjectAdded>().first() }
        yield()
        val timing = ctl.capture()
        assertTrue(timing.commandMs < 300, "commande en ${timing.commandMs} ms")
        assertTrue(timing.totalMs >= timing.commandMs)
        assertEquals(timing, done.await().timing)
        assertNotNull(added.await())
        assertEquals(1, sim.camera.captures)
    }

    @Test
    fun `scenes du mode Simple`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        val portrait = ctl.applyScene(Scenes.PORTRAIT)
        assertTrue(portrait.fullyApplied, portrait.summary())
        assertEquals(PtpValue.Num(3), sim.camera.current(Prop.EXPOSURE_PROGRAM_MODE))
        assertEquals(PtpValue.Num(180), sim.camera.current(Prop.F_NUMBER))
        val sport = ctl.applyScene(Scenes.SPORT)
        assertTrue(sport.fullyApplied, sport.summary())
        assertEquals(PtpValue.Num((1L shl 16) or 1000), sim.camera.current(NikonProp.SHUTTER_SPEED))
        // Bloc 10.2–10.3 : ISO auto et vitesse mini, rafale, stabilisation Sport
        assertEquals(PtpValue.Num(1), sim.camera.current(NikonProp.ISO_AUTO))
        assertEquals(PtpValue.Num(6), sim.camera.current(NikonProp.ISO_AUTO_SHUTTER_TIME))   // 1/1000
        assertEquals(PtpValue.Num(2), sim.camera.current(Prop.STILL_CAPTURE_MODE))           // continu H
        assertEquals(PtpValue.Num(2), sim.camera.current(NikonProp.VIBRATION_REDUCTION))
        ctl.applyScene(Scenes.LANDSCAPE)
        assertEquals(PtpValue.Num(800), sim.camera.current(Prop.F_NUMBER))
        assertEquals(PtpValue.Num(100), sim.camera.current(Prop.EXPOSURE_INDEX))
        assertEquals(PtpValue.Num(0), sim.camera.current(NikonProp.ISO_AUTO))                // ISO de base
        assertEquals(PtpValue.Num(6), sim.camera.current(NikonProp.ACTIVE_PIC_CTRL))         // Picture Control Paysage
        assertEquals(PtpValue.Num(1), sim.camera.current(Prop.STILL_CAPTURE_MODE))
        assertEquals(PtpValue.Num(1), sim.camera.current(NikonProp.VIBRATION_REDUCTION))
        ctl.applyScene(Scenes.PORTRAIT)
        assertEquals(PtpValue.Num(5), sim.camera.current(NikonProp.ACTIVE_PIC_CTRL))
        assertEquals(PtpValue.Num(2), sim.camera.current(Prop.EXPOSURE_METERING_MODE))       // pondérée centrale
    }

    @Test
    fun `scene avec mode fixe par la molette`() =
        run(sim = PtpIpSimulator(FakeCamera(programModeWritable = false))) { ctl, sim ->
            ctl.connect(); ctl.awaitConnected()
            // Sélecteur sur P : Basse lumière s'y adapte (bloc 10.1), ISO auto jusqu'à 12800, vitesse mini 1/60
            val r = ctl.applyScene(Scenes.LOW_LIGHT)
            assertEquals(Scenes.MODE_P, r.adaptedMode)
            assertTrue(r.fullyApplied, r.summary())
            assertTrue("adapté au mode P" in r.summary(), r.summary())
            assertEquals(PtpValue.Num(1), sim.camera.current(NikonProp.ISO_AUTO))
            assertEquals(PtpValue.Num(20), sim.camera.current(NikonProp.ISO_AUTO_HI_LIMIT))
            assertEquals(PtpValue.Num(18), sim.camera.current(NikonProp.ISO_AUTO_SHUTTER_TIME))
            // Sport en P : pas de vitesse imposée, mais ISO auto avec 1/1000 au minimum, rafale
            val sport = ctl.applyScene(Scenes.SPORT)
            assertEquals(Scenes.MODE_P, sport.adaptedMode)
            assertTrue(sport.fullyApplied, sport.summary())
            assertEquals(PtpValue.Num(6), sim.camera.current(NikonProp.ISO_AUTO_SHUTTER_TIME))
            assertEquals(PtpValue.Num(2), sim.camera.current(Prop.STILL_CAPTURE_MODE))
        }

    @Test
    fun `scene traduite selon le mode`() {
        // En A, Sport : ouverture max + ISO auto, 1/1000 en vitesse mini ; en M : 1/1000 + ISO auto
        val inA = Scenes.SPORT.forMode!!(Scenes.MODE_A).flatMap { it.codes }
        assertTrue(Prop.F_NUMBER in inA && NikonProp.ISO_AUTO_SHUTTER_TIME in inA && NikonProp.SHUTTER_SPEED !in inA, "$inA")
        val inM = Scenes.SPORT.forMode!!(Scenes.MODE_M).flatMap { it.codes }
        assertTrue(NikonProp.SHUTTER_SPEED in inM && NikonProp.ISO_AUTO in inM, "$inM")
        // Paysage reste à l'ISO de base quel que soit le mode
        assertTrue(Scenes.LANDSCAPE.forMode!!(Scenes.MODE_M).any { Prop.EXPOSURE_INDEX in it.codes })
    }

    @Test
    fun `deconnexion volontaire - session fermee, plus de reconnexion`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        ctl.disconnect()
        assertIs<ControllerState.Idle>(ctl.state.value)
        assertFalse(sim.camera.sessionOpen)
        kotlinx.coroutines.delay(200)
        assertIs<ControllerState.Idle>(ctl.state.value)
    }

    @Test
    fun `serie - reglages notes au journal puis retablis`() = run { ctl, sim ->
        val file = java.io.File.createTempFile("journal", ".txt").also { it.delete() }
        ctl.journal = SettingsJournal(file)
        ctl.connect(); ctl.awaitConnected()
        val f0 = ctl.properties.value.getValue(Prop.F_NUMBER).current
        val iso0 = ctl.properties.value.getValue(Prop.EXPOSURE_INDEX).current
        ctl.setProperty(Prop.EXPOSURE_INDEX, PtpValue.Num(if (iso0 == PtpValue.Num(1600)) 400 else 1600))   // hors série : rien de noté
        assertTrue(ctl.journal!!.isEmpty)
        val iso1 = ctl.properties.value.getValue(Prop.EXPOSURE_INDEX).current
        ctl.beginSeries()
        ctl.step(Prop.F_NUMBER, +1)
        ctl.step(Prop.F_NUMBER, +1)                                   // seule la valeur d'origine compte
        ctl.setProperty(Prop.EXPOSURE_INDEX, PtpValue.Num(if (iso1 == PtpValue.Num(100)) 400 else 100))
        assertEquals(listOf(Prop.F_NUMBER, Prop.EXPOSURE_INDEX), ctl.journal!!.entries().map { it.code })
        assertTrue(file.exists())                                     // écrit au fil de la série
        assertEquals(listOf(PropFormat.label(Prop.EXPOSURE_INDEX), PropFormat.label(Prop.F_NUMBER)), ctl.endSeries())
        assertEquals(f0, sim.camera.current(Prop.F_NUMBER))
        assertEquals(iso1, sim.camera.current(Prop.EXPOSURE_INDEX))
        assertTrue(ctl.journal!!.isEmpty)
        assertFalse(file.exists())
        ctl.step(Prop.F_NUMBER, +1)                                   // série finie : plus rien de noté
        assertTrue(ctl.journal!!.isEmpty)
    }

    @Test
    fun `serie - mise au point verrouillee en MF puis retablie`() = run { ctl, _ ->
        ctl.journal = SettingsJournal(null)
        ctl.connect(); ctl.awaitConnected()
        val before = Focus.snapshot(ctl.properties.value).servo
        ctl.beginSeries()
        assertTrue(ctl.lockFocus())
        assertEquals(AfServo.MANUAL, Focus.snapshot(ctl.properties.value).servo)
        ctl.capture(autofocus = false)
        assertTrue(ctl.lockFocus())                                   // déjà en MF : rien à faire
        ctl.endSeries()
        assertEquals(before, Focus.snapshot(ctl.properties.value).servo)
    }

    @Test
    fun `obturateur electronique - prise de vue silencieuse`() = run { ctl, sim ->
        ctl.connect(); ctl.awaitConnected()
        assertTrue(ctl.setElectronicShutter(true))
        assertEquals(PtpValue.Num(1), sim.camera.current(NikonProp.SILENT_PHOTOGRAPHY))
        assertTrue(ctl.setElectronicShutter(true))                    // déjà réglé
        assertTrue(ctl.setElectronicShutter(false))
        assertEquals(PtpValue.Num(0), sim.camera.current(NikonProp.SILENT_PHOTOGRAPHY))
    }

    @Test
    fun `retardateur du boitier - une vue, cadence et delai retablis`() = run { ctl, sim ->
        ctl.journal = SettingsJournal(null)
        ctl.connect(); ctl.awaitConnected()
        val before = sim.camera.captures
        ctl.beginSeries()
        assertNotNull(ctl.captureWithCameraTimer(10))
        assertEquals(before + 1, sim.camera.captures)
        assertEquals(PtpValue.Num(1), sim.camera.current(Prop.STILL_CAPTURE_MODE))       // cadence d'avant, aussitôt
        assertEquals(PtpValue.Num(2), sim.camera.current(CapabilityProbe.SELF_TIMER))    // 10 s pendant la série
        assertEquals(PtpValue.Num(1), sim.camera.current(CapabilityProbe.SELF_TIMER_SHOTS))
        assertNull(ctl.captureWithCameraTimer(3))                                      // pas de 3 s sur le boîtier
        ctl.endSeries()
        assertEquals(PtpValue.Num(1), sim.camera.current(CapabilityProbe.SELF_TIMER))    // délai et vues d'origine
        assertEquals(PtpValue.Num(3), sim.camera.current(CapabilityProbe.SELF_TIMER_SHOTS))
    }

    @Test
    fun `commande sans connexion refusee`() = run { ctl, _ ->
        kotlin.test.assertFailsWith<NotConnectedException> { ctl.capture() }
    }
}
