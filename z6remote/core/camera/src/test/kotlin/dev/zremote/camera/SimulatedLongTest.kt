package dev.zremote.camera

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SimulatedLongTest {
    @Test
    fun `effet de 30 s - ISO baissee puis ouverture fermee`() {
        // 1/125 à ISO 400, f/8 : 4 vues de ~7,2 s voulues, soit ~9,8 IL à retirer ; ISO 100 (2 IL) puis f/16 (2 IL)
        val p = SimulatedLong.plan(30, 1.0 / 125, 400, 8.0)
        assertEquals(100, p.iso)
        assertEquals(16.0, p.fNumber!!, 1e-6)
        assertEquals(16.0 / 125, p.shutterS!!, 1e-9)                  // 4 IL de plus que 1/125
        assertEquals(SimulatedLong.frames(30, 16.0 / 125), p.frames)
        assertEquals(63, p.frames)
        assertTrue(SimulatedLong.plan(60, 1.0 / 125, 400, 8.0).frames > 64)   // plus de plafond à 64
        assertTrue(p.coverage!! < 0.5)
        assertEquals(6, p.ndStops)                                    // 7,2 s / 0,128 s : 5,8 IL
        assertEquals("ND64", p.nd)
    }

    @Test
    fun `lumiere douce - l'ISO suffit, pas de filtre`() {
        val p = SimulatedLong.plan(10, 1.0, 400, 8.0)
        val want = SimulatedLong.wantedShutter(10)                    // (10 - 3 × 0,35) / 4
        assertEquals(2.2375, want, 1e-9)
        assertEquals(want, p.shutterS!!, 1e-9)
        assertEquals(8.0, p.fNumber!!, 1e-9)                          // ouverture inchangée
        assertTrue(abs(p.iso!! - 400 * 1.0 / want) < 1, "${p.iso}")
        assertEquals(4, p.frames)
        assertEquals(0, p.ndStops)
        assertNull(p.nd)
    }

    @Test
    fun `scene sombre - ISO montee, vitesse raccourcie`() {
        val p = SimulatedLong.plan(5, 4.0, 200, 4.0)
        val want = SimulatedLong.wantedShutter(5)
        assertEquals(want, p.shutterS!!, 1e-9)
        assertEquals((200 * 4.0 / want).toInt().toDouble(), p.iso!!.toDouble(), 1.0)
        // Plafond d'ISO : la vitesse reste plus longue que voulue, moins de vues
        val dark = SimulatedLong.plan(5, 30.0, 3200, 4.0)
        assertEquals(6400, dark.iso)
        assertEquals(15.0, dark.shutterS!!, 1e-9)
        assertEquals(2, dark.frames)
    }

    @Test
    fun `effets courts - deux vues, exposition illisible`() {
        assertEquals((1 - 0.35) / 2, SimulatedLong.wantedShutter(1), 1e-9)
        assertEquals(2, SimulatedLong.frames(1, SimulatedLong.wantedShutter(1)))
        val blind = SimulatedLong.plan(10, null, null, null)
        assertNull(blind.shutterS)
        assertEquals(20, blind.frames)
        assertEquals((120 - 1.05) / 4, SimulatedLong.wantedShutter(120), 1e-9)
    }

    @Test
    fun `vues gardees pour la mediane`() {
        assertEquals(listOf(0, 1, 2), SimulatedLong.medianPick(3))
        val p = SimulatedLong.medianPick(100)
        assertEquals(9, p.size)
        assertEquals(0, p.first()); assertEquals(99, p.last())
    }

    @Test
    fun `mediane - le passant disparait entierement`() {
        val w = 96; val h = 64
        val rnd = java.util.Random(3)
        val base = IntArray(w * h) { rnd.nextInt(180) + 40 }
        val m = MedianStack(w, h)
        repeat(5) { i ->
            m.add(IntArray(w * h) { k ->
                val x = k % w; val y = k / w
                val v = if (x in 10 + i * 16 until 20 + i * 16 && y in 20 until 30) 255 else base[k]
                (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            })
        }
        assertEquals(5, m.count)
        val out = m.result()
        for (y in 20 until 30) for (x in 10 until 84) assertTrue(abs(base[y * w + x] - (out[y * w + x] and 0xFF)) <= 3, "($x, $y)")
    }
}
