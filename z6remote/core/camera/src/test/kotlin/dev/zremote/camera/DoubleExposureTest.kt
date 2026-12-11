package dev.zremote.camera

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DoubleExposureTest {
    private val w = 120; private val h = 80
    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    private fun g(c: Int) = c and 0xFF

    /** Portrait en silhouette : ellipse sombre (20) sur fond clair (235). */
    private fun portrait() = IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        val dx = (x - w / 2f) / 25f; val dy = (y - h / 2f) / 30f
        gray(if (dx * dx + dy * dy < 1f) 20 else 235)
    }

    /** Paysage : dégradé horizontal. */
    private fun landscape() = IntArray(w * h) { i -> gray(40 + (i % w) * 150 / w) }

    @Test
    fun `conseil selon la premiere vue`() {
        val s = DoubleExposure.suggest(Luma.ofArgb(w, h, portrait()))
        assertEquals(BlendMode.SILHOUETTE, s.settings.mode)
        assertTrue(s.settings.threshold in 21..234, "${s.settings.threshold}")
        assertEquals(false, s.settings.invert)
        // Sujet clair sur fond noir : silhouette inversée
        val neg = portrait().map { gray(255 - g(it)) }.toIntArray()
        DoubleExposure.suggest(Luma.ofArgb(w, h, neg)).settings.let { assertEquals(BlendMode.SILHOUETTE, it.mode); assertTrue(it.invert) }
        // Nuit (sombre, sans sujet détaché) : écran ; neige (claire) : produit
        val rnd = java.util.Random(2)
        assertEquals(BlendMode.SCREEN, DoubleExposure.suggest(Luma.ofArgb(w, h, IntArray(w * h) { gray(10 + rnd.nextInt(60)) })).settings.mode)
        assertEquals(BlendMode.MULTIPLY, DoubleExposure.suggest(Luma.ofArgb(w, h, IntArray(w * h) { gray(190 + rnd.nextInt(60)) })).settings.mode)
    }

    @Test
    fun `silhouette remplie par la seconde vue`() {
        val a = portrait(); val b = landscape()
        val s = DoubleExposure.suggest(Luma.ofArgb(w, h, a)).settings
        val out = DoubleExposure.blend(b, w, h, a, w, h, DexpLayer(), s)
        // Au centre de la silhouette : le paysage ; dans le fond : le fond clair du portrait
        val c = h / 2 * w + w / 2
        assertTrue(abs(g(out[c]) - g(b[c])) <= 2, "centre ${g(out[c])} / ${g(b[c])}")
        assertTrue(abs(g(out[5 * w + 5]) - 235) <= 2)
        // Silhouette décalée vers la droite : le centre est désormais dans le fond
        val moved = DoubleExposure.blend(b, w, h, a, w, h, DexpLayer().moved(.45f, 0f), s)
        assertTrue(abs(g(moved[c]) - 235) <= 2, "${g(moved[c])}")
        assertTrue(abs(g(moved[h / 2 * w + (w / 2 + 54)]) - g(b[h / 2 * w + (w / 2 + 54)])) <= 3)
    }

    @Test
    fun `calque echange - la nouvelle vue se place, la silhouette reste celle de la vue prise`() {
        val a = portrait(); val b = landscape()
        val s = DoubleExposure.suggest(Luma.ofArgb(w, h, a)).settings
        // Portrait fixe (déjà pris), paysage (nouveau) décalé vers la droite
        val out = DoubleExposure.blend(a, w, h, b, w, h, DexpLayer().moved(.45f, 0f), s, placedIsNew = true)
        val c = h / 2 * w + w / 2
        assertTrue(abs(g(out[c]) - 47) <= 2, "centre ${g(out[c])}")          // le paysage pris 54 px plus à gauche
        assertTrue(abs(g(out[h / 2 * w + 5]) - 235) <= 2)                    // hors du paysage : le portrait
    }

    @Test
    fun `exposition multiple - trois vues, chacune sa fusion`() {
        val img = { v: Int, ww: Int, hh: Int -> DexpImage(ww, hh, IntArray(ww * hh) { gray(v) }) }
        val screen = DexpStep(settings = DexpSettings(BlendMode.SCREEN))
        val out = DoubleExposure.compose(img(128, w, h), listOf(img(128, w, h) to screen, img(128, w, h) to screen))
        assertEquals(224, g(out.px[w * 40 + 60]))                            // 128 ⊕ 128 = 192, ⊕ 128 = 224
        val avg = DoubleExposure.compose(img(200, w, h), listOf(img(100, w, h) to DexpStep(settings = DexpSettings(BlendMode.AVERAGE))))
        assertEquals(150, g(avg.px[w * 40 + 60]))
        // Cadre : celui de l'image qui ne bouge pas
        val acc = img(128, w, h)
        assertEquals(60, DoubleExposure.step(acc, img(128, 60, 40), screen).w)
        assertEquals(w, DoubleExposure.step(acc, img(128, 60, 40), screen.copy(moveNew = true)).w)
        assertEquals(128, g(acc.px[0]))                                       // montage intact (pas de sortie fournie)
    }

    @Test
    fun `silhouette par detourage de la personne`() {
        // Personne aussi claire que le fond : le seuil ne la voit pas, le détourage si
        val a = IntArray(w * h) { gray(200) }; val b = landscape()
        val mask = DexpMask(w / 2, h / 2, FloatArray(w / 2 * h / 2) { i ->
            val x = i % (w / 2); val y = i / (w / 2)
            val dx = (x - w / 4f) / 12f; val dy = (y - h / 4f) / 15f
            if (dx * dx + dy * dy < 1f) 1f else 0f
        })
        assertTrue(mask.hasPerson())
        assertTrue(!DexpMask(4, 4, FloatArray(16) { 1f }).hasPerson())
        val base = DoubleExposure.suggest(Luma.ofArgb(w, h, a))
        val s = DoubleExposure.suggestPerson(base)
        assertEquals(DexpSuggestion.Reason.PERSON, s.reason)
        val out = DoubleExposure.blend(b, w, h, a, w, h, DexpLayer(), s.settings, mask = mask)
        val c = h / 2 * w + w / 2
        assertTrue(abs(g(out[c]) - g(b[c])) <= 2, "dans la personne : la vue suivante")
        assertTrue(abs(g(out[5 * w + 5]) - 200) <= 2, "dans le fond : la vue prise")
        // Calque échangé : le détourage suit l'image déjà prise, fixe
        val swapped = DoubleExposure.blend(a, w, h, b, w, h, DexpLayer(), s.settings, placedIsNew = true, mask = mask)
        assertTrue(abs(g(swapped[c]) - g(b[c])) <= 2); assertTrue(abs(g(swapped[5 * w + 5]) - 200) <= 2)
        // Sans détourage demandé : le seuil (image uniforme, pas de silhouette)
        val plain = DoubleExposure.blend(b, w, h, a, w, h, DexpLayer(), s.settings.copy(useMask = false, threshold = 100), mask = mask)
        assertTrue(abs(g(plain[c]) - 200) <= 2)
    }

    @Test
    fun `modes de fusion, opacite et pose`() {
        val a = IntArray(w * h) { gray(128) }; val b = IntArray(w * h) { gray(128) }
        fun one(mode: BlendMode, op: Float = 1f) = g(DoubleExposure.blend(b, w, h, a, w, h, DexpLayer(), DexpSettings(mode, op))[w * 40 + 60])
        assertEquals(192, one(BlendMode.SCREEN))
        assertEquals(128, one(BlendMode.LIGHTEN))
        assertEquals(128, one(BlendMode.AVERAGE))
        assertEquals(64, one(BlendMode.MULTIPLY))
        assertEquals(96, one(BlendMode.MULTIPLY, .5f))
        // Première vue réduite de moitié : les coins de B restent intacts
        val half = DoubleExposure.blend(b, w, h, a, w, h, DexpLayer(scale = .5f), DexpSettings(BlendMode.SCREEN))
        assertEquals(128, g(half[0])); assertEquals(192, g(half[w * 40 + 60]))
        // Rotation de 90° d'une première vue allongée : repère inverse cohérent
        val (u, v) = DoubleExposure.toA(DexpLayer(rotation = 90f), w, h, w, h, .5f, .5f)
        assertEquals(.5f, u, 1e-3f); assertEquals(.5f, v, 1e-3f)
        assertEquals(DexpLayer(.6f, .5f, 2f, -170f), DexpLayer().moved(.1f, 0f, 2f, 190f))
    }
}
