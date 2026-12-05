package dev.zremote.camera

import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.NikonResp
import dev.zremote.ptp.PtpValue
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
 * S'adapte aux réglages du boîtier (relevés sur Z6 III), qui sont tous rétablis à la fin :
 * - déclenchement refusé faute de point (0xA002, priorité à la mise au point) : priorités AF-S / AF-C passées sur
 *   « déclenchement », puis, si besoin, asservissement en MF pour les vues ;
 * - déplacement refusé (asservissement qui garde la main sur le moteur) : passage en AF-S pour le déplacement ;
 * - visée coupée après une vue, boîtier occupé : visée relancée, nouvel essai.
 * Chaque étape est notée dans [CameraController.stackLog] (rapport de diagnostic).
 */
suspend fun CameraController.focusStack(plan: FocusStackPlan, onFrame: (Int, Int) -> Unit = { _, _ -> }): FocusStackReport {
    plan.validate()?.let { throw IllegalArgumentException(it) }
    val cam = cameraOrThrow()
    val log = mutableListOf<String>()
    stackLog = log
    fun note(s: String) { synchronized(log) { log += s; if (log.size > 80) log.removeAt(0) } }
    note("plan ${plan.frames} vues, pas ${plan.step}, ${plan.direction}")
    val startServo = Focus.snapshot(properties.value).servo
    val saved = linkedMapOf<Int, PtpValue>() // réglages modifiés, à rétablir
    fun servoNow() = Focus.snapshot(properties.value).servo
    suspend fun servo(target: AfServo): Boolean {
        if (servoNow() == target) return true
        return runCatching { setServo(target) }.fold({ note("asservissement -> ${Focus.servoLabel(target)}"); true }, { note("${Focus.servoLabel(target)} refusé : ${it.message}"); false })
    }
    /** Priorités AF-S et AF-C sur « déclenchement » (valeur 0) ; false si rien n'a pu changer. */
    suspend fun releasePriority(): Boolean {
        var changed = false
        for (code in listOf(NikonProp.AFS_PRIORITY, NikonProp.AFC_PRIORITY)) {
            val d = properties.value[code] ?: continue
            val v = PtpValue.Num(0)
            if (!d.writable || d.current == v || d.allowedValues()?.contains(v) == false) continue
            runCatching { setProperty(code, v) }.onSuccess { saved.putIfAbsent(code, d.current); changed = true; note("priorité %04X -> déclenchement".format(code)) }
                .onFailure { note("priorité %04X refusée : ${it.message}".format(code)) }
        }
        return changed
    }
    var releaseTried = false
    suspend fun shoot() {
        var mfTried = false
        var busyLeft = 25
        while (true) {
            try { runCatching { cam.waitReady() }; capture(autofocus = false); return } catch (e: PtpResponseException) {
                if (NikonResp.isBusy(e.code) && busyLeft-- > 0) { note("déclenchement : occupé 0x%04X, nouvel essai".format(e.code)); delay(200); continue }
                if (e.code != NikonResp.OUT_OF_FOCUS) throw e
                note("déclenchement refusé (0xA002, pas de point)")
                when {
                    !releaseTried -> { releaseTried = true; if (!releasePriority() && !mfTried) { mfTried = true; if (!servo(AfServo.MANUAL)) throw e } }
                    !mfTried && servoNow() != AfServo.MANUAL -> { mfTried = true; if (!servo(AfServo.MANUAL)) throw e }
                    else -> throw e
                }
            }
        }
    }
    /** Déplacement ; refusé dans l'asservissement en cours, nouvel essai en AF-S. */
    suspend fun drive(direction: Int, steps: Int): Boolean = try {
        stackDrive(cam, direction, steps, ::note)
    } catch (e: PtpResponseException) {
        if (servoNow() == AfServo.SINGLE || !servo(AfServo.SINGLE)) throw e
        if (!releaseTried) { releaseTried = true; releasePriority() } // en AF-S, les vues suivantes déclenchent quand même
        stackDrive(cam, direction, steps, ::note)
    }
    cam.startLiveView() // MfDrive exige la visée
    var shots = 0
    var moved = 0L
    var limit = false
    try {
        for (i in 0 until plan.frames) {
            onFrame(i, plan.frames)
            if (plan.settleMs > 0) delay(plan.settleMs)
            shoot()
            shots++
            note("vue ${i + 1}")
            if (i < plan.frames - 1) {
                if (!drive(plan.direction.code, plan.step)) { limit = true; note("butée"); break }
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
                    if (!drive(plan.direction.opposite.code, n)) break
                    left -= n
                }
            }.onFailure { note("retour refusé : ${it.message}") }
            if (startServo != null && servoNow() != startServo) servo(startServo)
            saved.forEach { (code, v) -> runCatching { setProperty(code, v) }.onFailure { note("rétablir %04X refusé".format(code)) } }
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

private val STACK_RETRY = setOf(Resp.DEVICE_BUSY, NikonResp.BULB_RELEASE_BUSY, NikonResp.SILENT_RELEASE_BUSY, NikonResp.MOVIE_FRAME_RELEASE_BUSY,
    NikonResp.NOT_LIVE_VIEW, NikonResp.CHANGE_CAMERA_MODE_FAILED)
