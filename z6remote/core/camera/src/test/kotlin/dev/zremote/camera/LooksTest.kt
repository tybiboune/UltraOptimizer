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
    fun `trente-quatre looks, identifiants uniques`() {
        assertEquals(34, Looks.BUILT_IN.size)
        assertEquals(34, Looks.BUILT_IN.map { it.id }.toSet().size)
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

    @Test
    fun `nouveaux reglages encodes puis relus`() {
        val p = LookParams(hH = HueBands.of(HueBands.RED to .3f), hS = HueBands.of(HueBands.BLUE to -.5f), hL = HueBands.of(HueBands.GREEN to .2f),
            dens = .4f, densB = .2f, comp = .5f, clar = -.3f, glow = .6f, glowT = .4f, tilt = .7f, tiltY = .3f, mottle = .5f,
            motT = Tones.GREEN, pcA = 1f, pcH = .61f, pcW = .12f, gsh = 1f)
        assertEquals(p, LookCodec.decode(LookCodec.encode(p)))
        // les anciennes lignes (sans ces clés) restent lisibles avec les valeurs par défaut
        assertEquals(LookParams(sat = 1.2f), LookCodec.decode("sat=1.2"))
    }

    @Test
    fun `couleur partielle garde la teinte choisie`() {
        val px = intArrayOf(argb(220, 30, 30), argb(30, 60, 220))
        LookRenderer(Looks.builtIn("pcol")!!.params).apply(px, 2, 1)
        assertTrue(r(px[0]) - g(px[0]) > 100, "le rouge reste rouge")
        assertTrue(kotlin.math.abs(r(px[1]) - b(px[1])) <= 3, "le bleu passe en gris")
        val blue = intArrayOf(argb(220, 30, 30), argb(30, 60, 220))
        LookRenderer(Looks.builtIn("pcol")!!.params.copy(pcH = .64f)).apply(blue, 2, 1)
        assertTrue(kotlin.math.abs(r(blue[0]) - g(blue[0])) <= 3, "le rouge passe en gris")
        assertTrue(b(blue[1]) - r(blue[1]) > 100, "le bleu reste bleu")
    }

    @Test
    fun `couleur par teinte agit sur sa plage seulement`() {
        val out = FloatArray(3); val ref = FloatArray(3)
        val p = LookParams(hS = HueBands.of(HueBands.GREEN to -1f))
        LookRenderer(p).color(.2f, .8f, .2f, out)
        assertTrue(out[1] - out[0] < .1f, "vert désaturé")
        LookRenderer(p).color(.8f, .2f, .2f, out); LookRenderer(LookParams()).color(.8f, .2f, .2f, ref)
        for (i in 0..2) assertTrue(kotlin.math.abs(out[i] - ref[i]) < .01f, "rouge intact")
    }

    @Test
    fun `densite assombrit les couleurs saturees, pas les gris`() {
        val out = FloatArray(3)
        LookRenderer(LookParams(dens = 1f)).color(.9f, .1f, .1f, out)
        assertTrue(out[0] < .8f)
        LookRenderer(LookParams(dens = 1f)).color(.5f, .5f, .5f, out)
        assertTrue(kotlin.math.abs(out[0] - .5f) < .01f)
    }

    @Test
    fun `effets de position agissent`() {
        val w = 96; val h = 64
        fun scene() = IntArray(w * h) { i -> val x = i % w; val y = i / w; if ((x / 16 + y / 16) % 2 == 0) argb(240, 235, 220) else argb(40, 60, 90) }
        for (id in listOf("glow", "flou", "mini", "dyn", "perv", "perr", "pern")) {
            val p = Looks.builtIn(id)!!.params.copy(grain = 0f, vig = 0f)
            val ref = scene().also { LookRenderer(p.copy(glow = 0f, clar = 0f, tilt = 0f, mottle = 0f)).apply(it, w, h) }
            val px = scene().also { LookRenderer(p).apply(it, w, h) }
            assertTrue(px.indices.count { kotlin.math.abs(r(px[it]) - r(ref[it])) > 4 } > w * h / 20, "$id sans effet")
        }
    }

    @Test
    fun `type de look fixe l'ordre de la recette`() {
        assertEquals(LookKind.PARTIAL, Looks.builtIn("pcol")!!.params.kind)
        assertEquals(LookKind.MINI, Looks.builtIn("mini")!!.params.kind)
        assertEquals(LookKind.TONED, Looks.builtIn("sepia")!!.params.kind)
        assertEquals(LookKind.MONO, Looks.builtIn("nbg")!!.params.kind)
        assertEquals(LookKind.EXPIRED, Looks.builtIn("perv")!!.params.kind)
        assertEquals(LookKind.LEAK, Looks.builtIn("toy")!!.params.kind)
        assertEquals(LookKind.LIGHT, Looks.builtIn("glow")!!.params.kind)
        assertEquals(LookKind.DETAIL, Looks.builtIn("dyn")!!.params.kind)
        assertEquals(LookKind.TONE, Looks.builtIn("hikey")!!.params.kind)
        assertEquals(LookKind.COLOR, Looks.builtIn("cross")!!.params.kind)
        assertEquals("partial", LookKinds.SPECS.getValue(LookKind.PARTIAL).order.first())
        Looks.BUILT_IN.forEach { assertNotNull(LookKinds.SPECS[it.params.kind]) }
    }

    @Test
    fun `flou artistique vraiment adouci, miniature floue hors de la bande nette`() {
        val w = 320; val h = 214
        fun checker() = IntArray(w * h) { i -> if (((i % w) / 4 + (i / w) / 4) % 2 == 0) 0xFF202020.toInt() else 0xFFE0E0E0.toInt() }
        fun contrast(px: IntArray, y: Int) = (0 until w - 1).sumOf { x -> kotlin.math.abs(((px[y * w + x] shr 8) and 0xFF) - ((px[y * w + x + 1] shr 8) and 0xFF)).toDouble() } / w
        val base = contrast(checker(), h / 2)
        val soft = checker().also { LookRenderer(LookParams(clar = -.6f)).apply(it, w, h) }
        assertTrue(contrast(soft, h / 2) < base * .5, "flou artistique : ${contrast(soft, h / 2)} / $base")
        val mini = checker().also { LookRenderer(LookParams(tilt = .85f, tiltY = .5f)).apply(it, w, h) }
        assertTrue(contrast(mini, 6) < base * .3, "miniature, haut : ${contrast(mini, 6)} / $base")
        assertTrue(contrast(mini, h / 2) > base * .8, "miniature, bande nette : ${contrast(mini, h / 2)} / $base")
    }
}
