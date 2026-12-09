package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoupeTest {
    @Test
    fun crans() {
        assertEquals(2L, Loupe.next(0L, 1))
        assertEquals(6L, Loupe.next(4L, 1))
        assertNull(Loupe.next(7L, 1), "200 % : déjà au plus fort")
        assertEquals(0L, Loupe.next(2L, -1))
        assertNull(Loupe.next(0L, -1), "vue entière : déjà au plus faible")
        // Boîtier limité à 100 % : 200 % n'est jamais proposé, la vue entière toujours
        assertEquals(6L, Loupe.next(4L, 1, listOf(2L, 4L, 6L)))
        assertNull(Loupe.next(6L, 1, listOf(2L, 4L, 6L)))
        assertEquals(0L, Loupe.next(2L, -1, listOf(2L, 6L)))
        // Valeurs inconnues ignorées
        assertEquals(6L, Loupe.next(0L, 1, listOf(6L, 9L)))
    }

    @Test
    fun loupeDuTelephone() {
        assertEquals(1f, Loupe.phoneScale(0L))
        assertEquals(3f, Loupe.phoneScale(Loupe.CHECK))
        // Fenêtre centrée sur le point, bornée à l'image
        val (x, y) = Loupe.window(0.5f, 0.5f, 2f)
        assertEquals(0.25f, x, 1e-5f); assertEquals(0.25f, y, 1e-5f)
        val (bx, by) = Loupe.window(0.02f, 0.99f, 4f)
        assertEquals(0f, bx, 1e-5f); assertEquals(0.75f, by, 1e-5f)
        // Toucher le milieu de la fenêtre = le centre demandé ; le coin = le coin de la fenêtre
        val (mx, my) = Loupe.toImage(0.5f, 0.5f, 0.6f, 0.4f, 4f)
        assertEquals(0.6f, mx, 1e-5f); assertEquals(0.4f, my, 1e-5f)
        val (cx, cy) = Loupe.toImage(0f, 0f, 0.6f, 0.4f, 4f)
        assertEquals(0.475f, cx, 1e-5f); assertEquals(0.275f, cy, 1e-5f)
        val a = Loupe.phoneArea(0.5f, 0.5f, 2f)
        assertEquals(Loupe.Area(0.25f, 0.25f, 0.5f, 0.5f), a)
        assertEquals(0.125f, Loupe.clampCenter(0f, 4f), 1e-5f)
    }

    @Test
    fun zoomDuBoitier() {
        // Image entière 6000 x 4000, zone affichée 1500 x 1000 centrée sur (3000, 2000)
        val s = LvSpace(6000, 4000, 1500, 1000, 3000, 2000)
        // Le doigt va à droite : l'image suit, la zone vue part à gauche
        assertEquals(2700 to 2000, Loupe.pan(s, 0.2f, 0f))
        assertEquals(3000 to 2100, Loupe.pan(s, 0f, -0.1f))
        // Glissements enchaînés depuis le dernier centre demandé (la visée suit en retard)
        assertEquals(2400 to 2000, Loupe.pan(s, 0.2f, 0f, 2700 to 2000))
        // Bornée à l'image
        assertEquals(0 to 3999, Loupe.pan(s, 5f, -5f))
        assertEquals(Loupe.Area(0.375f, 0.375f, 0.25f, 0.25f), Loupe.area(s))
    }

    @Test
    fun bagueEtVolume() {
        assertTrue(Loupe.ringRate(50f) < Loupe.ringRate(300f), "lent : pas plus fins")
        assertTrue(Loupe.ringRate(300f) < Loupe.ringRate(2000f), "rapide : grands pas")
        assertEquals(40, Loupe.volumeSteps(far = true, repeat = false))
        assertEquals(-200, Loupe.volumeSteps(far = false, repeat = true))
    }
}
