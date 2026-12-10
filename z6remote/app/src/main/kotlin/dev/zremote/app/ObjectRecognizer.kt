package dev.zremote.app

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import dev.zremote.camera.Detected
import dev.zremote.camera.SubjectGuess
import java.io.Closeable

/**
 * Reconnaissance des objets de la visée (MediaPipe, EfficientDet-Lite0, 80 catégories COCO), hors ligne, pour savoir
 * ce que l'utilisateur veut suivre. Deux passes ([SubjectGuess.pick]) : un recadrage carré autour du toucher, où un
 * sujet lointain (oiseau, avion) garde assez de pixels pour être reconnu, puis l'image entière si besoin.
 */
internal class ObjectRecognizer(context: Context) : Closeable {
    private val detector: ObjectDetector = create(context)

    /** Objet visé par le toucher ([nx], [ny]) : recadrage autour du doigt d'abord, image entière ensuite. */
    fun at(b: Bitmap, nx: Float, ny: Float): Detected? {
        val src = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
        try {
            val side = (minOf(src.width, src.height) * CROP).toInt()
            val x0 = (nx * src.width - side / 2f).toInt().coerceIn(0, src.width - side)
            val y0 = (ny * src.height - side / 2f).toInt().coerceIn(0, src.height - side)
            val crop = Bitmap.createBitmap(src, x0, y0, side, side)
            val near = try { detect(crop, x0, y0, side, side, src) } finally { if (crop !== src) crop.recycle() }
            val box = Detected("", 0f, x0.toFloat() / src.width, y0.toFloat() / src.height, (x0 + side).toFloat() / src.width, (y0 + side).toFloat() / src.height)
            // Image entière seulement si le recadrage ne suffit pas
            SubjectGuess.pick(near, emptyList(), box, nx, ny)?.let { return it }
            return SubjectGuess.pick(emptyList(), detect(src, 0, 0, src.width, src.height, src), box, nx, ny)
        } finally { if (src !== b) src.recycle() }
    }

    private fun detect(img: Bitmap, x0: Int, y0: Int, w: Int, h: Int, full: Bitmap): List<Detected> {
        val fw = full.width.toFloat(); val fh = full.height.toFloat()
        val sx = w.toFloat() / img.width; val sy = h.toFloat() / img.height
        return detector.detect(BitmapImageBuilder(img).build()).detections().mapNotNull { d ->
            val c = d.categories().firstOrNull() ?: return@mapNotNull null
            val r = d.boundingBox()
            Detected(c.categoryName(), c.score(), (x0 + r.left * sx) / fw, (y0 + r.top * sy) / fh, (x0 + r.right * sx) / fw, (y0 + r.bottom * sy) / fh)
        }
    }

    override fun close() = detector.close()

    private companion object {
        const val MODEL = "efficientdet_lite0.tflite"
        /** Côté du recadrage autour du toucher, en part du petit côté de l'image. */
        const val CROP = .5f

        /** Sur le processeur : modèle quantifié int8, quelques dizaines de ms, sans les aléas du GPU selon le téléphone. */
        fun create(context: Context): ObjectDetector = ObjectDetector.createFromOptions(context, ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.IMAGE)
            .setMaxResults(10)
            .setScoreThreshold(.25f)
            .build())
    }
}
