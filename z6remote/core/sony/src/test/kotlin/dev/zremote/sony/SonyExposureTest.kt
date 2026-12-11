package dev.zremote.sony

import dev.zremote.sony.SonyExposure.Exposure
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Modes simulés : choix d'ouverture, vitesse et ISO selon le mode et la lumière (RX10 IV, f/2.4–16). */
class SonyExposureTest {
    private val sim = Rx10Simulator(manual = true).also { it.stop() }
    private val c = SonyExposure.Choices(sim.fCandidates.map { it.toDouble() }, sim.shutterCandidates.mapNotNull(SonyExposure::seconds),
        sim.isoCandidates.mapNotNull { it.toIntOrNull() })
    private val now = Exposure(4.0, 1 / 125.0, 100)
    private val safe = SonyExposure.safeShutter(0)   // 24 mm : 1/60

    private fun plan(mode: Long, ev: Double, at: Exposure = now, autoIso: Boolean = true, choices: SonyExposure.Choices = c) =
        SonyExposure.plan(mode, ev, at, choices, autoIso, safe).also { assertTrue(abs(it.ev100 - ev) <= 0.5 || mode == SonyExposure.M, "$mode $ev → $it (${it.ev100})") }

    @Test fun `P - plein soleil, ISO de base, ouverture moyenne et vitesse rapide`() {
        val e = plan(SonyExposure.P, 15.0)
        assertEquals(100, e.iso); assertTrue(e.f in 5.0..8.0, "$e"); assertTrue(e.t <= 1 / 500.0, "$e")
    }

    @Test fun `P - faible lumiere, grande ouverture, vitesse de securite puis l'ISO monte`() {
        val e = plan(SonyExposure.P, 5.0)
        assertEquals(2.4, e.f); assertTrue(e.t <= 1 / 50.0, "$e"); assertTrue(e.iso >= 800, "$e")
    }

    @Test fun `A - l'ouverture choisie reste, vitesse et ISO suivent`() {
        val e = plan(SonyExposure.A, 12.0, now.copy(f = 8.0))
        assertEquals(8.0, e.f); assertEquals(100, e.iso); assertTrue(abs(e.t - 1 / 60.0) < 0.004, "$e")
        val dim = plan(SonyExposure.A, 6.0, now.copy(f = 8.0))
        assertEquals(8.0, dim.f); assertTrue(dim.iso > 100 && dim.t <= 1 / 50.0, "$dim")
    }

    @Test fun `S - la vitesse choisie reste, l'ouverture puis l'ISO suivent`() {
        val e = plan(SonyExposure.S, 10.0, now.copy(t = 1 / 1000.0))
        assertEquals(1 / 1000.0, e.t); assertEquals(2.4, e.f); assertTrue(e.iso in 500..800, "$e")
        val bright = plan(SonyExposure.S, 14.0, now.copy(t = 1 / 1000.0))
        assertEquals(100, bright.iso); assertTrue(bright.f in 3.2..4.5, "$bright")
    }

    @Test fun `ISO auto coupe - l'ISO choisie reste`() {
        val e = plan(SonyExposure.P, 9.0, now.copy(iso = 400), autoIso = false)
        assertEquals(400, e.iso)
    }

    @Test fun `programmes sujets - portrait ouvert, paysage f8, macro f5_6, sport rapide, nuit lente`() {
        val portrait = plan(SonyExposure.PORTRAIT, 14.0)
        assertEquals(2.4, portrait.f); assertTrue(portrait.iso <= 160, "$portrait")
        val landscape = plan(SonyExposure.LANDSCAPE, 14.0)
        assertEquals(8.0, landscape.f); assertEquals(100, landscape.iso)
        assertEquals(5.6, plan(SonyExposure.MACRO, 14.0).f)
        val sport = plan(SonyExposure.SPORT, 11.0)
        assertTrue(sport.t <= 1 / 1000.0, "$sport"); assertEquals(2.4, sport.f)
        val night = plan(SonyExposure.NIGHT, 3.0)
        assertTrue(night.t > 1 / 60.0 && night.t <= 1 / 8.0, "$night"); assertTrue(night.iso <= 3200, "$night")
        // Paysage : ISO plafonnée plus bas, la vitesse s'allonge avant
        assertTrue(plan(SonyExposure.LANDSCAPE, 4.0).iso <= 1600)
    }

    @Test fun `trop de lumiere - on ferme puis la vitesse plafonne`() {
        val e = plan(SonyExposure.PORTRAIT, 20.0)
        assertEquals(100, e.iso); assertTrue(e.f > 2.4, "$e")
    }

    @Test fun `ouverture a la bague - seuls vitesse et ISO bougent`() {
        val ring = c.copy(fs = emptyList())
        val e = plan(SonyExposure.P, 11.0, now.copy(f = 5.6), choices = ring)
        assertEquals(5.6, e.f)
        assertEquals(now, SonyExposure.plan(SonyExposure.M, 3.0, now, c, true, safe))
    }

    @Test fun `vitesse de securite selon la focale`() {
        assertEquals(1 / 60.0, SonyExposure.safeShutter(0))
        assertTrue(SonyExposure.safeShutter(100) < 1 / 70.0)
    }

    @Test fun `mesure - gris moyen, une IL de plus, image ecretee, grille depuis des pixels`() {
        assertTrue(abs(SonyExposure.offset(FloatArray(64) { 0.18f })!!) < 0.01)
        assertTrue(abs(SonyExposure.offset(FloatArray(64) { 0.36f })!! - 1) < 0.01)
        assertTrue(SonyExposure.offset(FloatArray(64) { 1f })!! >= 3.5)
        assertEquals(null, SonyExposure.offset(FloatArray(10)))
        // Centre plus clair que les bords : la mesure pondérée au centre penche vers le centre
        val spot = FloatArray(64) { i -> if (i / 8 in 3..4 && i % 8 in 3..4) 0.72f else 0.18f }
        assertTrue(SonyExposure.offset(spot, SonyExposure.PORTRAIT)!! > SonyExposure.offset(spot, SonyExposure.P)!!)
        val grey = 118 or (118 shl 8) or (118 shl 16)
        val g = SonyExposure.grid(IntArray(40 * 30) { grey }, 40, 30)
        assertEquals(64, g.size); assertTrue(g.all { abs(it - 0.18f) < 0.01f }, g.joinToString())
    }

    @Test fun `vitesses Sony en secondes`() {
        assertEquals(1 / 250.0, SonyExposure.seconds("1/250")); assertEquals(2.5, SonyExposure.seconds("2.5\""))
        assertEquals(null, SonyExposure.seconds("BULB"))
    }
}
