package dev.zremote.app

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import dev.zremote.camera.Detected
import dev.zremote.camera.RfDetr
import dev.zremote.camera.SubjectGuess
import java.io.Closeable

/**
 * Reconnaissance de l'objet touché sur la visée, hors ligne : RF-DETR-Nano (LiteRT, deux graphes, [RfDetr]) sur le
 * GPU du téléphone, ou son processeur à défaut. Recadrage carré autour du toucher d'abord (un sujet lointain y garde
 * assez de pixels), image entière ensuite seulement si l'objet n'y est pas reconnu ou déborde ([SubjectGuess.pick]).
 * Un seul appel à la fois (le modèle compilé n'est pas partagé entre fils).
 */
internal class ObjectRecognizer(context: Context) : Closeable {
    private val a: CompiledModel = create(context, MODEL_A)
    private val b: CompiledModel = create(context, MODEL_B)
    private val aIn = a.createInputBuffers(); private val aOut = a.createOutputBuffers()
    private val bIn = b.createInputBuffers(); private val bOut = b.createOutputBuffers()

    /** Objet visé par le toucher ([nx], [ny]) ; null : rien de reconnu. */
    fun at(frame: Bitmap, nx: Float, ny: Float): Detected? {
        val w = frame.width; val h = frame.height
        val side = (minOf(w, h) * CROP).toInt().coerceAtLeast(1)
        val x0 = (nx * w - side / 2f).toInt().coerceIn(0, w - side)
        val y0 = (ny * h - side / 2f).toInt().coerceIn(0, h - side)
        val box = Detected("", 0f, x0.toFloat() / w, y0.toFloat() / h, (x0 + side).toFloat() / w, (y0 + side).toFloat() / h)
        val crop = Bitmap.createBitmap(frame, x0, y0, side, side)
        val near = try { detect(crop, box.left, box.top, box.right - box.left, box.bottom - box.top) } finally { if (crop !== frame) crop.recycle() }
        if (SubjectGuess.cropSuffices(near, box, nx, ny)) return SubjectGuess.pick(near, nx, ny)
        return SubjectGuess.pick(detect(frame, 0f, 0f, 1f, 1f), near, box, nx, ny)
    }

    /** Objets de [img], cadres rapportés à la zone ([x0], [y0], [zw], [zh]) de l'image entière. */
    private fun detect(img: Bitmap, x0: Float, y0: Float, zw: Float, zh: Float): List<Detected> {
        val s = RfDetr.SIZE
        val small = img.scale(s, s)
        val px = IntArray(s * s).also { small.getPixels(it, 0, s, 0, 0, s, s) }
        if (small !== img) small.recycle()
        aIn[0].writeFloat(RfDetr.input(px))
        a.run(aIn, aOut)
        val outA = aOut.map { it.readFloat() }
        val cls = outA.single { it.size == RfDetr.PROPOSALS * RfDetr.CLASSES }
        val coord = outA.single { it.size == RfDetr.PROPOSALS * 4 }
        val memory = outA.single { it.size == RfDetr.PROPOSALS * RfDetr.MEMORY }
        // Entrées du graphe B dans l'ordre de sa signature : mémoire de l'encodeur, puis requêtes
        bIn[0].writeFloat(memory); bIn[1].writeFloat(RfDetr.queries(cls, coord))
        b.run(bIn, bOut)
        val outB = bOut.map { it.readFloat() }
        return RfDetr.decode(outB.single { it.size == RfDetr.QUERIES * 4 }, outB.single { it.size == RfDetr.QUERIES * RfDetr.CLASSES }, x0 = x0, y0 = y0, w = zw, h = zh)
    }

    override fun close() {
        (aIn + aOut + bIn + bOut).forEach(TensorBuffer::close)
        a.close(); b.close()
    }

    private companion object {
        const val MODEL_A = "rfdetr_graphA_fp16.tflite"
        const val MODEL_B = "rfdetr_graphB_fp16.tflite"
        /** Côté du recadrage autour du toucher, en part du petit côté de l'image. */
        const val CROP = .5f

        /** Sur le GPU du téléphone (repli automatique sur le processeur s'il ne convient pas). */
        fun create(context: Context, name: String): CompiledModel =
            runCatching { CompiledModel.create(context.assets, name, CompiledModel.Options(Accelerator.GPU)) }
                .getOrElse { CompiledModel.create(context.assets, name, CompiledModel.Options(Accelerator.CPU)) }
    }
}
