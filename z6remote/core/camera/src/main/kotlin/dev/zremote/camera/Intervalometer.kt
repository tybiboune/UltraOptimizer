package dev.zremote.camera

import dev.zremote.ptp.PtpValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Évolution progressive d'un réglage au fil de la séquence (coucher de soleil, nuit tombante…). */
data class ExposureRamp(val code: Int, val from: PtpValue, val to: PtpValue)

/**
 * @param count 0 = illimité
 * @param exposureMs pose B de cette durée à chaque vue (poses longues), sinon déclenchement normal
 */
data class IntervalPlan(
    val intervalMs: Long,
    val count: Int,
    val startDelayMs: Long = 0,
    val exposureMs: Long? = null,
    val ramp: ExposureRamp? = null,
) {
    fun validate(): String? = when {
        intervalMs < 500 -> Tr.t("interval.min")
        count < 0 -> Tr.t("interval.count")
        startDelayMs < 0 -> Tr.t("interval.delay")
        exposureMs != null && exposureMs < 1_000 -> Tr.t("interval.bulb_min")
        exposureMs != null && exposureMs > intervalMs - 1_000 -> Tr.t("interval.bulb_long")
        ramp != null && count < 2 -> Tr.t("interval.ramp")
        else -> null
    }

    /** Durée totale prévue (null si illimitée). */
    val durationMs: Long? get() = if (count == 0) null else startDelayMs + (count - 1) * intervalMs + (exposureMs ?: 0)
}

/** Avancement ; [paused] : série en pause (bloc 2.12) ; [intervalMs] : intervalle en cours (allongé la nuit, bloc 2.6). */
data class IntervalProgress(val done: Int, val missed: Int, val total: Int?, val nextShotAtMs: Long?, val lastError: String?,
                            val paused: Boolean = false, val intervalMs: Long = 0)

data class IntervalReport(val done: Int, val missed: Int, val errors: List<String>)

/** Ce que l'intervalomètre pilote : séparé du contrôleur pour être testé en temps virtuel. */
interface ShotTarget {
    val ready: StateFlow<Boolean>
    suspend fun shoot(exposureMs: Long?)
    suspend fun applyRamp(ramp: ExposureRamp, fraction: Double) {}
    /** Intervalle minimal après la dernière vue (pose allongée la nuit, bloc 2.6) ; 0 : celui du plan. */
    fun minIntervalMs(): Long = 0
}

/**
 * Intervalomètre à horaire fixe : chaque vue est due une période après l'échéance de la précédente (pas après sa prise),
 * sans dérive cumulée. Une vue qui ne peut pas partir dans la demi-période suivant son échéance (liaison perdue,
 * boîtier occupé) est comptée manquée ; la séquence continue. [paused] vrai : la série attend ; à la reprise, la vue
 * suivante part aussitôt et l'horaire repart de là (bloc 2.12). L'intervalle s'allonge si la cible le demande
 * ([ShotTarget.minIntervalMs], bloc 2.6).
 */
class Intervalometer(
    private val plan: IntervalPlan,
    private val target: ShotTarget,
    private val paused: StateFlow<Boolean>? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(onProgress: (IntervalProgress) -> Unit = {}): IntervalReport {
        plan.validate()?.let { throw IllegalArgumentException(it) }
        val total = plan.count.takeIf { it > 0 }
        var due = clock() + plan.startDelayMs
        var interval = plan.intervalMs
        var done = 0
        var missed = 0
        var lastError: String? = null
        val errors = mutableListOf<String>()
        onProgress(IntervalProgress(0, 0, total, due, null, intervalMs = interval))
        var k = 0
        while (total == null || k < total) {
            due = waitFor(due) { onProgress(IntervalProgress(done, missed, total, null, lastError, paused = true, intervalMs = interval)) }
            val deadline = due + interval / 2
            val ready = target.ready.value || withTimeoutOrNull(deadline - clock()) { target.ready.first { it } } == true
            if (!ready || clock() > deadline) {
                missed++
                lastError = Tr.t("interval.missed", k + 1)
            } else {
                try {
                    plan.ramp?.let { target.applyRamp(it, k.toDouble() / (plan.count - 1)) }
                    target.shoot(plan.exposureMs)
                    done++
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    missed++
                    lastError = Tr.t("interval.shot_error", k + 1, t.message ?: t.javaClass.simpleName)
                }
            }
            if (lastError != null && errors.lastOrNull() != lastError && errors.size < 100) errors += lastError
            k++
            interval = maxOf(plan.intervalMs, target.minIntervalMs())
            due += interval
            val next = if (total == null || k < total) due else null
            onProgress(IntervalProgress(done, missed, total, next, lastError, intervalMs = interval))
        }
        return IntervalReport(done, missed, errors)
    }

    /** Attend l'échéance [due] ; une pause la repousse à l'instant de la reprise. Rend l'échéance retenue. */
    private suspend fun waitFor(due: Long, onPause: () -> Unit): Long {
        var d = due
        while (true) {
            val p = paused
            if (p != null && p.value) { onPause(); p.first { !it }; d = clock(); continue }
            val left = d - clock()
            if (left <= 0) return d
            if (p == null) { delay(left); return d }
            withTimeoutOrNull(left) { p.first { it } } ?: return d
        }
    }
}
