package dev.zremote.camera

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Retardateur (bloc 1) : délai avant la première vue, nombre de vues. */
data class SelfTimerPlan(val delayS: Int, val shots: Int = SelfTimer.DEFAULT_SHOTS)

/** Ce que le retardateur demande au boîtier : un autofocus (false : point non trouvé), une vue sans autofocus. */
interface TimerTarget {
    suspend fun focus(): Boolean
    suspend fun shoot()
}

/**
 * Retardateur (bloc 1) : délais 3, 5, 10, 20 s ; 1, 3 ou 5 vues (3 par défaut) à 1 s d'écart ; mise au point sur la
 * première, un nouvel essai si elle échoue, puis la vue part quoi qu'il arrive.
 */
object SelfTimer {
    val DELAYS = listOf(3, 5, 10, 20)
    val SHOTS = listOf(1, 3, 5)
    const val DEFAULT_DELAY = 10
    const val DEFAULT_SHOTS = 3
    const val GAP_MS = 1_000L

    /** Cadence « retardateur » du boîtier (StillCaptureMode). */
    const val DRIVE_SELF_TIMER = 0x8011L

    /** Délai du retardateur Nikon (0xD063, d'après libgphoto2 : 2, 5, 10, 20 s) ; null si le boîtier n'a pas ce délai (3 s). */
    fun cameraDelayCode(delayS: Int): Long? = when (delayS) { 2 -> 0L; 5 -> 1L; 10 -> 2L; 20 -> 3L; else -> null }

    /**
     * Délai du retardateur en secondes (0xD06A, Z6 III : 0, 2, 5, 10, 20, 30 ; écriture et relecture confirmées par
     * l'essai du boîtier), quand 0xD063 est absent ; null si le boîtier n'a pas ce délai.
     */
    fun cameraDelaySeconds(delayS: Int): Long? = delayS.toLong().takeIf { delayS in listOf(2, 5, 10, 20, 30) }

    /** Mise au point de la première vue : un nouvel essai si le point n'est pas trouvé (ou si l'AF échoue) ; false après deux échecs. */
    suspend fun focusTwice(target: TimerTarget): Boolean = attempt(target) || attempt(target)

    private suspend fun attempt(target: TimerTarget): Boolean =
        try { target.focus() } catch (c: CancellationException) { throw c } catch (_: Throwable) { false }

    /**
     * Décompte sur le téléphone ([tick] : secondes restantes, chaque seconde, puis 0), mise au point ([focusTwice]), puis
     * les vues à [GAP_MS] d'écart ([shot] : vues faites). [firstDone] : la première vue a déjà été prise par le
     * retardateur du boîtier (décompte et mise au point sautés). Rend vrai si le point a été trouvé.
     */
    suspend fun run(plan: SelfTimerPlan, target: TimerTarget, tick: suspend (left: Int) -> Unit, shot: (done: Int) -> Unit = {},
                    firstDone: Boolean = false): Boolean {
        var focused = true
        if (!firstDone) {
            for (s in plan.delayS downTo 1) { tick(s); delay(1_000) }
            tick(0)
            focused = focusTwice(target)
        }
        for (i in (if (firstDone) 1 else 0) until plan.shots) {
            if (i > 0) delay(GAP_MS)
            retryOnce(i, plan.shots) { target.shoot() }
            shot(i + 1)
        }
        return focused
    }

    /**
     * Retardateur du boîtier essayé (2 s, une vue) : oui si la vue a pris au moins 1,5 s de plus qu'une vue ordinaire
     * ([cycleMs]) ; non si elle est partie aussitôt. [elapsedMs] null : réglage refusé par le boîtier.
     */
    fun verdict(elapsedMs: Long?, cycleMs: Long): ProbeItem = when {
        elapsedMs == null -> ProbeItem("camera_timer", Verdict.NO, Tr.t("probe.timer_refused"))
        elapsedMs - cycleMs >= 1_500 -> ProbeItem("camera_timer", Verdict.YES, Tr.t("probe.timer_yes", elapsedMs, cycleMs))
        else -> ProbeItem("camera_timer", Verdict.NO, Tr.t("probe.timer_no", elapsedMs, cycleMs))
    }
}
