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

    /** Réglages proposés pour la pose : ISO, ouvertures. */
    val ISOS = listOf(100, 200, 400, 800)
    val APERTURES = listOf(5.6, 8.0, 11.0, 16.0)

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
     * Réglage le plus proche d'un écart de [ev] IL (positif : plus clair) parmi [isos] et [apertures], au quart d'IL près ;
     * à égalité, celui qui change le moins l'ouverture.
     */
    fun nearest(iso: Int, fNumber: Double, ev: Double, isos: List<Int>, apertures: List<Double>): Pair<Int, Double> {
        fun e(i: Int, f: Double) = i / (f * f)
        val target = e(iso, fNumber) * 2.0.pow(ev)
        return isos.flatMap { i -> apertures.map { f -> i to f } }
            .minWith(compareBy<Pair<Int, Double>> { Math.round(kotlin.math.abs(ln(e(it.first, it.second) / target) / ln(2.0)) * 4) }.thenBy { kotlin.math.abs(ln(it.second / fNumber)) })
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

/**
 * Calage du pinceau lumineux (bloc 8.1) : la torche du téléphone, tournée vers l'appareil, repérée dans la visée — le
 * point le plus clair, petit et nettement au-dessus du reste de l'image.
 */
object TorchSpot {
    /** Position (fractions du cadre) de la torche dans [img], ou null si rien ne la distingue. */
    fun find(img: Luma): Pair<Float, Float>? {
        val n = img.w * img.h
        val hist = IntArray(256)
        var top = 0
        for (i in 0 until n) { val v = img.px[i].coerceIn(0, 255); hist[v]++; if (v > top) top = v }
        var acc = 0; var median = 0
        while (median < 255 && acc + hist[median] < n / 2) { acc += hist[median]; median++ }
        if (top < 200 || top - median < 80) return null
        val thr = top - 20
        var sx = 0.0; var sy = 0.0; var count = 0
        for (i in 0 until n) if (img.px[i] >= thr) { sx += i % img.w; sy += i / img.w; count++ }
        if (count == 0 || count > n * 0.02) return null   // grande plage claire : une fenêtre, pas une torche
        return ((sx / count + .5) / img.w).toFloat() to ((sy / count + .5) / img.h).toFloat()
    }
}

/**
 * Vue test du pinceau lumineux (bloc 8.2) : on agite la lumière quelques secondes, puis la trace est mesurée sur la
 * photo — trop faible ou brûlée, l'écart (IL) à corriger par l'ISO et l'ouverture.
 */
object LightTrace {
    /** Durée de la vue test (s). */
    const val TEST_S = 4
    /** [level] : niveau typique de la trace (90e centile, 0–255) ; [clipped] : part de la trace saturée. */
    data class Stats(val level: Int, val clipped: Double)

    /** Trace vue sur [img] (pixels nettement plus clairs que le fond), ou null s'il n'y en a pas. */
    fun measure(img: Luma): Stats? {
        val n = img.w * img.h
        val sorted = img.px.copyOf(n).also { it.sort() }
        val bg = sorted[n / 2]
        val lit = sorted.filter { it > bg + 50 }
        if (lit.size < maxOf(3, (n * 0.0005).toInt())) return null
        return Stats(lit[(lit.size * 0.9).toInt().coerceAtMost(lit.size - 1)], lit.count { it >= 250 }.toDouble() / lit.size)
    }

    /** IL à ajouter (négatif : à retirer) pour une trace bien exposée. */
    fun correction(s: Stats): Double = when {
        s.clipped > 0.85 -> -2.0
        s.clipped > 0.6 -> -1.0
        s.level < 200 -> minOf(3.0, 2.2 * ln(220.0 / s.level.coerceAtLeast(1)) / ln(2.0))
        else -> 0.0
    }
}
