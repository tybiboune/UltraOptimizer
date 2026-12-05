package dev.zremote.camera

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FocusFusionTest {
    private val w = 240; private val h = 160

    /** Scène texturée non périodique (blocs de 3 px tirés au hasard, plus un dégradé), nette partout. */
    private fun scene(): IntArray {
        val rnd = java.util.Random(7)
        val blocks = IntArray((w / 3 + 1) * (h / 3 + 1)) { rnd.nextInt(200) }
        return IntArray(w * h) { k ->
            val x = k % w; val y = k / w
            val c = (blocks[(y / 3) * (w / 3 + 1) + x / 3] + x / 8).coerceIn(0, 255); (0xFF shl 24) or (c shl 16) or (c shl 8) or c
        }
    }

    /** Flou (moyenne 7×7) sauf dans la bande verticale [x0, x1[ ; puis grossissement [scale] autour du centre. */
    private fun shot(src: IntArray, x0: Int, x1: Int, scale: Float = 1f): IntArray {
        val blur = IntArray(w * h) { k ->
            val x = k % w; val y = k / w
            if (x in x0 until x1) src[k] else {
                var s = 0; var n = 0
                for (j in -3..3) for (i in -3..3) { val xx = (x + i).coerceIn(0, w - 1); val yy = (y + j).coerceIn(0, h - 1); s += src[yy * w + xx] and 0xFF; n++ }
                val c = s / n; (0xFF shl 24) or (c shl 16) or (c shl 8) or c
            }
        }
        if (scale == 1f) return blur
        // Point de la vue (x, y) = centre + (point de la scène − centre) × scale
        return IntArray(w * h) { k ->
            val x = k % w; val y = k / w
            val sx = (w / 2f + (x - w / 2f) / scale).toInt().coerceIn(0, w - 1); val sy = (h / 2f + (y - h / 2f) / scale).toInt().coerceIn(0, h - 1)
            blur[sy * w + sx]
        }
    }

    private fun err(a: IntArray, b: IntArray, x0: Int, x1: Int): Float {
        var s = 0L; var n = 0
        for (y in 20 until h - 20) for (x in x0 until x1) { s += abs((a[y * w + x] and 0xFF) - (b[y * w + x] and 0xFF)); n++ }
        return s.toFloat() / n
    }

    @Test
    fun `chaque zone vient de la vue ou elle est nette`() {
        val src = scene()
        val f = FocusFusion(w, h)
        f.add(shot(src, 0, 80)); f.add(shot(src, 80, 160)); f.add(shot(src, 160, 240))
        val out = f.result()
        val blurred = shot(src, 0, 0)
        for ((x0, x1) in listOf(10 to 70, 90 to 150, 170 to 230)) {
            val e = err(out, src, x0, x1)
            assertTrue(e < 4f, "zone $x0–$x1 : écart $e à la scène nette (flou : ${err(blurred, src, x0, x1)}) ${f.aligns}")
        }
    }

    @Test
    fun `respiration de l'objectif compensee`() {
        val src = scene()
        val f = FocusFusion(w, h)
        f.add(shot(src, 0, 120))
        val al = f.add(shot(src, 120, 240, scale = 1.02f))
        assertEquals(1.02f, al.scale, .003f)
        assertTrue(abs(al.dx) < 1f && abs(al.dy) < 1f, "$al")
        assertTrue(err(f.result(), src, 140, 220) < 12f, "zone grossie : ${err(f.result(), src, 140, 220)}")
    }
}
