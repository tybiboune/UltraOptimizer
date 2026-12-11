package dev.zremote.sim

import dev.zremote.ptpip.PtpIpCodec
import dev.zremote.ptpip.PtpIpPacket
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlin.concurrent.thread

/**
 * Perturbations aléatoires (reproductibles par [seed]) appliquées à chaque opération :
 * coupure, trame corrompue, réponse « occupé », latence. Sert à mesurer la robustesse.
 */
data class Chaos(val seed: Long, val drop: Double = 0.01, val garbage: Double = 0.005, val busy: Double = 0.03, val maxDelayMs: Long = 15)

/**
 * Répondeur PTP/IP minimal (un seul initiateur à la fois) adossé à [FakeCamera].
 * [allowedGuids] non vide : simule un appairage en refusant les GUID inconnus (InitFail).
 */
class PtpIpSimulator(
    val camera: FakeCamera = FakeCamera(),
    port: Int = 0,
    // IPv4 explicite : sur Android, getLoopbackAddress() renvoie ::1 et un client vers 127.0.0.1 serait refusé
    bind: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
    private val allowedGuids: Set<String> = emptySet(),
    private val dataChunkSize: Int = 32 * 1024,
    private val log: (String) -> Unit = {},
    @Volatile var chaos: Chaos? = null,
) : Closeable {
    private var chaosRnd: kotlin.random.Random? = null
    private var chaosSeed: Long? = null

    /** Tirage reproductible ; réinitialisé quand la graine change. */
    @Synchronized
    private fun roll(): Double {
        val c = chaos ?: return 1.0
        if (chaosSeed != c.seed) { chaosRnd = kotlin.random.Random(c.seed); chaosSeed = c.seed }
        return chaosRnd!!.nextDouble()
    }
    private val server = ServerSocket().apply { reuseAddress = true; bind(java.net.InetSocketAddress(bind, port), 4) }
    val port: Int get() = server.localPort
    @Volatile private var eventOut: OutputStream? = null
    private val eventLock = Any()
    private val sockets = mutableListOf<Socket>()

    /** Boîtier en veille : Wi-Fi coupé, toute connexion refusée jusqu'à [wake]. */
    @Volatile var asleep = false
        private set

    fun sleep() { asleep = true; dropConnections() }
    fun wake() { asleep = false }

    /** Nombre de prochains événements à perdre (liaison radio dégradée). */
    @Volatile var loseNextEvents = 0

    init {
        thread(name = "ptpip-sim-accept", isDaemon = true) { acceptLoop() }
    }

    private fun acceptLoop() {
        try {
            while (!server.isClosed) {
                val s = server.accept()
                if (asleep) { runCatching { s.close() }; continue }
                s.tcpNoDelay = true; synchronized(sockets) { sockets += s }
                thread(name = "ptpip-sim-conn", isDaemon = true) { runCatching { handleConnection(s) }.onFailure { log("connexion terminée : $it") } }
            }
        } catch (_: SocketException) { /* fermeture */ }
    }

    private fun handleConnection(s: Socket) {
        val input = s.getInputStream()
        val out = s.getOutputStream()
        when (val first = PtpIpCodec.read(input).first) {
            is PtpIpPacket.InitCommandRequest -> {
                val guidHex = first.guid.joinToString("") { "%02x".format(it) }
                if (allowedGuids.isNotEmpty() && guidHex !in allowedGuids) {
                    log("GUID non appairé : $guidHex"); PtpIpCodec.write(out, PtpIpPacket.InitFail(1)); s.close(); return
                }
                log("initiateur « ${first.name} » ($guidHex)")
                PtpIpCodec.write(out, PtpIpPacket.InitCommandAck(1, ByteArray(16) { it.toByte() }, camera.model))
                commandLoop(s)
            }
            is PtpIpPacket.InitEventRequest -> {
                // Canal déclaré avant l'accusé : un événement émis dès la connexion établie ne se perd pas.
                synchronized(eventLock) { eventOut = out; PtpIpCodec.write(out, PtpIpPacket.InitEventAck) }
                // Le canal reste ouvert ; on répond seulement aux sondes.
                while (true) {
                    if (PtpIpCodec.read(input).first == PtpIpPacket.ProbeRequest) synchronized(eventLock) { PtpIpCodec.write(out, PtpIpPacket.ProbeResponse) }
                }
            }
            else -> s.close()
        }
    }

    private fun commandLoop(s: Socket) {
        val input = s.getInputStream()
        val out = s.getOutputStream()
        while (true) {
            val req = PtpIpCodec.read(input).first as? PtpIpPacket.OperationRequest ?: continue
            var dataIn: ByteArray? = null
            if (req.dataPhase == 2) {
                val buf = ByteArrayOutputStream()
                loop@ while (true) when (val p = PtpIpCodec.read(input).first) {
                    is PtpIpPacket.StartData -> Unit
                    is PtpIpPacket.Data -> buf.write(p.payload)
                    is PtpIpPacket.EndData -> { buf.write(p.payload); break@loop }
                    else -> error("phase de données inattendue : $p")
                }
                dataIn = buf.toByteArray()
            }
            chaos?.let { c ->
                if (c.maxDelayMs > 0) Thread.sleep((roll() * c.maxDelayMs).toLong())
                val x = roll()
                when {
                    x < c.drop -> { log("chaos : coupure"); dropConnections(); return }
                    x < c.drop + c.garbage -> {
                        log("chaos : trame corrompue")
                        out.write(ByteArray(24) { (roll() * 256).toInt().toByte() }.also { it[4] = 99 }); out.flush()
                        dropConnections(); return
                    }
                    x < c.drop + c.garbage + c.busy && req.code != dev.zremote.ptp.Op.OPEN_SESSION && req.code != dev.zremote.ptp.Op.GET_DEVICE_INFO -> {
                        PtpIpCodec.write(out, PtpIpPacket.OperationResponse(dev.zremote.ptp.Resp.DEVICE_BUSY, req.transactionId)); continue
                    }
                }
            }
            val r = camera.handle(req.code, req.params, dataIn)
            log("op 0x%04X %s → 0x%04X".format(req.code, req.params, r.code))
            r.data?.let { sendData(out, req.transactionId, it) }
            PtpIpCodec.write(out, PtpIpPacket.OperationResponse(r.code, req.transactionId, r.params))
            r.events.forEach { (code, params) -> emitEvent(code, params) }
        }
    }

    private fun sendData(out: OutputStream, tx: Int, data: ByteArray) {
        PtpIpCodec.write(out, PtpIpPacket.StartData(tx, data.size.toLong()))
        var off = 0
        while (data.size - off > dataChunkSize) {
            PtpIpCodec.write(out, PtpIpPacket.Data(tx, data.copyOfRange(off, off + dataChunkSize))); off += dataChunkSize
        }
        PtpIpCodec.write(out, PtpIpPacket.EndData(tx, data.copyOfRange(off, data.size)))
    }

    fun emitEvent(code: Int, params: List<Int> = emptyList()) {
        if (loseNextEvents > 0) { loseNextEvents--; return }
        val o = eventOut ?: return
        synchronized(eventLock) { PtpIpCodec.write(o, PtpIpPacket.Event(code, 0, params)) }
    }

    /** Vue prise avec le déclencheur du boîtier, annoncée comme sur le vrai. */
    fun shutterOnBody() {
        camera.shutterOnBody().forEach { (c, p) -> emitEvent(c, p) }
    }

    /** Changement fait sur le boîtier (molette), avec événement éventuel. */
    fun changeFromCamera(code: Int, value: dev.zremote.ptp.PtpValue) {
        camera.changeFromCamera(code, value).forEach { (c, p) -> emitEvent(c, p) }
    }

    /** Coupe brutalement les connexions en cours (perte Wi-Fi) ; le serveur reste à l'écoute. */
    fun dropConnections() {
        eventOut = null
        synchronized(sockets) { sockets.forEach { runCatching { it.close() } }; sockets.clear() }
    }

    override fun close() {
        server.close()
        synchronized(sockets) { sockets.forEach { runCatching { it.close() } } }
    }
}
