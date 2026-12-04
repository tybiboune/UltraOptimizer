package dev.zremote.sim

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Paramètres d'une image de la scène de synthèse (visée, vignettes, photos du simulateur).
 * La balle est un sujet de test : elle se déplace et s'approche ou s'éloigne ([ballDepth]),
 * ce qui permet d'essayer la mise au point (AF-S, AF-C, suivi, manuel) en mode démo.
 *
 * @param focusDepth profondeur nette (0 = proche, 1 = horizon) ; null = tout est net (vignettes)
 */
data class SceneFrame(val width: Int, val height: Int, val brightness: Double, val phase: Double, val focusDepth: Double? = null) {
    /** Couleur RVB assombrie ou éclaircie selon l'exposition simulée. */
    fun shade(r: Int, g: Int, b: Int): Int {
        fun c(v: Int) = (v * brightness).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }

    val skyTop get() = shade(70, 110, 170)
    val skyBottom get() = shade(200, 170, 120)
    val ground get() = shade(60, 90, 60)
    val ball get() = shade(230, 90, 60)
    val post get() = shade(40, 45, 50)
    val highlight get() = shade(255, 245, 230)
    val groundTop get() = (height * 0.7).toInt()

    /** Profondeur de la balle : elle va et vient entre 0,15 et 0,75. */
    val ballDepth get() = depthOf(phase)
    val ballRadius get() = (width * 30 / 640.0 * (1.45 - ballDepth)).toInt().coerceAtLeast(2)
    val ballX get() = (width / 2 + width * 0.31 * cos(phase)).toInt()
    val ballY get() = (height / 2 + height * 0.14 * sin(2 * phase)).toInt()

    /** Poteaux à l'horizon (profondeur 1) : repères de netteté de l'arrière-plan. */
    val posts: List<IntArray> get() = (0 until 7).map { k ->
        val x = (width * (0.07 + 0.14 * k)).toInt()
        val pw = (width * 0.012).toInt().coerceAtLeast(1)
        intArrayOf(x, groundTop - (height * 0.13).toInt(), pw, (height * 0.13).toInt())
    }

    /** Flou (rayon en pixels) d'un objet situé à [depth]. */
    fun blur(depth: Double): Float = focusDepth?.let { (abs(depth - it) * width * 0.045).toFloat() } ?: 0f

    /** Décalages de rendu d'un objet flou : l'objet est dessiné plusieurs fois, translucide. */
    fun blurOffsets(b: Float): List<Pair<Float, Float>> {
        if (b < 0.6f) return listOf(0f to 0f)
        return listOf(0f to 0f) + (0 until 12).flatMap { i ->
            val a = i * Math.PI / 6
            listOf((b * cos(a)).toFloat() to (b * sin(a)).toFloat(), (b / 2 * cos(a + 0.26)).toFloat() to (b / 2 * sin(a + 0.26)).toFloat())
        }
    }

    /** Opacité de chaque passe pour [n] passes. */
    fun passAlpha(n: Int): Int = if (n == 1) 255 else 40

    companion object {
        fun depthOf(phase: Double) = 0.45 + 0.3 * sin(0.7 * phase)
    }
}

/**
 * Produit le JPEG d'une scène. Implémentation AWT sur JVM (tests, simulateur autonome),
 * Bitmap sur Android (mode démo de l'application) : java.awt n'existe pas sur Android.
 */
fun interface FrameRenderer {
    fun jpeg(frame: SceneFrame): ByteArray
}
