package dev.zremote.camera

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimelapseTest {
    @BeforeTest fun fr() { Tr.override = "fr" }
    @AfterTest fun reset() { Tr.override = null }

    @Test
    fun `par durees - intervalle et nombre de vues`() {
        val s = TimelapseSetup(eventMin = 60, videoS = 10, fps = 25)     // 3600 s / 250 images
        assertEquals(14.4, s.intervalS, 1e-9)
        assertEquals(250, s.count)
        assertEquals(10.0, s.videoLengthS!!, 1e-9)
        assertEquals(IntervalPlan(14_400, 250, 0), s.plan())
        assertEquals(1.0, TimelapseSetup(10, 60, 30).intervalS, 1e-9)   // au moins 1 s
    }

    @Test
    fun `intervalle a la main - la video en decoule`() {
        val s = TimelapseSetup(60, 10, 25).nudged(+1)                     // 14,4 s → 15 s
        assertEquals(15.0, s.intervalS, 1e-9)
        assertEquals(240, s.count)
        assertEquals(9.6, s.videoLengthS!!, 1e-9)
        assertEquals(12.0, TimelapseSetup(60, 10, 25).nudged(-1).intervalS, 1e-9)
        assertEquals(600.0, TimelapseSetup(manualS = 600.0).nudged(+1).intervalS, 1e-9)   // en butée
    }

    @Test
    fun `sans fin`() {
        val s = TimelapseSetup(eventMin = 0)
        assertEquals(5.0, s.intervalS, 1e-9)
        assertEquals(0, s.count)
        assertNull(s.videoLengthS)
    }

    @Test
    fun `pose trop longue - rouge avec l'intervalle mini`() {
        assertEquals(16, TimelapseSetup.minIntervalS(15.0, false))
        assertEquals(31, TimelapseSetup.minIntervalS(15.0, true))
        val c = TimelapseSetup.checks(14.4, 15.0, false, 1L, false, true).single()
        assertEquals("tl_interval", c.key)
        assertEquals(CheckLevel.BLOCKING, c.level)
        assertTrue("16" in c.detail && "16" in c.fix!!, c.detail)
        assertTrue(TimelapseSetup.checks(20.0, 15.0, false, 1L, false, true).isEmpty())
    }

    @Test
    fun `mode A - orange scintillement, suit la lumiere propose`() {
        val c = TimelapseSetup.checks(5.0, null, false, 3L, false, true).single()
        assertEquals(CheckLevel.ADJUSTED, c.level)
        assertTrue("A" in c.title && c.fix != null, c.title)
        assertTrue(TimelapseSetup.checks(5.0, null, false, 3L, true, true).isEmpty())   // suit la lumière : passe en M
        val refused = TimelapseSetup.checks(5.0, null, false, 3L, true, false).single()
        assertEquals(CheckLevel.BLOCKING, refused.level)
        assertTrue(refused.override != null)
    }

    @Test
    fun `lignes de l'outil en tete du controle`() {
        val extra = TimelapseSetup.checks(5.0, null, false, 3L, false, true)
        val p = Preflight.evaluate("Timelapse", SeriesPlan(100, 600_000), null, 80, extra = extra)
        assertEquals("tl_follow", p.checks.first().key)
        assertTrue(p.needsSheet)
    }
}
