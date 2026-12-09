package dev.zremote.camera

import kotlin.math.roundToInt

/**
 * Loupe de mise au point (maquette loupe-mise-au-point) : crans du zoom de visée du boîtier, bague de mise au point
 * et touches de volume, loupe du téléphone quand le boîtier refuse son zoom.
 *
 * Hypothèse H29 (à vérifier sur boîtier) : en visée agrandie, déplacer le point AF ([NikonOp.CHANGE_AF_AREA]) déplace
 * la zone agrandie, comme sur l'écran du boîtier ; l'en-tête de visée rapporte la zone affichée ([LvSpace]).
 */
object Loupe {
    /** Crans du zoom de visée ([NikonProp.LV_ZOOM_RATIO]) : vue entière, 25, 50, 100, 200 %. */
    val LEVELS = listOf(0L, 2L, 4L, 6L, 7L)

    /** Cran du double toucher : 100 %, un pixel de l'image par pixel de l'écran. */
    const val CHECK = 6L

    /** Pas moteur des touches de volume : appui bref, puis appui tenu. */
    const val VOLUME_STEP = 40
    const val VOLUME_REPEAT = 200

    /** Cran suivant ([dir] > 0 : plus fort, < 0 : moins fort) parmi [allowed] (vue entière toujours permise) ; null au bout. */
    fun next(level: Long, dir: Int, allowed: List<Long> = LEVELS): Long? {
        val levels = (allowed.filter { it in LEVELS } + 0L).distinct().sorted()
        return if (dir > 0) levels.firstOrNull { it > level } else levels.lastOrNull { it < level }
    }

    /** Agrandissement de la loupe du téléphone (image de visée agrandie par l'appli) pour un cran. */
    fun phoneScale(level: Long): Float = when (level) {
        2L -> 1.5f; 4L -> 2f; 6L -> 3f; 7L -> 4f; else -> 1f
    }

    /** Centre (0..1 de l'image entière) borné pour que la fenêtre de la loupe du téléphone reste dans l'image. */
    fun clampCenter(c: Float, scale: Float): Float {
        val half = 0.5f / scale.coerceAtLeast(1f)
        return c.coerceIn(half, 1f - half)
    }

    /** Coin haut gauche (0..1) de la fenêtre vue par la loupe du téléphone, centrée sur (cx, cy). */
    fun window(cx: Float, cy: Float, scale: Float): Pair<Float, Float> {
        val side = 1f / scale.coerceAtLeast(1f)
        return (clampCenter(cx, scale) - side / 2) to (clampCenter(cy, scale) - side / 2)
    }

    /** Point touché (0..1 de la fenêtre) → point de l'image entière, sous la loupe du téléphone. */
    fun toImage(nx: Float, ny: Float, cx: Float, cy: Float, scale: Float): Pair<Float, Float> {
        val s = scale.coerceAtLeast(1f)
        val (ox, oy) = window(cx, cy, s)
        return (ox + nx / s) to (oy + ny / s)
    }

    /**
     * Zoom du boîtier : le doigt glisse de (dx, dy) (fraction de la zone affichée) et entraîne l'image ; rend le nouveau
     * centre de la zone agrandie, en coordonnées du boîtier, à partir du centre [from] (celui de [space] par défaut).
     */
    fun pan(space: LvSpace, dx: Float, dy: Float, from: Pair<Int, Int> = space.dcx to space.dcy): Pair<Int, Int> =
        (from.first - dx * space.dw).roundToInt().coerceIn(0, space.w - 1) to
            (from.second - dy * space.dh).roundToInt().coerceIn(0, space.h - 1)

    /** Zone vue dans le cadre entier (0..1 : gauche, haut, largeur, hauteur), pour la mini-carte. */
    data class Area(val x: Float, val y: Float, val w: Float, val h: Float)

    fun area(space: LvSpace): Area = Area(
        ((space.dcx - space.dw / 2f) / space.w).coerceIn(0f, 1f), ((space.dcy - space.dh / 2f) / space.h).coerceIn(0f, 1f),
        (space.dw.toFloat() / space.w).coerceIn(0f, 1f), (space.dh.toFloat() / space.h).coerceIn(0f, 1f))

    fun phoneArea(cx: Float, cy: Float, scale: Float): Area {
        val (x, y) = window(cx, cy, scale)
        val side = 1f / scale.coerceAtLeast(1f)
        return Area(x, y, side, side)
    }

    /**
     * Bague : pas moteur par dp glissé selon la vitesse du doigt (dp/s) ; lent = pas fins, rapide = grands pas.
     * Ordre de grandeur : la tuile MF avance de 40, 200 ou 1000 pas.
     */
    fun ringRate(speedDpS: Float): Float = when {
        speedDpS < 150f -> 2f
        speedDpS < 600f -> 8f
        else -> 30f
    }

    /** Touches de volume : + vers le lointain, − vers le proche ; appui tenu = pas moyens. */
    fun volumeSteps(far: Boolean, repeat: Boolean): Int = (if (repeat) VOLUME_REPEAT else VOLUME_STEP) * (if (far) 1 else -1)
}
