package dev.zremote.camera

import kotlin.math.max
import kotlin.math.min

/**
 * Séries à « meilleure photo » (bloc 7, visages et geste) : de chaque rafale, la vue aux yeux les plus ouverts, aux
 * plus beaux sourires (le visage le moins réussi compte, pour un groupe) et la plus nette. Analysé sur le téléphone,
 * d'après l'aperçu de chaque vue.
 */
object BestShot {
    /** Une vue : visages vus ([FaceObs], pris tels que reconnus) et sa netteté ([sharpness]). */
    data class Shot(val faces: List<FaceObs>, val sharpness: Double)

    /** Part des visages dans la note ; le reste à la netteté (rapportée à la plus nette de la série). */
    private const val FACE_WEIGHT = 0.7

    /** Netteté : énergie moyenne du laplacien de la luminance (bords francs : élevée ; flou de bougé : faible). */
    fun sharpness(img: Luma): Double {
        if (img.w < 3 || img.h < 3) return 0.0
        var sum = 0.0
        for (y in 1 until img.h - 1) {
            val row = y * img.w
            for (x in 1 until img.w - 1) {
                val i = row + x
                val l = 4 * img.px[i] - img.px[i - 1] - img.px[i + 1] - img.px[i - img.w] - img.px[i + img.w]
                sum += l.toDouble() * l
            }
        }
        return sum / ((img.w - 2) * (img.h - 2))
    }

    /** Note des visages (0–1) : yeux ouverts et sourire du moins réussi des visages principaux ; 0 sans visage. */
    fun faceScore(faces: List<FaceObs>): Double {
        val main = SmartTrigger.mainFaces(faces)
        if (main.isEmpty()) return 0.0
        return main.minOf { f ->
            val eyes = if (f.sunglasses) 1.0 else min(f.leftEye ?: 0f, f.rightEye ?: 0f).toDouble()
            (eyes + (f.smile ?: 0f)) / 2
        }
    }

    /** Rang de la meilleure vue de [shots] (non vide). */
    fun pick(shots: List<Shot>): Int {
        require(shots.isNotEmpty())
        val sharpest = max(shots.maxOf { it.sharpness }, 1e-9)
        return shots.indices.maxBy { i -> FACE_WEIGHT * faceScore(shots[i].faces) + (1 - FACE_WEIGHT) * shots[i].sharpness / sharpest }
    }
}
