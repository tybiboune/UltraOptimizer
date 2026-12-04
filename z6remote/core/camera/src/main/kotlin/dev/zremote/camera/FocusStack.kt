package dev.zremote.camera

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Sens de progression de la mise au point. */
enum class FocusDirection(val code: Int) { TOWARD_INFINITY(2), TOWARD_NEAR(1); val opposite get() = if (this == TOWARD_INFINITY) TOWARD_NEAR else TOWARD_INFINITY }

/**
 * Empilement de mises au point : [frames] vues, [step] pas moteur entre deux vues,
 * [settleMs] de stabilisation avant chaque vue, retour au point de départ si demandé.
 */
data class FocusStackPlan(
    val frames: Int,
    val step: Int,
    val direction: FocusDirection = FocusDirection.TOWARD_INFINITY,
    val settleMs: Long = 300,
    val returnToStart: Boolean = true,
) {
    fun validate(): String? = when {
        frames !in 2..500 -> Tr.t("stack.frames")
        step !in 1..10_000 -> Tr.t("stack.step")
        settleMs !in 0..10_000 -> Tr.t("stack.settle")
        else -> null
    }
}

data class FocusStackReport(val frames: Int, val reachedLimit: Boolean, val returned: Boolean) {
    fun summary() = Tr.t("stack.summary", frames) + (if (reachedLimit) Tr.t("stack.limit") else "") + (if (returned) Tr.t("stack.returned") else "")
}

/**
 * Empilement de mises au point, mise au point manuelle motorisée entre les vues (sans AF).
 * S'arrête proprement à la butée ; revient au point de départ même en cas d'interruption.
 */
suspend fun CameraController.focusStack(plan: FocusStackPlan, onFrame: (Int, Int) -> Unit = { _, _ -> }): FocusStackReport {
    plan.validate()?.let { throw IllegalArgumentException(it) }
    val cam = cameraOrThrow()
    cam.startLiveView() // MfDrive exige la visée
    var shots = 0
    var moved = 0L
    var limit = false
    try {
        for (i in 0 until plan.frames) {
            onFrame(i, plan.frames)
            if (plan.settleMs > 0) delay(plan.settleMs)
            capture(autofocus = false)
            shots++
            if (i < plan.frames - 1) {
                if (!cam.mfDrive(plan.direction.code, plan.step)) { limit = true; break }
                moved += plan.step
            }
        }
    } finally {
        if (plan.returnToStart && moved > 0) withContext(NonCancellable) {
            runCatching {
                var left = moved
                while (left > 0) {
                    val n = minOf(left, 10_000L).toInt()
                    if (!cam.mfDrive(plan.direction.opposite.code, n)) break
                    left -= n
                }
            }
        }
    }
    return FocusStackReport(shots, limit, plan.returnToStart && moved > 0)
}
