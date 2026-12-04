package dev.zremote.ptpip

import dev.zremote.ptp.Op
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Accès brut aux points de terminaison d'une interface USB « Still Image » (classe 6) :
 * bulk sortant, bulk entrant, interruption entrante. Implémenté sur Android par UsbDeviceConnection,
 * et par le simulateur dans les tests. Une valeur négative signale un délai dépassé ou une erreur.
 */
interface UsbIo : Closeable {
    /** Nom présenté par le boîtier (produit USB). */
    val name: String
    /** Taille maximale d'un paquet bulk (512 en USB 2.0 haut débit, 1024 en USB 3). */
    val maxPacketSize: Int
    fun bulkOut(data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int
    fun bulkIn(buffer: ByteArray, timeoutMs: Int): Int
    fun interruptIn(buffer: ByteArray, timeoutMs: Int): Int
}

/** Conteneur PTP sur USB (PIMA 15740 annexe D / USB Still Image Capture Device Definition). */
object UsbContainer {
    const val HEADER = 12
    const val COMMAND = 1
    const val DATA = 2
    const val RESPONSE = 3
    const val EVENT = 4

    data class Header(val length: Long, val type: Int, val code: Int, val transactionId: Int)

    fun encode(type: Int, code: Int, tx: Int, params: List<Int> = emptyList(), payload: ByteArray? = null): ByteArray {
        val body = payload?.size ?: (params.size * 4)
        val b = ByteBuffer.allocate(HEADER + body).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(HEADER + body).putShort(type.toShort()).putShort(code.toShort()).putInt(tx)
        if (payload != null) b.put(payload) else params.forEach { b.putInt(it) }
        return b.array()
    }

    fun header(buf: ByteArray, len: Int): Header {
        if (len < HEADER) throw PtpIpException("Conteneur USB tronqué ($len octets)")
        val b = ByteBuffer.wrap(buf, 0, len).order(ByteOrder.LITTLE_ENDIAN)
        return Header(b.int.toLong() and 0xFFFFFFFFL, b.short.toInt() and 0xFFFF, b.short.toInt() and 0xFFFF, b.int)
    }

    fun params(buf: ByteArray, len: Int): List<Int> {
        val n = ((len - HEADER) / 4).coerceIn(0, 5)
        val b = ByteBuffer.wrap(buf, HEADER, n * 4).order(ByteOrder.LITTLE_ENDIAN)
        return List(n) { b.int }
    }
}

/**
 * Client PTP sur USB : mêmes transactions que [PtpIpClient], par conteneurs sur les points bulk ;
 * les événements arrivent sur le point d'interruption. Pas de poignée de main : la liaison est
 * établie dès que l'interface est réclamée, la session s'ouvre ensuite par OpenSession.
 */
class PtpUsbClient(
    private val io: UsbIo,
    private val readTimeoutMs: Int = 10_000,
    private val chunkSize: Int = 128 * 1024,
) : PtpTransport {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val txLock = Mutex()
    private var eventJob: Job? = null
    private var nextTransactionId = 1
    @Volatile private var open = false

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<PtpEvent>(extraBufferCapacity = 256)
    override val events: SharedFlow<PtpEvent> = _events.asSharedFlow()

    override suspend fun connect() {
        open = true
        eventJob = scope.launch { eventLoop() }
        _state.value = ConnectionState.Connected(0, io.name)
    }

    override suspend fun transaction(code: Int, params: List<Int>, dataOut: ByteArray?): PtpResponse =
        txLock.withLock {
            withContext(Dispatchers.IO) {
                if (!open) throw PtpIpException("Non connecté")
                val tx = if (code == Op.OPEN_SESSION) 0 else nextTransactionId++
                try {
                    write(UsbContainer.encode(UsbContainer.COMMAND, code, tx, params))
                    if (dataOut != null) write(UsbContainer.encode(UsbContainer.DATA, code, tx, payload = dataOut))
                    readResponse(tx)
                } catch (t: IOException) {
                    fail(t); throw t
                }
            }
        }

    /** Écrit un conteneur par morceaux ; paquet vide final si la taille est un multiple du paquet USB. */
    private fun write(bytes: ByteArray) {
        var off = 0
        while (off < bytes.size) {
            val n = io.bulkOut(bytes, off, minOf(chunkSize, bytes.size - off), readTimeoutMs)
            if (n <= 0) throw PtpIpException("Écriture USB refusée")
            off += n
        }
        if (bytes.size % io.maxPacketSize == 0) io.bulkOut(bytes, 0, 0, readTimeoutMs)
    }

    private fun readResponse(tx: Int): PtpResponse {
        val buf = ByteArray(chunkSize)
        val data = ByteArrayOutputStream()
        while (true) {
            val n = readSome(buf)
            if (n == 0) continue // paquet vide de fin de données
            val h = UsbContainer.header(buf, n)
            if (h.transactionId != tx) throw PtpIpException("ID de transaction inattendu : ${h.transactionId} (attendu $tx)")
            when (h.type) {
                UsbContainer.DATA -> {
                    // Longueur 0xFFFFFFFF : données de plus de 4 Go, lues jusqu'au paquet court
                    val total = if (h.length == 0xFFFFFFFFL) Long.MAX_VALUE else h.length - UsbContainer.HEADER
                    data.write(buf, UsbContainer.HEADER, n - UsbContainer.HEADER)
                    var last = n
                    while (data.size() < total && last % io.maxPacketSize == 0) {
                        last = readSome(buf)
                        if (last == 0) break
                        data.write(buf, 0, last)
                    }
                    if (total != Long.MAX_VALUE && data.size().toLong() != total) {
                        throw PtpIpException("Données incomplètes : ${data.size()}/$total octets")
                    }
                }
                UsbContainer.RESPONSE -> return PtpResponse(h.code, UsbContainer.params(buf, n), data.toByteArray())
                else -> throw PtpIpException("Conteneur USB inattendu (type ${h.type})")
            }
        }
    }

    /** Une lecture bulk ; les délais dépassés sont tolérés jusqu'à [readTimeoutMs] au total. */
    private fun readSome(buf: ByteArray): Int {
        val deadline = System.currentTimeMillis() + readTimeoutMs
        while (true) {
            val n = io.bulkIn(buf, minOf(readTimeoutMs, 1_000))
            if (n >= 0) return n
            if (!open) throw PtpIpException("Liaison USB fermée")
            if (System.currentTimeMillis() > deadline) throw PtpIpException("Pas de réponse du boîtier sur USB")
        }
    }

    private suspend fun eventLoop() {
        val buf = ByteArray(64)
        while (scope.isActive && open) {
            val n = io.interruptIn(buf, 500)
            if (n < UsbContainer.HEADER) continue
            val h = UsbContainer.header(buf, n)
            if (h.type == UsbContainer.EVENT) _events.emit(PtpEvent(h.code, h.transactionId, UsbContainer.params(buf, n)))
        }
    }

    private fun fail(t: Throwable) {
        open = false
        eventJob?.cancel()
        runCatching { io.close() }
        _state.value = ConnectionState.Failed(t)
    }

    override fun close() {
        open = false
        eventJob?.cancel()
        scope.cancel()
        runCatching { io.close() }
        _state.value = ConnectionState.Disconnected
    }
}
