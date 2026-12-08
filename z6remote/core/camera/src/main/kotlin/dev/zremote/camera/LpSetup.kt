package dev.zremote.camera

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Préparation du pinceau lumineux (bloc 8) : où se placer (8.1, d'après la focale et la taille de la figure) et ce que
 * le fond donnera pendant la pose (8.3, d'après la visée).
 */
object LpSetup {
    /** Capteur plein format (mm) : la focale est prise en équivalent 24 × 36. */
    private const val SENSOR_W_MM = 36.0
    private const val SENSOR_H_MM = 24.0
    /** Rayon du geste du pinceau-téléphone (m) : de l'épaule à la main, bras tendu. */
    private const val ARM_M = 0.6

    /** Tailles de figure proposées pour une autre lampe (m, dans la scène). */
    val SCENE_SIZES = listOf(1.0, 2.0, 3.0, 5.0)

    /** Taille dans la scène (m) de la figure peinte au pinceau-téléphone : bras tendu balayant [spanDeg]. */
    fun brushSceneM(spanDeg: Int): Double = 2 * ARM_M * sin(Math.toRadians(spanDeg / 2.0))

    /**
     * Distance (m) entre le peintre et l'appareil pour qu'une figure de [sceneM] (sa plus grande dimension) occupe dans
     * le cadre la place dessinée ([drawing]), à la focale [focal35] (équivalent 24 × 36). Null sans figure ni focale.
     */
    fun distanceM(drawing: LightDrawing, sceneM: Double, focal35: Double?): Double? {
        val b = drawing.bounds() ?: return null
        if (focal35 == null || focal35 <= 0) return null
        // La plus grande dimension de la figure, sur le capteur (mm)
        val onSensor = max((b[2] - b[0]) * SENSOR_W_MM, (b[3] - b[1]) * SENSOR_H_MM)
        if (onSensor < 0.5) return null
        return sceneM * focal35 / onSensor
    }

    /** Niveau du fond (0–255) au-delà duquel il se voit sur la photo, sous la lumière tracée. */
    const val BACKGROUND_LIMIT = 40.0
    private const val GAMMA = 2.2

    /**
     * Niveau moyen (0–255) du fond pendant une pose de [poseS] s à [iso] et f/[fNumber], d'après la visée ([lvMean],
     * prise à [s0] s, ISO [iso0], f/[f0]).
     */
    fun background(lvMean: Double, s0: Double, iso0: Double, f0: Double, poseS: Double, iso: Double, fNumber: Double): Double {
        val lin = (lvMean / 255).coerceIn(0.0, 1.0).pow(GAMMA)
        val k = (poseS / s0) * (iso / iso0) * (f0 / fNumber).pow(2)
        return 255 * min(1.0, lin * k).pow(1 / GAMMA)
    }

    /** IL de trop pour un fond de [level] (0 : fond assez sombre). */
    fun overEv(level: Double): Double {
        if (level <= BACKGROUND_LIMIT) return 0.0
        return ln((level / 255).pow(GAMMA) / (BACKGROUND_LIMIT / 255).pow(GAMMA)) / ln(2.0)
    }

    /**
     * Réglage plus sombre de [ev] IL parmi [isos] et [apertures] : le plus clair qui suffit (fermer et baisser l'ISO se
     * valent), à égalité celui qui change le moins l'ouverture. Rien ne suffit : le plus sombre.
     */
    fun darker(iso: Int, fNumber: Double, ev: Double, isos: List<Int>, apertures: List<Double>): Pair<Int, Double> {
        fun e(i: Int, f: Double) = i / (f * f)
        val target = e(iso, fNumber) / 2.0.pow(ev) * 1.0001
        val all = isos.flatMap { i -> apertures.map { f -> i to f } }
        return all.filter { e(it.first, it.second) <= target }
            .maxWithOrNull(compareBy<Pair<Int, Double>> { e(it.first, it.second) }.thenBy { -kotlin.math.abs(ln(it.second / fNumber)) })
            ?: all.minBy { e(it.first, it.second) }
    }
}
