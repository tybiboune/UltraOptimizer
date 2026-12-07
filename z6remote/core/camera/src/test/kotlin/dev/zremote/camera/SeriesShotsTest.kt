package dev.zremote.camera

import dev.zremote.ptp.Resp
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SeriesShotsTest {
    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    @Test
    fun `vue reussie du premier coup`() = runBlocking {
        var calls = 0
        assertEquals("ok", retryOnce(0, 9, retryDelayMs = 1) { calls++; "ok" })
        assertEquals(1, calls)
    }

    @Test
    fun `un echec puis reussite - la serie continue`() = runBlocking {
        var calls = 0
        assertEquals("ok", retryOnce(4, 9, retryDelayMs = 1) { if (calls++ == 0) error("occupé") else "ok" })
        assertEquals(2, calls)
    }

    @Test
    fun `deux echecs - arret avec resume exact`() = runBlocking {
        var calls = 0
        val e = assertFailsWith<SeriesStopped> {
            retryOnce(5, 9, retryDelayMs = 1) { calls++; throw PtpResponseException(Resp.STORE_FULL, 0x9207) }
        }
        assertEquals(2, calls)
        assertEquals("5/9 vues — arrêt : carte pleine", e.message)
    }

    @Test
    fun `annulation - pas de nouvel essai`() = runBlocking {
        var calls = 0
        assertFailsWith<CancellationException> { retryOnce(0, 3, retryDelayMs = 1) { calls++; throw CancellationException("stop") } }
        assertEquals(1, calls)
    }

    @Test
    fun `raisons lisibles`() {
        assertEquals("liaison perdue", failureReason(NotConnectedException()))
        assertEquals("carte verrouillée ou protégée", failureReason(PtpResponseException(Resp.STORE_READ_ONLY, 0x9207)))
    }
}
