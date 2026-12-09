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

/**
 * Suivi de la balle de la scène de démonstration (orange sur un ciel bleu de même luminosité : en gris seul, le suivi
 * se confondait avec le ciel et décrochait en une seconde), à plusieurs cadences de visée et mises au point.
 */
class SubjectTrackerDemoTest {
    private fun luma(f: SceneFrame): Luma {
        val img = ImageIO.read(java.io.ByteArrayInputStream(AwtRenderer().jpeg(f)))
        val w = 160; val h = img.height * w / img.width
        val sc = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        sc.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(img, 0, 0, w, h, null); dispose() }
        return Luma.ofArgb(w, h, IntArray(w * h) { sc.getRGB(it % w, it / w) })
    }

    private fun frame(t: Double, focus: (Double) -> Double?): SceneFrame {
        val ph = t * 0.6
        return SceneFrame(640, 426, 1.0, ph, focus(SceneFrame(640, 426, 1.0, ph).ballDepth))
    }

    private fun follow(fps: Int, seconds: Double, focus: (Double) -> Double?): Pair<Int, Int> {
        val f0 = frame(0.0, focus)
        val tracker = SubjectTracker()
        assertNotNull(tracker.start(luma(f0), f0.ballX / 640f, f0.ballY / 426f).takeIf { it })
        var lost = 0; var off = 0; var t = 0.0
        while (t < seconds) {
            t += 1.0 / fps
            val f = frame(t, focus)
            val hit = tracker.update(luma(f))
            if (hit == null) { lost++; continue }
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
}
