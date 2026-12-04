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
        fun passes(depth: Double, draw: (dx: Int, dy: Int, alpha: Int) -> Unit) {
            val offs = frame.blurOffsets(frame.blur(depth))
            offs.forEach { (dx, dy) -> draw(dx.toInt(), dy.toInt(), frame.passAlpha(offs.size)) }
        }
        fun col(argb: Int, alpha: Int) = Color((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, alpha)
        passes(1.0) { _, dy, a -> g.color = col(frame.ground, a); g.fillRect(0, frame.groundTop + dy, w, h) }
        frame.posts.forEach { (x, y, pw, ph) -> passes(1.0) { dx, dy, a -> g.color = col(frame.post, a); g.fillRect(x + dx, y + dy, pw, ph) } }
        val r = frame.ballRadius
        passes(frame.ballDepth) { dx, dy, a ->
            g.color = col(frame.ball, a); g.fillOval(frame.ballX - r + dx, frame.ballY - r + dy, 2 * r, 2 * r)
            g.color = col(frame.highlight, a); g.fillOval(frame.ballX - r / 2 + dx, frame.ballY - r / 2 + dy, r / 3 + 1, r / 3 + 1)
        }
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
    }
}
