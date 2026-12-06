package dev.zremote.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors

/**
 * Point lumineux le plus brillant d'une image de luminance ([lum] : 0..255 en x, y), 0..1, ou null : rien d'assez
 * brillant, ou scène trop claire pour isoler une source (plus de 3 % de l'image au niveau du pic).
 */
internal object BrightSpot {
    private const val MIN_PEAK = 200
    private const val GRID = 160

    fun find(w: Int, h: Int, lum: (Int, Int) -> Int): FloatArray? {
        val step = maxOf(1, w / GRID)
        var peak = -1; var px = 0; var py = 0
        var y = 0
        while (y < h) { var x = 0; while (x < w) { val v = lum(x, y); if (v > peak) { peak = v; px = x; py = y }; x += step }; y += step }
        if (peak < MIN_PEAK) return null
        val thr = maxOf(peak - 30, 170)
        val r = w / 8
        var n = 0; var all = 0; var total = 0; var sx = 0.0; var sy = 0.0
        y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                total++
                if (lum(x, y) >= thr) {
                    all++
                    if (kotlin.math.abs(x - px) <= r && kotlin.math.abs(y - py) <= r) { n++; sx += x; sy += y }
                }
                x += step
            }
            y += step
        }
        if (all > total * 0.03) return null
        return floatArrayOf((sx / n / w).toFloat(), (sy / n / h).toFloat())
    }

    /** Position dans l'image remise droite (rotation horaire [degrees] du capteur). */
    fun upright(p: FloatArray, degrees: Int): FloatArray = when ((degrees % 360 + 360) % 360) {
        90 -> floatArrayOf(1 - p[1], p[0])
        180 -> floatArrayOf(1 - p[0], 1 - p[1])
        270 -> floatArrayOf(p[1], 1 - p[0])
        else -> p
    }
}

/**
 * Pose en direct vue par la caméra frontale : les images successives cumulées comme sur le capteur pendant une pose
 * longue (« éclaircir » : chaque pixel garde sa valeur la plus forte), en basse définition (320 px au plus), dans
 * l'image remise droite. Le fond de la scène vient de la première image, atténué ; seules les zones nettement
 * éclairées s'ajoutent ensuite, pour que le bruit des images sombres ne voile pas tout.
 *
 * [recording] : cumul en cours (obturateur ouvert) ; [reset] : nouvel essai. [image] : dernier état, sur le fil
 * principal. Le calcul se fait sur le fil d'analyse ; l'affichage alterne entre trois images pour ne jamais montrer
 * une image en cours d'écriture.
 */
internal class LightComposite {
    @Volatile var recording = false
    @Volatile private var clear = true
    var image by mutableStateOf<ImageBitmap?>(null)
        private set
    private var acc = IntArray(0)
    private var w = 0
    private var h = 0
    private var fresh = true
    private val ring = arrayOfNulls<Bitmap>(3)
    private var k = 0

    fun reset() { clear = true }

    /**
     * Ajoute une image RGBA ([px] : octet du pixel (x, y) du capteur), de [sw] × [sh] pixels, tournée de [rot] degrés.
     * Rend l'image à publier, ou null (rien de neuf).
     */
    fun add(sw: Int, sh: Int, rot: Int, px: (Int, Int) -> Int): Bitmap? {
        if (clear) { clear = false; fresh = true; cleared = true }
        if (!recording) return null
        val r = (rot % 360 + 360) % 360
        val uw = if (r % 180 == 0) sw else sh
        val uh = if (r % 180 == 0) sh else sw
        val scale = maxOf(1, (maxOf(uw, uh) + MAX - 1) / MAX)
        val tw = uw / scale; val th = uh / scale
        if (tw != w || th != h) { w = tw; h = th; acc = IntArray(tw * th); fresh = true; ring.fill(null) }
        for (v in 0 until th) for (u in 0 until tw) {
            // Pixel du capteur correspondant au point (u, v) de l'image droite
            val ux = u * scale; val vy = v * scale
            val sx: Int; val sy: Int
            when (r) {
                90 -> { sx = vy; sy = sh - 1 - ux }
                180 -> { sx = sw - 1 - ux; sy = sh - 1 - vy }
                270 -> { sx = sw - 1 - vy; sy = ux }
                else -> { sx = ux; sy = vy }
            }
            val c = px(sx, sy)
            val i = v * tw + u
            if (fresh) { acc[i] = dim(c); continue }
            val cr = c shr 16 and 0xFF; val cg = c shr 8 and 0xFF; val cb = c and 0xFF
            if (maxOf(cr, maxOf(cg, cb)) < NOISE) continue
            val a = acc[i]
            acc[i] = (0xFF shl 24) or (maxOf(a shr 16 and 0xFF, cr) shl 16) or (maxOf(a shr 8 and 0xFF, cg) shl 8) or maxOf(a and 0xFF, cb)
        }
        fresh = false
        val b = ring[k] ?: createBitmap(tw, th).also { ring[k] = it }
        k = (k + 1) % ring.size
        b.setPixels(acc, 0, tw, 0, 0, tw, th)
        return b
    }

    @Volatile private var cleared = false

    /** Sur le fil principal : montre [b] (ou efface après une remise à zéro). */
    fun publish(b: Bitmap?) {
        if (cleared && b == null) { cleared = false; image = null }
        if (b != null) { cleared = false; image = b.asImageBitmap() }
    }

    private fun dim(c: Int): Int {
        val cr = (c shr 16 and 0xFF) * 2 / 5; val cg = (c shr 8 and 0xFF) * 2 / 5; val cb = (c and 0xFF) * 2 / 5
        return (0xFF shl 24) or (cr shl 16) or (cg shl 8) or cb
    }

    companion object {
        private const val MAX = 320
        /** En dessous (composante la plus forte), un pixel ne s'ajoute pas : bruit d'une image sombre. */
        private const val NOISE = 64
    }
}

/**
 * Caméra frontale du téléphone (écran tourné vers la scène, près du boîtier) : la source lumineuse est repérée à chaque
 * image, analysée sur place (rien n'est enregistré). [onSpot] : position 0..1 dans l'image droite (null : rien vu) et
 * son rapport largeur/hauteur, sur le fil principal. [onUnavailable] : pas de caméra frontale ou pas d'autorisation.
 * [composite] : la pose en direct, cumulée au fil des images (rien n'est enregistré non plus).
 */
@Composable
internal fun LightTrackerEffect(
    active: Boolean, onSpot: (x: Float?, y: Float?, aspect: Float) -> Unit, onUnavailable: () -> Unit,
    composite: LightComposite? = null,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val spot = rememberUpdatedState(onSpot)
    val fail = rememberUpdatedState(onUnavailable)
    val comp = rememberUpdatedState(composite)
    DisposableEffect(active, owner) {
        if (!active) return@DisposableEffect onDispose { }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            fail.value(); return@DisposableEffect onDispose { }
        }
        val main = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
            // Couleurs : la pose en direct montre la lumière telle qu'elle est (les sources colorées comprises)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        analysis.setAnalyzer(worker) { image ->
            try {
                val plane = image.planes[0]
                val buf = plane.buffer; val row = plane.rowStride; val px = plane.pixelStride
                fun at(x: Int, y: Int) = y * row + x * px
                // Intensité : la composante la plus forte (une lumière rouge ou bleue compte autant qu'une blanche)
                val p = BrightSpot.find(image.width, image.height) { x, y ->
                    val i = at(x, y)
                    maxOf(buf.get(i).toInt() and 0xFF, maxOf(buf.get(i + 1).toInt() and 0xFF, buf.get(i + 2).toInt() and 0xFF))
                }
                val rot = image.imageInfo.rotationDegrees
                val composite = comp.value
                val frame = composite?.add(image.width, image.height, rot) { x, y ->
                    val i = at(x, y)
                    ((buf.get(i).toInt() and 0xFF) shl 16) or ((buf.get(i + 1).toInt() and 0xFF) shl 8) or (buf.get(i + 2).toInt() and 0xFF)
                }
                composite?.let { c -> main.execute { c.publish(frame) } }
                val aspect = if (rot % 180 == 0) image.width.toFloat() / image.height else image.height.toFloat() / image.width
                val q = p?.let { BrightSpot.upright(it, rot) }
                main.execute { spot.value(q?.get(0), q?.get(1), aspect) }
            } finally { image.close() }
        }
        var provider: ProcessCameraProvider? = null
        var disposed = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed) return@addListener
            runCatching {
                val pr = future.get().also { provider = it }
                val cam = pr.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                // Image sous-exposée : la source lumineuse ressort mieux du reste de la scène
                cam.cameraInfo.exposureState.takeIf { it.isExposureCompensationSupported }?.let { s ->
                    cam.cameraControl.setExposureCompensationIndex(s.exposureCompensationRange.lower)
                }
            }.onFailure { fail.value() }
        }, main)
        onDispose {
            disposed = true
            runCatching { provider?.unbind(analysis) }
            analysis.clearAnalyzer()
            worker.shutdown()
        }
    }
}
