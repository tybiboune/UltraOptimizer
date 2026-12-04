package dev.zremote.ptpip

import dev.zremote.ptp.PtpFormatException
import dev.zremote.ptp.PtpWriter
import java.io.ByteArrayInputStream
import java.io.EOFException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail

/** Flux PTP/IP corrompus : seules PtpFormatException et EOFException sont admises. */
class PacketFuzzTest {
    @Test
    fun `paquets aleatoires et alteres`() {
        val rnd = Random(4242)
        val valid = listOf(
            PtpIpPacket.InitCommandAck(1, ByteArray(16), "Z6III"), PtpIpPacket.OperationResponse(0x2001, 3, listOf(1)),
            PtpIpPacket.StartData(3, 1000), PtpIpPacket.Data(3, ByteArray(40)), PtpIpPacket.Event(0x4002, 0, listOf(7)),
        ).map(PtpIpCodec::encode)
        repeat(5_000) { i ->
            val data = when (i % 3) {
                0 -> rnd.nextBytes(rnd.nextInt(0, 64))
                1 -> valid.random(rnd).copyOf().also { b -> b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() }
                else -> PtpWriter().u32(rnd.nextInt(0, 200)).u32(rnd.nextInt(0, 20)).toByteArray() + rnd.nextBytes(rnd.nextInt(0, 64))
            }
            try {
                val s = ByteArrayInputStream(data)
                while (s.available() > 0) PtpIpCodec.read(s)
            } catch (_: PtpFormatException) {
            } catch (_: EOFException) {
            } catch (_: IllegalArgumentException) {
                // Contrôles des constructeurs (GUID de 16 octets…) : refus explicite, admis
            } catch (t: Throwable) {
                fail("Flux ${data.joinToString(" ") { "%02X".format(it) }} : $t")
            }
        }
    }
}
