package dev.zremote.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Conversion des couleurs de l'aperçu vidéo du timelapse (BT.601, plage limitée). */
class TimelapseVideoTest {
    @Test
    fun noirBlancGris() {
        assertEquals(16, TimelapseVideo.luma(0xFF000000.toInt()))
        assertEquals(235, TimelapseVideo.luma(0xFFFFFFFF.toInt()))
        assertEquals(128 to 128, TimelapseVideo.chroma(0xFF808080.toInt()))
    }

    @Test
    fun rougeEtBleu() {
        val (u, v) = TimelapseVideo.chroma(0xFFFF0000.toInt())
        assertEquals(82, TimelapseVideo.luma(0xFFFF0000.toInt()))
        assertEquals(90, u); assertEquals(240, v)
        assertEquals(240, TimelapseVideo.chroma(0xFF0000FF.toInt()).first)
    }
}
