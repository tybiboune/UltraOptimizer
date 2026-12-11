package dev.zremote.camera

import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.exp
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NightAidsTest {
    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    private val w = 160; private val h = 120
    private val stars = listOf(30 to 30, 100 to 40, 60 to 90, 130 to 100, 20 to 100)

    /** Ciel sombre et étoiles gaussiennes d'écart type [sigma] (même énergie). */
    private fun sky(sigma: Double): IntArray = IntArray(w * h) { k ->
        val x = k % w; val y = k / w
        var v = 12.0
        for ((sx, sy) in stars) { val d2 = ((x - sx) * (x - sx) + (y - sy) * (y - sy)).toDouble(); v += 900.0 / (sigma * sigma) * exp(-d2 / (2 * sigma * sigma)) }
        val c = v.toInt().coerceIn(0, 255)
        (0xFF shl 24) or (c shl 16) or (c shl 8) or c
    }

    @Test
    fun `etoile nette plus haute que floue`() {
        val sharp = StarSharpness.score(sky(0.8), w, h)
        val soft = StarSharpness.score(sky(2.5), w, h)
        assertTrue(sharp > soft * 2, "$sharp / $soft")
        assertEquals(0.0, StarSharpness.score(IntArray(w * h) { 0xFF101010.toInt() }, w, h))
    }

    @Test
    fun `point sur l'infini - butee puis meilleur pas vers le proche`() = runBlocking {
        val end = 10_000; val best = end - 7 * 40
        var p = 5_000
        val f = InfinityFocus(
            drive = { s -> val to = (p + s).coerceIn(0, end); if (to == p) false else { p = to; true } },
            sharpness = { StarSharpness.score(sky(0.7 + abs(p - best) / 50.0), w, h) },
        )
        val r = f.run()
        assertTrue(r.found)
        assertTrue(abs(p - best) <= 40, "position $p, attendue $best")
        assertEquals(7, r.stepsFromEnd)
    }

    @Test
    fun `test haute iso - duree a chaque iso`() {
        assertEquals(256, IsoTest.seconds(51_200, 4.0, 800, 0.0))
        assertEquals(128, IsoTest.seconds(51_200, 4.0, 800, 1.0))      // essai trop clair d'1 IL : moitié moins
        val rows = IsoTest.rows(51_200, 4.0, 0.0)
        assertEquals(100 to 2048, rows.first())
        fun hist(v: Int) = Histogram(IntArray(256), IntArray(256), IntArray(256), IntArray(256).also { it[v] = 100 }, 100)
        assertEquals(0.0, IsoTest.errorEv(hist(IsoTest.TARGET)), 1e-9)
        assertTrue(IsoTest.errorEv(hist(30)) < -1)
        assertEquals("bien exposé", IsoTest.verdict(0.2))
        assertTrue("sombre" in IsoTest.verdict(-1.5))
    }

    @Test
    fun `nuit - visee sombre et soleil sous l'horizon`() {
        fun hist(v: Int) = Histogram(IntArray(256), IntArray(256), IntArray(256), IntArray(256).also { it[v] = 100 }, 100)
        assertTrue(Night.isNight(hist(10), -14.0))
        assertTrue(Night.isNight(hist(10), null))
        assertFalse(Night.isNight(hist(10), 5.0))
        assertFalse(Night.isNight(hist(120), -14.0))
        assertFalse(Night.isNight(null, -14.0))
        val c = Night.check(true, false, -14.0).single()
        assertEquals(CheckLevel.ADJUSTED, c.level)
        assertTrue("−14" in c.detail || "-14" in c.detail, c.detail)
        assertTrue(Night.check(true, true, -14.0).isEmpty())
    }
}
