package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RfDetrTest {
    @Test
    fun `entree normalisee ImageNet, plans R V B`() {
        val n = RfDetr.SIZE * RfDetr.SIZE
        val px = IntArray(n) { if (it == 0) 0xFFFF8000.toInt() else 0xFF000000.toInt() }
        val x = RfDetr.input(px)
        assertEquals(3 * n, x.size)
        assertEquals((1f - .485f) / .229f, x[0], 1e-5f)            // rouge 255
        assertEquals((128 / 255f - .456f) / .224f, x[n], 1e-5f)    // vert 128
        assertEquals((0f - .406f) / .225f, x[2 * n], 1e-5f)        // bleu 0
    }

    @Test
    fun `les 300 propositions de plus forte classe deviennent les requetes`() {
        val cls = FloatArray(RfDetr.PROPOSALS * RfDetr.CLASSES) { -10f }
        val coord = FloatArray(RfDetr.PROPOSALS * 4) { (it / 4).toFloat() }   // coordonnées = numéro de proposition
        cls[575 * RfDetr.CLASSES + 1] = 9f; cls[3 * RfDetr.CLASSES + 16] = 8f
        val q = RfDetr.queries(cls, coord)
        assertEquals(RfDetr.QUERIES * 4, q.size)
        assertEquals(575f, q[0]); assertEquals(3f, q[4])   // les deux plus sûres en tête, dans l'ordre
    }

    @Test
    fun `decodage des cadres et classes COCO, rapportes au recadrage`() {
        val boxes = FloatArray(RfDetr.QUERIES * 4); val logits = FloatArray(RfDetr.QUERIES * RfDetr.CLASSES) { -9f }
        // Requête 0 : oiseau (COCO 16) au centre ; requête 1 : avion (COCO 5) ; requête 2 : classe 12, absente de COCO
        fun set(q: Int, id: Int, logit: Float, cx: Float, cy: Float, w: Float, h: Float) {
            logits[q * RfDetr.CLASSES + id] = logit; boxes[q * 4] = cx; boxes[q * 4 + 1] = cy; boxes[q * 4 + 2] = w; boxes[q * 4 + 3] = h
        }
        set(0, 16, 2f, .5f, .5f, .2f, .1f); set(1, 5, 0f, .25f, .25f, .1f, .1f); set(2, 12, 5f, .5f, .5f, .5f, .5f)
        val d = RfDetr.decode(boxes, logits, keep = 2, x0 = .5f, y0 = .25f, w = .5f, h = .5f)
        assertEquals(listOf("bird", "airplane"), d.map { it.label })
        assertEquals(.8808f, d[0].score, 1e-3f)
        assertEquals(.5f + .4f * .5f, d[0].left, 1e-5f); assertEquals(.25f + .45f * .5f, d[0].top, 1e-5f)
        assertEquals(.5f + .6f * .5f, d[0].right, 1e-5f); assertEquals(.25f + .55f * .5f, d[0].bottom, 1e-5f)
        assertTrue(RfDetr.COCO.count { it != null } == 80)
        assertEquals(AfSubject.BIRDS, SubjectGuess.subjectOf(d[0].label))
    }
}
