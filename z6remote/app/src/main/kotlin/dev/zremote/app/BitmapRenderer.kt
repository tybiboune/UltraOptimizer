package dev.zremote.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
        c.drawRect(0f, frame.groundTop.toFloat(), w, h, Paint().apply { color = frame.ground })
        c.drawCircle(frame.ballX.toFloat(), frame.ballY.toFloat(), frame.ballRadius.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = frame.ball })
        frame.afArea?.let { (x, y) ->
            c.drawRect(x - 20f, y - 20f, x + 20f, y + 20f, Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2f })
        }
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it); bmp.recycle() }.toByteArray()
    }
}
