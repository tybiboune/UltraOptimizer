package dev.zremote.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.provider.MediaStore
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import dev.zremote.camera.JpegExif
import dev.zremote.camera.LookParams
import dev.zremote.camera.LookRenderer
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.stream.IntStream
import kotlin.math.min

/**
 * Rendu des looks sur des images Android : visée (à chaque image), vignettes du carrousel, et pleine définition
 * (JPEG rapatrié du boîtier, traité par bandes pour tenir en mémoire, EXIF de l'original recopié).
 */
object LookImaging {
    private val renderers = object : LinkedHashMap<LookParams, LookRenderer>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LookParams, LookRenderer>?) = size > 40
    }

    /** Rendu d'une recette (LUT 3D calculée une fois, puis gardée). */
    fun renderer(p: LookParams): LookRenderer = synchronized(renderers) { renderers.getOrPut(p) { LookRenderer(p) } }

    /** Taille du grain en pixels de l'image, pour un réglage 1 : celle d'une visée de 600 px de large. */
    private fun grainScale(w: Int) = (w / 600f).coerceAtLeast(.25f)

    /** Version au look de [src] (laissée intacte), intensité [k] de 0 à 1 ; [time] renouvelle le grain. */
    fun render(src: Bitmap, p: LookParams, k: Float, time: Int = 0): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        renderer(p).apply(px, w, h, k, time, grainScale(w))
        val out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        return if (p.frame == 1) instant(src, out, k).also { out.recycle() } else out
    }

    /** Vignette : [src] réduite à [width] px de large, puis rendue. */
    fun thumb(src: Bitmap, p: LookParams, k: Float, width: Int = 120): Bitmap {
        val w = min(width, src.width)
        val small = src.scale(w, (src.height * w / src.width).coerceAtLeast(1))
        return render(small, p, k).also { if (small !== src) small.recycle() }
    }

    /**
     * Cadre instantané : l'image au look posée dans un tirage blanc, bord bas plus large. Sous le papier, l'original
     * transparaît quand l'intensité est partielle ([original] null : papier plein).
     */
    fun instant(original: Bitmap?, look: Bitmap, k: Float): Bitmap {
        val w = look.width; val h = look.height
        val res = createBitmap(w, h)
        val c = Canvas(res)
        val filter = Paint(Paint.FILTER_BITMAP_FLAG)
        val paper = LookRenderer.PAPER
        if (original != null) c.drawBitmap(original, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), filter)
        c.drawARGB(if (original != null) (k * 255).toInt().coerceIn(0, 255) else 255, (paper.r * 255).toInt(), (paper.g * 255).toInt(), (paper.b * 255).toInt())
        val i = LookRenderer.INSTANT_INSET
        c.drawBitmap(look, null, RectF(i[0] * w, i[1] * h, i[2] * w, i[3] * h), filter)
        return res
    }

    /**
     * Version au look d'un JPEG du boîtier, en JPEG (qualité [quality]) avec l'EXIF de l'original (date, réglages,
     * orientation). Le cadre instantané se calcule en demi-définition (deux images en mémoire).
     */
    fun renderJpeg(jpeg: ByteArray, p: LookParams, k: Float, quality: Int = 92): ByteArray {
        fun decode(sample: Int) = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inMutable = true; inSampleSize = sample })
        var bmp = (try { decode(if (p.frame == 1) 2 else 1) } catch (e: OutOfMemoryError) { decode(if (p.frame == 1) 4 else 2) })
            ?: throw IOException("JPEG")
        val w = bmp.width; val h = bmp.height
        val r = renderer(p)
        // Halo : hautes lumières floutées, prises sur une version réduite de l'image entière
        val halo = if (p.halo > 0f) {
            val sw = min(w, 640); val sh = (h * sw / w).coerceAtLeast(1)
            val small = bmp.scale(sw, sh)
            val spx = IntArray(sw * sh).also { small.getPixels(it, 0, sw, 0, 0, sw, sh) }
            if (small !== bmp) small.recycle()
            r.haloMap(spx, sw, sh)
        } else null
        val fx = r.effects(w, h)
        // Bandes de 256 lignes, chacune découpée en quatre morceaux calculés en parallèle
        val band = 256
        val buf = IntArray(w * band)
        var y = 0
        while (y < h) {
            val n = min(band, h - y)
            bmp.getPixels(buf, 0, w, 0, y, w, n)
            val parts = 4
            IntStream.range(0, parts).parallel().forEach { i ->
                val a = n * i / parts; val b = n * (i + 1) / parts
                if (b > a) r.applyRows(buf, w, h, y + a, b - a, a * w, fx, halo, k, 0, grainScale(w))
            }
            bmp.setPixels(buf, 0, w, 0, y, w, n)
            y += n
        }
        if (p.frame == 1) bmp = instant(null, bmp, k).also { bmp.recycle() }
        val out = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it); bmp.recycle() }.toByteArray()
        return JpegExif.segment(jpeg)?.let { JpegExif.insert(out, it) } ?: out
    }
}

/** Album ZRemote du téléphone (Images › ZRemote) : versions au look et originaux gardés avec elles. */
object LookAlbum {
    /** Nom de la version au look : celui de l'original, suivi du look. */
    fun name(original: String, lookId: String) = original.substringBeforeLast('.') + "_" + lookId + ".jpg"

    fun save(context: Context, name: String, bytes: ByteArray) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MediaStoreSink.MIME[name.substringAfterLast('.').lowercase()] ?: "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ZRemote")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException(context.getString(R.string.err_write, "Pictures/ZRemote"))
        try {
            (resolver.openOutputStream(uri) ?: throw IOException(context.getString(R.string.err_stream))).use { it.write(bytes) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }
}
