package dev.zremote.camera

import dev.zremote.ptp.Evt
import dev.zremote.ptp.NikonOp
import dev.zremote.ptp.Op
import dev.zremote.ptp.Resp
import dev.zremote.ptpip.PtpResponseException
import dev.zremote.ptpip.PtpTransport
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Appairage Wi-Fi des Nikon Z récents (Z6 III, Z50 II, Zf…), d'après libgphoto2 (#1314) et NikonLink :
 * 1. OpenSession, puis GetPairingCode (0x952B) ; si refusé, entrée en mode appairage (0x9439, 9) et nouvel essai.
 *    Toujours refusé : le boîtier n'exige pas (ou plus) d'appairage, la session reste ouverte.
 * 2. Le boîtier affiche un code à 4 chiffres ; l'utilisateur le compare à celui de l'appli ([confirmCode]).
 * 3. SetPairingResult(0x2001), sortie du mode appairage (0x9439, 13), puis validation sur le boîtier :
 *    il émet DeviceInfoChanged (0x4008) — ou l'utilisateur signale qu'il a validé ([cameraDone]).
 * 4. L'appelant ferme alors les sockets SANS CloseSession et se reconnecte avec le même GUID ([Outcome.PAIRED]).
 *
 * L'appairage est mémorisé par le boîtier pour son profil réseau et le GUID de l'hôte.
 */
object NikonPairing {
    const val MATCH = 0x2001
    const val MISMATCH = 0x2002
    private const val MODE_ENTER = 9
    private const val MODE_EXIT = 13
    const val CAMERA_TIMEOUT_MS = 120_000L

    enum class Outcome { NOT_NEEDED, PAIRED }

    /** Code d'appairage : u32 nombre de chiffres (LE), puis un octet par chiffre (0–9). */
    fun parseCode(data: ByteArray): String? {
        if (data.size < 4) return null
        val n = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8) or ((data[2].toInt() and 0xFF) shl 16) or ((data[3].toInt() and 0xFF) shl 24)
        if (n !in 1..12 || data.size < 4 + n) return null
        val digits = (0 until n).map { data[4 + it].toInt() and 0xFF }
        if (digits.any { it > 9 }) return null
        return digits.joinToString("")
    }

    /**
     * @param confirmCode affiche le code ; vrai si l'utilisateur confirme qu'il correspond à celui du boîtier.
     * @param cameraDone se termine quand l'utilisateur indique avoir validé sur le boîtier.
     * @throws PairingRefusedException si l'utilisateur annule.
     */
    suspend fun pair(
        t: PtpTransport,
        confirmCode: suspend (String) -> Boolean,
        cameraDone: suspend () -> Unit,
        cameraTimeoutMs: Long = CAMERA_TIMEOUT_MS,
    ): Outcome = coroutineScope {
        val open = t.transaction(Op.OPEN_SESSION, listOf(1))
        if (!open.isOk && open.code != Resp.SESSION_ALREADY_OPEN) throw PtpResponseException(open.code, Op.OPEN_SESSION)
        var mode = false
        var r = t.transaction(NikonOp.GET_PAIRING_CODE)
        var code = r.takeIf { it.isOk }?.let { parseCode(it.data) }
        if (code == null) {
            mode = t.transaction(NikonOp.GET_VENDOR_CODES, listOf(MODE_ENTER)).isOk
            if (mode) {
                r = t.transaction(NikonOp.GET_PAIRING_CODE)
                code = r.takeIf { it.isOk }?.let { parseCode(it.data) }
            }
        }
        if (code == null) {
            if (mode) runCatching { t.transaction(NikonOp.GET_VENDOR_CODES, listOf(MODE_EXIT)) }
            return@coroutineScope Outcome.NOT_NEEDED
        }
        // Abonnement avant la réponse : l'événement peut suivre de près SetPairingResult
        val confirmed = async(start = CoroutineStart.UNDISPATCHED) { t.events.first { it.code == Evt.DEVICE_INFO_CHANGED } }
        if (!confirmCode(code)) {
            confirmed.cancel()
            runCatching { t.transaction(NikonOp.SET_PAIRING_RESULT, listOf(MISMATCH)) }
            if (mode) runCatching { t.transaction(NikonOp.GET_VENDOR_CODES, listOf(MODE_EXIT)) }
            throw PairingRefusedException()
        }
        t.call(NikonOp.SET_PAIRING_RESULT, MATCH)
        if (mode) runCatching { t.transaction(NikonOp.GET_VENDOR_CODES, listOf(MODE_EXIT)) }
        val user = async { cameraDone() }
        withTimeoutOrNull(cameraTimeoutMs) { select { confirmed.onAwait {}; user.onAwait {} } }
        confirmed.cancel(); user.cancel()
        Outcome.PAIRED
    }
}

class PairingRefusedException : java.io.IOException("Appairage annulé")
