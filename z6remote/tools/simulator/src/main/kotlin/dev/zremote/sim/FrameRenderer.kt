package dev.zremote.sim

import kotlin.math.cos
import kotlin.math.sin

/** Paramètres d'une image de la scène de synthèse (visée, vignettes, photos du simulateur). */
data class SceneFrame(val width: Int, val height: Int, val brightness: Double, val phase: Double, val afArea: Pair<Int, Int>? = null) {
    /** Couleur RVB assombrie ou éclaircie selon l'exposition simulée. */
    fun shade(r: Int, g: Int, b: Int): Int {
        fun c(v: Int) = (v * brightness).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }

    val skyTop get() = shade(70, 110, 170)
    val skyBottom get() = shade(200, 170, 120)
    val ground get() = shade(60, 90, 60)
    val ball get() = shade(230, 90, 60)
    val groundTop get() = (height * 0.7).toInt()
    val ballRadius get() = width * 30 / 640
    val ballX get() = (width / 2 + width * 0.31 * cos(phase)).toInt()
    val ballY get() = (height / 2 + height * 0.14 * sin(2 * phase)).toInt()
}

/**
 * Produit le JPEG d'une scène. Implémentation AWT sur JVM (tests, simulateur autonome),
 * Bitmap sur Android (mode démo de l'application) : java.awt n'existe pas sur Android.
 */
fun interface FrameRenderer {
    fun jpeg(frame: SceneFrame): ByteArray
}
