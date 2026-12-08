package dev.zremote.camera

import kotlinx.coroutines.test.runTest
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FocusGapTest {
    /** Objectif simulé : mise au point [pos] (pas) ; une case est nette quand [pos] est à sa profondeur. */
    private class Lens(val depths: List<Int>, val dof: Double, val end: Int = 100_000) {
        var pos = 0
        val moves = mutableListOf<Int>()
        fun drive(s: Int): Boolean { moves += s; val to = pos + s; if (to !in -end..end) return false; pos = to; return true }
        fun cells() = DoubleArray(depths.size) { val x = (pos - depths[it]) / dof; 1000 * exp(-x * x) + 1 }
    }

    @Test
    fun `profondeur mesuree puis retour au depart`() = runTest {
        // Six cases nettes au départ (profondeur 0), les autres bien plus loin
        val lens = Lens(List(6) { 0 } + List(42) { 5_000 }, dof = 100.0)
        val r = FocusGap({ lens.drive(it) }, { lens.cells() }, sign = -1).run()!!
        assertTrue(r.depth in 80..90, "profondeur ${r.depth}")
        assertEquals((r.depth * FocusGap.OVERLAP).toInt().toDouble(), r.stepPerShot.toDouble(), 1.0)
        assertEquals(0, lens.pos, "retour au départ")
        assertTrue(lens.moves.dropLast(1).all { it < 0 }, "sonde dans le sens de la série")
    }

    @Test
    fun `grande profondeur atteinte en doublant le pas`() = runTest {
        val lens = Lens(List(48) { 0 }, dof = 300.0)
        val r = FocusGap({ lens.drive(it) }, { lens.cells() }, sign = 1).run()!!
        assertTrue(r.depth in 230..270, "profondeur ${r.depth}")
        assertEquals(0, lens.pos)
    }

    @Test
    fun `scene unie sans mesure ni deplacement`() = runTest {
        val lens = Lens(List(48) { 0 }, dof = 100.0)
        val r = FocusGap({ lens.drive(it) }, { DoubleArray(48) { 2.0 } }, sign = 1).run()
        assertNull(r)
        assertTrue(lens.moves.isEmpty())
    }

    @Test
    fun `butee pendant la sonde`() = runTest {
        val lens = Lens(List(48) { 0 }, dof = 1_000.0, end = 60)
        assertNull(FocusGap({ lens.drive(it) }, { lens.cells() }, sign = 1).run())
        assertEquals(0, lens.pos)
    }

    @Test
    fun `nombre de vues pour couvrir la plage`() {
        assertEquals(8, FocusGap.frames(1_000, 150))
        assertEquals(8, FocusGap.frames(-1_000, 150))
        assertEquals(2, FocusGap.frames(0, 10))
        assertEquals(500, FocusGap.frames(100_000, 1))
    }

    @Test
    fun `cases nettes d'une image`() {
        // Moitié gauche texturée, moitié droite unie
        val w = 64; val h = 48
        val img = Luma(w, h, IntArray(w * h) { i -> val x = i % w; val y = i / w; if (x < w / 2) (if ((x + y) % 2 == 0) 220 else 30) else 128 })
        val c = FocusGap.cells(img)
        val sharp = FocusGap.sharpCells(c)
        assertTrue(sharp.isNotEmpty() && sharp.all { it % FocusGap.COLS < FocusGap.COLS / 2 }, "cases $sharp")
    }
}
