package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LpSetupTest {
    private fun square(size: Float) = LightDrawing(listOf(listOf(LpPoint(.5f - size / 2, .5f - size / 2, 0), LpPoint(.5f + size / 2, .5f + size / 2, 1_000))), 1.5f)

    @Test
    fun `distance d'apres la focale et la figure`() {
        // Figure sur la moitié de la largeur (18 mm du capteur), 2 m dans la scène, à 24 mm : 2,67 m
        assertEquals(2.0 * 24 / 18, LpSetup.distanceM(square(.5f), 2.0, 24.0)!!, 1e-6)
        // Focale double : deux fois plus loin
        assertEquals(2.0 * 48 / 18, LpSetup.distanceM(square(.5f), 2.0, 48.0)!!, 1e-6)
        assertNull(LpSetup.distanceM(LightDrawing(emptyList()), 2.0, 24.0))
        assertNull(LpSetup.distanceM(square(.5f), 2.0, null))
        // Geste du pinceau : 70° à bras tendu, 0,69 m environ
        assertEquals(0.688, LpSetup.brushSceneM(70), 0.005)
    }

    @Test
    fun `fond mesure, trop clair, reglage propose`() {
        // Visée à 1/60 s, ISO 400, f/4, fond moyen 60 : pose de 20 s à ISO 100, f/8 → bien trop clair
        val level = LpSetup.background(60.0, 1 / 60.0, 400.0, 4.0, 20.0, 100.0, 8.0)
        assertTrue(level > LpSetup.BACKGROUND_LIMIT)
        assertTrue(LpSetup.overEv(level) > 1)
        // Nuit noire : fond sombre, rien à faire
        val night = LpSetup.background(3.0, 1 / 15.0, 6400.0, 2.8, 20.0, 100.0, 8.0)
        assertEquals(0.0, LpSetup.overEv(night))
        // Deux IL de trop à ISO 400, f/8 : ISO 100 (ouverture gardée)
        assertEquals(100 to 8.0, LpSetup.darker(400, 8.0, 2.0, listOf(100, 200, 400, 800), listOf(5.6, 8.0, 11.0, 16.0)))
        // Trois IL de trop à ISO 200 : ISO 100 et f/16 (exactement trois IL)
        assertEquals(100 to 16.0, LpSetup.darker(200, 8.0, 3.0, listOf(100, 200, 400, 800), listOf(5.6, 8.0, 11.0, 16.0)))
    }

    @Test
    fun `torche reperee dans la visee`() {
        val w = 80; val h = 60
        // Nuit : fond sombre, la torche en (60, 15)
        val night = Luma(w, h, IntArray(w * h) { i -> val x = i % w; val y = i / w; if (x in 59..61 && y in 14..16) 255 else 20 + (i % 7) })
        val p = TorchSpot.find(night)!!
        assertEquals(60.5f / w, p.first, 0.01f); assertEquals(15.5f / h, p.second, 0.01f)
        assertNull(TorchSpot.find(Luma(w, h, IntArray(w * h) { 25 })), "rien de clair")
        assertNull(TorchSpot.find(Luma(w, h, IntArray(w * h) { i -> if (i % w < 40) 250 else 30 })), "fenêtre éclairée")
    }

    @Test
    fun `vue test, trace mesuree et reglage`() {
        val w = 100; val h = 60
        fun trace(v: Int) = Luma(w, h, IntArray(w * h) { i -> if (i / w == 30) v else 12 })
        assertNull(LightTrace.measure(Luma(w, h, IntArray(w * h) { 12 })))
        val faint = LightTrace.measure(trace(120))!!
        assertTrue(LightTrace.correction(faint) > 1.5)
        assertEquals(-2.0, LightTrace.correction(LightTrace.measure(trace(255))!!))
        assertEquals(0.0, LightTrace.correction(LightTrace.measure(trace(230))!!))
        // Deux IL de plus à ISO 100, f/8 : ISO 400 (ouverture gardée)
        assertEquals(400 to 8.0, LpSetup.nearest(100, 8.0, 2.0, LpSetup.ISOS, LpSetup.APERTURES))
        // Un IL de moins à ISO 100, f/8 : f/11
        assertEquals(100 to 11.0, LpSetup.nearest(100, 8.0, -1.0, LpSetup.ISOS, LpSetup.APERTURES))
    }
}
