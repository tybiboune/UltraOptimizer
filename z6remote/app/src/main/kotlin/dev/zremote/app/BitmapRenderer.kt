package dev.zremote.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import dev.zremote.sim.FrameRenderer
import dev.zremote.sim.SceneFrame
import java.io.ByteArrayOutputStream

/** Rendu Android de la scène du simulateur (mode démo), même géométrie que le rendu JVM. */
class BitmapRenderer(private val quality: Int = 80) : FrameRenderer {
    override fun jpeg(frame: SceneFrame): ByteArray {
        val w = frame.width.toFloat()
        val h = frame.height.toFloat()
        val bmp = createBitmap(frame.width, frame.height)
        val c = Canvas(bmp)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, h, frame.skyTop, frame.skyBottom, Shader.TileMode.CLAMP) })
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun paint(argb: Int, alpha: Int) { p.color = argb; p.alpha = alpha }
        val gTop = frame.groundTop.toFloat()
        drawBlurred(frame, 1.0) { dx, dy, a -> paint(frame.ground, a); c.drawRect(0f, gTop + dy, w, h, p) }
        frame.posts.forEach { (x, y, pw, ph) ->
            drawBlurred(frame, 1.0) { dx, dy, a -> paint(frame.post, a); c.drawRect(x + dx, y + dy, x + pw + dx, y + ph + dy, p) }
        }
        val r = frame.ballRadius.toFloat()
        drawBlurred(frame, frame.ballDepth) { dx, dy, a ->
            paint(frame.ball, a); c.drawCircle(frame.ballX + dx, frame.ballY + dy, r, p)
            paint(frame.highlight, a); c.drawCircle(frame.ballX - r / 3 + dx, frame.ballY - r / 3 + dy, r / 6 + 0.5f, p)
        }
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it); bmp.recycle() }.toByteArray()
    }

    private inline fun drawBlurred(frame: SceneFrame, depth: Double, draw: (dx: Float, dy: Float, alpha: Int) -> Unit) {
        val offs = frame.blurOffsets(frame.blur(depth))
        val a = frame.passAlpha(offs.size)
        offs.forEach { (dx, dy) -> draw(dx, dy, a) }
    }
}
