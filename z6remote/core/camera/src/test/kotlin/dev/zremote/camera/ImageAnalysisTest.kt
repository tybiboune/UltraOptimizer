package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageAnalysisTest {
    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun `histogramme et ecretage`() {
        val px = IntArray(100) { if (it < 10) gray(255) else if (it < 30) gray(0) else gray(128) }
        val h = ImageAnalysis.histogram(px)
        assertEquals(10, h.luma[255]); assertEquals(20, h.luma[0]); assertEquals(70, h.luma[128])
        assertEquals(10, h.r[255]); assertEquals(100, h.total)
        assertEquals(0.1f, h.clippedHigh, 1e-6f)
        assertEquals(0.2f, h.clippedLow, 1e-6f)
        assertEquals(76, ImageAnalysis.luma(0xFFFF0000.toInt())) // rouge pur : 0,299 × 255
    }

    @Test
    fun `focus peaking - bord net detecte, degrade doux ignore`() {
        val w = 40; val h = 20
        // Moitié gauche : bord net à x = 10 ; moitié droite : dégradé de 4 niveaux par pixel, sans rupture à x = 20
        val px = IntArray(w * h) { i -> val x = i % w; if (x < 20) gray(if (x < 10) 20 else 230) else gray(230 - (x - 20) * 4) }
        val o = ImageAnalysis.overlay(px, w, h, peaking = PeakingLevel.MEDIUM)!!
        val marked = (0 until w * h).filter { o[it] != 0 }.map { it % w }.toSet()
        assertEquals(setOf(9, 10), marked)
        // Sensibilité haute : le dégradé reste ignoré (gradient 4 × 8 = 32 < 180)
        assertTrue(ImageAnalysis.overlay(px, w, h, peaking = PeakingLevel.HIGH)!!.withIndex().none { (i, c) -> c != 0 && i % w > 20 })
    }

    @Test
    fun `zebras sur les hautes lumieres uniquement, en hachures`() {
        val w = 16; val h = 16
        val px = IntArray(w * h) { i -> if (i % w < 8) gray(252) else gray(200) }
        val o = ImageAnalysis.overlay(px, w, h, zebraThreshold = 250)!!
        assertTrue((0 until w * h).filter { o[it] != 0 }.all { it % w < 8 })
        val bright = (0 until w * h).filter { it % w < 8 }
        val striped = bright.count { o[it] != 0 }
        assertTrue(striped in 1 until bright.size, "hachures attendues ($striped/${bright.size})")
    }

    @Test
    fun `aucune aide demandee, taille incoherente`() {
        assertNull(ImageAnalysis.overlay(IntArray(4), 2, 2))
        assertFailsWith<IllegalArgumentException> { ImageAnalysis.overlay(IntArray(5), 2, 2, zebraThreshold = 250) }
    }
}
