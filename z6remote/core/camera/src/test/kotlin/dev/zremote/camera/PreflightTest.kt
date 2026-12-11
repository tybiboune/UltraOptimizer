package dev.zremote.camera

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreflightTest {
    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    private val sd = StorageSpace(1, "SD", 128_000_000_000, 6_200_000_000, 300)
    private fun eval(shots: Int?, hours: Double?, storage: List<StorageSpace>? = listOf(sd), battery: Int? = 80) =
        Preflight.evaluate("Timelapse", SeriesPlan(shots, hours?.let { (it * 3_600_000).toLong() }), storage, battery)

    @Test
    fun `tout bon - pas de feuille`() {
        val p = eval(120, 1.0)
        assertFalse(p.needsSheet)
        assertFalse(p.blocked)
        assertTrue("6.2" in p.checks.first { it.key == "card" }.title)
    }

    @Test
    fun `carte trop petite - averti et bloque`() {
        val p = eval(720, 1.0)
        val card = p.checks.first { it.key == "card" }
        assertEquals(CheckLevel.BLOCKING, card.level)
        assertTrue("720" in card.detail && "300" in card.detail, card.detail)
        assertTrue(p.blocked && p.needsSheet)
    }

    @Test
    fun `carte pleine - bloque meme sans fin`() {
        assertTrue(eval(null, null, listOf(sd.copy(freeImages = 0))).blocked)
        assertFalse(eval(null, null).blocked)
    }

    @Test
    fun `place inconnue - orange, pas de blocage`() {
        val p = eval(100, 1.0, storage = null)
        assertEquals(CheckLevel.ADJUSTED, p.checks.first { it.key == "card" }.level)
        assertTrue(p.needsSheet)
        assertFalse(p.blocked)
    }

    @Test
    fun `batterie trop courte - bloque, levee par c'est branche`() {
        val p = eval(100, 2.0, battery = 22)               // 22 % ≈ 1 h 28
        val b = p.checks.first { it.key == "battery" }
        assertEquals(CheckLevel.BLOCKING, b.level)
        assertTrue("1 h 28" in b.detail, b.detail)
        assertTrue(p.blocked)
        val ok = p.overridden("battery")
        assertFalse(ok.blocked)
        assertFalse(ok.needsSheet)
    }

    @Test
    fun `batterie presque vide - bloque meme sans duree`() {
        assertTrue(eval(3, null, battery = 8).blocked)
        assertFalse(eval(3, null, battery = 30).blocked)
        assertFalse(eval(3, null, battery = null).blocked)
    }

    @Test
    fun `duree lisible`() {
        assertEquals("45 min", Preflight.hours(0.75))
        assertEquals("1 h 10", Preflight.hours(70 / 60.0))
        assertEquals("5 h", Preflight.hours(5.0))
    }
}
