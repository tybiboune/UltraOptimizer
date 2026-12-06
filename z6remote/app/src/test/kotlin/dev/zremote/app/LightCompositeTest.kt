package dev.zremote.app

import androidx.compose.ui.graphics.asAndroidBitmap
import dev.zremote.app.ui.LightComposite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pose en direct : cumul « éclaircir » des images de la caméra frontale, remises droites, bruit écarté. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LightCompositeTest {
    private val sw = 640
    private val sh = 480

    /** Image du capteur : fond sombre (niveau [floor]), un point lumineux en ([lx], [ly]). */
    private fun frame(lx: Int, ly: Int, floor: Int = 20, color: Int = 0xFFA040): (Int, Int) -> Int = { x, y ->
        if (kotlin.math.abs(x - lx) <= 4 && kotlin.math.abs(y - ly) <= 4) color else (floor shl 16) or (floor shl 8) or floor
    }

    @Test fun `trace cumule - chaque point reste, le bruit non`() {
        val c = LightComposite()
        assertNull(c.add(sw, sh, 0, frame(100, 100)))           // pas d'enregistrement : rien
        c.recording = true
        c.publish(c.add(sw, sh, 0, frame(100, 100)))            // première image : fond atténué
        c.publish(c.add(sw, sh, 0, frame(300, 200)))
        c.publish(c.add(sw, sh, 0, frame(500, 400, floor = 60))) // bruit plus fort : n'éclaircit pas le fond
        val b = requireNotNull(c.image) { "image cumulée" }.asAndroidBitmap()
        assertEquals(320, b.width); assertEquals(240, b.height)
        // Les deux derniers points sont là (le premier est dans le fond atténué : 2/5 de sa valeur)
        assertEquals(0xFFA040, b.getPixel(150, 100) and 0xFFFFFF)
        assertEquals(0xFFA040, b.getPixel(250, 200) and 0xFFFFFF)
        assertEquals(0x664019, b.getPixel(50, 50) and 0xFFFFFF)
        // Fond : 20 atténué à 8, pas remonté par le bruit à 60
        assertEquals(0x080808, b.getPixel(10, 230) and 0xFFFFFF)
    }

    @Test fun `capteur tourne d'un quart - image remise droite`() {
        val c = LightComposite().apply { recording = true }
        // Rotation 90° (horaire) : le point (x, y) du capteur va en (1 − y, x) dans l'image droite
        c.publish(c.add(sw, sh, 90, frame(0, 0, floor = 0)))
        c.publish(c.add(sw, sh, 90, frame(600, 40)))
        val b = requireNotNull(c.image) { "image cumulée" }.asAndroidBitmap()
        assertEquals(240, b.width); assertEquals(320, b.height)
        assertEquals(0xFFA040, b.getPixel((sh - 1 - 40) / 2, 600 / 2) and 0xFFFFFF)
    }

    @Test fun `nouvel essai - image effacee`() {
        val c = LightComposite().apply { recording = true }
        c.publish(c.add(sw, sh, 0, frame(100, 100)))
        assertNotNull(c.image)
        c.reset(); c.recording = false
        c.publish(c.add(sw, sh, 0, frame(100, 100)))
        assertNull(c.image)
    }
}
