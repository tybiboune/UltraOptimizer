package dev.zremote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import dev.zremote.app.ui.hdRegion
import dev.zremote.app.ui.screenToImage
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Zone visible d'une photo agrandie, en fractions de l'image non tournée (décodage en pleine définition). */
class HdRegionTest {
    private val screen = Size(1000f, 1000f)
    private val fit = Size(1000f, 667f)

    private fun check(r: androidx.compose.ui.geometry.Rect?, l: Float, t: Float, rr: Float, b: Float) {
        requireNotNull(r)
        assertEquals(l, r.left, 0.002f); assertEquals(t, r.top, 0.002f); assertEquals(rr, r.right, 0.002f); assertEquals(b, r.bottom, 0.002f)
    }

    @Test
    fun `x2 au centre - moitie centrale en largeur, hauteur ecran`() {
        check(hdRegion(screen, fit, 2f, Offset.Zero, 0), 0.25f, 0.125f, 0.75f, 0.875f)
    }

    @Test
    fun `decalage - la zone suit le doigt, bornee a l'image`() {
        // Image poussée vers la gauche de 500 px à ×2 : on voit sa moitié droite
        check(hdRegion(screen, fit, 2f, Offset(-500f, 0f), 0), 0.5f, 0.125f, 1f, 0.875f)
    }

    @Test
    fun `image tournee - rotation defaite`() {
        check(hdRegion(screen, fit, 2f, Offset.Zero, 90), 0.125f, 0.25f, 0.875f, 0.75f)
        check(hdRegion(screen, fit, 4f, Offset(-1000f, 0f), 180), 0.125f, 0.3125f, 0.375f, 0.6875f)
    }

    @Test
    fun `rien de visible - pas de zone`() {
        assertNull(hdRegion(screen, fit, 2f, Offset(-5000f, 0f), 0))
    }

    @Test
    fun `toucher - point de l'image d'origine, zoom, decalage et rotation defaits`() {
        // Centre de l'écran à ×1 : centre de l'image
        val c = requireNotNull(screenToImage(Offset(500f, 500f), screen, fit, 1f, Offset.Zero, 0))
        assertEquals(0.5f, c.x, 0.002f); assertEquals(0.5f, c.y, 0.002f)
        // ×2, image poussée de 500 px vers la gauche : le centre de l'écran montre les trois quarts de la largeur
        val z = requireNotNull(screenToImage(Offset(500f, 500f), screen, fit, 2f, Offset(-500f, 0f), 0))
        assertEquals(0.75f, z.x, 0.002f); assertEquals(0.5f, z.y, 0.002f)
        // Rotation 90° : le coin haut gauche affiché est le coin bas gauche de l'image d'origine
        val r = requireNotNull(screenToImage(Offset(0f, 166.5f), screen, fit, 1f, Offset.Zero, 90))
        assertEquals(0f, r.x, 0.002f); assertEquals(1f, r.y, 0.002f)
        // Bande noire au-dessus de l'image : rien
        assertNull(screenToImage(Offset(500f, 50f), screen, fit, 1f, Offset.Zero, 0))
        assertNotNull(screenToImage(Offset(999f, 833f), screen, fit, 1f, Offset.Zero, 0))
    }

    @Test
    fun `pipette - teinte moyenne, couleurs neutres refusees`() {
        val red = 0xFFE01010.toInt(); val grey = 0xFF808080.toInt()
        // Moitié gauche rouge, droite grise
        val px = { x: Int, _: Int -> if (x < 50) red else grey }
        assertEquals(0f, requireNotNull(LookImaging.hueAt(100, 100, .1f, .5f, px)), 0.002f)
        assertNull(LookImaging.hueAt(100, 100, .9f, .5f, px))
        assertEquals(1f / 3, requireNotNull(LookImaging.hueAt(10, 10, .5f, .5f) { _, _ -> 0xFF20C020.toInt() }), 0.002f)
        assertNull(LookImaging.hueAt(10, 10, .5f, .5f) { _, _ -> 0xFF050008.toInt() })
    }
}
