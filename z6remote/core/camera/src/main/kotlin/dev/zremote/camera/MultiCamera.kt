package dev.zremote.camera

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

data class GroupShot(val name: String, val sentAtNanos: Long?, val timing: CaptureTiming?, val error: String?)

data class GroupCaptureReport(val shots: List<GroupShot>) {
    /** Écart entre le premier et le dernier envoi de commande (ms). */
    val skewMs: Double get() = shots.mapNotNull { it.sentAtNanos }.let { if (it.size < 2) 0.0 else (it.max() - it.min()) / 1e6 }
    val ok get() = shots.all { it.error == null }
    fun summary() = "${shots.count { it.error == null }}/${shots.size} boîtier(s), écart ${"%.1f".format(java.util.Locale.ROOT, skewMs)} ms" +
        shots.filter { it.error != null }.joinToString("") { " — ${it.name} : ${it.error}" }
}

/**
 * Groupe de boîtiers (mode routeur : tous sur le même réseau). Le déclenchement synchronisé
 * prépare toutes les commandes puis les libère ensemble, pour un écart minimal.
 */
class CameraGroup(val members: List<Pair<String, CameraController>>) {
    suspend fun captureAll(autofocus: Boolean = false): GroupCaptureReport = coroutineScope {
        val go = CompletableDeferred<Unit>()
        val jobs = members.map { (name, ctl) ->
            async {
                go.await()
                val sent = System.nanoTime()
                try {
                    GroupShot(name, sent, ctl.capture(autofocus), null)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    GroupShot(name, sent, null, t.message ?: t.javaClass.simpleName)
                }
            }
        }
        go.complete(Unit)
        GroupCaptureReport(jobs.awaitAll())
    }

    /** Applique une même valeur à tous les boîtiers qui l'acceptent. */
    suspend fun setAll(code: Int, value: dev.zremote.ptp.PtpValue): Map<String, String?> = coroutineScope {
        members.map { (name, ctl) -> async { name to runCatching { ctl.setProperty(code, value) }.exceptionOrNull()?.message } }.awaitAll().toMap()
    }
}
