package dev.zremote.camera

import dev.zremote.ptp.Resp
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SelfTimerTest {
    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    /** Boîtier factice : [focusResults] successifs (true : point trouvé), [fails] vues ratées d'affilée au départ. */
    private class Target(var focusResults: MutableList<Boolean> = mutableListOf(true), var fails: Int = 0, val clock: () -> Long) : TimerTarget {
        val log = mutableListOf<String>()
        override suspend fun focus(): Boolean { log += "af@${clock()}"; return focusResults.removeFirstOrNull() ?: false }
        override suspend fun shoot() {
            if (fails > 0) { fails--; log += "rate@${clock()}"; throw PtpResponseException(Resp.DEVICE_BUSY, 0x100E) }
            log += "vue@${clock()}"
        }
    }

    @Test
    fun `decompte puis 3 vues a 1 s, AF sur la premiere`() = runTest {
        val t = Target(clock = { currentTime })
        val ticks = mutableListOf<Int>()
        val shots = mutableListOf<Int>()
        assertTrue(SelfTimer.run(SelfTimerPlan(5, 3), t, { ticks += it }, { shots += it }))
        assertEquals(listOf(5, 4, 3, 2, 1, 0), ticks)
        assertEquals(listOf("af@5000", "vue@5000", "vue@6000", "vue@7000"), t.log)
        assertEquals(listOf(1, 2, 3), shots)
    }

    @Test
    fun `AF rate - un nouvel essai puis la vue part quoi qu'il arrive`() = runTest {
        val t = Target(mutableListOf(false, false), clock = { currentTime })
        assertFalse(SelfTimer.run(SelfTimerPlan(3, 1), t, {}))
        assertEquals(listOf("af@3000", "af@3000", "vue@3000"), t.log)
        val again = Target(mutableListOf(false, true), clock = { currentTime })
        assertTrue(SelfTimer.focusTwice(again))
    }

    @Test
    fun `AF en erreur compte comme un echec`() = runTest {
        val t = object : TimerTarget {
            var n = 0
            override suspend fun focus(): Boolean { n++; error("AF") }
            override suspend fun shoot() {}
        }
        assertFalse(SelfTimer.focusTwice(t))
        assertEquals(2, t.n)
    }

    @Test
    fun `premiere vue prise par le boitier - les suivantes seulement`() = runTest {
        val t = Target(clock = { currentTime })
        val ticks = mutableListOf<Int>()
        SelfTimer.run(SelfTimerPlan(10, 3), t, { ticks += it }, firstDone = true)
        assertTrue(ticks.isEmpty())
        assertEquals(listOf("vue@1000", "vue@2000"), t.log)
    }

    @Test
    fun `vue ratee deux fois - serie arretee avec le compte`() = runTest {
        val t = Target(fails = 1, clock = { currentTime })
        SelfTimer.run(SelfTimerPlan(3, 1), t, {})                     // un raté : nouvel essai, la vue passe
        assertEquals(listOf("af@3000", "rate@3000", "vue@4000"), t.log)
        val e = assertFailsWith<SeriesStopped> { SelfTimer.run(SelfTimerPlan(3, 3), Target(fails = 5, clock = { currentTime }), {}) }
        assertEquals(0, e.done)
        assertEquals(3, e.total)
    }

    @Test
    fun `delais du boitier`() {
        assertEquals(1L, SelfTimer.cameraDelayCode(5))
        assertEquals(3L, SelfTimer.cameraDelayCode(20))
        assertNull(SelfTimer.cameraDelayCode(3))                     // pas de 3 s sur le boîtier : décompte du téléphone
        assertEquals(5L, SelfTimer.cameraDelaySeconds(5))            // Z6 III : 0xD06A en secondes, pas de 3 s
        assertEquals(20L, SelfTimer.cameraDelaySeconds(20))
        assertNull(SelfTimer.cameraDelaySeconds(3))
        assertTrue(SelfTimer.DELAYS.all { it == 3 || SelfTimer.cameraDelayCode(it) != null })
    }

    @Test
    fun `verdict du decompte du boitier`() {
        assertEquals(Verdict.YES, SelfTimer.verdict(2_400, 600).verdict)
        assertEquals(Verdict.NO, SelfTimer.verdict(700, 600).verdict)
        assertEquals(Verdict.NO, SelfTimer.verdict(null, 600).verdict)
        assertTrue("2400" in SelfTimer.verdict(2_400, 600).detail)
    }
}
