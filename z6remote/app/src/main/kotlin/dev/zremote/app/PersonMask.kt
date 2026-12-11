package dev.zremote.app

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import dev.zremote.camera.DexpImage
import dev.zremote.camera.DexpMask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Détourage des personnes (bloc 6.2), sur le téléphone, hors ligne (modèle ML Kit embarqué dans l'APK) : pour la
 * silhouette de l'exposition multiple. Null si aucune personne n'est détourée, ou si le détourage échoue.
 */
internal object PersonMask {
    private val client: Segmenter by lazy {
        Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build())
    }

    suspend fun of(img: DexpImage): DexpMask? {
        val bmp = withContext(Dispatchers.Default) { Bitmap.createBitmap(img.px, img.w, img.h, Bitmap.Config.ARGB_8888) }
        try {
            val m = client.process(InputImage.fromBitmap(bmp, 0)).await()
            return withContext(Dispatchers.Default) {
                val buf = m.buffer
                buf.rewind()
                val v = FloatArray(m.width * m.height) { buf.getFloat() }
                DexpMask(m.width, m.height, v).takeIf { it.hasPerson() }
            }
        } finally {
            bmp.recycle()
        }
    }
}
