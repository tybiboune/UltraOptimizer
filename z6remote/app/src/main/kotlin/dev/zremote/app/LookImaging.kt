package dev.zremote.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.provider.MediaStore
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import dev.zremote.camera.CubeLut
import dev.zremote.camera.JpegExif
import dev.zremote.camera.LookParams
import dev.zremote.camera.LookRenderer
import dev.zremote.camera.LookStats
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.stream.IntStream
import kotlin.math.min

/**
 * Rendu des looks sur des images Android : visée (à chaque image), vignettes du carrousel, et pleine définition
 * (JPEG rapatrié du boîtier, traité par bandes pour tenir en mémoire, EXIF de l'original recopié).
 * Calcul sur le GPU ([LookGpu]) dès qu'il est disponible, sinon sur le CPU ([LookRenderer]).
 */
object LookImaging {
    /**
     * Teinte (0–1, au millième) moyenne de 5 × 5 pixels autour de ([nx], [ny]), coordonnées normalisées d'une image
     * [w] × [h] ; null si la couleur est trop neutre (peu saturée ou trop sombre) pour servir de couleur partielle.
     */
    fun hueAt(w: Int, h: Int, nx: Float, ny: Float, pixel: (Int, Int) -> Int?): Float? {
        if (w <= 0 || h <= 0) return null
        val cx = (nx * w).toInt().coerceIn(0, w - 1); val cy = (ny * h).toInt().coerceIn(0, h - 1)
        var r = 0f; var g = 0f; var b = 0f; var n = 0
        for (y in (cy - 2).coerceAtLeast(0)..(cy + 2).coerceAtMost(h - 1)) for (x in (cx - 2).coerceAtLeast(0)..(cx + 2).coerceAtMost(w - 1)) {
            val c = pixel(x, y) ?: continue
            r += ((c shr 16) and 0xFF) / 255f; g += ((c shr 8) and 0xFF) / 255f; b += (c and 0xFF) / 255f; n++
        }
        if (n == 0) return null
        val hsv = FloatArray(3)
        dev.zremote.camera.LookRenderer.rgbToHsv(r / n, g / n, b / n, hsv)
        if (hsv[1] < .15f || hsv[2] < .08f) return null
        return Math.round(hsv[0] * 1000f) / 1000f
    }

    /** Visée réduite à [width] px de large, en niveaux de gris (suivi du sujet) ; null si l'image est illisible. */
    fun luma(b: Bitmap, width: Int = 160): dev.zremote.camera.Luma? = runCatching {
        val h = maxOf(1, b.height * width / b.width)
        val sc = b.scale(width, h)
        val px = IntArray(width * h)
        sc.getPixels(px, 0, width, 0, 0, width, h)
        if (sc !== b) sc.recycle()
        dev.zremote.camera.Luma.ofArgb(width, h, px)
    }.getOrNull()

    fun hueAt(b: Bitmap, nx: Float, ny: Float): Float? = hueAt(b.width, b.height, nx, ny) { x, y -> runCatching { b.getPixel(x, y) }.getOrNull() }

    private val renderers = object : LinkedHashMap<Pair<LookParams, LookStats?>, LookRenderer>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<LookParams, LookStats?>, LookRenderer>?) = size > 40
    }

    /**
     * Rendu d'une recette (LUT 3D calculée une fois, puis gardée). Pour une ambiance de référence, la LUT dépend aussi
     * de l'image traitée : [current], sa mesure arrondie (une visée stable ne recalcule rien).
     */
    fun renderer(p: LookParams, current: LookStats? = null): LookRenderer {
        val key = p to current?.takeIf { p.ref != null }?.rounded()
        return synchronized(renderers) { renderers.getOrPut(key) { LookRenderer(p, key.second) } }
    }

    /** Mesure d'ambiance d'une image Android (réduite à 64 px de large). */
    fun stats(src: Bitmap): LookStats {
        val w = min(64, src.width); val h = (src.height * w / src.width).coerceAtLeast(1)
        val small = if (w == src.width) src else src.scale(w, h)
        val px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
        if (small !== src) small.recycle()
        return LookStats.of(px, w, h)
    }

    /** Taille du grain en pixels de l'image, pour un réglage 1 : celle d'une visée de 600 px de large. */
    internal fun grainScale(w: Int) = (w / 600f).coerceAtLeast(.25f)

    /** Version au look de [src] (laissée intacte), intensité [k] de 0 à 1 ; [time] renouvelle le grain. */
    fun render(src: Bitmap, p: LookParams, k: Float, time: Int = 0): Bitmap {
        val w = src.width; val h = src.height
        // GPU d'abord (visée, vignettes, relecture) ; le CPU reste le secours et la référence des tests
        if (LookGpu.available) LookGpu.render(src, renderer(p, if (p.ref != null) stats(src) else null), k, time, grainScale(w))?.let { out ->
            return if (p.frame == 1) instant(src, out, k).also { out.recycle() } else out
        }
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        renderer(p, if (p.ref != null) LookStats.of(px, w, h) else null).apply(px, w, h, k, time, grainScale(w))
        val out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        return if (p.frame == 1) instant(src, out, k).also { out.recycle() } else out
    }

    /**
     * Image de visée sur le GPU ([LookGpu.live]) : image affichée selon [mode] (look [p] à l'intensité [k], fausses
     * couleurs, LUT [cube]), image réduite de l'histogramme et calque des aides. null : pas de GPU, calcul CPU.
     */
    fun live(src: Bitmap, p: LookParams, k: Float, time: Int, mode: Int, cube: CubeLut?, peaking: Int?, zebra: Int?): LookGpu.Live? {
        val r = if (mode == LookGpu.LOOK) renderer(p, if (p.ref != null) stats(src) else null) else null
        val g = LookGpu.live(src, mode, r, cube, k, time, grainScale(src.width), peaking, zebra) ?: return null
        val f = g.frame
        if (mode != LookGpu.LOOK || p.frame != 1 || f == null) return g
        return LookGpu.Live(instant(src, f, k).also { f.recycle() }, g.overlay, g.small, g.aw, g.ah, g.displayed)
    }

    /**
     * Vignettes de plusieurs looks ([items] : recette et intensité) : [src] réduite une fois à [width] px de large, puis
     * tous les looks en un passage GPU (atlas) ; sinon un rendu CPU par look.
     */
    fun thumbs(src: Bitmap, items: List<Pair<LookParams, Float>>, width: Int = 120): List<Bitmap> {
        val w = min(width, src.width)
        val small = src.scale(w, (src.height * w / src.width).coerceAtLeast(1))
        try {
            if (LookGpu.available) {
                val st = if (items.any { it.first.ref != null }) stats(small) else null
                LookGpu.atlas(small, items.map { (p, k) -> renderer(p, if (p.ref != null) st else null) to k }, grainScale(w))?.let { outs ->
                    return outs.mapIndexed { i, out ->
                        val (p, k) = items[i]
                        if (p.frame == 1) instant(small, out, k).also { out.recycle() } else out
                    }
                }
            }
            return items.map { (p, k) -> render(small, p, k) }
        } finally {
            if (small !== src) small.recycle()
        }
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
        if (LookGpu.available) runCatching { renderJpegTiles(jpeg, p, k, quality) }.getOrNull()?.let { return it }
        fun decode(sample: Int) = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inMutable = true; inSampleSize = sample })
        var bmp = (try { decode(if (p.frame == 1) 2 else 1) } catch (e: OutOfMemoryError) { decode(if (p.frame == 1) 4 else 2) })
            ?: throw IOException("JPEG")
        val w = bmp.width; val h = bmp.height
        // Version réduite de l'image entière : cartes floues (halo, lueur, clarté, miniature) et mesure d'ambiance
        val sw = min(w, 640); val sh = (h * sw / w).coerceAtLeast(1)
        val blurs = p.halo > 0f || p.glow > 0f || p.clar != 0f || p.tilt > 0f
        val spx = if (blurs || p.ref != null) {
            val small = bmp.scale(sw, sh)
            IntArray(sw * sh).also { small.getPixels(it, 0, sw, 0, 0, sw, sh); if (small !== bmp) small.recycle() }
        } else null
        val r = renderer(p, if (p.ref != null && spx != null) LookStats.of(spx, sw, sh) else null)
        if (LookGpu.renderInPlace(bmp, r, k, 0, grainScale(w))) {
            if (p.frame == 1) bmp = instant(null, bmp, k).also { bmp.recycle() }
            val out = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it); bmp.recycle() }.toByteArray()
            return JpegExif.segment(jpeg)?.let { JpegExif.insert(out, it) } ?: out
        }
        val maps = if (blurs && spx != null) r.maps(spx, sw, sh) else null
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
                if (b > a) r.applyRows(buf, w, h, y + a, b - a, a * w, fx, maps, k, 0, grainScale(w))
            }
            bmp.setPixels(buf, 0, w, 0, y, w, n)
            y += n
        }
        if (p.frame == 1) bmp = instant(null, bmp, k).also { bmp.recycle() }
        val out = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it); bmp.recycle() }.toByteArray()
        return JpegExif.segment(jpeg)?.let { JpegExif.insert(out, it) } ?: out
    }
}

/**
 * Pleine définition sur le GPU par tuiles ([LookGpu.renderTiles]) : chaque tuile est décodée à part dans le JPEG
 * (décodage par régions), le look est écrit dans une seule image de sortie ; jamais l'image entière en texture. Cadre
 * instantané : demi-définition (deux images en mémoire). null si le GPU ou le décodage par régions refuse.
 */
private fun renderJpegTiles(jpeg: ByteArray, p: LookParams, k: Float, quality: Int): ByteArray? {
    val dec = regionDecoder(jpeg) ?: return null
    try {
        val s = if (p.frame == 1) 2 else 1
        val w = dec.width / s; val h = dec.height / s
        if (w <= 0 || h <= 0) return null
        // Ambiance d'une photo de référence : mesurée sur une version réduite (les flous sont lus dans chaque tuile)
        val st = if (p.ref != null) {
            var sample = 1
            while (dec.width / (sample * 2) >= 640) sample *= 2
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.let { b -> LookImaging.stats(b).also { b.recycle() } }
        } else null
        val r = LookImaging.renderer(p, st)
        var out = try { createBitmap(w, h) } catch (e: OutOfMemoryError) { return null }
        val opts = BitmapFactory.Options().apply { inSampleSize = s }
        val ok = LookGpu.renderTiles(out, { reg ->
            dec.decodeRegion(Rect(reg.left * s, reg.top * s, min(dec.width, reg.right * s), min(dec.height, reg.bottom * s)), opts)
        }, r, k, LookImaging.grainScale(w))
        if (!ok) { out.recycle(); return null }
        if (p.frame == 1) out = LookImaging.instant(null, out, k).also { out.recycle() }
        val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, quality, it); out.recycle() }.toByteArray()
        return JpegExif.segment(jpeg)?.let { JpegExif.insert(bytes, it) } ?: bytes
    } finally {
        dec.recycle()
    }
}

/** Décodeur par régions d'un JPEG en mémoire ; null s'il est refusé. */
@Suppress("DEPRECATION")
private fun regionDecoder(jpeg: ByteArray): BitmapRegionDecoder? = runCatching {
    if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size)
    else BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
}.getOrNull()

/** Version au look d'une prise, trouvée dans l'album : identifiant, clé de l'original ([LookAlbum.key]), look. */
data class AlbumVersion(val id: Long, val key: String, val look: String)

/** Album ZRemote du téléphone (Images › ZRemote) : versions au look et originaux gardés avec elles. */
object LookAlbum {
    /** Nom de la version au look : celui de l'original, suivi du look. */
    fun name(original: String, lookId: String) = original.substringBeforeLast('.') + "_" + lookId + ".jpg"

    /** Clé qui relie un fichier de la carte à ses versions : son nom sans extension, en capitales. */
    fun key(filename: String) = dev.zremote.app.ui.versionKey(filename)

    private val COPY = Regex(""" \(\d+\)$""")
    private val LOOK = Regex("[a-z][a-z0-9]*")

    /**
     * Ce qu'un nom de l'album désigne : (clé de l'original, look), ou null (original gardé, autre fichier).
     * « DSC_0042_nbd.jpg » → (DSC_0042, nbd) ; « DSC_0042.JPG » n'est pas une version (pas de look en minuscules).
     */
    fun parse(name: String): Pair<String, String>? {
        if (!name.endsWith(".jpg", ignoreCase = true)) return null
        val stem = name.substringBeforeLast('.').replace(COPY, "")
        val i = stem.lastIndexOf('_')
        if (i <= 0) return null
        val look = stem.substring(i + 1)
        if (!LOOK.matches(look)) return null
        return key(stem.substring(0, i)) to look
    }

    /** Versions de l'album, une par prise et par look (la plus récente si un look a été enregistré plusieurs fois). */
    fun versions(files: List<Pair<Long, String>>): List<AlbumVersion> = files.sortedByDescending { it.first }
        .mapNotNull { (id, name) -> parse(name)?.let { (k, l) -> AlbumVersion(id, k, l) } }
        .distinctBy { it.key to it.look }
}

/** Album du téléphone vu par l'application (remplaçable dans les essais). */
interface PhotoAlbum {
    /** Enregistre [bytes] sous [name] ; un fichier de même nom laissé par l'application est remplacé. */
    fun save(name: String, bytes: ByteArray)
    /** Enregistre la vidéo [file] (MP4) sous [name], dans le même dossier. */
    fun saveVideo(name: String, file: java.io.File) = save(name, file.readBytes())
    /** Fichiers JPEG de l'album que l'application voit : (identifiant, nom). */
    fun list(): List<Pair<Long, String>>
    /** Fichiers de l'album que l'application voit (JPEG, NEF, HEIF…), avec date et taille quand elles sont connues. */
    fun files(): List<AlbumFile> = list().map { (id, name) -> AlbumFile(id, name) }
    /** Vignette de [id] ([max] pixels sur le grand côté) : aperçu du système (NEF compris), à défaut [image]. */
    fun thumb(id: Long, max: Int): Bitmap? = image(id, max)
    /** Image réduite ([max] pixels sur le grand côté), ou null. */
    fun image(id: Long, max: Int): Bitmap?
    /** Flux du fichier complet (décodage en pleine définition par zones), ou null. */
    fun open(id: Long): java.io.InputStream? = null
    fun delete(id: Long): Boolean
    /** Séances Studio rangées dans Téléchargements/ZRemote (bloc 11.2). */
    fun studioSessions(): List<StudioFolder> = emptyList()
}

/** Dossier d'une séance Studio : nom (dossier) et nombre de vues (journal et fichiers XMP non comptés). */
data class StudioFolder(val name: String, val files: Int)

/** Fichier de l'album : identifiant, nom, date (ms, prise ou ajout ; 0 : inconnue), taille (octets). */
data class AlbumFile(val id: Long, val name: String, val dateMs: Long = 0, val size: Long = 0)

/** Album réel : MediaStore, dossier Pictures/ZRemote (fichiers créés par l'application, sans permission). */
class MediaStoreAlbum(private val context: Context) : PhotoAlbum {
    private val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private fun uri(id: Long) = android.content.ContentUris.withAppendedId(collection, id)

    override fun list(): List<Pair<Long, String>> = buildList {
        context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf("$DIR/"), null)?.use { c ->
            while (c.moveToNext()) add(c.getLong(0) to c.getString(1).orEmpty())
        }
    }

    override fun files(): List<AlbumFile> = buildList {
        val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.SIZE)
        context.contentResolver.query(collection, cols, "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf("$DIR/"), null)?.use { c ->
            while (c.moveToNext()) {
                val taken = if (c.isNull(2)) 0L else c.getLong(2)
                add(AlbumFile(c.getLong(0), c.getString(1).orEmpty(), taken.takeIf { it > 0 } ?: (c.getLong(3) * 1000), c.getLong(4)))
            }
        }
    }

    override fun studioSessions(): List<StudioFolder> {
        val counts = LinkedHashMap<String, Int>()
        val downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        context.contentResolver.query(downloads, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$STUDIO_DIR/%"), null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0).orEmpty().removePrefix("$STUDIO_DIR/").trimEnd('/')
                if (name.isEmpty() || '/' in name) continue
                val shot = c.getString(1).orEmpty().substringAfterLast('.', "").lowercase() !in SIDE_FILES
                counts[name] = (counts[name] ?: 0) + if (shot) 1 else 0
            }
        }
        return counts.map { StudioFolder(it.key, it.value) }.sortedBy { it.name.lowercase() }
    }

    override fun thumb(id: Long, max: Int): Bitmap? =
        runCatching { context.contentResolver.loadThumbnail(uri(id), android.util.Size(max, max), null) }.getOrNull() ?: runCatching { image(id, max) }.getOrNull()

    override fun save(name: String, bytes: ByteArray) {
        val resolver = context.contentResolver
        list().filter { it.second == name }.forEach { runCatching { resolver.delete(uri(it.first), null, null) } }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MediaStoreSink.MIME[name.substringAfterLast('.').lowercase()] ?: "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, DIR)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException(context.getString(R.string.err_write, DIR))
        try {
            (resolver.openOutputStream(uri) ?: throw IOException(context.getString(R.string.err_stream))).use { it.write(bytes) }
            Geotag.current?.let { Geotag.write(resolver, uri, it) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    /** Vidéo dans Pictures/ZRemote (collection des vidéos : le dossier Images l'accepte). */
    override fun saveVideo(name: String, file: java.io.File) {
        val resolver = context.contentResolver
        val videos = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, DIR)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(videos, values) ?: throw IOException(context.getString(R.string.err_write, DIR))
        try {
            (resolver.openOutputStream(uri) ?: throw IOException(context.getString(R.string.err_stream))).use { o -> file.inputStream().use { it.copyTo(o) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    override fun image(id: Long, max: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // decodeStream rend toujours null en lecture des seules dimensions : on regarde outWidth, pas le résultat
        (resolver.openInputStream(uri(id)) ?: return null).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = sampleFor(bounds.outWidth, bounds.outHeight, max)
        return resolver.openInputStream(uri(id))?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }

    override fun open(id: Long): java.io.InputStream? = context.contentResolver.openInputStream(uri(id))

    override fun delete(id: Long) = context.contentResolver.delete(uri(id), null, null) > 0

    companion object {
        private const val DIR = "Pictures/ZRemote"
        /** Séances Studio ([CameraSession.startStudio]). */
        private const val STUDIO_DIR = "Download/ZRemote"
        private val SIDE_FILES = setOf("csv", "xmp")

        /** Plus grand sous-échantillonnage (puissance de 2) gardant le grand côté d'au moins [max] px. */
        fun sampleFor(w: Int, h: Int, max: Int): Int {
            var sample = 1
            while (maxOf(w, h) / (sample * 2) >= max) sample *= 2
            return sample
        }
    }
}
