package dev.zremote.camera

import dev.zremote.sim.AwtRenderer
import dev.zremote.sim.SceneFrame
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Suivi de la balle de la scène de démonstration (orange sur un ciel bleu de même luminosité : en gris seul, le suivi
 * se confondait avec le ciel et décrochait en une seconde), à plusieurs cadences de visée et mises au point.
 */
class SubjectTrackerDemoTest {
    private val renderer = AwtRenderer()
    private fun argb(f: SceneFrame): IntArray {
        val img = ImageIO.read(java.io.ByteArrayInputStream(renderer.jpeg(f)))
        val w = 160; val h = img.height * w / img.width
        val sc = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        sc.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(img, 0, 0, w, h, null); dispose() }
        return IntArray(w * h) { sc.getRGB(it % w, it / w) }
    }

    /** Visée moyennée sur plusieurs images : le flou de bougé d'un sujet rapide. */
    private fun luma(fs: List<SceneFrame>): Luma {
        val fr = fs.map(::argb); val n = fr.size
        val px = IntArray(fr[0].size) { i ->
            var r = 0; var g = 0; var b = 0
            for (f in fr) { r += (f[i] shr 16) and 0xFF; g += (f[i] shr 8) and 0xFF; b += f[i] and 0xFF }
            (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
        }
        return Luma.ofArgb(160, fr[0].size / 160, px)
    }

    private fun frame(t: Double, focus: (Double) -> Double?, speed: Double = 1.0): SceneFrame {
        val ph = t * 0.6 * speed
        return SceneFrame(640, 426, 1.0, ph, focus(SceneFrame(640, 426, 1.0, ph).ballDepth))
    }

    /** Images perdues et images hors de la balle ; [blur] : pose couvrant la moitié de l'intervalle entre images. */
    private fun follow(fps: Int, seconds: Double, speed: Double = 1.0, blur: Boolean = false, focus: (Double) -> Double?): Pair<Int, Int> {
        val f0 = frame(0.0, focus, speed); val dt = 1.0 / fps
        val tracker = SubjectTracker()
        assertNotNull(tracker.start(luma(listOf(f0)), f0.ballX / 640f, f0.ballY / 426f).takeIf { it })
        var lost = 0; var off = 0; var t = 0.0
        while (t < seconds) {
            t += dt
            val f = frame(t, focus, speed)
            val hit = tracker.update(luma(if (blur) listOf(-.25, 0.0, .25).map { frame(t + it * dt, focus, speed) } else listOf(f)))
            // Position prolongée sur la trajectoire (sujet non reconnu) : comptée comme perdue, pas comme une fausse cible
            if (hit == null || hit.predicted) { lost++; continue }
            if (hypot((hit.nx * 640 - f.ballX).toDouble(), (hit.ny * 426 - f.ballY).toDouble()) > f.ballRadius * 1.6) off++
        }
        return lost to off
    }

    @Test
    fun `la balle de la demo est suivie sans decrocher, quelle que soit la cadence et la mise au point`() {
        for (fps in listOf(5, 10, 20)) {
            assertEquals(0 to 0, follow(fps, 30.0) { null }, "net à $fps i/s")
            assertEquals(0 to 0, follow(fps, 30.0) { it }, "mise au point sur la balle à $fps i/s")
            assertEquals(0 to 0, follow(fps, 30.0) { 0.45 }, "mise au point fixe à $fps i/s")
            assertEquals(0 to 0, follow(fps, 30.0) { 0.45 + (it - 0.45) * 0.3 }, "mise au point en retard à $fps i/s")
        }
    }

    @Test
    fun `un sujet rapide et flou reste suivi, sans jamais s'accrocher a autre chose`() {
        // Jusqu'à ~15 % de la largeur de visée par image, avec flou de bougé : quelques images manquées au plus
        for ((speed, fps) in listOf(4.0 to 5, 8.0 to 10, 14.0 to 20)) for (blur in listOf(false, true)) {
            val n = (12.0 * fps).toInt()
            val (lost, off) = follow(fps, 12.0, speed, blur) { null }
            assertEquals(0, off, "×$speed à $fps i/s, flou=$blur : hors de la balle")
            assertTrue(lost <= n / 20, "×$speed à $fps i/s, flou=$blur : $lost images perdues sur $n")
        }
    }
}
