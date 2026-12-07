package dev.zremote.camera

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BracketSetupTest {
    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    private val m = BracketBase(manual = true, shutterS = 1.0 / 125)
    private val a = BracketBase(manual = false)

    @Test
    fun `combinaisons barrees avec la raison`() {
        assertNull(BracketSetup.invalid(5, 2.0, a))                       // ±4 IL
        assertTrue("±5" in BracketSetup.invalid(7, 2.0, a)!!)             // ±6 IL
        val set = BracketSetup.invalid(5, 1.0, BracketBase(false, compEv = 3.0))!!
        assertTrue("déjà +3" in set, set)                                  // 3 + 2 > 5
        assertNull(BracketSetup.invalid(5, 1.0, BracketBase(false, compEv = -3.0)))
        assertTrue("1/16000" in BracketSetup.invalid(9, 3.0, m)!!)        // 1/125 × 2^-12
        assertTrue("15 min" in BracketSetup.invalid(9, 3.0, BracketBase(true, 8.0))!!)
        assertNull(BracketSetup.invalid(3, 1.0, BracketBase(true, 8.0)))
    }

    @Test
    fun `hdr auto d'apres la dynamique`() {
        assertEquals(BracketPlan(3, 2.0 / 3), BracketSetup.autoPick(9.0, m))
        assertEquals(BracketPlan(3, 1.0), BracketSetup.autoPick(12.0, m))
        assertEquals(BracketPlan(5, 1.0), BracketSetup.autoPick(14.0, m))
        assertEquals(BracketPlan(7, 1.0), BracketSetup.autoPick(15.0, m))
        assertEquals(BracketPlan(7, 2.0), BracketSetup.autoPick(20.0, m))
        assertEquals(BracketPlan(9, 1.0), BracketSetup.autoPick(20.0, a))   // en A, 7 × 2 et 5 × 3 (±6 IL) dépassent ±5 IL
    }

    @Test
    fun `conseil reduit par la correction deja reglee`() {
        val base = BracketBase(false, compEv = 3.0)
        val p = BracketSetup.autoPick(15.0, base)                           // voulu 7 × 1 (±3) : 3 + 3 > 5
        assertEquals(BracketPlan(5, 1.0), p)
        assertTrue(BracketSetup.limited(15.0, base))
        assertFalse(BracketSetup.limited(15.0, a))
    }

    @Test
    fun `reglage manuel ramene dans le possible`() {
        assertEquals(BracketPlan(9, 0.5), BracketSetup.fit(BracketPlan(9, 1.0), BracketBase(false, compEv = 3.0)))   // ±2 IL
        assertEquals(BracketPlan(5, 1.0), BracketSetup.fit(BracketPlan(5, 1.0), a))
    }

    @Test
    fun `dynamique mesuree sur l'histogramme`() {
        fun hist(vararg bins: Pair<Int, Int>): Histogram {
            val l = IntArray(256); bins.forEach { (v, k) -> l[v] += k }
            return Histogram(IntArray(256), IntArray(256), IntArray(256), l, l.sum())
        }
        val flat = BracketSetup.sceneEv(hist(60 to 500, 120 to 500, 200 to 500))
        assertTrue(flat < 10, "$flat")
        val window = BracketSetup.sceneEv(hist(2 to 300, 40 to 300, 120 to 400, 255 to 200))   // bouché et brûlé
        assertTrue(window > 13, "$window")
        assertEquals(BracketSetup.ONE_SHOT_EV, BracketSetup.sceneEv(hist()))
    }

    @Test
    fun `ecarts lisibles et ligne du selecteur`() {
        assertEquals("+3", BracketSetup.ev(3.0))
        assertEquals("−1 ⅓", BracketSetup.ev(-4.0 / 3))
        assertEquals("+⅔", BracketSetup.ev(2.0 / 3))
        assertEquals("0", BracketSetup.ev(0.0))
        assertTrue(BracketSetup.checks(false).isEmpty())
        val c = BracketSetup.checks(true).single()
        assertEquals(CheckLevel.BLOCKING, c.level)
        assertNotNull(c.override)
        assertEquals(15.0, BracketSetup.coveredEv(BracketPlan(5, 1.25)), 1e-9)
    }
}
