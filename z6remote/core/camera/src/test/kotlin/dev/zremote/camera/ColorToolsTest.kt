package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ColorToolsTest {
    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun `fausses couleurs - reperes`() {
        assertEquals(0xFF7E2BC9.toInt(), FalseColor.colorFor(0))   // bouché
        assertEquals(0xFF3CC24A.toInt(), FalseColor.colorFor(110)) // gris moyen ≈ 43 IRE
        assertEquals(0xFFFF2A2A.toInt(), FalseColor.colorFor(255)) // écrêté
        val mid = FalseColor.colorFor(180)                         // 70 IRE : gris neutre
        assertEquals((mid shr 16) and 0xFF, mid and 0xFF)
    }

    private fun cube(size: Int, f: (Float, Float, Float) -> Triple<Float, Float, Float>) = buildString {
        appendLine("TITLE \"Test\""); appendLine("# commentaire"); appendLine("LUT_3D_SIZE $size")
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            val (x, y, z) = f(r / (size - 1f), g / (size - 1f), b / (size - 1f)); appendLine("$x $y $z")
        }
    }

    @Test
    fun `LUT identite et inversion, interpolation trilineaire`() {
        val id = CubeLut.parse(cube(17) { r, g, b -> Triple(r, g, b) })
        assertEquals("Test", id.title)
        for (c in listOf(0xFF000000.toInt(), 0xFF7F3A10.toInt(), 0xFFFFFFFF.toInt(), 0x80123456.toInt())) {
            val m = id.map(c)
            for (sh in listOf(0, 8, 16)) assertTrue(kotlin.math.abs(((m shr sh) and 0xFF) - ((c shr sh) and 0xFF)) <= 1, "%08X → %08X".format(c, m))
            assertEquals(c ushr 24, m ushr 24) // alpha conservé
        }
        val inv = CubeLut.parse(cube(2) { r, g, b -> Triple(1 - r, 1 - g, 1 - b) })
        assertEquals(gray(255 - 77), inv.map(gray(77)))
    }

    @Test
    fun `LUT invalides`() {
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("LUT_3D_SIZE 2\n0 0 0\n") }
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("0 0 0\n") }
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("LUT_1D_SIZE 4\n") }
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("LUT_3D_SIZE 2\n" + "0 x 0\n".repeat(8)) }
    }

    @Test
    fun `detecteurs sur grille de luminance`() {
        val px = IntArray(64 * 48) { gray(if (it % 64 < 32) 0 else 200) }
        val grid = lumaGrid(px, 64, 48)
        assertEquals(0, grid[0]); assertEquals(200, grid[31])
        val m = MotionDetector(0.9f)
        assertFalse(m.feed(grid)); assertFalse(m.feed(grid))
        val small = grid.copyOf().also { g -> for (i in 0 until 30) g[i] = 255 } // ≈ 4 % de l'image
        assertFalse(m.feed(grid.copyOf().also { it[5] = 255 }))     // une cellule isolée : bruit ignoré
        assertTrue(m.feed(small))                                    // 4 % suffit à 90 % de sensibilité
        val lazy = MotionDetector(0.1f)
        lazy.feed(grid)
        assertFalse(lazy.feed(small))                                // mais pas à 10 % (seuil ≈ 23 %)
        val f = FlashDetector()
        repeat(5) { assertFalse(f.feed(IntArray(10) { 50 })) }
        assertTrue(f.feed(IntArray(10) { 120 }))
    }
}
