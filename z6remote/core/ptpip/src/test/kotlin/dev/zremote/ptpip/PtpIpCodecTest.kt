package dev.zremote.ptpip

import dev.zremote.ptp.PtpFormatException
import dev.zremote.ptp.PtpWriter
import java.io.ByteArrayInputStream
import java.io.EOFException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class PtpIpCodecTest {
    private val guid = ByteArray(16) { (it * 3).toByte() }

    private val all = listOf(
        PtpIpPacket.InitCommandRequest(guid, "Téléphone"),
        PtpIpPacket.InitCommandAck(7, guid, "Z6III"),
        PtpIpPacket.InitEventRequest(7),
        PtpIpPacket.InitEventAck,
        PtpIpPacket.InitFail(1),
        PtpIpPacket.OperationRequest(DataPhase.OUT, 0x1016, 42, listOf(0x5007)),
        PtpIpPacket.OperationResponse(0x2001, 42, listOf(1, 2)),
        PtpIpPacket.Event(0x4006, 0, listOf(0x5007)),
        PtpIpPacket.StartData(42, 1L shl 33),
        PtpIpPacket.Data(42, byteArrayOf(1, 2, 3)),
        PtpIpPacket.Cancel(42),
        PtpIpPacket.EndData(42, byteArrayOf(4, 5)),
        PtpIpPacket.ProbeRequest,
        PtpIpPacket.ProbeResponse,
    )

    @Test
    fun `aller-retour de tous les types de paquets`() {
        for (p in all) {
            val bytes = PtpIpCodec.encode(p)
            val (decoded, raw) = PtpIpCodec.read(ByteArrayInputStream(bytes))
            assertEquals(p.type, decoded.type)
            assertContentEquals(bytes, PtpIpCodec.encode(decoded), p.javaClass.simpleName)
            assertContentEquals(bytes, raw)
        }
    }

    @Test
    fun `trame OperationRequest conforme a la norme`() {
        // Longueur 22, type 6, phase 1, code GetDeviceInfo, transaction 1, un paramètre
        val expected = PtpWriter().u32(22).u32(6).u32(1).u16(0x1001).u32(1).u32(0xCAFE).toByteArray()
        assertContentEquals(expected, PtpIpCodec.encode(PtpIpPacket.OperationRequest(DataPhase.NONE_OR_IN, 0x1001, 1, listOf(0xCAFE))))
    }

    @Test
    fun `InitCommandRequest nom UTF-16LE termine par zero`() {
        val b = PtpIpCodec.encode(PtpIpPacket.InitCommandRequest(guid, "AB"))
        assertEquals(8 + 16 + 6 + 4, b.size)
        assertContentEquals(byteArrayOf('A'.code.toByte(), 0, 'B'.code.toByte(), 0, 0, 0), b.copyOfRange(24, 30))
    }

    @Test
    fun `flux contenant plusieurs paquets`() {
        val stream = ByteArrayInputStream(all.map(PtpIpCodec::encode).reduce(ByteArray::plus))
        all.forEach { assertEquals(it.type, PtpIpCodec.read(stream).first.type) }
    }

    @Test
    fun `erreurs de trame`() {
        assertFailsWith<PtpFormatException> { PtpIpCodec.read(ByteArrayInputStream(PtpWriter().u32(4).u32(6).toByteArray())) }
        assertFailsWith<PtpFormatException> { PtpIpCodec.read(ByteArrayInputStream(PtpWriter().u32(8).u32(99).toByteArray())) }
        assertFailsWith<EOFException> { PtpIpCodec.read(ByteArrayInputStream(PtpWriter().u32(20).u32(6).toByteArray())) }
    }

    @Test
    fun `GUID de taille invalide refuse`() {
        assertFailsWith<IllegalArgumentException> { PtpIpPacket.InitCommandRequest(ByteArray(8), "x") }
        assertIs<PtpIpPacket.InitFail>(PtpIpCodec.decode(PacketType.INIT_FAIL, ByteArray(0)))
    }
}
