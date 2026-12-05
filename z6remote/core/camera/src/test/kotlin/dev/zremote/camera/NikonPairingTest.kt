package dev.zremote.camera

import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.sim.FakeCamera
import dev.zremote.sim.PtpIpSimulator
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Appairage Wi-Fi des Z récents (0x952B / 0x935A, validation par DeviceInfoChanged). */
class NikonPairingTest {
    private val guid = ByteArray(16) { it.toByte() }
    private suspend fun dial(port: Int) = PtpIpClient(PtpIpConfig("127.0.0.1", port, guid, readTimeoutMs = 5_000)).also { it.connect() }

    @Test
    fun `code d'appairage - nombre de chiffres puis un octet par chiffre`() {
        assertEquals("4821", NikonPairing.parseCode(byteArrayOf(4, 0, 0, 0, 4, 8, 2, 1)))
        assertNull(NikonPairing.parseCode(byteArrayOf(4, 0, 0, 0, 4, 8)))       // tronqué
        assertNull(NikonPairing.parseCode(byteArrayOf(1, 0, 0, 0, 12)))          // pas un chiffre
        assertNull(NikonPairing.parseCode(ByteArray(0)))
    }

    @Test
    fun `appairage - code confirme, validation detectee, reconnexion sans nouvel appairage`() {
        val cam = FakeCamera(pairingCode = "4821")
        PtpIpSimulator(cam).use { sim ->
            runBlocking {
                withTimeout(10_000) {
                    var shown: String? = null
                    val c = dial(sim.port)
                    // cameraDone ne se termine jamais : seule la validation du boîtier (0x4008) peut conclure
                    val r = NikonPairing.pair(c, { shown = it; true }, { awaitCancellation() }, cameraTimeoutMs = 8_000)
                    assertEquals(NikonPairing.Outcome.PAIRED, r)
                    assertEquals("4821", shown)
                    assertTrue(cam.paired)
                    c.close()   // sans CloseSession, comme exigé par le boîtier
                    val again = dial(sim.port)
                    assertEquals(NikonPairing.Outcome.NOT_NEEDED, NikonPairing.pair(again, { error("pas de second appairage") }, {}))
                    assertEquals("Z6III-SIM", NikonCamera(again).open().model)
                    again.close()
                }
            }
        }
    }

    @Test
    fun `sans appairage exige - session ouverte, rien a demander`() {
        PtpIpSimulator(FakeCamera()).use { sim ->
            runBlocking {
                withTimeout(10_000) {
                    val c = dial(sim.port)
                    assertEquals(NikonPairing.Outcome.NOT_NEEDED, NikonPairing.pair(c, { error("aucun code attendu") }, {}))
                    assertEquals("Z6III-SIM", NikonCamera(c).open().model)
                    c.close()
                }
            }
        }
    }

    @Test
    fun `code refuse - appairage annule`() {
        val cam = FakeCamera(pairingCode = "1234")
        PtpIpSimulator(cam).use { sim ->
            runBlocking {
                withTimeout(10_000) {
                    val c = dial(sim.port)
                    assertFailsWith<PairingRefusedException> { NikonPairing.pair(c, { false }, {}) }
                    assertFalse(cam.paired)
                    c.close()
                }
            }
        }
    }
}
