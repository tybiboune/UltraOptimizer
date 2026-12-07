package dev.zremote.camera

import dev.zremote.ptp.Resp
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Série arrêtée sur une vue ratée (bloc 0.3, bracketing, ND, empilement) : le résumé dit exactement où et pourquoi,
 * « 5/9 vues — arrêt : carte pleine ».
 */
class SeriesStopped(val done: Int, val total: Int, val reason: String, cause: Throwable?) :
    java.io.IOException(Tr.t("series.stopped", done, total, reason), cause)

/** Raison lisible d'une vue ratée. */
fun failureReason(t: Throwable): String = when {
    t is PtpResponseException && t.code == Resp.STORE_FULL -> Tr.t("reason.card_full")
    t is PtpResponseException && (t.code == Resp.STORE_READ_ONLY || t.code == Resp.ACCESS_DENIED) -> Tr.t("reason.card_locked")
    t is NotConnectedException -> Tr.t("reason.link")
    else -> t.message ?: t.javaClass.simpleName
}

/**
 * Vue d'une série qui ne tolère pas de trou : en cas d'échec, un nouvel essai après [retryDelayMs] ; s'il échoue aussi,
 * [SeriesStopped] avec [done] vues faites sur [total]. Une annulation passe telle quelle.
 */
suspend fun <T> retryOnce(done: Int, total: Int, retryDelayMs: Long = 1_000, shot: suspend () -> T): T {
    try {
        return shot()
    } catch (c: CancellationException) {
        throw c
    } catch (_: Throwable) {
        delay(retryDelayMs)
        try {
            return shot()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw SeriesStopped(done, total, failureReason(t), t)
        }
    }
}
