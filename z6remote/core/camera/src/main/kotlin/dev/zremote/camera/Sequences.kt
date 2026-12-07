package dev.zremote.camera

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SequenceStatus {
    data object Idle : SequenceStatus
    /** [paused] : null si la série ne se met pas en pause, sinon son état (timelapse, bloc 2.12). */
    data class Running(val title: String, val detail: String, val done: Int = 0, val total: Int? = null, val paused: Boolean? = null) : SequenceStatus {
        val fraction: Float? get() = total?.takeIf { it > 0 }?.let { done.toFloat() / it }
    }
    data class Finished(val title: String, val summary: String, val ok: Boolean) : SequenceStatus
}

/**
 * Exécute une séquence longue (intervalomètre, bracketing, pose longue) à la fois, hors de
 * l'interface : elle survit à la fermeture de l'écran ; le service de premier plan l'observe.
 */
/**
 * Ce qui entoure chaque série (bloc 0) : réglages notés puis rétablis, transferts suspendus… [wrap] exécute la série
 * et rend son résumé, complété au besoin.
 */
fun interface SeriesGuard {
    suspend fun wrap(series: suspend () -> String): String
}

class SequenceRunner(private val scope: CoroutineScope, private val guard: SeriesGuard = SeriesGuard { it() }) {
    private val _status = MutableStateFlow<SequenceStatus>(SequenceStatus.Idle)
    val status: StateFlow<SequenceStatus> = _status.asStateFlow()
    private var job: Job? = null

    val isRunning get() = job?.isActive == true

    /** Lance [block] (qui renvoie un résumé) ; false si une séquence tourne déjà. */
    fun start(title: String, block: suspend (update: (SequenceStatus.Running) -> Unit) -> String): Boolean {
        if (isRunning) return false
        _status.value = SequenceStatus.Running(title, Tr.t("seq.starting"))
        job = scope.launch {
            try {
                val summary = guard.wrap { block { _status.value = it } }
                _status.value = SequenceStatus.Finished(title, summary, ok = true)
            } catch (e: CancellationException) {
                val last = _status.value as? SequenceStatus.Running
                _status.value = SequenceStatus.Finished(title, last?.let { Tr.t("seq.stopped_after", it.done) } ?: Tr.t("seq.stopped"), ok = false)
                throw e
            } catch (t: Throwable) {
                _status.value = SequenceStatus.Finished(title, t.message ?: t.javaClass.simpleName, ok = false)
            }
        }
        return true
    }

    fun cancel() { job?.cancel() }

    fun dismiss() { if (!isRunning) _status.value = SequenceStatus.Idle }
}
