package dev.zremote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import dev.zremote.app.ui.hdRegion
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
}
