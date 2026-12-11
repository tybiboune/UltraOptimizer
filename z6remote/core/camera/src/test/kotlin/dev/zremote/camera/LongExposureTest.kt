package dev.zremote.camera

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LongExposureTest {
    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    @Test
    fun `saisie libre`() {
        assertEquals(150, LongExposure.parse("2:30"))
        assertEquals(5400, LongExposure.parse("90"))           // minutes
        assertEquals(3900, LongExposure.parse("1:05:00"))
        assertEquals(45, LongExposure.parse(" 0:45 "))
        assertNull(LongExposure.parse("2:75"))
        assertNull(LongExposure.parse("abc"))
        assertNull(LongExposure.parse("0"))
        assertNull(LongExposure.parse("500"))                  // au-delà de 4 h
    }

    @Test
    fun `durees lisibles`() {
        assertEquals("45 s", LongExposure.text(45))
        assertEquals("4 min", LongExposure.text(240))
        assertEquals("2 min 13", LongExposure.text(133))
        assertEquals("1 h 05", LongExposure.text(3900))
        assertEquals("1 h", LongExposure.text(3600))
        assertEquals("1:23", LongExposure.clock(83))
        assertEquals("1:00:05", LongExposure.clock(3605))
    }

    @Test
    fun `calcul filtre ND et pose cumulee`() {
        assertEquals(1024 / 60.0, LongExposure.withNd(1 / 60.0, 10), 1e-9)   // ND1000 : ≈ 17 s
        assertEquals(17, LongExposure.whole(LongExposure.withNd(1 / 60.0, 10)))
        assertEquals(1, LongExposure.whole(0.2))
        assertEquals(58, LongExposure.cumulativeCount(1800, 30))
        assertEquals(2, LongExposure.cumulativeCount(10, 30))
        assertTrue(LongExposure.bulb(31) && !LongExposure.bulb(30))
    }

    @Test
    fun `pose arretee - assombrissement et ligne du selecteur`() {
        assertEquals(1.0, LongExposure.shortfallEv(120_000, 240), 1e-9)
        assertEquals(0.0, LongExposure.shortfallEv(240_000, 240), 1e-9)
        assertEquals("0.8", LongExposure.ev(0.84))
        assertEquals("2", LongExposure.ev(2.02))
        assertTrue(LongExposure.checks(false).isEmpty())
        val c = LongExposure.checks(true).single()
        assertEquals(CheckLevel.BLOCKING, c.level)
        assertNotNull(c.override)
    }

    @Test
    fun `pose cumulee garde le plus clair, sans alignement`() {
        val a = IntArray(4) { 0xFF101010.toInt() }.also { it[1] = 0xFFFF0000.toInt() }
        val b = IntArray(4) { 0xFF101010.toInt() }.also { it[2] = 0xFF00FF00.toInt() }
        val l = Lighten(2, 2)
        l.add(a); val al = l.add(b)
        assertTrue(al.identity)
        val r = l.result()
        assertEquals(0xFFFF1010.toInt(), r[1])
        assertEquals(0xFF10FF10.toInt(), r[2])
        assertEquals(2, l.count)
    }
}
