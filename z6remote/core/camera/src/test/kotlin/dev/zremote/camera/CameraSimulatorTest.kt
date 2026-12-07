package dev.zremote.camera

import dev.zremote.ptp.DataType
import dev.zremote.ptp.Evt
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Op
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.ptp.Resp
import dev.zremote.ptpip.ConnectionState
import dev.zremote.ptpip.Direction
import dev.zremote.ptpip.PacketTrace
import dev.zremote.ptpip.PtpEvent
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.ptpip.PtpIpInitFailedException
import dev.zremote.ptpip.PtpIpPacket
import dev.zremote.ptpip.PtpResponseException
import dev.zremote.sim.PtpIpSimulator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CameraSimulatorTest {
    private fun withCamera(
        sim: PtpIpSimulator = PtpIpSimulator(),
        config: (Int) -> PtpIpConfig = { PtpIpConfig("127.0.0.1", it) },
        trace: PacketTrace? = null,
        block: suspend CoroutineScope.(NikonCamera, PtpIpSimulator) -> Unit,
    ): Unit = sim.use {
        runBlocking {
            withTimeout(15_000) {
                coroutineScope {
                    val client = PtpIpClient(config(sim.port), trace = trace)
                    try {
                        client.connect()
                        val cam = NikonCamera(client)
                        cam.open()
                        block(cam, sim)
                    } finally {
                        client.close()
                    }
                }
            }
        }
    }

    @Test
    fun `connexion, session et DeviceInfo`() = withCamera { cam, sim ->
        assertIs<ConnectionState.Connected>(cam.client.state.value)
        assertEquals(sim.camera.model, cam.deviceInfo.model)
        assertTrue(cam.supports(Op.GET_DEVICE_PROP_DESC))
    }

    @Test
    fun `IDs de transaction - OpenSession a 0 puis croissants`() {
        val txIds = CopyOnWriteArrayList<Int>()
        val trace = PacketTrace { _, dir, p, _ -> if (dir == Direction.OUT && p is PtpIpPacket.OperationRequest) txIds += p.transactionId }
        withCamera(trace = trace) { cam, _ -> cam.propDesc(Prop.F_NUMBER) }
        assertEquals(listOf(0, 1, 2), txIds.toList())
    }

    @Test
    fun `lecture d'une propriete enumeree`() = withCamera { cam, _ ->
        val d = cam.propDesc(Prop.F_NUMBER)
        assertEquals(DataType.UINT16, d.dataType)
        assertTrue(d.writable)
        assertTrue((d.form as PropForm.Enumeration).values.contains(PtpValue.Num(560)))
        assertEquals(PtpValue.Num(400), cam.propValue(Prop.F_NUMBER, d.dataType))
    }

    @Test
    fun `ecriture relue et evenement DevicePropChanged`() = withCamera { cam, _ ->
        val evt = async { cam.client.events.first { it.code == Evt.DEVICE_PROP_CHANGED } }
        kotlinx.coroutines.yield()
        assertEquals(PtpValue.Num(800), cam.setProp(Prop.F_NUMBER, DataType.UINT16, PtpValue.Num(800)))
        assertEquals(listOf(Prop.F_NUMBER), evt.await().params)
    }

    @Test
    fun `valeur hors enumeration refusee`() = withCamera { cam, _ ->
        val e = assertFailsWith<PtpResponseException> { cam.setProp(Prop.F_NUMBER, DataType.UINT16, PtpValue.Num(123)) }
        assertEquals(Resp.INVALID_DEVICE_PROP_VALUE, e.code)
        assertEquals(PtpValue.Num(400), cam.propValue(Prop.F_NUMBER, DataType.UINT16))
    }

    @Test
    fun `propriete en lecture seule et inconnue`() = withCamera { cam, _ ->
        assertEquals(Resp.ACCESS_DENIED, assertFailsWith<PtpResponseException> { cam.setProp(Prop.BATTERY_LEVEL, DataType.UINT8, PtpValue.Num(1)) }.code)
        assertEquals(Resp.DEVICE_PROP_NOT_SUPPORTED, assertFailsWith<PtpResponseException> { cam.propDesc(0x5099) }.code)
    }

    @Test
    fun `declenchement et ObjectAdded`() = withCamera { cam, sim ->
        val added = async { cam.client.events.first { it.code == Evt.OBJECT_ADDED } }
        kotlinx.coroutines.yield()
        cam.capture()
        assertEquals(1, sim.camera.captures)
        assertEquals(1, added.await().params.size)
    }

    @Test
    fun `boitier toujours occupe - vraie erreur et non annulation`() = withCamera { cam, sim ->
        sim.camera.stuckBusy = true
        // Une IOException, pas une CancellationException : la série continue, l'erreur est montrée
        val e = assertFailsWith<CameraBusyTimeout> { cam.capture(waitMs = 300) }
        assertEquals(300L, e.timeoutMs)
        sim.camera.stuckBusy = false
        cam.capture()   // la liaison reste utilisable
    }

    @Test
    fun `espace de la carte - GetStorageInfo`() = withCamera { cam, _ ->
        val s = cam.storageInfo(cam.storageIds().first())
        assertEquals(64_000_000_000L, s.maxBytes)
        assertEquals(32_000_000_000L, s.freeBytes)
        assertEquals(1234L, s.freeImages)
        assertEquals("NIKON Z6_3", s.label)
    }

    @Test
    fun `visee - extraction du JPEG apres l'en-tete`() = withCamera { cam, _ ->
        assertFailsWith<PtpResponseException> { cam.liveViewFrame() } // visée non démarrée
        cam.startLiveView()
        val f = cam.liveViewFrame()
        assertEquals(384, f.header.size)
        assertContentEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()), f.jpeg.copyOf(3))
        cam.stopLiveView()
    }

    @Test
    fun `phases de donnees decoupees en plusieurs paquets`() {
        val sim = PtpIpSimulator(dataChunkSize = 7)
        withCamera(sim = sim, config = { PtpIpConfig("127.0.0.1", it, dataChunkSize = 1) }) { cam, _ ->
            assertEquals(sim.camera.model, cam.deviceInfo.model) // DeviceInfo reçu en paquets de 7 octets
            assertEquals(PtpValue.Num(-1332), cam.setProp(Prop.EXPOSURE_BIAS_COMPENSATION, DataType.INT16, PtpValue.Num(-1332)))
        }
    }

    @Test
    fun `codes Nikon proprietaires`() = withCamera { cam, _ ->
        assertEquals(listOf(NikonProp.SHUTTER_SPEED, NikonProp.STILL_FOCUS_MODE, NikonProp.AF_AREA_MODE), cam.vendorPropCodes())
        cam.waitReady()
        assertEquals(Resp.OPERATION_NOT_SUPPORTED, cam.client.transaction(0x9999).code)
        assertFailsWith<UnsupportedOperationException> { cam.pollEvents() } // GetEvent non annoncé
    }

    @Test
    fun `GUID non appaire - InitFail`() {
        PtpIpSimulator(allowedGuids = setOf("00".repeat(16))).use { sim ->
            runBlocking {
                coroutineScope {
                    val client = PtpIpClient(PtpIpConfig("127.0.0.1", sim.port))
                    assertFailsWith<PtpIpInitFailedException> { client.connect() }
                    assertIs<ConnectionState.Failed>(client.state.value)
                }
            }
        }
    }

    @Test
    fun `GUID appaire accepte`() {
        val guid = ByteArray(16) { 0x11 }
        withCamera(sim = PtpIpSimulator(allowedGuids = setOf("11".repeat(16))), config = { PtpIpConfig("127.0.0.1", it, guid) }) { cam, _ ->
            assertIs<ConnectionState.Connected>(cam.client.state.value)
        }
    }

    @Test
    fun `perte de connexion detectee`() = withCamera { cam, sim ->
        sim.close()
        assertFailsWith<IOException> { cam.propDesc(Prop.F_NUMBER) }
        assertIs<ConnectionState.Failed>(cam.client.state.value)
    }

    @Test
    fun `appareil injoignable`() {
        runBlocking {
            coroutineScope {
                val port = java.net.ServerSocket(0).use { it.localPort } // port libre, rien n'écoute
                val client = PtpIpClient(PtpIpConfig("127.0.0.1", port, connectTimeoutMs = 1000))
                assertFailsWith<IOException> { client.connect() }
                assertIs<ConnectionState.Failed>(client.state.value)
            }
        }
    }

    @Test
    fun `evenement emis spontanement par l'appareil`() = withCamera { cam, sim ->
        val e = async { cam.client.events.filterIsInstance<PtpEvent>().first() }
        kotlinx.coroutines.yield()
        sim.emitEvent(Evt.STORE_FULL, listOf(0x00010001))
        assertEquals(PtpEvent(Evt.STORE_FULL, 0, listOf(0x00010001)), e.await())
    }

    @Test
    fun `une erreur chez l'appelant ne bloque pas sur la boucle d'evenements`() {
        // Régression : la boucle d'événements bloquée en lecture empêchait la propagation de l'erreur.
        val t0 = System.nanoTime()
        assertFailsWith<PtpResponseException> {
            withCamera { cam, _ -> cam.setProp(Prop.F_NUMBER, DataType.UINT16, PtpValue.Num(123)) }
        }
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 5_000)
    }

    @Test
    fun `detection du debut JPEG`() {
        assertEquals(-1, LiveViewFrame.findJpegStart(byteArrayOf(0, 1, 2)))
        assertEquals(2, LiveViewFrame.findJpegStart(byteArrayOf(0, 0, 0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertFailsWith<IllegalArgumentException> { LiveViewFrame.parse(ByteArray(10)) }
    }
}
