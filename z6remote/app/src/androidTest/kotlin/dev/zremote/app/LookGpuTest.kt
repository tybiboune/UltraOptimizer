package dev.zremote.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zremote.camera.LookParams
import dev.zremote.camera.LookRenderer
import dev.zremote.camera.Looks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Rendu des looks sur le GPU comparé à la référence CPU ([LookRenderer]), sur un vrai téléphone (la CI n'a pas de
 * GPU : ce test y est seulement compilé). Lancement : ./gradlew connectedDebugAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class LookGpuTest {
    /** Mire : rouge sur la largeur, vert sur la hauteur, bleu en diagonale. */
    private fun chart(w: Int = 192, h: Int = 128): Bitmap {
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val r = x * 255 / (w - 1); val g = y * 255 / (h - 1); val b = (x * 3 + y * 5) % 256
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    /** Plus grand écart entre deux images, par composante (0..255). */
    private fun maxDiff(a: IntArray, b: IntArray): Int {
        var worst = 0
        for (i in a.indices) for (s in intArrayOf(16, 8, 0)) worst = maxOf(worst, abs((a[i] shr s and 0xFF) - (b[i] shr s and 0xFF)))
        return worst
    }

    /**
     * Partie couleur seule : les effets de position (flous lus dans les mipmaps sur le GPU, cartes réduites sur le CPU)
     * ne sont pas calculés de la même façon et sont jugés à l'œil.
     */
    private fun colorOnly(p: LookParams) = p.copy(grain = 0f, halo = 0f, leak = 0f, frame = 0, clar = 0f, glow = 0f, tilt = 0f,
        mottle = 0f, pcA = 0f, vig = 0f)

    @Test
    fun lutCuiteSurLeGpuEgaleLeCalculCpu() {
        assumeTrue("pas de GPU", LookGpu.available)
        for (l in Looks.BUILT_IN) {
            val e = LookGpu.lutError(LookRenderer(l.params))
            assumeTrue("pas de cible flottante : LUT calculée sur le CPU", e != null)
            assertTrue("${l.id} : écart ${e!! * 255} sur 255", e <= 1.5f / 255f)
        }
    }

    @Test
    fun lookSurLeGpuEgaleLeCalculCpu() {
        assumeTrue("pas de GPU", LookGpu.available)
        val src = chart(); val w = src.width; val h = src.height
        val base = pixels(src)
        for (l in Looks.BUILT_IN) {
            val r = LookRenderer(colorOnly(l.params))
            val gpu = LookGpu.render(src, r, 1f, 0, 1f)
            assertTrue("${l.id} : rendu GPU refusé", gpu != null)
            val cpu = base.copyOf().also { r.apply(it, w, h, 1f, 0, 1f) }
            val worst = maxDiff(pixels(gpu!!), cpu)
            assertTrue("${l.id} : écart $worst sur 255", worst <= 2)
        }
    }

    @Test
    fun vignettesEnAtlasEgalesAuRenduSeul() {
        assumeTrue("pas de GPU", LookGpu.available)
        val src = chart(120, 80)
        val items = Looks.BUILT_IN.map { LookRenderer(it.params) to .8f }
        val atlas = LookGpu.atlas(src, items, 1f)
        assertTrue("atlas refusé", atlas != null)
        assertEquals(items.size, atlas!!.size)
        items.forEachIndexed { i, (r, k) ->
            val one = LookGpu.render(src, r, k, 0, 1f)!!
            val worst = maxDiff(pixels(atlas[i]), pixels(one))
            assertTrue("${Looks.BUILT_IN[i].id} : écart $worst sur 255", worst <= 1)
        }
    }

    @Test
    fun pleineDefinitionParTuilesEgaleImageEntiere() {
        assumeTrue("pas de GPU", LookGpu.available)
        // 1024 × 768 en tuiles de 256 : coutures et bordures (flous) mises à l'épreuve sur une petite image
        val src = chart(1024, 768)
        LookGpu.tileOverride = 256
        try {
            for (l in Looks.BUILT_IN) {
                val r = LookRenderer(l.params.copy(frame = 0))
                val whole = LookGpu.render(src, r, 1f, 0, 1f)!!
                val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
                val ok = LookGpu.renderTiles(out, { reg -> Bitmap.createBitmap(src, reg.left, reg.top, reg.width(), reg.height()) }, r, 1f, 1f)
                assertTrue("${l.id} : tuiles refusées", ok)
                val worst = maxDiff(pixels(out), pixels(whole))
                assertTrue("${l.id} : écart $worst sur 255", worst <= 2)
            }
        } finally {
            LookGpu.tileOverride = null
        }
    }
}
