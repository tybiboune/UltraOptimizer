package dev.zremote.camera

/** Objet reconnu sur la visée par le détecteur (catégories COCO), cadre en part de l'image (0..1). */
data class Detected(val label: String, val score: Float, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val area get() = (right - left).coerceAtLeast(0f) * (bottom - top).coerceAtLeast(0f)
    fun contains(x: Float, y: Float, m: Float = 0f) = x >= left - m && x <= right + m && y >= top - m && y <= bottom + m
    /** Distance du point au cadre (0 dedans). */
    fun distance(x: Float, y: Float): Float {
        val dx = maxOf(left - x, 0f, x - right); val dy = maxOf(top - y, 0f, y - bottom)
        return kotlin.math.hypot(dx, dy)
    }
}

/**
 * Type de sujet d'après ce que l'utilisateur touche sur la visée : l'objet reconnu sous le doigt donne la détection de
 * sujet du boîtier (personne, animal, oiseau, véhicule, avion) et le profil de mouvement du suivi.
 */
object SubjectGuess {
    private val ANIMALS = setOf("cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe")
    private val VEHICLES = setOf("bicycle", "car", "motorcycle", "bus", "train", "truck", "boat")

    /** Score minimal d'un objet retenu. */
    const val MIN_SCORE = .3f
    /** Marge autour du cadre : un toucher sur le bord vise encore l'objet. */
    private const val MARGIN = .03f
    /** Toucher hors de tout cadre : objet le plus proche, à moins de cette distance. */
    private const val NEAR = .06f

    /** Détection de sujet correspondant à une catégorie COCO ; null : objet quelconque. */
    fun subjectOf(label: String): AfSubject? = when (label.lowercase()) {
        "person" -> AfSubject.PEOPLE
        "bird" -> AfSubject.BIRDS
        "airplane" -> AfSubject.AIRPLANES
        in ANIMALS -> AfSubject.ANIMALS
        in VEHICLES -> AfSubject.VEHICLES
        else -> null
    }

    /**
     * Objet visé par le toucher ([nx], [ny]) : parmi les cadres qui le contiennent, le plus petit qui reste net (un chien
     * tenu en laisse plutôt que la personne qui le tient, un cycliste plutôt que la route) ; à défaut, le plus proche.
     */
    fun pick(found: List<Detected>, nx: Float, ny: Float): Detected? {
        val sure = found.filter { it.score >= MIN_SCORE && it.area > 0f }
        val inside = sure.filter { it.contains(nx, ny, MARGIN) }
        if (inside.isNotEmpty()) {
            val best = inside.maxOf { it.score }
            return inside.filter { it.score >= best * .6f }.minBy { it.area }
        }
        return sure.filter { it.distance(nx, ny) <= NEAR }.minByOrNull { it.distance(nx, ny) }
    }

    /**
     * Deux passes du détecteur : [crop], recadrage autour du toucher ([cropBox]), où un sujet lointain garde assez de
     * pixels pour être reconnu (un chat de 40 px pris pour un cerf-volant sur l'image entière, reconnu dans le
     * recadrage) ; [full], image entière, pour un sujet qui déborde du recadrage. Cadres en part de l'image entière.
     */
    fun pick(full: List<Detected>, crop: List<Detected>, cropBox: Detected, nx: Float, ny: Float): Detected? =
        pick(crop, nx, ny)?.takeUnless { clipped(it, cropBox) } ?: pick(full, nx, ny)

    /** Cadre coupé par au moins deux bords du recadrage (hors bords de l'image) : sujet plus grand que le recadrage. */
    private fun clipped(d: Detected, c: Detected): Boolean {
        fun on(v: Float, edge: Float, border: Float) = kotlin.math.abs(v - edge) < .01f && kotlin.math.abs(edge - border) > .01f
        return listOf(on(d.left, c.left, 0f), on(d.top, c.top, 0f), on(d.right, c.right, 1f), on(d.bottom, c.bottom, 1f)).count { it } >= 2
    }

    /**
     * Réglage du boîtier le plus proche de [want] parmi ceux qu'il accepte : oiseau → animal, avion → véhicule, sinon
     * automatique ; null si aucun ne convient.
     */
    fun applicable(want: AfSubject, options: Collection<AfSubject>): AfSubject? = sequenceOf(
        want,
        when (want) { AfSubject.BIRDS -> AfSubject.ANIMALS; AfSubject.AIRPLANES -> AfSubject.VEHICLES; else -> null },
        AfSubject.AUTO,
    ).filterNotNull().firstOrNull { it in options }

    /**
     * Vote sur quelques images : le type est retenu dès qu'il cumule assez de confiance et devance nettement les autres,
     * pour qu'une erreur isolée du détecteur ne change pas le réglage du boîtier.
     */
    class Vote(private val maxLooks: Int = 5) {
        private val sum = mutableMapOf<AfSubject?, Float>()
        var looks = 0; private set
        var decided: AfSubject? = null; private set
        /** Plus rien à apprendre : type retenu, ou assez d'images vues. */
        val done get() = decided != null || looks >= maxLooks

        /** Objet vu sous le sujet suivi (null : rien de reconnu). Rend le type dès qu'il est retenu. */
        fun add(d: Detected?): AfSubject? {
            if (done) return decided
            looks++
            if (d != null) sum[subjectOf(d.label)] = (sum[subjectOf(d.label)] ?: 0f) + d.score
            val ranked = sum.entries.sortedByDescending { it.value }
            val top = ranked.firstOrNull() ?: return null
            val second = ranked.getOrNull(1)?.value ?: 0f
            val enough = if (looks >= maxLooks) .45f else .6f
            if (top.key != null && top.value >= enough && top.value >= 2 * second) decided = top.key
            return decided
        }
    }
}
