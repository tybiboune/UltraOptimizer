package dev.zremote.camera

import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Phase2Test {
    private fun n(v: Long) = PtpValue.Num(v)
    private fun frac(a: Long, b: Long) = n((a shl 16) or b)

    private fun run(sim: PtpIpSimulator = PtpIpSimulator(), block: suspend CoroutineScope.(CameraController, PtpIpSimulator, CoroutineScope) -> Unit) = sim.use {
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val ctl = CameraController(scope, {
                PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, readTimeoutMs = 5_000)).also { c -> try { c.connect() } catch (t: Throwable) { c.close(); throw t } }
            }, ReconnectPolicy(5, 20, 100), heartbeatMs = 100)
            try {
                ctl.connect()
                withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
                withTimeout(30_000) { block(ctl, sim, scope) }
            } finally {
                ctl.disconnect(); scope.cancel()
            }
        }
    }

    @Test
    fun `bracketing par correction d'exposition (mode P), reglage restaure`() = run { ctl, sim, _ ->
        val r = ctl.bracket(BracketPlan(3, 1.0))
        assertEquals(Prop.EXPOSURE_BIAS_COMPENSATION, r.code)
        assertEquals(listOf("±0", "-1.0", "+1.0"), r.frames.map { it.value })
        assertTrue(r.warnings.isEmpty(), r.warnings.toString())
        assertEquals(3, sim.camera.captures)
        assertEquals(n(0), sim.camera.current(Prop.EXPOSURE_BIAS_COMPENSATION))
    }

    @Test
    fun `bracketing en mode S - passe en A le temps de la serie`() = run { ctl, sim, _ ->
        ctl.setProperty(Prop.EXPOSURE_PROGRAM_MODE, n(4))
        val modes = mutableListOf<PtpValue?>()
        val r = ctl.bracket(BracketPlan(3, 1.0)) { _, _ -> modes += ctl.properties.value[Prop.EXPOSURE_PROGRAM_MODE]?.current }
        assertEquals(Prop.EXPOSURE_BIAS_COMPENSATION, r.code)
        assertEquals(List<PtpValue?>(3) { n(3) }, modes)
        assertEquals(n(4), sim.camera.current(Prop.EXPOSURE_PROGRAM_MODE))
        assertFalse(ctl.bracketNeedsDial())
    }

    @Test
    fun `bracketing - selecteur bloque en P, ligne rouge`() = run(PtpIpSimulator(FakeCamera(programModeWritable = false))) { ctl, _, _ ->
        assertTrue(ctl.bracketNeedsDial())
    }

    @Test
    fun `bracketing par la vitesse en mode M, butee signalee`() = run { ctl, sim, _ ->
        ctl.setProperty(Prop.EXPOSURE_PROGRAM_MODE, n(1))
        val r = ctl.bracket(BracketPlan(5, 1.0))
        assertEquals(NikonProp.SHUTTER_SPEED, r.code)
        assertEquals(listOf("1/125", "1/250", "1/60", "1/500", "1/30"), r.frames.map { it.value })
        assertEquals(frac(1, 125), sim.camera.current(NikonProp.SHUTTER_SPEED))
        ctl.setProperty(NikonProp.SHUTTER_SPEED, frac(1, 4000))
        val edge = ctl.bracket(BracketPlan(5, 1.0))
        assertTrue(edge.warnings.any { "-2.0" in it }, edge.summary()) // −2 IL depuis 1/4000 = 1/16000, hors plage
        assertEquals(frac(1, 4000), sim.camera.current(NikonProp.SHUTTER_SPEED))
    }

    @Test
    fun `pose longue de 30 s - vitesse fixe, mode M impose puis retabli`() = run { ctl, sim, _ ->
        val bulbs = mutableListOf<Boolean>()
        val ms = ctl.timedExposure(30) { bulbs += it }
        assertEquals(30_000L, ms)
        assertEquals(listOf(false), bulbs)
        assertEquals(1, sim.camera.captures)
        assertEquals(0, sim.camera.bulbExposures)
        assertEquals(n(2), sim.camera.current(Prop.EXPOSURE_PROGRAM_MODE))
        assertEquals(frac(1, 125), sim.camera.current(NikonProp.SHUTTER_SPEED))
    }

    @Test
    fun `pose B arretee avant la fin - photo gardee`() = run { ctl, sim, scope ->
        val stop = kotlinx.coroutines.CompletableDeferred<Unit>()
        var closed = -1L
        scope.launch { delay(400); stop.complete(Unit) }
        val ms = ctl.timedExposure(60, stop, onClosed = { closed = it })
        assertTrue(ms in 300L..5_000L, "$ms")
        assertEquals(ms, closed)
        assertEquals(1, sim.camera.bulbExposures)
        assertEquals(frac(1, 125), sim.camera.current(NikonProp.SHUTTER_SPEED))
        assertFalse(ctl.manualNeedsDial())
    }

    @Test
    fun `serie de balance des blancs`() = run { ctl, sim, _ ->
        val done = ctl.propertySeries(Prop.WHITE_BALANCE, listOf(n(4), n(6), n(0x8010)))
        assertEquals(listOf("Soleil", "Incandescent", "Nuageux"), done)
        assertEquals(n(2), sim.camera.current(Prop.WHITE_BALANCE))
        assertEquals(3, sim.camera.captures)
    }

    @Test
    fun `pose longue en pose B, vitesse restauree`() = run { ctl, sim, _ ->
        val t0 = System.nanoTime()
        ctl.longExposure(1_200)
        assertTrue((System.nanoTime() - t0) / 1_000_000 >= 1_200)
        assertEquals(1, sim.camera.bulbExposures)
        assertEquals(frac(1, 125), sim.camera.current(NikonProp.SHUTTER_SPEED))
    }

    @Test
    fun `pinceau lumineux - M, ISO, ouverture, vitesse fixe sans AF, tout retabli`() = run { ctl, sim, _ ->
        val seen = ConcurrentHashMap<Int, PtpValue>()
        val ms = ctl.lightPaintExposure(800, iso = 200, fNumber = 8.0) {
            listOf(Prop.EXPOSURE_PROGRAM_MODE, Prop.EXPOSURE_INDEX, Prop.F_NUMBER, NikonProp.SHUTTER_SPEED).forEach { c -> sim.camera.current(c)?.let { seen[c] = it } }
        }
        assertEquals(1_000, ms)                                     // 1 s : la plus courte vitesse qui couvre 0,8 s
        assertEquals(n(1), seen[Prop.EXPOSURE_PROGRAM_MODE]); assertEquals(n(200), seen[Prop.EXPOSURE_INDEX])
        assertEquals(n(800), seen[Prop.F_NUMBER]); assertEquals(frac(1, 1), seen[NikonProp.SHUTTER_SPEED])
        assertEquals(1, sim.camera.captures); assertEquals(0, sim.camera.bulbExposures)
        // Rétabli : mode A, ISO 100, f/4, 1/125
        assertEquals(n(2), sim.camera.current(Prop.EXPOSURE_PROGRAM_MODE)); assertEquals(n(100), sim.camera.current(Prop.EXPOSURE_INDEX))
        assertEquals(n(400), sim.camera.current(Prop.F_NUMBER)); assertEquals(frac(1, 125), sim.camera.current(NikonProp.SHUTTER_SPEED))
        // Au-delà de 30 s : pose B
        ctl.setProperty(Prop.EXPOSURE_PROGRAM_MODE, n(1))
        assertEquals(frac(30, 1), ctl.lightPaintShutter(25_000)?.first)
        assertEquals(null, ctl.lightPaintShutter(45_000))
    }

    @Test
    fun `pinceau lumineux suivi - pose B interrompue des l'ecart, tout retabli`() = run { ctl, sim, _ ->
        val open = kotlinx.coroutines.CompletableDeferred<Boolean>()
        var shutter: PtpValue? = null
        val job = CoroutineScope(Dispatchers.Default).launch {
            ctl.lightPaintExposure(20_000, iso = 200, fNumber = 8.0, stoppable = true) { s -> shutter = sim.camera.current(NikonProp.SHUTTER_SPEED); open.complete(s) }
        }
        assertTrue(withTimeout(10_000) { open.await() }, "pose interruptible")
        assertEquals(n(0xFFFFFFFFL), shutter)
        val t0 = System.nanoTime()
        delay(300); job.cancel(); job.join()
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 5_000, "interrompue sans attendre les 20 s")
        assertEquals(1, sim.camera.bulbExposures)
        assertEquals(n(2), sim.camera.current(Prop.EXPOSURE_PROGRAM_MODE)); assertEquals(frac(1, 125), sim.camera.current(NikonProp.SHUTTER_SPEED))
        assertEquals(n(100), sim.camera.current(Prop.EXPOSURE_INDEX))
    }

    @Test
    fun `pinceau lumineux - passage en M reessaye si le boitier est occupe`() = run { ctl, sim, _ ->
        sim.camera.busySets = 2
        var mode: PtpValue? = null
        ctl.lightPaintExposure(800, iso = 200, fNumber = 8.0) { mode = sim.camera.current(Prop.EXPOSURE_PROGRAM_MODE) }
        assertEquals(n(1), mode)
        assertEquals(1, sim.camera.captures)
        assertEquals(n(2), sim.camera.current(Prop.EXPOSURE_PROGRAM_MODE))
    }

    @Test
    fun `pinceau lumineux - selecteur de mode hors M, refus explicite`() = run(PtpIpSimulator(FakeCamera(programModeWritable = false))) { ctl, sim, _ ->
        assertFailsWith<CameraController.ManualModeRequired> { ctl.lightPaintExposure(800, 200, 8.0) }
        assertEquals(0, sim.camera.captures)
        assertEquals(n(100), sim.camera.current(Prop.EXPOSURE_INDEX))
    }

    @Test
    fun `intervalometre reel avec poses B et rampe ISO`() = run { ctl, sim, _ ->
        val ramp = ExposureRamp(Prop.EXPOSURE_INDEX, n(100), n(1600))
        val r = Intervalometer(IntervalPlan(2_200, 3, exposureMs = 1_000, ramp = ramp), ctl.shotTarget()).run()
        assertEquals(3, r.done, r.errors.toString())
        assertEquals(3, sim.camera.bulbExposures)
        assertEquals(n(1600), sim.camera.current(Prop.EXPOSURE_INDEX))
        ctl.applyRamp(ramp, 0.5)
        assertEquals(n(400), sim.camera.current(Prop.EXPOSURE_INDEX)) // milieu en IL : 100 → 1600
    }

    @Test
    fun `galerie - liste, informations, vignette, telechargement par blocs`() = run(PtpIpSimulator(FakeCamera(rawPlusJpeg = true, initialImages = 1))) { ctl, sim, _ ->
        val handles = ctl.objectHandles()
        assertEquals(2, handles.size)
        val infos = handles.map { ctl.objectInfo(it) }
        assertEquals(listOf("DSC_0001.JPG", "DSC_0001.NEF"), infos.map { it.filename })
        val thumb = ctl.thumbnail(handles[0])
        assertEquals(160 to 106, JpegInfo.size(thumb))
        val nef = handles[1]
        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        ctl.download(nef, out) { progress += it }
        assertContentEquals(sim.camera.objectData(nef), out.toByteArray())
        assertEquals(listOf(1L shl 20, 2L shl 20), progress) // 2 blocs de 1 Mio
    }

    private class MemorySink : TransferSink {
        val files = ConcurrentHashMap<String, ByteArray>()
        val aborted = mutableListOf<String>()
        override fun open(info: ObjectInfo) = object : TransferTarget {
            override val out = ByteArrayOutputStream()
            override fun commit() { files[info.filename] = out.toByteArray() }
            override fun abort() { synchronized(aborted) { aborted += info.filename } }
        }
    }

    @Test
    fun `transfert automatique JPEG seulement`() = run(PtpIpSimulator(FakeCamera(rawPlusJpeg = true, initialImages = 0))) { ctl, sim, scope ->
        val sink = MemorySink()
        val tm = TransferManager(scope, ctl, sink).apply { auto = AutoTransfer.JPEG }
        ctl.capture()
        withTimeout(10_000) { tm.items.first { it.isNotEmpty() && it.all { i -> i.state == TransferState.DONE } } }
        assertEquals(setOf("DSC_0001.JPG"), sink.files.keys)
        val jpeg = ctl.objectHandles().first { ctl.objectInfo(it).format == ObjectFormat.JPEG }
        assertContentEquals(sim.camera.objectData(jpeg), sink.files["DSC_0001.JPG"])
    }

    @Test
    fun `transfert automatique JPEG reduit`() = run(PtpIpSimulator(FakeCamera(rawPlusJpeg = true, initialImages = 0))) { ctl, _, scope ->
        val sink = MemorySink()
        val tm = TransferManager(scope, ctl, sink).apply { auto = AutoTransfer.JPEG_SMALL; shrink = { "petit".toByteArray() } }
        ctl.capture()
        withTimeout(10_000) { tm.items.first { it.isNotEmpty() && it.all { i -> i.state == TransferState.DONE } } }
        assertEquals(setOf("DSC_0001.JPG"), sink.files.keys)                  // NEF laissé sur la carte
        assertContentEquals("petit".toByteArray(), sink.files["DSC_0001.JPG"])  // réduit
        // Demandé à la main : entier
        val jpeg = ctl.objectHandles().first { ctl.objectInfo(it).format == ObjectFormat.JPEG }
        tm.clearFinished(); sink.files.clear()
        tm.enqueue(jpeg)
        withTimeout(10_000) { tm.items.first { it.isNotEmpty() && it.all { i -> i.state == TransferState.DONE } } }
        assertTrue(sink.files.getValue("DSC_0001.JPG").size > 5)
    }

    @Test
    fun `transfert repris apres coupure en cours de fichier`() = run(PtpIpSimulator(FakeCamera(rawPlusJpeg = true, initialImages = 1))) { ctl, sim, scope ->
        var cut = false
        sim.camera.onPartialObject = { off -> if (off > 0 && !cut) { cut = true; sim.dropConnections() } }
        val sink = MemorySink()
        val tm = TransferManager(scope, ctl, sink)
        val nef = ctl.objectHandles().first { ctl.objectInfo(it).format == ObjectFormat.UNDEFINED }
        tm.enqueue(nef)
        val done = withTimeout(20_000) { tm.items.first { it.single().state == TransferState.DONE || it.single().state == TransferState.FAILED } }.single()
        assertEquals(TransferState.DONE, done.state, done.error)
        assertTrue(cut)
        assertEquals(listOf("DSC_0001.NEF"), sink.aborted) // fichier partiel abandonné puis refait
        assertContentEquals(sim.camera.objectData(nef), sink.files["DSC_0001.NEF"])
    }

    @Test
    fun `presets - capture, JSON, reapplication, valeur la plus proche`() = run { ctl, sim, _ ->
        ctl.setProperty(Prop.F_NUMBER, n(800))
        ctl.setProperty(NikonProp.SHUTTER_SPEED, frac(1, 500))
        val p = ctl.capturePreset("Paysage perso")
        val decoded = PresetCodec.decode(PresetCodec.encode(listOf(p))).single()
        assertEquals(p, decoded)
        assertFalse(decoded.values.any { it.code == Prop.EXPOSURE_TIME }) // une seule propriété de vitesse
        ctl.applyScene(Scenes.PORTRAIT)
        assertEquals(n(180), sim.camera.current(Prop.F_NUMBER))
        val report = ctl.applyPreset(decoded)
        assertTrue(report.fullyApplied, report.summary())
        assertEquals(n(800), sim.camera.current(Prop.F_NUMBER))
        assertEquals(frac(1, 500), sim.camera.current(NikonProp.SHUTTER_SPEED))
        // f/1.4 n'existe pas sur cet « objectif » : f/1.8 retenu
        ctl.applyPreset(Preset("Lumineux", listOf(PresetValue(Prop.F_NUMBER, 140))))
        assertEquals(n(180), sim.camera.current(Prop.F_NUMBER))
        // Vitesse standard convertie vers la propriété Nikon
        ctl.applyPreset(Preset("Standard", listOf(PresetValue(Prop.EXPOSURE_TIME, 40))))
        assertEquals(frac(1, 250), sim.camera.current(NikonProp.SHUTTER_SPEED))
    }

    @Test
    fun `presets invalides`() {
        assertFailsWith<IllegalArgumentException> { PresetCodec.decode("pas du json") }
        assertFailsWith<IllegalArgumentException> { PresetCodec.decode("""{"format":2,"presets":[]}""") }
        assertFailsWith<IllegalArgumentException> { PresetCodec.decode("""{"format":1,"presets":[{"name":"x","values":[]}]}""") }
    }

    @Test
    fun `une seule sequence a la fois, arret propre`() = run { ctl, sim, scope ->
        val runner = SequenceRunner(scope)
        assertTrue(runner.start("Timelapse") { update ->
            Intervalometer(IntervalPlan(500, 0), ctl.shotTarget()).run { p -> update(SequenceStatus.Running("Timelapse", "", p.done, p.total)) }
            "fin"
        })
        assertFalse(runner.start("Autre") { "x" })
        withTimeout(5_000) { runner.status.first { (it as? SequenceStatus.Running)?.done ?: 0 >= 2 } }
        runner.cancel()
        val end = withTimeout(5_000) { runner.status.filterIsInstance<SequenceStatus.Finished>().first() }
        assertFalse(end.ok)
        assertTrue("Arrêtée après" in end.summary, end.summary)
        delay(700)
        val shots = sim.camera.captures
        delay(700)
        assertEquals(shots, sim.camera.captures) // plus aucune vue après l'arrêt
    }
}
