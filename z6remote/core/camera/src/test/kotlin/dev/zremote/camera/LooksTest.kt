package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.math.min

class LooksTest {
    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun r(c: Int) = (c shr 16) and 0xFF
    private fun g(c: Int) = (c shr 8) and 0xFF
    private fun b(c: Int) = c and 0xFF

    /** Dégradé horizontal gris, du noir au blanc, avec une touche de couleur. */
    private fun ramp(w: Int, h: Int) = IntArray(w * h) { i -> val x = i % w; val v = x * 255 / (w - 1); argb(v, (v * 9) / 10, v / 2) }

    @Test
    fun `naturel ne change rien`() {
        val px = ramp(64, 8)
        val before = px.copyOf()
        LookRenderer(LookParams()).apply(px, 64, 8)
        for (i in px.indices) {
            assertTrue(kotlin.math.abs(r(px[i]) - r(before[i])) <= 1 && kotlin.math.abs(g(px[i]) - g(before[i])) <= 1 && kotlin.math.abs(b(px[i]) - b(before[i])) <= 1, "pixel $i")
        }
    }

    @Test
    fun `intensite nulle rend l'original`() {
        val px = ramp(64, 8)
        val before = px.copyOf()
        LookRenderer(Looks.builtIn("toy")!!.params).apply(px, 64, 8, k = 0f)
        assertTrue(px.contentEquals(before))
    }

    /** Image haute (plusieurs bandes calculées en parallèle) : chaque ligne est traitée, une seule fois. */
    @Test
    fun `toutes les lignes traitees une fois`() {
        val w = 40; val h = 300
        val p = Looks.builtIn("nbd")!!.params.copy(grain = 0f)   // sans grain : même couleur partout
        val px = IntArray(w * h) { argb(200, 100, 50) }
        LookRenderer(p).apply(px, w, h)
        val ref = IntArray(1) { argb(200, 100, 50) }.also { LookRenderer(p).apply(it, 1, 1) }[0]
        px.forEachIndexed { i, c -> assertEquals(ref, c, "pixel $i") }
    }

    @Test
    fun `noir et blanc egalise les couches`() {
        val px = ramp(32, 4)
        LookRenderer(Looks.builtIn("nbd")!!.params).apply(px, 32, 4)
        px.forEach { assertTrue(kotlin.math.abs(r(it) - g(it)) <= 2 && kotlin.math.abs(g(it) - b(it)) <= 2) }
    }

    @Test
    fun `infrarouge echange rouge et vert`() {
        val out = FloatArray(3)
        LookRenderer(LookParams(mix = listOf(0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f))).color(.8f, .2f, .5f, out)
        assertTrue(out[0] < out[1])
    }

    @Test
    fun `vignettage assombrit les coins, pas le centre`() {
        val w = 90; val h = 60
        val px = IntArray(w * h) { argb(200, 200, 200) }
        LookRenderer(LookParams(vig = 1f, vigR = .2f)).apply(px, w, h)
        assertTrue(r(px[0]) < 120)
        assertTrue(r(px[(h / 2) * w + w / 2]) >= 198)
    }

    @Test
    fun `chaque fuite eclaire l'image et les variantes different`() {
        val w = 120; val h = 80
        for (t in 0..9) {
            val px = IntArray(w * h) { argb(60, 60, 60) }
            LookRenderer(LookParams(leak = 1f, leakType = t)).apply(px, w, h)
            assertTrue(px.any { r(it) > 90 || b(it) > 90 }, "fuite $t sans effet")
            val a = IntArray(w * h) { argb(60, 60, 60) }.also { LookRenderer(LookParams(leak = 1f, leakType = t, leakSeed = 17)).apply(it, w, h) }
            val c = IntArray(w * h) { argb(60, 60, 60) }.also { LookRenderer(LookParams(leak = 1f, leakType = t, leakSeed = 4242)).apply(it, w, h) }
            assertTrue(!a.contentEquals(c), "fuite $t : variantes identiques")
        }
    }

    @Test
    fun `miroir horizontal de la fuite`() {
        val w = 100; val h = 60
        val a = IntArray(w * h) { argb(40, 40, 40) }.also { LookRenderer(LookParams(leak = 1f, leakType = 4)).apply(it, w, h) }
        val m = IntArray(w * h) { argb(40, 40, 40) }.also { LookRenderer(LookParams(leak = 1f, leakType = 4, leakFlipX = true)).apply(it, w, h) }
        // Fin de rouleau : brûlé à droite ; en miroir, à gauche
        assertTrue(r(a[30 * w + w - 2]) > r(a[30 * w + 1]))
        assertTrue(r(m[30 * w + 1]) > r(m[30 * w + w - 2]))
    }

    @Test
    fun `grain change d'une image a l'autre`() {
        val p = LookParams(grain = .1f)
        val a = IntArray(400) { argb(128, 128, 128) }.also { LookRenderer(p).apply(it, 20, 20, time = 1) }
        val b = IntArray(400) { argb(128, 128, 128) }.also { LookRenderer(p).apply(it, 20, 20, time = 2) }
        assertNotEquals(a.toList(), b.toList())
    }

    @Test
    fun `recette encodee puis relue`() {
        Looks.BUILT_IN.forEach { l -> assertEquals(l.params, LookCodec.decode(LookCodec.encode(l.params)), l.id) }
        val p = LookParams(leak = .4f, leakType = 7, leakFlipY = true, leakSeed = 123, frame = 1)
        assertEquals(p, LookCodec.decode(LookCodec.encode(p)))
        assertEquals(LookParams(), LookCodec.decode("n'importe quoi;sat=abc"))
    }

    @Test
    fun `quatorze looks, identifiants uniques`() {
        assertEquals(14, Looks.BUILT_IN.size)
        assertEquals(14, Looks.BUILT_IN.map { it.id }.toSet().size)
        assertTrue(Looks.builtIn(Looks.NATURAL)!!.params.neutral)
        assertEquals(10, Looks.LEAKS.size)
    }

    @Test
    fun `ambiance d'une photo transferee`() {
        val w = 64; val h = 16
        // Référence chaude et contrastée ; image courante grise et plate
        val ref = IntArray(w * h) { i -> val v = (i % w) * 4; argb(min(255, v + 40), v, (v * 6) / 10) }
        val cur = IntArray(w * h) { i -> val v = 100 + (i % w) / 2; argb(v, v, v) }
        val rs = LookStats.of(ref, w, h); val cs = LookStats.of(cur, w, h)
        assertTrue(rs.m.g < 0f && rs.m.b > 0f, "référence chaude : Cb négatif, Cr positif")
        val px = cur.copyOf()
        LookRenderer(LookParams(ref = rs), cs).apply(px, w, h)
        val out = LookStats.of(px, w, h)
        assertTrue(out.m.b > cs.m.b + .02f, "Cr rapproché de la référence (plus chaud)")
        assertTrue(out.sd.r > cs.sd.r * 1.5f, "contraste rapproché de la référence")
        // Sans mesure de l'image courante, rien ne change
        val same = cur.copyOf().also { LookRenderer(LookParams(ref = rs)).apply(it, w, h) }
        same.indices.forEach { assertTrue(kotlin.math.abs(r(same[it]) - r(cur[it])) <= 1 && kotlin.math.abs(b(same[it]) - b(cur[it])) <= 1) }
        // Recette enregistrée puis relue avec sa référence
        val p = LookParams(grain = .02f, ref = rs)
        assertEquals(p, LookCodec.decode(LookCodec.encode(p)))
    }

    @Test
    fun `exif recopie dans la version retouchee`() {
        val exif = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 10) + "Exif".toByteArray() + byteArrayOf(0, 0, 1, 2)
        val app0 = byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0, 4, 1, 2)
        val sos = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0, 2, 9, 9, 0xFF.toByte(), 0xD9.toByte())
        val original = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + exif + sos
        val edited = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + app0 + sos
        val seg = assertNotNull(JpegExif.segment(original))
        assertTrue(seg.contentEquals(exif))
        assertNull(JpegExif.segment(edited))
        val out = JpegExif.insert(edited, seg)
        assertTrue(out.contentEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + exif + app0 + sos))
        assertTrue(JpegExif.segment(out)!!.contentEquals(exif))
    }
}
