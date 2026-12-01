package dev.zremote.sim

import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** Rendu JVM (java.awt) : jamais chargé sur Android, qui fournit son propre [FrameRenderer]. */
class AwtRenderer : FrameRenderer {
    init {
        if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
    }

    override fun jpeg(frame: SceneFrame): ByteArray {
        val w = frame.width
        val h = frame.height
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.paint = GradientPaint(0f, 0f, Color(frame.skyTop), 0f, h.toFloat(), Color(frame.skyBottom))
        g.fillRect(0, 0, w, h)
        g.color = Color(frame.ground)
        g.fillRect(0, frame.groundTop, w, h)
        val r = frame.ballRadius
        g.color = Color(frame.ball)
        g.fillOval(frame.ballX - r, frame.ballY - r, 2 * r, 2 * r)
        frame.afArea?.let { (x, y) -> g.color = Color.WHITE; g.drawRect(x - 20, y - 20, 40, 40) }
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
    }
}
