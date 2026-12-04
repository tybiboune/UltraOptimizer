package dev.zremote.ptpip

import dev.zremote.ptp.PtpFormatException
import dev.zremote.ptp.PtpReader
import dev.zremote.ptp.PtpWriter
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/** Types de paquets PTP/IP (CIPA DC-005). */
object PacketType {
    const val INIT_COMMAND_REQUEST = 1
    const val INIT_COMMAND_ACK = 2
    const val INIT_EVENT_REQUEST = 3
    const val INIT_EVENT_ACK = 4
    const val INIT_FAIL = 5
    const val OPERATION_REQUEST = 6
    const val OPERATION_RESPONSE = 7
    const val EVENT = 8
    const val START_DATA = 9
    const val DATA = 10
    const val CANCEL = 11
    const val END_DATA = 12
    const val PROBE_REQUEST = 13
    const val PROBE_RESPONSE = 14
}

/** Phase de données d'une OperationRequest. */
object DataPhase {
    const val NONE_OR_IN = 1
    const val OUT = 2
}

const val PTPIP_VERSION = 0x0001_0000
const val PTPIP_PORT = 15740

sealed interface PtpIpPacket {
    val type: Int

    class InitCommandRequest(val guid: ByteArray, val name: String, val version: Int = PTPIP_VERSION) : PtpIpPacket {
        override val type = PacketType.INIT_COMMAND_REQUEST
        init { require(guid.size == 16) { "GUID de 16 octets attendu" } }
    }

    class InitCommandAck(val connectionNumber: Int, val guid: ByteArray, val name: String, val version: Int = PTPIP_VERSION) : PtpIpPacket {
        override val type = PacketType.INIT_COMMAND_ACK
    }

    data class InitEventRequest(val connectionNumber: Int) : PtpIpPacket { override val type = PacketType.INIT_EVENT_REQUEST }
    data object InitEventAck : PtpIpPacket { override val type = PacketType.INIT_EVENT_ACK }
    data class InitFail(val reason: Int) : PtpIpPacket { override val type = PacketType.INIT_FAIL }

    data class OperationRequest(val dataPhase: Int, val code: Int, val transactionId: Int, val params: List<Int> = emptyList()) : PtpIpPacket {
        override val type = PacketType.OPERATION_REQUEST
        init { require(params.size <= 5) { "5 paramètres maximum" } }
    }

    data class OperationResponse(val code: Int, val transactionId: Int, val params: List<Int> = emptyList()) : PtpIpPacket {
        override val type = PacketType.OPERATION_RESPONSE
    }

    data class Event(val code: Int, val transactionId: Int, val params: List<Int> = emptyList()) : PtpIpPacket {
        override val type = PacketType.EVENT
    }

    data class StartData(val transactionId: Int, val totalLength: Long) : PtpIpPacket { override val type = PacketType.START_DATA }
    class Data(val transactionId: Int, val payload: ByteArray) : PtpIpPacket { override val type = PacketType.DATA }
    data class Cancel(val transactionId: Int) : PtpIpPacket { override val type = PacketType.CANCEL }
    class EndData(val transactionId: Int, val payload: ByteArray) : PtpIpPacket { override val type = PacketType.END_DATA }
    data object ProbeRequest : PtpIpPacket { override val type = PacketType.PROBE_REQUEST }
    data object ProbeResponse : PtpIpPacket { override val type = PacketType.PROBE_RESPONSE }
}

/** Sérialisation des paquets : en-tête u32 longueur totale + u32 type, little-endian. */
object PtpIpCodec {
    const val HEADER_SIZE = 8
    /** Garde-fou contre une longueur aberrante (trame corrompue). */
    const val MAX_PACKET_SIZE = 64 * 1024 * 1024

    fun encode(p: PtpIpPacket): ByteArray {
        val body = PtpWriter()
        when (p) {
            is PtpIpPacket.InitCommandRequest -> body.bytes(p.guid).also { utf16z(it, p.name) }.u32(p.version)
            is PtpIpPacket.InitCommandAck -> body.u32(p.connectionNumber).bytes(p.guid).also { utf16z(it, p.name) }.u32(p.version)
            is PtpIpPacket.InitEventRequest -> body.u32(p.connectionNumber)
            PtpIpPacket.InitEventAck, PtpIpPacket.ProbeRequest, PtpIpPacket.ProbeResponse -> Unit
            is PtpIpPacket.InitFail -> body.u32(p.reason)
            is PtpIpPacket.OperationRequest -> body.u32(p.dataPhase).u16(p.code).u32(p.transactionId).also { w -> p.params.forEach { w.u32(it) } }
            is PtpIpPacket.OperationResponse -> body.u16(p.code).u32(p.transactionId).also { w -> p.params.forEach { w.u32(it) } }
            is PtpIpPacket.Event -> body.u16(p.code).u32(p.transactionId).also { w -> p.params.forEach { w.u32(it) } }
            is PtpIpPacket.StartData -> body.u32(p.transactionId).u64(p.totalLength)
            is PtpIpPacket.Data -> body.u32(p.transactionId).bytes(p.payload)
            is PtpIpPacket.Cancel -> body.u32(p.transactionId)
            is PtpIpPacket.EndData -> body.u32(p.transactionId).bytes(p.payload)
        }
        val payload = body.toByteArray()
        return PtpWriter(HEADER_SIZE + payload.size).u32(HEADER_SIZE + payload.size).u32(p.type).bytes(payload).toByteArray()
    }

    fun decode(type: Int, payload: ByteArray): PtpIpPacket = PtpReader(payload).run {
        when (type) {
            PacketType.INIT_COMMAND_REQUEST -> PtpIpPacket.InitCommandRequest(bytes(16), readUtf16z(), versionOrDefault())
            PacketType.INIT_COMMAND_ACK -> PtpIpPacket.InitCommandAck(u32(), bytes(16), readUtf16z(), versionOrDefault())
            PacketType.INIT_EVENT_REQUEST -> PtpIpPacket.InitEventRequest(u32())
            PacketType.INIT_EVENT_ACK -> PtpIpPacket.InitEventAck
            PacketType.INIT_FAIL -> PtpIpPacket.InitFail(if (remaining >= 4) u32() else 0)
            PacketType.OPERATION_REQUEST -> PtpIpPacket.OperationRequest(u32(), u16(), u32(), params())
            PacketType.OPERATION_RESPONSE -> PtpIpPacket.OperationResponse(u16(), u32(), params())
            PacketType.EVENT -> PtpIpPacket.Event(u16(), u32(), params())
            PacketType.START_DATA -> PtpIpPacket.StartData(u32(), u64())
            PacketType.DATA -> PtpIpPacket.Data(u32(), rest())
            PacketType.CANCEL -> PtpIpPacket.Cancel(u32())
            PacketType.END_DATA -> PtpIpPacket.EndData(u32(), rest())
            PacketType.PROBE_REQUEST -> PtpIpPacket.ProbeRequest
            PacketType.PROBE_RESPONSE -> PtpIpPacket.ProbeResponse
            else -> throw PtpFormatException("Type de paquet PTP/IP inconnu : $type")
        }
    }

    /** Lit un paquet complet ; renvoie aussi les octets bruts pour la trace. */
    fun read(input: InputStream): Pair<PtpIpPacket, ByteArray> {
        val header = readFully(input, HEADER_SIZE)
        val r = PtpReader(header)
        val length = r.u32Unsigned()
        val type = r.u32()
        if (length < HEADER_SIZE || length > MAX_PACKET_SIZE) throw PtpFormatException("Longueur de paquet invalide : $length")
        val payload = readFully(input, (length - HEADER_SIZE).toInt())
        return decode(type, payload) to header + payload
    }

    fun write(output: OutputStream, p: PtpIpPacket): ByteArray = encode(p).also { output.write(it); output.flush() }

    private fun readFully(input: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var off = 0
        while (off < n) {
            val k = input.read(b, off, n - off)
            if (k < 0) throw EOFException("Connexion fermée par l'appareil ($off/$n octets reçus)")
            off += k
        }
        return b
    }

    private fun utf16z(w: PtpWriter, s: String) { s.forEach { w.u16(it.code) }; w.u16(0) }

    private fun PtpReader.readUtf16z(): String {
        val sb = StringBuilder()
        while (remaining >= 2) { val c = u16(); if (c == 0) break; sb.append(c.toChar()) }
        return sb.toString()
    }

    private fun PtpReader.versionOrDefault() = if (remaining >= 4) u32() else PTPIP_VERSION
    private fun PtpReader.params(): List<Int> = List(minOf(remaining / 4, 5)) { u32() }
}
