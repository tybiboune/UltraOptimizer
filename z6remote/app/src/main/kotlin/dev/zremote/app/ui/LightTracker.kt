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
 * Caméra frontale du téléphone (écran tourné vers la scène, près du boîtier) : la source lumineuse est repérée à chaque
 * image, analysée sur place (rien n'est enregistré). [onSpot] : position 0..1 dans l'image droite (null : rien vu) et
 * son rapport largeur/hauteur, sur le fil principal. [onUnavailable] : pas de caméra frontale ou pas d'autorisation.
 */
@Composable
internal fun LightTrackerEffect(active: Boolean, onSpot: (x: Float?, y: Float?, aspect: Float) -> Unit, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val spot = rememberUpdatedState(onSpot)
    val fail = rememberUpdatedState(onUnavailable)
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
            .build()
        analysis.setAnalyzer(worker) { image ->
            try {
                val plane = image.planes[0]
                val buf = plane.buffer; val row = plane.rowStride; val px = plane.pixelStride
                val p = BrightSpot.find(image.width, image.height) { x, y -> buf.get(y * row + x * px).toInt() and 0xFF }
                val rot = image.imageInfo.rotationDegrees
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
