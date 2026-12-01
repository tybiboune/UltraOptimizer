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
        intervalMs < 500 -> "Intervalle minimal : 0,5 s"
        count < 0 -> "Nombre de vues invalide"
        startDelayMs < 0 -> "Délai invalide"
        exposureMs != null && exposureMs < 1_000 -> "Pose B minimale : 1 s"
        exposureMs != null && exposureMs > intervalMs - 1_000 -> "La pose doit être plus courte que l'intervalle d'au moins 1 s"
        ramp != null && count < 2 -> "Une rampe d'exposition demande un nombre de vues fixé (≥ 2)"
        else -> null
    }

    /** Durée totale prévue (null si illimitée). */
    val durationMs: Long? get() = if (count == 0) null else startDelayMs + (count - 1) * intervalMs + (exposureMs ?: 0)
}

data class IntervalProgress(val done: Int, val missed: Int, val total: Int?, val nextShotAtMs: Long?, val lastError: String?)

data class IntervalReport(val done: Int, val missed: Int, val errors: List<String>)

/** Ce que l'intervalomètre pilote : séparé du contrôleur pour être testé en temps virtuel. */
interface ShotTarget {
    val ready: StateFlow<Boolean>
    suspend fun shoot(exposureMs: Long?)
    suspend fun applyRamp(ramp: ExposureRamp, fraction: Double) {}
}

/**
 * Intervalomètre à horaire fixe : la vue k est due à t0 + k × intervalle, sans dérive cumulée.
 * Une vue qui ne peut pas partir dans la demi-période suivant son échéance (liaison perdue,
 * boîtier occupé) est comptée manquée ; la séquence continue.
 */
class Intervalometer(
    private val plan: IntervalPlan,
    private val target: ShotTarget,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(onProgress: (IntervalProgress) -> Unit = {}): IntervalReport {
        plan.validate()?.let { throw IllegalArgumentException(it) }
        val total = plan.count.takeIf { it > 0 }
        val t0 = clock() + plan.startDelayMs
        var done = 0
        var missed = 0
        var lastError: String? = null
        val errors = mutableListOf<String>()
        onProgress(IntervalProgress(0, 0, total, t0, null))
        var k = 0
        while (total == null || k < total) {
            val due = t0 + k * plan.intervalMs
            (due - clock()).takeIf { it > 0 }?.let { delay(it) }
            val deadline = due + plan.intervalMs / 2
            val ready = target.ready.value || withTimeoutOrNull(deadline - clock()) { target.ready.first { it } } == true
            if (!ready || clock() > deadline) {
                missed++
                lastError = "Vue ${k + 1} manquée : appareil indisponible"
            } else {
                try {
                    plan.ramp?.let { target.applyRamp(it, k.toDouble() / (plan.count - 1)) }
                    target.shoot(plan.exposureMs)
                    done++
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    missed++
                    lastError = "Vue ${k + 1} : ${t.message ?: t.javaClass.simpleName}"
                }
            }
            if (lastError != null && errors.lastOrNull() != lastError && errors.size < 100) errors += lastError
            k++
            val next = if (total == null || k < total) t0 + k * plan.intervalMs else null
            onProgress(IntervalProgress(done, missed, total, next, lastError))
        }
        return IntervalReport(done, missed, errors)
    }
}
