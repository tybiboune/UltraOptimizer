package dev.zremote.camera

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

data class GroupShot(val name: String, val sentAtNanos: Long?, val timing: CaptureTiming?, val error: String?) {
    /** Instant où le boîtier a accepté la commande (fin de sa réponse) : au plus près du déclenchement qu'on puisse mesurer. */
    val ackAtNanos: Long? get() = sentAtNanos?.let { s -> timing?.let { s + it.commandMs * 1_000_000 } ?: s }
}

data class GroupCaptureReport(val shots: List<GroupShot>, val copied: List<String> = emptyList()) {
    /**
     * Écart de synchronisation mesuré (ms, bloc 11.4) : entre le premier et le dernier boîtier à accepter la commande
     * (envoi simultané, puis temps de réponse de chacun) ; les boîtiers en échec ne comptent pas.
     */
    val skewMs: Double get() = shots.filter { it.error == null }.mapNotNull { it.ackAtNanos }.let { if (it.size < 2) 0.0 else (it.max() - it.min()) / 1e6 }
    val ok get() = shots.all { it.error == null }
    fun summary() = Tr.t("group.summary", shots.count { it.error == null }, shots.size, "%.1f".format(java.util.Locale.ROOT, skewMs)) +
        shots.filter { it.error != null }.joinToString("") { " — ${it.name} : ${it.error}" } +
        (if (copied.isEmpty()) "" else " — " + Tr.t("group.not_copied", copied.joinToString(", ")))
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

    /**
     * Réglages du boîtier principal (le premier) copiés sur les autres avant de déclencher (bloc 11.4) : mode, ouverture,
     * vitesse, ISO, correction, balance des blancs (et sa température). Rend ce qui n'a pas pu l'être (« boîtier : réglage »).
     */
    suspend fun copyFromMain(): List<String> = coroutineScope {
        val main = members.firstOrNull()?.second ?: return@coroutineScope emptyList()
        val p = main.properties.value
        val values = listOfNotNull(dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE, dev.zremote.ptp.Prop.F_NUMBER, main.shutterCode,
            dev.zremote.ptp.Prop.EXPOSURE_INDEX, dev.zremote.ptp.Prop.EXPOSURE_BIAS_COMPENSATION, dev.zremote.ptp.Prop.WHITE_BALANCE,
            dev.zremote.ptp.NikonProp.WB_COLOR_TEMPERATURE).mapNotNull { code -> p[code]?.let { code to it.current } }
        members.drop(1).map { (name, ctl) ->
            async {
                values.mapNotNull { (code, v) ->
                    val d = ctl.properties.value[code]
                    when {
                        d == null -> "$name : ${PropFormat.label(code)}"              // autre boîtier : codage de la vitesse différent…
                        d.current == v -> null
                        else -> runCatching { ctl.setProperty(code, v) }.exceptionOrNull()?.let { "$name : ${PropFormat.label(code)}" }
                    }
                }
            }
        }.awaitAll().flatten()
    }

    /** Applique une même valeur à tous les boîtiers qui l'acceptent. */
    suspend fun setAll(code: Int, value: dev.zremote.ptp.PtpValue): Map<String, String?> = coroutineScope {
        members.map { (name, ctl) -> async { name to runCatching { ctl.setProperty(code, value) }.exceptionOrNull()?.message } }.awaitAll().toMap()
    }
}
