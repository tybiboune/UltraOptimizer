package dev.zremote.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Aperçu vidéo d'un timelapse (bloc 2.10) : les images, une par vue, mises au format 16:9 (bandes noires si besoin)
 * et encodées en H.264 dans un MP4, à [fps] images par seconde.
 */
object TimelapseVideo {
    const val WIDTH = 1920
    const val HEIGHT = 1080

    /**
     * Encode [count] images ([frame] : l'image i, null pour reprendre la précédente) dans [out], en [w]×[h]. [progress] :
     * images faites. Annulable entre deux images.
     */
    suspend fun encode(out: File, count: Int, fps: Int, w: Int = WIDTH, h: Int = HEIGHT, frame: suspend (Int) -> Bitmap?, progress: (Int) -> Unit = {}) {
        require(count > 0)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 16_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val canvasBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBmp)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val argb = IntArray(w * h)
        var track = -1
        var muxing = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var next = 0
            var inputDone = false
            var drawn = false
            while (true) {
                if (!inputDone) {
                    val ix = codec.dequeueInputBuffer(10_000)
                    if (ix >= 0) {
                        val pts = next * 1_000_000L / fps
                        if (next == count) {
                            codec.queueInputBuffer(ix, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            coroutineContext.ensureActive()
                            frame(next)?.let { b -> fit(canvas, b, w, h, paint); b.recycle(); drawn = true }
                            if (!drawn) canvas.drawColor(Color.BLACK)
                            canvasBmp.getPixels(argb, 0, w, 0, 0, w, h)
                            val image = codec.getInputImage(ix) ?: error("no input image")
                            fillYuv(argb, w, h, image)
                            codec.queueInputBuffer(ix, 0, w * h * 3 / 2, pts, 0)
                            next++
                            progress(next)
                        }
                    }
                }
                val ox = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    ox == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start(); muxing = true }
                    ox >= 0 -> {
                        val buf = codec.getOutputBuffer(ox)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (buf != null && info.size > 0 && muxing) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(ox, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
            runCatching { if (muxing) muxer.stop() }; runCatching { muxer.release() }
            canvasBmp.recycle()
        }
    }

    /** Image entière dans le cadre, centrée, bandes noires autour. */
    private fun fit(canvas: Canvas, b: Bitmap, w: Int, h: Int, paint: Paint) {
        canvas.drawColor(Color.BLACK)
        val s = minOf(w.toFloat() / b.width, h.toFloat() / b.height)
        val dw = (b.width * s).toInt(); val dh = (b.height * s).toInt()
        val l = (w - dw) / 2; val t = (h - dh) / 2
        canvas.drawBitmap(b, null, Rect(l, t, l + dw, t + dh), paint)
    }

    /** ARGB → YUV 4:2:0 (BT.601, plage limitée) dans les plans de l'image d'entrée du codeur, quels que soient leurs pas. */
    private fun fillYuv(argb: IntArray, w: Int, h: Int, image: android.media.Image) {
        val (yP, uP, vP) = image.planes
        val yb = yP.buffer; val ub = uP.buffer; val vb = vP.buffer
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) yb.put(y * yP.rowStride + x * yP.pixelStride, luma(argb[row + x]).toByte())
        }
        for (y in 0 until h / 2) for (x in 0 until w / 2) {
            val c = argb[(2 * y) * w + 2 * x]
            val (u, v) = chroma(c)
            ub.put(y * uP.rowStride + x * uP.pixelStride, u.toByte())
            vb.put(y * vP.rowStride + x * vP.pixelStride, v.toByte())
        }
    }

    /** Y (BT.601, 16–235). */
    fun luma(c: Int): Int {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        return ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
    }

    /** U, V (BT.601, 16–240). */
    fun chroma(c: Int): Pair<Int, Int> {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        return (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128) to (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128)
    }
}
