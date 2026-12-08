package dev.zremote.camera

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Geste attendu pour déclencher. Les trois premiers se lisent sur la pose (poignets, épaules, nez, de loin) ; les
 * suivants sur les doigts ([HandObs], de plus près) : V de victoire, « OK » (pouce et index en rond), cœur des deux mains.
 */
enum class Gesture {
    HAND_UP, BOTH_HANDS_UP, HANDS_JOINED, V_SIGN, OK_SIGN, HEART;
    /** Geste des doigts : demande la détection des mains. */
    val fingers get() = this == V_SIGN || this == OK_SIGN || this == HEART
}

/** Ce qu'attend le déclencheur sur les personnes ([TriggerKind.FACE], [TriggerKind.GESTURE]). */
data class PeopleRule(
    val smile: Boolean = true,
    val eyes: Boolean = true,
    /** Tous les visages principaux (photo de groupe) ; sinon au moins un. */
    val everyone: Boolean = true,
    val gesture: Gesture = Gesture.HAND_UP,
    /** Compte à rebours après le geste, le temps de reprendre la pose. */
    val countdownMs: Long = 3_000,
) {
    val valid get() = smile || eyes
}

/**
 * Visage vu par la détection : probabilités 0..1 (null : non évaluée), cadre normalisé 0..1. [sunglasses] : verres
 * sombres ([Sunglasses]) ; les yeux comptent alors toujours comme ouverts.
 */
data class FaceObs(
    val smile: Float?, val leftEye: Float?, val rightEye: Float?,
    val x: Float = 0f, val y: Float = 0f, val w: Float = 0f, val h: Float = 0f,
    val sunglasses: Boolean = false,
)

/**
 * Main vue par la détection : 21 points normalisés dans l'image (0 poignet ; pouce 1–4 ; index 5–8 ; majeur 9–12 ;
 * annulaire 13–16 ; auriculaire 17–20 ; le dernier de chaque doigt en est le bout).
 */
data class HandObs(val points: List<Joint>) {
    init { require(points.size == 21) }
}

/** Point de la pose : position normalisée 0..1 (y vers le bas), vraisemblance 0..1. */
data class Joint(val x: Float, val y: Float, val p: Float = 1f)

/** Pose d'une personne : seuls les points utiles aux gestes. */
data class PoseObs(
    val nose: Joint?, val leftShoulder: Joint?, val rightShoulder: Joint?, val leftWrist: Joint?, val rightWrist: Joint?,
)

/**
 * Déclencheur sur les personnes, d'après la détection de visages et de pose faite sur le téléphone à partir de la
 * visée. La condition doit tenir [holdMs] (fin d'un clignement, d'un sourire qui passe) avant de déclencher.
 * [sensitivity] de 1 (exigeant) à 5 (tolérant). [level] (0–100+) : la condition rapportée au seuil (100 = atteinte).
 */
class SmartTrigger(val kind: TriggerKind, val rule: PeopleRule, sensitivity: Int) {
    init { require(kind == TriggerKind.FACE || kind == TriggerKind.GESTURE) }
    private val s = sensitivity.coerceIn(1, 5)

    /** Seuils : probabilité de sourire, d'œil ouvert, hauteur de main levée (1 : poignet au niveau du nez), mains jointes. */
    val smileThreshold = .85f - (s - 1) * .1f        // 0,85 → 0,45
    val eyeThreshold = .75f - (s - 1) * .08f         // 0,75 → 0,43
    private val liftThreshold = 1.2f - (s - 1) * .15f // 1,2 → 0,6
    private val joinThreshold = .25f + (s - 1) * .06f // écart des poignets / largeur d'épaules : 0,25 → 0,49
    val holdMs = 600L - s * 100L                      // 500 → 100 ms

    var level = 0
        private set
    /** Visages principaux vus, et ceux qui remplissent la condition. */
    var faces = 0
        private set
    var ready = 0
        private set
    private var since = -1L

    /**
     * Visages « tous » (bloc 7.8) : quand tout le monde n'est pas prêt au bout de [BEST_WAIT_MS], la vue part au meilleur
     * moment, celui où la condition approche son meilleur niveau de l'attente (lequel s'efface peu à peu).
     */
    private var waitFrom = -1L
    private var peak = 0f
    /** La dernière détection est un « meilleur moment » (pas tout le monde prêt). */
    var bestMoment = false
        private set

    /** Visages de l'image de visée prise à [nowMs]. */
    fun feedFaces(all: List<FaceObs>, nowMs: Long): Boolean {
        require(kind == TriggerKind.FACE)
        val main = mainFaces(all)
        val scores = main.map(::faceScore)
        faces = main.size
        ready = scores.count { it >= 1f }
        val score = when { scores.isEmpty() -> 0f; rule.everyone -> scores.min(); else -> scores.max() }
        level = (score * 100).toInt().coerceIn(0, 999)
        bestMoment = false
        if (hold(score >= 1f, nowMs)) return true
        if (!rule.everyone || main.isEmpty()) { waitFrom = -1L; return false }
        if (waitFrom < 0) { waitFrom = nowMs; peak = 0f }
        peak = max(peak, score)
        val late = nowMs - waitFrom - BEST_WAIT_MS
        if (late < 0 || score < BEST_MIN) return false
        val bar = peak * BEST_DECAY.pow(late / 1000f) * BEST_TOLERANCE
        bestMoment = score >= bar
        return bestMoment
    }

    /** Pose de la personne cadrée (null : personne) et mains vues (gestes des doigts). */
    fun feedPose(pose: PoseObs?, nowMs: Long, hands: List<HandObs> = emptyList()): Boolean {
        require(kind == TriggerKind.GESTURE)
        val score = if (rule.gesture.fingers) handScore(hands) else pose?.let(::gestureScore) ?: 0f
        level = (score * 100).toInt().coerceIn(0, 999)
        return hold(score >= 1f, nowMs)
    }

    /** Nouvelle attente (après une vue). */
    fun reset() { since = -1L; waitFrom = -1L; peak = 0f; bestMoment = false }

    private fun hold(ok: Boolean, now: Long): Boolean {
        if (!ok) { since = -1L; return false }
        if (since < 0) since = now
        return now - since >= holdMs
    }

    /** Condition d'un visage rapportée au seuil (1 : atteinte) ; la plus faible des conditions demandées. */
    fun faceScore(f: FaceObs): Float {
        var score = Float.MAX_VALUE
        if (rule.smile) score = min(score, (f.smile ?: 0f) / smileThreshold)
        // Lunettes noires : les yeux ne se voient pas, ils comptent comme ouverts
        if (rule.eyes && !f.sunglasses) score = min(score, min(f.leftEye ?: 0f, f.rightEye ?: 0f) / eyeThreshold)
        return if (score == Float.MAX_VALUE) 0f else score
    }

    /** Geste rapporté au seuil (1 : fait) ; 0 si les points utiles ne sont pas vus. */
    fun gestureScore(p: PoseObs): Float {
        val ls = p.leftShoulder.seen() ?: return 0f
        val rs = p.rightShoulder.seen() ?: return 0f
        val width = hypot(ls.x - rs.x, ls.y - rs.y).takeIf { it > 1e-3f } ?: return 0f
        val shoulderY = (ls.y + rs.y) / 2
        // Hauteur de la tête : épaules → nez, à défaut une part de la largeur d'épaules
        val head = p.nose.seen()?.let { shoulderY - it.y }?.takeIf { it > 1e-3f } ?: width * .6f
        val lw = p.leftWrist.seen(); val rw = p.rightWrist.seen()
        fun lift(w: Joint?) = if (w == null) 0f else (shoulderY - w.y) / head / liftThreshold
        return when (rule.gesture) {
            Gesture.HAND_UP -> max(lift(lw), lift(rw)).coerceAtLeast(0f)
            Gesture.BOTH_HANDS_UP -> min(lift(lw), lift(rw)).coerceAtLeast(0f)
            Gesture.V_SIGN, Gesture.OK_SIGN, Gesture.HEART -> 0f
            Gesture.HANDS_JOINED -> {
                if (lw == null || rw == null) return 0f
                // Devant le buste ou au-dessus de la tête, pas bras ballants
                if (max(lw.y, rw.y) > shoulderY + width * 1.6f) return 0f
                joinThreshold / max(hypot(lw.x - rw.x, lw.y - rw.y) / width, .01f)
            }
        }
    }

    private fun Joint?.seen() = this?.takeIf { it.p >= .5f }

    /** Tolérance des formes de la main selon la sensibilité : 0,8 (exigeant) → 1,2. */
    private val tol = .8f + (s - 1) * .1f

    /**
     * Geste des doigts rapporté au seuil : part des conditions remplies (1 : toutes), la meilleure main (ou paire de
     * mains pour le cœur). Mesures rapportées à la paume (poignet → base du majeur) : indépendantes de la distance.
     */
    fun handScore(hands: List<HandObs>): Float = when (rule.gesture) {
        Gesture.V_SIGN -> hands.maxOfOrNull(::victory) ?: 0f
        Gesture.OK_SIGN -> hands.maxOfOrNull(::okSign) ?: 0f
        Gesture.HEART -> hands.indices.maxOfOrNull { i -> (i + 1 until hands.size).maxOfOrNull { j -> heart(hands[i], hands[j]) } ?: 0f }?.takeIf { hands.size > 1 } ?: 0f
        else -> 0f
    }

    private fun d(a: Joint, b: Joint) = hypot(a.x - b.x, a.y - b.y)
    private fun HandObs.palm() = d(points[0], points[9]).coerceAtLeast(1e-4f)
    /** Doigt tendu : le bout bien plus loin du poignet que l'articulation du milieu. */
    private fun HandObs.extended(tip: Int) = d(points[0], points[tip]) > d(points[0], points[tip - 2]) * 1.2f
    /** Doigt replié : le bout revenu vers la paume. */
    private fun HandObs.folded(tip: Int) = d(points[0], points[tip]) < d(points[0], points[tip - 2]) * 1.05f
    private fun share(vararg ok: Boolean) = ok.count { it }.toFloat() / ok.size

    private fun victory(h: HandObs) = share(h.extended(8), h.extended(12), h.folded(16), h.folded(20),
        d(h.points[8], h.points[12]) > .3f * h.palm() / tol)          // index et majeur écartés

    private fun okSign(h: HandObs) = share(d(h.points[4], h.points[8]) < .35f * h.palm() * tol,   // pouce et index en rond
        listOf(12, 16, 20).count { h.extended(it) } >= 2)

    private fun heart(a: HandObs, b: HandObs): Float {
        val palm = (a.palm() + b.palm()) / 2
        val thumbs = d(a.points[4], b.points[4]); val indexes = d(a.points[8], b.points[8])
        val top = (a.points[8].y + b.points[8].y) / 2; val bottom = (a.points[4].y + b.points[4].y) / 2
        return share(thumbs < .7f * palm * tol, indexes < .7f * palm * tol,
            bottom - top > .3f * palm / tol,                              // index en haut (les lobes), pouces en bas (la pointe)
            d(a.points[0], b.points[0]) > .8f * palm)                     // deux mains distinctes
    }

    companion object {
        /**
         * Visages principaux : assez grands par rapport au plus grand (au moins 40 % de sa largeur). Un passant au
         * loin ne bloque pas la photo de groupe.
         */
        /** Attente avant le « meilleur moment » (bloc 7.8). */
        const val BEST_WAIT_MS = 10_000L
        /** Niveau le plus bas pris pour un meilleur moment ; marge sous le meilleur niveau ; effacement de celui-ci par seconde. */
        private const val BEST_MIN = .3f
        private const val BEST_TOLERANCE = .95f
        private const val BEST_DECAY = .98f

        fun mainFaces(all: List<FaceObs>): List<FaceObs> {
            val big = all.maxOfOrNull { it.w } ?: return emptyList()
            return all.filter { it.w >= big * .4f }
        }
    }
}
