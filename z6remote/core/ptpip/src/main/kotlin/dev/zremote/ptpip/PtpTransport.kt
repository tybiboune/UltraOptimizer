package dev.zremote.ptpip

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.Closeable

/**
 * Liaison PTP avec un boîtier, quel que soit le support : PTP/IP (Wi-Fi, [PtpIpClient]) ou
 * PTP sur USB ([PtpUsbClient]). Le jeu d'opérations est le même (ISO 15740) ; seul l'emballage change.
 */
interface PtpTransport : Closeable {
    val state: StateFlow<ConnectionState>
    val events: SharedFlow<PtpEvent>

    /** Établit la liaison et lance la lecture des événements. */
    suspend fun connect()

    /**
     * Exécute une transaction PTP. [dataOut] non nul = phase de données sortante.
     * L'ID de transaction 0 est réservé à OpenSession (ISO 15740 §9.3.1).
     */
    suspend fun transaction(code: Int, params: List<Int> = emptyList(), dataOut: ByteArray? = null): PtpResponse

    /** Comme [transaction], mais lève [PtpResponseException] si la réponse n'est pas OK. */
    suspend fun call(code: Int, vararg params: Int, dataOut: ByteArray? = null): PtpResponse =
        transaction(code, params.toList(), dataOut).also { if (!it.isOk) throw PtpResponseException(it.code, code) }
}
