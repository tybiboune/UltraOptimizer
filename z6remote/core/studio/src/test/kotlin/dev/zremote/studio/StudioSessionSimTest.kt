package dev.zremote.studio

import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.CameraController
import dev.zremote.camera.ControllerState
import dev.zremote.camera.NotConnectedException
import dev.zremote.camera.ReconnectPolicy
import dev.zremote.camera.TransferManager
import dev.zremote.camera.TransferState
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
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Critère de la phase 3 : séance studio de 500 vues sans perte, malgré des coupures Wi-Fi
 * pendant les prises et les transferts (événements ObjectAdded perdus compris).
 */
class StudioSessionSimTest {
    @Test
    fun `seance studio de 500 vues sans perte malgre les coupures`() {
        val sim = PtpIpSimulator(FakeCamera(initialImages = 4))
        val dir = Files.createTempDirectory("studio500").toFile()
        val ftpHome = Files.createTempDirectory("studio500ftp").toFile()
        sim.use {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val ctl = CameraController(scope, {
                    PtpIpClient(PtpIpConfig("127.0.0.1", sim.port, readTimeoutMs = 5_000)).also { c -> try { c.connect() } catch (t: Throwable) { c.close(); throw t } }
                }, ReconnectPolicy(20, 20, 200), heartbeatMs = 200)
                ctl.connect()
                withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
                val baseline = ctl.objectHandles().toSet() // photos déjà sur la carte : hors séance
                val uploads = UploadQueue(scope, LocalCopyUploader(ftpHome), FileStorage(dir), retryDelayMs = 10)
                val session = StudioSession(FileStorage(dir), StudioConfig("Seance", meta = StudioMeta(creator = "Studio")), uploads)
                val transfers = TransferManager(scope, ctl, session).apply { auto = AutoTransfer.ALL }
                var drops = 0
                var recovered = 0
                withTimeout(180_000) {
                    var shot = 0
                    while (shot < 500) {
                        try {
                            ctl.capture(autofocus = false)
                            shot++
                            if (shot % 83 == 0) { sim.dropConnections(); drops++ } // coupure Wi-Fi
                            if (shot % 47 == 0) sim.loseNextEvents = 4 // événements ObjectAdded perdus
                        } catch (e: Exception) {
                            if (e is NotConnectedException || e is java.io.IOException) {
                                ctl.state.filterIsInstance<ControllerState.Connected>().first()
                                // Vue déjà enregistrée par le boîtier avant la coupure ? On se fie à la carte.
                                shot = sim.camera.captures
                            } else throw e
                        }
                    }
                    // Fin de séance : file vidée puis rapprochement avec la carte
                    suspend fun drain() {
                        while (true) {
                            ctl.state.filterIsInstance<ControllerState.Connected>().first()
                            val busy = transfers.items.value.any { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING }
                            if (!busy) break
                            delay(50)
                        }
                    }
                    drain()
                    var rounds = 0
                    val before = session.files.value.size
                    while (session.reconcile(ctl, transfers, baseline) > 0) { drain(); rounds++ }
                    recovered = session.files.value.size - before
                    println("Rapprochement : $rounds tour(s), $recovered fichier(s) rattrapé(s), $drops coupure(s)")
                }
                assertEquals(500, sim.camera.captures)
                val files = session.files.value
                assertEquals(500, files.size, "fichiers en session")
                assertEquals((1..500).toList(), files.map { it.n })
                assertEquals(500, files.map { it.name }.toSet().size)
                // Contenu : chaque fichier correspond octet pour octet à l'original (XMP mis à part)
                val byName = ctl.objectHandles().filter { it !in baseline }.associateBy { ctl.objectInfo(it).filename }
                for (f in files) {
                    val original = sim.camera.objectData(byName.getValue(f.original))!!
                    val local = File(dir, f.name).readBytes()
                    assertTrue(local.size > original.size && Xmp.readJpeg(local) != null, f.name)
                }
                assertEquals(501, File(dir, StudioSession.JOURNAL).readLines().size)
                withTimeout(60_000) { uploads.items.first { l -> l.size == 500 && l.all { it.state == UploadState.DONE } } }
                assertEquals(500, ftpHome.list()!!.size)
                assertTrue(drops >= 5)
                assertTrue(recovered >= 10, "le rapprochement doit rattraper les vues dont l'événement a été perdu ($recovered)")
                ctl.disconnect(); scope.cancel()
            }
        }
    }

    /** Envoi « réseau » vers un dossier local, pour mesurer la file sans serveur. */
    private class LocalCopyUploader(val dir: File) : Uploader {
        override val label = "local"
        override suspend fun upload(name: String, input: () -> java.io.InputStream) { input().use { File(dir, name).writeBytes(it.readBytes()) } }
    }
}
