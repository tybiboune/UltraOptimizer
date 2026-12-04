package dev.zremote.camera

import dev.zremote.ptp.Op
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import dev.zremote.ptpip.ConnectionState
import dev.zremote.ptpip.PtpUsbClient
import dev.zremote.ptpip.UsbContainer
import dev.zremote.ptpip.UsbIo
import dev.zremote.sim.FakeCamera
import dev.zremote.sim.UsbSimulator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Pilotage complet par le câble : mêmes opérations qu'en Wi-Fi, emballées en conteneurs USB. */
class UsbTransportTest {
    private fun run(cam: FakeCamera = FakeCamera(initialImages = 3), packet: Int = 512, block: suspend CoroutineScope.(CameraController, UsbSimulator) -> Unit) {
        val usb = UsbSimulator(cam, packet)
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val ctl = CameraController(scope, { PtpUsbClient(usb, readTimeoutMs = 5_000).also { it.connect() } }, ReconnectPolicy(1, 20, 100), heartbeatMs = 200)
            ctl.connect()
            withTimeout(5_000) { ctl.state.filterIsInstance<ControllerState.Connected>().first() }
            try { withTimeout(30_000) { block(ctl, usb) } } finally { ctl.disconnect(); scope.cancel() }
        }
    }

    @Test
    fun `connexion, reglages, declenchement et transfert par USB`() = run { ctl, _ ->
        assertEquals("Z6III-SIM", (ctl.state.value as ControllerState.Connected).info.model)
        assertTrue(Prop.F_NUMBER in ctl.properties.value)
        val f = ctl.step(Prop.F_NUMBER, +1)
        assertEquals(f, ctl.properties.value.getValue(Prop.F_NUMBER).current)
        val before = ctl.objectHandles().size
        ctl.capture()
        val handles = ctl.objectHandles()
        assertEquals(before + 1, handles.size)
        // Fichier complet sur plusieurs conteneurs : taille annoncée = taille reçue
        val out = ByteArrayOutputStream()
        ctl.download(handles.last(), out)
        assertEquals(ctl.objectInfo(handles.last()).compressedSize, out.size().toLong())
    }

    @Test
    fun `evenements du boitier par le point d'interruption`() = run { ctl, usb ->
        // Changement fait sur le boîtier : l'événement déclenche la relecture de la propriété
        usb.changeFromCamera(Prop.EXPOSURE_INDEX, PtpValue.Num(1600))
        withTimeout(5_000) { while (ctl.properties.value[Prop.EXPOSURE_INDEX]?.current != PtpValue.Num(1600)) kotlinx.coroutines.delay(20) }
    }

    @Test
    fun `visee par USB`() = run { ctl, _ ->
        val frame = withTimeout(10_000) { ctl.liveView().first() }
        assertTrue(frame.jpeg.size > 1000)
    }

    /** Données dont le conteneur fait exactement un multiple du paquet : paquet vide de fin, puis réponse. */
    @Test
    fun `paquet vide de fin de donnees gere`(): Unit = runBlocking {
        val payload = ByteArray(512 * 4 - UsbContainer.HEADER) { it.toByte() }
        val io = ScriptedIo(512, listOf(UsbContainer.encode(UsbContainer.DATA, Op.GET_OBJECT, 1, payload = payload), ByteArray(0),
            UsbContainer.encode(UsbContainer.RESPONSE, 0x2001, 1)))
        val c = PtpUsbClient(io, readTimeoutMs = 1_000, chunkSize = 1024)
        c.connect()
        val r = c.call(Op.GET_OBJECT, 7)
        assertContentEquals(payload, r.data)
        // La commande envoyée : conteneur de 16 octets, code GetObject, paramètre 7
        val cmd = io.written.first()
        assertEquals(UsbContainer.Header(16, UsbContainer.COMMAND, Op.GET_OBJECT, 1), UsbContainer.header(cmd, cmd.size))
        assertEquals(listOf(7), UsbContainer.params(cmd, cmd.size))
        c.close()
        assertIs<ConnectionState.Disconnected>(c.state.value)
    }

    @Test
    fun `cable debranche en pleine transaction`(): Unit = runBlocking {
        val io = ScriptedIo(512, emptyList(), failAll = true)
        val c = PtpUsbClient(io, readTimeoutMs = 300)
        c.connect()
        runCatching { c.call(Op.GET_DEVICE_INFO) }.also { assertTrue(it.isFailure) }
        assertIs<ConnectionState.Failed>(c.state.value)
    }

    /** Points de terminaison scriptés : rend les segments prévus, mémorise les écritures. */
    private class ScriptedIo(override val maxPacketSize: Int, segments: List<ByteArray>, val failAll: Boolean = false) : UsbIo {
        override val name = "script"
        val written = mutableListOf<ByteArray>()
        private val queue = ArrayDeque(segments)
        private var pos = 0
        override fun bulkOut(data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            if (failAll) return -1
            written += data.copyOfRange(offset, offset + length); return length
        }
        override fun bulkIn(buffer: ByteArray, timeoutMs: Int): Int {
            val seg = queue.firstOrNull() ?: return -1
            val n = minOf(buffer.size, seg.size - pos)
            System.arraycopy(seg, pos, buffer, 0, n); pos += n
            if (pos >= seg.size) { queue.removeFirst(); pos = 0 }
            return n
        }
        override fun interruptIn(buffer: ByteArray, timeoutMs: Int): Int { Thread.sleep(timeoutMs.toLong().coerceAtMost(50)); return -1 }
        override fun close() = Unit
    }
}
