package dev.zremote.ptpip

import dev.zremote.ptp.Op
import dev.zremote.ptp.PtpFormatException
import dev.zremote.ptp.PtpNames
import dev.zremote.ptp.Resp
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import javax.net.SocketFactory

data class PtpIpConfig(
    val host: String,
    val port: Int = PTPIP_PORT,
    /** Identifiant de l'initiateur. À conserver d'une session à l'autre : l'appairage Nikon pourrait en dépendre. */
    val guid: ByteArray = randomGuid(),
    val friendlyName: String = "ZRemote",
    val connectTimeoutMs: Int = 5_000,
    val readTimeoutMs: Int = 30_000,
    /** Taille des paquets Data émis lors d'une phase de données sortante. */
    val dataChunkSize: Int = 64 * 1024,
) {
    companion object {
        fun randomGuid(): ByteArray = UUID.randomUUID().let { u ->
            java.nio.ByteBuffer.allocate(16).putLong(u.mostSignificantBits).putLong(u.leastSignificantBits).array()
        }
    }
}

enum class Channel { COMMAND, EVENT }
enum class Direction { OUT, IN }

/** Observateur des paquets bruts (journal de session, analyse de protocole). */
fun interface PacketTrace {
    fun onPacket(channel: Channel, direction: Direction, packet: PtpIpPacket, raw: ByteArray)
}

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data class Connected(val connectionNumber: Int, val responderName: String) : ConnectionState
    data class Failed(val cause: Throwable) : ConnectionState
}

data class PtpResponse(val code: Int, val params: List<Int>, val data: ByteArray) {
    val isOk get() = code == Resp.OK
}

data class PtpEvent(val code: Int, val transactionId: Int, val params: List<Int>)

open class PtpIpException(message: String, cause: Throwable? = null) : IOException(message, cause)
class PtpIpInitFailedException(val reason: Int) : PtpIpException("Connexion refusée par l'appareil (InitFail, raison=0x%08X)".format(reason))
class PtpResponseException(val code: Int, val operation: Int) :
    PtpIpException("${PtpNames.op(operation)} → ${PtpNames.resp(code)}")

/**
 * Client PTP/IP : un canal de commandes (transactions séquentielles) et un canal d'événements.
 * [socketFactory] permet sur Android de lier les sockets au réseau Wi-Fi de l'appareil
 * (Network.getSocketFactory()) plutôt qu'au réseau par défaut.
 */
class PtpIpClient(
    private val config: PtpIpConfig,
    private val socketFactory: SocketFactory = SocketFactory.getDefault(),
    private val trace: PacketTrace? = null,
) : Closeable {
    private var cmd: Socket? = null
    private var evt: Socket? = null
    private var eventJob: Job? = null
    /** Scope propre au client : la boucle d'événements ne bloque jamais le scope de l'appelant. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val txLock = Mutex()
    private val evtWriteLock = Any()
    private var nextTransactionId = 1

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<PtpEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<PtpEvent> = _events.asSharedFlow()

    /** Établit les deux canaux PTP/IP puis lance la lecture des événements. */
    suspend fun connect() = withContext(Dispatchers.IO) {
        _state.value = ConnectionState.Connecting
        try {
            val c = open()
            cmd = c
            send(Channel.COMMAND, c, PtpIpPacket.InitCommandRequest(config.guid, config.friendlyName))
            val ack = when (val p = receive(Channel.COMMAND, c)) {
                is PtpIpPacket.InitCommandAck -> p
                is PtpIpPacket.InitFail -> throw PtpIpInitFailedException(p.reason)
                else -> throw PtpIpException("InitCommandAck attendu, reçu $p")
            }
            val e = open()
            evt = e
            send(Channel.EVENT, e, PtpIpPacket.InitEventRequest(ack.connectionNumber))
            when (val p = receive(Channel.EVENT, e)) {
                PtpIpPacket.InitEventAck -> Unit
                is PtpIpPacket.InitFail -> throw PtpIpInitFailedException(p.reason)
                else -> throw PtpIpException("InitEventAck attendu, reçu $p")
            }
            e.soTimeout = 0 // le canal d'événements peut rester silencieux longtemps
            eventJob = scope.launch { eventLoop(e) }
            _state.value = ConnectionState.Connected(ack.connectionNumber, ack.name)
        } catch (t: Throwable) {
            closeSockets()
            _state.value = ConnectionState.Failed(t)
            throw t
        }
    }

    /**
     * Exécute une transaction PTP. [dataOut] non nul = phase de données sortante.
     * L'ID de transaction 0 est réservé à OpenSession (ISO 15740 §9.3.1).
     */
    suspend fun transaction(code: Int, params: List<Int> = emptyList(), dataOut: ByteArray? = null): PtpResponse =
        txLock.withLock {
            withContext(Dispatchers.IO) {
                val c = cmd ?: throw PtpIpException("Non connecté")
                val tx = if (code == Op.OPEN_SESSION) 0 else nextTransactionId++
                try {
                    val phase = if (dataOut != null) DataPhase.OUT else DataPhase.NONE_OR_IN
                    send(Channel.COMMAND, c, PtpIpPacket.OperationRequest(phase, code, tx, params))
                    if (dataOut != null) sendData(c, tx, dataOut)
                    readResponse(c, tx)
                } catch (t: IOException) {
                    fail(t); throw t
                } catch (t: PtpFormatException) {
                    fail(t); throw PtpIpException("Trame invalide", t)
                }
            }
        }

    /** Comme [transaction], mais lève [PtpResponseException] si la réponse n'est pas OK. */
    suspend fun call(code: Int, vararg params: Int, dataOut: ByteArray? = null): PtpResponse =
        transaction(code, params.toList(), dataOut).also { if (!it.isOk) throw PtpResponseException(it.code, code) }

    private fun sendData(c: Socket, tx: Int, data: ByteArray) {
        send(Channel.COMMAND, c, PtpIpPacket.StartData(tx, data.size.toLong()))
        var off = 0
        while (data.size - off > config.dataChunkSize) {
            send(Channel.COMMAND, c, PtpIpPacket.Data(tx, data.copyOfRange(off, off + config.dataChunkSize)))
            off += config.dataChunkSize
        }
        send(Channel.COMMAND, c, PtpIpPacket.EndData(tx, data.copyOfRange(off, data.size)))
    }

    private fun readResponse(c: Socket, tx: Int): PtpResponse {
        val data = ByteArrayOutputStream()
        var expected = -1L
        while (true) {
            when (val p = receive(Channel.COMMAND, c)) {
                is PtpIpPacket.StartData -> { checkTx(tx, p.transactionId); expected = p.totalLength }
                is PtpIpPacket.Data -> { checkTx(tx, p.transactionId); data.write(p.payload) }
                is PtpIpPacket.EndData -> { checkTx(tx, p.transactionId); data.write(p.payload) }
                is PtpIpPacket.OperationResponse -> {
                    checkTx(tx, p.transactionId)
                    // Longueur 0xFFFFFFFFFFFFFFFF = inconnue (autorisé par la norme).
                    if (expected >= 0 && data.size().toLong() != expected) {
                        throw PtpIpException("Données incomplètes : ${data.size()}/$expected octets")
                    }
                    return PtpResponse(p.code, p.params, data.toByteArray())
                }
                PtpIpPacket.ProbeRequest -> send(Channel.COMMAND, c, PtpIpPacket.ProbeResponse)
                else -> throw PtpIpException("Paquet inattendu sur le canal de commandes : $p")
            }
        }
    }

    private fun checkTx(expected: Int, actual: Int) {
        if (expected != actual) throw PtpIpException("ID de transaction inattendu : $actual (attendu $expected)")
    }

    private suspend fun eventLoop(e: Socket) {
        try {
            while (true) {
                when (val p = receive(Channel.EVENT, e)) {
                    is PtpIpPacket.Event -> _events.emit(PtpEvent(p.code, p.transactionId, p.params))
                    PtpIpPacket.ProbeRequest -> synchronized(evtWriteLock) { send(Channel.EVENT, e, PtpIpPacket.ProbeResponse) }
                    else -> Unit // paquets non pertinents ignorés
                }
            }
        } catch (t: Throwable) {
            if (_state.value is ConnectionState.Connected) fail(t)
        }
    }

    private fun open(): Socket = socketFactory.createSocket().apply {
        tcpNoDelay = true
        keepAlive = true
        soTimeout = config.readTimeoutMs
        connect(InetSocketAddress(config.host, config.port), config.connectTimeoutMs)
    }

    private fun send(ch: Channel, s: Socket, p: PtpIpPacket) {
        val raw = PtpIpCodec.write(s.getOutputStream(), p)
        trace?.onPacket(ch, Direction.OUT, p, raw)
    }

    private fun receive(ch: Channel, s: Socket): PtpIpPacket {
        val (p, raw) = PtpIpCodec.read(s.getInputStream())
        trace?.onPacket(ch, Direction.IN, p, raw)
        return p
    }

    private fun fail(t: Throwable) {
        closeSockets()
        _state.value = ConnectionState.Failed(t)
    }

    private fun closeSockets() {
        eventJob?.cancel()
        runCatching { cmd?.close() }
        runCatching { evt?.close() }
        cmd = null; evt = null; eventJob = null
    }

    override fun close() {
        closeSockets()
        scope.cancel()
        _state.value = ConnectionState.Disconnected
    }
}
