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

class MergersTest {
    private val w = 240; private val h = 160

    /** Radiance de 0 à 2 (dégradé horizontal) avec une texture aléatoire, couleur légère. */
    private fun radiance(): FloatArray {
        val rnd = java.util.Random(3)
        val blocks = FloatArray((w / 4 + 1) * (h / 4 + 1)) { .6f + rnd.nextFloat() * .8f }
        return FloatArray(w * h) { k -> val x = k % w; val y = k / w; 1.5f * x / w * blocks[(y / 4) * (w / 4 + 1) + x / 4] }
    }

    private fun expose(rad: FloatArray, ev: Float, dx: Int = 0): IntArray = IntArray(w * h) { k ->
        val x = (k % w - dx).coerceIn(0, w - 1); val y = k / w
        val v = (rad[y * w + x] * ev * 255f).toInt().coerceIn(0, 255)
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }

    private fun clipped(px: IntArray, x0: Int, x1: Int) =
        (20 until h - 20).sumOf { y -> (x0 until x1).count { x -> val v = px[y * w + x] and 0xFF; v <= 2 || v >= 253 } }

    @Test
    fun `hdr garde les ombres et les hautes lumieres`() {
        val rad = radiance()
        val dark = expose(rad, .4f); val mid = expose(rad, 1f, dx = 2); val bright = expose(rad, 2.5f, dx = -1)
        val f = ExposureFusion(w, h)
        f.add(mid)
        val a1 = f.add(dark); val a2 = f.add(bright)
        assertEquals(-2f, a1.dx, .75f, "$a1"); assertEquals(-3f, a2.dx, .75f, "$a2")
        val out = f.result()
        val c = clipped(out, 20, w - 20)
        for (one in listOf(mid, bright)) assertTrue(c * 3 < clipped(one, 20, w - 20), "écrêtés : fusion $c, vue ${clipped(one, 20, w - 20)}")
        // Ombres relevées par rapport à la vue sombre
        fun mean(px: IntArray) = (20 until h - 20).sumOf { y -> (20 until 80).sumOf { x -> px[y * w + x] and 0xFF } }
        assertTrue(mean(out) > mean(dark) * 3 / 2, "ombres ${mean(out)} / ${mean(dark)}")
        // Ordre des tons conservé : la moitié droite reste plus claire que la gauche
        val left = (0 until h).sumOf { y -> (20 until 100).sumOf { x -> out[y * w + x] and 0xFF } }
        val right = (0 until h).sumOf { y -> (140 until 220).sumOf { x -> out[y * w + x] and 0xFF } }
        assertTrue(right > left)
    }

    @Test
    fun `hdr anti-fantome - la zone mobile vient de la vue centrale`() {
        val rad = radiance()
        val mid = expose(rad, 1f)
        // Vue claire où un sujet (damier bien exposé) est apparu
        val bright = expose(rad, 1.6f).also { px ->
            for (y in 60 until 90) for (x in 40 until 70) { val v = if ((x / 2 + y / 2) % 2 == 0) 68 else 188; px[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        }
        fun err(out: IntArray) = (66 until 84).sumOf { y -> (46 until 64).sumOf { x -> abs((out[y * w + x] and 0xFF) - (mid[y * w + x] and 0xFF)) } } / (18.0 * 18)
        val clean = ExposureFusion(w, h).apply { add(mid); add(bright) }.result()
        val plain = ExposureFusion(w, h, deghost = false).apply { add(mid); add(bright) }.result()
        assertTrue(err(clean) < 3, "anti-fantôme : ${err(clean)}")
        assertTrue(err(plain) > 15, "sans : ${err(plain)}")
        // Hors du sujet, la vue claire compte toujours
        fun mean(px: IntArray) = (20 until 50).sumOf { y -> (140 until 200).sumOf { x -> px[y * w + x] and 0xFF } }
        assertTrue(mean(clean) != mean(mid))
    }

    @Test
    fun `nd virtuel efface ce qui bouge et compense le bouge`() {
        val rnd = java.util.Random(5)
        val base = IntArray(w * h) { rnd.nextInt(180) + 40 }
        val f = Averager(w, h)
        repeat(8) { i ->
            val dx = listOf(0, 1, -1, 2, 0, -2, 1, 0)[i]
            // Un « passant » (carré blanc) à une place différente à chaque vue
            f.add(IntArray(w * h) { k ->
                val x = k % w; val y = k / w
                val v = if (x in 20 + i * 25 until 32 + i * 25 && y in 60 until 72) 255 else base[y * w + (x - dx).coerceIn(0, w - 1)]
                (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            })
        }
        val out = f.result()
        var e = 0L; var n = 0
        for (y in 10 until h - 10) for (x in 10 until w - 10) { e += abs((out[y * w + x] and 0xFF) - base[y * w + x]); n++ }
        assertTrue(e.toFloat() / n < 14f, "écart moyen ${e.toFloat() / n}")
        // Le passant n'apparaît qu'à 1/8 : au plus ~30 niveaux au-dessus du fond
        for (y in 62 until 70) assertTrue((out[y * w + 26] and 0xFF) - base[y * w + 26] < 40)
    }
}
