package dev.zremote.camera

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SubjectTrackerTest {
    private val w = 160; private val h = 106

    /** Fond en dégradé doux, sujet en damier de 14 px centré en ([sx], [sy]) ; [gain] simule un changement d'exposition. */
    private fun frame(sx: Int?, sy: Int?, gain: Int = 0) = Luma(w, h, IntArray(w * h) { k ->
        val x = k % w; val y = k / w
        val bg = 60 + x / 4 + y / 6
        val v = if (sx != null && sy != null && abs(x - sx) <= 7 && abs(y - sy) <= 7) (if (((x - sx + 7) / 3 + (y - sy + 7) / 3) % 2 == 0) 230 else 20) else bg
        (v + gain).coerceIn(0, 255)
    })

    @Test
    fun `suit un sujet en mouvement, malgre l'exposition qui change`() {
        val t = SubjectTracker()
        assertTrue(t.start(frame(30, 40), 30f / w, 40f / h))
        var x = 30; var y = 40
        repeat(25) { k ->
            x += 4; y += if (k % 2 == 0) 1 else 0
            val hit = assertNotNull(t.update(frame(x, y, gain = if (k % 5 == 0) 15 else 0)), "image $k")
            assertTrue(abs(hit.nx * w - x) <= 1.5f && abs(hit.ny * h - y) <= 1.5f, "image $k : ${hit.nx * w}, ${hit.ny * h} au lieu de $x, $y")
        }
    }

    @Test
    fun `perdu quand le sujet disparait`() {
        val t = SubjectTracker()
        assertTrue(t.start(frame(80, 50), .5f, 50f / h))
        assertNotNull(t.update(frame(82, 50)))
        val gone = t.update(frame(null, null))
        assertTrue(gone == null || gone.predicted, "$gone")
    }
}
