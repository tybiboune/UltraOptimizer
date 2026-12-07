package dev.zremote.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import androidx.core.graphics.scale
import com.google.android.gms.tasks.Task
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import dev.zremote.camera.FaceObs
import dev.zremote.camera.Gesture
import dev.zremote.camera.HandObs
import dev.zremote.camera.Joint
import dev.zremote.camera.PoseObs
import dev.zremote.camera.Sunglasses
import dev.zremote.camera.TriggerKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.hypot

/**
 * Reconnaissance des personnes sur les images de visée, faite sur le téléphone, hors ligne :
 *  - visages (ML Kit) : probabilités de sourire et d'yeux ouverts, lunettes noires repérées ([Sunglasses]) ;
 *  - pose (ML Kit) : nez, épaules, poignets de la personne la plus visible ;
 *  - mains (MediaPipe, sur le GPU si possible) : 21 points par main, pour les gestes des doigts, cherchés dans un
 *    recadrage autour des poignets (les doigts y gagnent en pixels, de plus loin).
 * Seuls les détecteurs utiles à [kind] et [gesture] sont chargés.
 */
internal class PeopleDetector(context: Context, kind: TriggerKind, gesture: Gesture) : Closeable {
    private val faceClient = if (kind == TriggerKind.FACE) FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)   // centre des yeux : lunettes noires
            .setMinFaceSize(0.08f)
            .build()) else null
    private val poseClient = if (kind == TriggerKind.GESTURE) PoseDetection.getClient(
        PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build()) else null
    private val hands: HandLandmarker? = if (kind == TriggerKind.GESTURE && gesture.fingers) handLandmarker(context) else null

    suspend fun faces(b: Bitmap): List<FaceObs> {
        val client = faceClient ?: return emptyList()
        val w = b.width.toFloat(); val h = b.height.toFloat()
        val found = client.process(InputImage.fromBitmap(b, 0)).await()
        return withContext(Dispatchers.Default) {
            found.map { f ->
                val r = f.boundingBox
                FaceObs(f.smilingProbability, f.leftEyeOpenProbability, f.rightEyeOpenProbability, r.left / w, r.top / h, r.width() / w, r.height() / h,
                    sunglasses = sunglasses(b, r, f.getLandmark(FaceLandmark.LEFT_EYE)?.position, f.getLandmark(FaceLandmark.RIGHT_EYE)?.position))
            }
        }
    }

    /** Visage recadré, réduit à [n] × [n] en luminance, comparé à sa peau autour des yeux. */
    private fun sunglasses(b: Bitmap, r: Rect, left: PointF?, right: PointF?): Boolean {
        val box = Rect(r).apply { if (!intersect(0, 0, b.width, b.height)) setEmpty() }
        if (box.width() < 24 || box.height() < 24) return false   // trop petit pour juger
        val n = 48
        val crop = Bitmap.createBitmap(b, box.left, box.top, box.width(), box.height())
        val small = crop.scale(n, n)
        val px = IntArray(n * n).also { small.getPixels(it, 0, n, 0, 0, n, n) }
        if (small !== crop && small !== b) small.recycle()
        if (crop !== b) crop.recycle()   // un recadrage de toute l'image peut rendre l'image elle-même
        val lum = IntArray(n * n) { i -> val c = px[i]; ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 }
        fun eye(p: PointF?, fx: Float) = p?.let { (it.x - box.left) / box.width() to (it.y - box.top) / box.height() } ?: (fx to 0.4f)
        // Œil gauche de la personne : à droite dans l'image
        val a = eye(left, 0.7f); val c = eye(right, 0.3f)
        return Sunglasses.detect(lum, n, if (a.first < c.first) a else c, if (a.first < c.first) c else a)
    }

    suspend fun pose(b: Bitmap): PoseObs? {
        val client = poseClient ?: return null
        val pose = client.process(InputImage.fromBitmap(b, 0)).await()
        if (pose.allPoseLandmarks.isEmpty()) return null
        val w = b.width.toFloat(); val h = b.height.toFloat()
        fun j(type: Int) = pose.getPoseLandmark(type)?.let { Joint(it.position.x / w, it.position.y / h, it.inFrameLikelihood) }
        return PoseObs(j(PoseLandmark.NOSE), j(PoseLandmark.LEFT_SHOULDER), j(PoseLandmark.RIGHT_SHOULDER), j(PoseLandmark.LEFT_WRIST), j(PoseLandmark.RIGHT_WRIST))
    }

    /** Pose, et mains si le geste se lit sur les doigts. */
    suspend fun gesture(b: Bitmap): Pair<PoseObs?, List<HandObs>> {
        val pose = pose(b)
        val hl = hands ?: return pose to emptyList()
        return pose to withContext(Dispatchers.Default) {
            val area = handArea(b, pose)
            val sub = if (area.width() == b.width && area.height() == b.height) b else Bitmap.createBitmap(b, area.left, area.top, area.width(), area.height())
            try {
                hl.detect(BitmapImageBuilder(sub).build()).landmarks().map { hand ->
                    HandObs(hand.map { p -> Joint((area.left + p.x() * area.width()) / b.width, (area.top + p.y() * area.height()) / b.height) })
                }.filter { it.points.size == 21 }
            } finally { if (sub !== b) sub.recycle() }
        }
    }

    /**
     * Où chercher les mains : autour des poignets vus (marge d'une largeur et demie d'épaules), en carré ; toute
     * l'image sinon.
     */
    private fun handArea(b: Bitmap, pose: PoseObs?): Rect {
        val all = Rect(0, 0, b.width, b.height)
        val ls = pose?.leftShoulder?.takeIf { it.p >= .5f } ?: return all
        val rs = pose.rightShoulder?.takeIf { it.p >= .5f } ?: return all
        val wrists = listOfNotNull(pose.leftWrist, pose.rightWrist).filter { it.p >= .5f }.ifEmpty { return all }
        val margin = hypot((ls.x - rs.x) * b.width, (ls.y - rs.y) * b.height) * 1.5f
        val cx = wrists.map { it.x * b.width }.average().toFloat(); val cy = wrists.map { it.y * b.height }.average().toFloat()
        val half = maxOf(margin, wrists.maxOf { kotlin.math.abs(it.x * b.width - cx) } + margin, wrists.maxOf { kotlin.math.abs(it.y * b.height - cy) } + margin)
        return Rect((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt()).apply { if (!intersect(all) || width() < 32 || height() < 32) set(all) }
    }

    override fun close() {
        faceClient?.close()
        poseClient?.close()
        hands?.close()
    }

    private companion object {
        const val HAND_MODEL = "hand_landmarker.task"

        /** Détecteur de mains, sur le GPU du téléphone si possible, sinon le processeur. */
        fun handLandmarker(context: Context): HandLandmarker {
            fun make(d: Delegate) = HandLandmarker.createFromOptions(context, HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(HAND_MODEL).setDelegate(d).build())
                .setRunningMode(RunningMode.IMAGE)
                .setNumHands(2)
                .setMinHandDetectionConfidence(0.4f).setMinHandPresenceConfidence(0.4f).setMinTrackingConfidence(0.4f)
                .build())
            return runCatching { make(Delegate.GPU) }.getOrElse { make(Delegate.CPU) }
        }
    }
}

internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { c.resume(it) }
    addOnFailureListener { c.resumeWithException(it) }
}
