package dev.zremote.app.ui

import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import dev.zremote.app.R
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lecteur de QR code plein écran : caméra arrière du téléphone, décodage sur place (ML Kit embarqué, hors ligne, sans
 * services Google Play). [accept] trie les codes lus : le premier accepté est rendu une seule fois par [onCode] (fil
 * principal) ; un code refusé affiche [rejected] sans arrêter la lecture. [onUnavailable] : pas de caméra utilisable.
 */
@OptIn(ExperimentalGetImage::class)
@Composable
internal fun QrScanner(
    hint: String, rejected: String, accept: (String) -> Boolean, onCode: (String) -> Unit, onClose: () -> Unit, onUnavailable: (String?) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val take = rememberUpdatedState(accept)
    val done = rememberUpdatedState(onCode)
    val fail = rememberUpdatedState(onUnavailable)
    var wrong by remember { mutableStateOf(false) }
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(owner) {
        val main = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        val reader = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        val found = AtomicBoolean(false)
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            // Assez fin pour un petit code affiché sur l'écran de l'appareil, à distance de bras
            .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
            .build()
        analysis.setAnalyzer(worker) { proxy ->
            val media = proxy.image
            if (media == null || found.get()) { proxy.close(); return@setAnalyzer }
            reader.process(InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees))
                .addOnSuccessListener(main) { codes ->
                    val texts = codes.mapNotNull { it.rawValue }
                    val good = texts.firstOrNull { take.value(it) }
                    if (good != null) { if (found.compareAndSet(false, true)) done.value(good) } else if (texts.isNotEmpty()) wrong = true
                }
                .addOnCompleteListener(main) { proxy.close() }
        }
        var provider: ProcessCameraProvider? = null
        var disposed = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed) return@addListener
            runCatching {
                val pr = future.get().also { provider = it }
                pr.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }.onFailure { fail.value(it.message) }
        }, main)
        onDispose {
            disposed = true
            runCatching { provider?.unbind(preview, analysis) }
            analysis.clearAnalyzer()
            worker.shutdown()
            reader.close()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("qr-scanner")) {
        AndroidView({ view }, Modifier.fillMaxSize())
        Box(Modifier.align(Alignment.Center).size(260.dp).border(3.dp, Amber, RoundedCornerShape(20.dp)))
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().systemBarsPadding().padding(16.dp)) {
            Text(if (wrong) rejected else hint, Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(12.dp),
                color = if (wrong) Amber else Color.White, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            ZButton(stringResource(R.string.sony_qr_close), onClose, Modifier.padding(top = 12.dp).fillMaxWidth().testTag("qr-close"))
        }
    }
}
