package dev.zremote.camera

import dev.zremote.ptp.NikonResp
import dev.zremote.ptp.Resp
import dev.zremote.ptpip.PtpResponseException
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
 *
 * Sur Z6 III, MfDrive est refusé en AF-C (le boîtier garde la main sur le moteur) et la visée se coupe un instant
 * après chaque vue : l'asservissement passe en AF-S le temps de l'empilement (puis revient), et chaque déplacement
 * attend que le boîtier soit prêt, relance la visée si besoin et réessaie les refus passagers. Chaque étape est
 * notée dans [CameraController.stackLog] (rapport de diagnostic).
 */
suspend fun CameraController.focusStack(plan: FocusStackPlan, onFrame: (Int, Int) -> Unit = { _, _ -> }): FocusStackReport {
    plan.validate()?.let { throw IllegalArgumentException(it) }
    val cam = cameraOrThrow()
    val log = mutableListOf<String>()
    stackLog = log
    fun note(s: String) { synchronized(log) { log += s; if (log.size > 80) log.removeAt(0) } }
    note("plan ${plan.frames} vues, pas ${plan.step}, ${plan.direction}")
    // AF-S le temps de l'empilement : MfDrive n'est pas accepté en AF-C / AF-F / AF-A
    val servo = Focus.snapshot(properties.value).servo
    val restore = if (servo == AfServo.CONTINUOUS || servo == AfServo.FULL_TIME || servo == AfServo.AUTO) {
        runCatching { setServo(AfServo.SINGLE) }.fold({ note("asservissement $servo -> AF-S"); servo }, { note("AF-S refusé : ${it.message}"); null })
    } else null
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
            note("vue ${i + 1}")
            if (i < plan.frames - 1) {
                if (!stackDrive(cam, plan.direction.code, plan.step, ::note)) { limit = true; note("butée"); break }
                moved += plan.step
            }
        }
    } catch (e: Exception) {
        note("arrêt : ${e.message ?: e.javaClass.simpleName}")
        if (e is kotlinx.coroutines.CancellationException) throw e
        throw java.io.IOException(Tr.t("stack.stopped", shots, e.message ?: e.javaClass.simpleName), e)
    } finally {
        withContext(NonCancellable) {
            if (plan.returnToStart && moved > 0) runCatching {
                var left = moved
                while (left > 0) {
                    val n = minOf(left, 10_000L).toInt()
                    if (!stackDrive(cam, plan.direction.opposite.code, n, ::note)) break
                    left -= n
                }
            }
            restore?.let { s -> runCatching { setServo(s) }.onFailure { note("retour $s refusé : ${it.message}") } }
        }
    }
    return FocusStackReport(shots, limit, plan.returnToStart && moved > 0)
}

/**
 * Un déplacement de mise au point pendant l'empilement : boîtier prêt, visée relancée si elle s'est coupée, refus
 * passagers réessayés (5 s au plus). Une butée annoncée juste après une vue est vérifiée une fois.
 * false : butée atteinte.
 */
private suspend fun stackDrive(cam: NikonCamera, direction: Int, steps: Int, note: (String) -> Unit): Boolean {
    val deadline = System.currentTimeMillis() + 5_000
    var endSeen = false
    while (true) {
        runCatching { cam.waitReady() }
        val r = try {
            if (cam.mfDrive(direction, steps)) return true
            if (endSeen) return false
            endSeen = true
            note("MfDrive : butée annoncée, vérification"); delay(400); continue
        } catch (e: PtpResponseException) { e }
        if (r.code == NikonResp.MF_DRIVE_STEP_INSUFFICIENCY) return false
        if (r.code !in STACK_RETRY || System.currentTimeMillis() > deadline) throw r
        note("MfDrive → 0x%04X, nouvel essai".format(r.code))
        if (r.code == NikonResp.NOT_LIVE_VIEW) runCatching { cam.startLiveView() }
        delay(250)
    }
}

private val STACK_RETRY = setOf(Resp.DEVICE_BUSY, NikonResp.NOT_LIVE_VIEW, NikonResp.INVALID_STATUS, NikonResp.CHANGE_CAMERA_MODE_FAILED)
