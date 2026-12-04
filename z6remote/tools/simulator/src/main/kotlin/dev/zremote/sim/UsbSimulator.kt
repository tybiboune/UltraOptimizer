package dev.zremote.sim

import dev.zremote.ptpip.UsbContainer
import dev.zremote.ptpip.UsbIo
import java.io.ByteArrayOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * [FakeCamera] vu comme une interface USB « Still Image » : reçoit les conteneurs de l'hôte sur le
 * bulk sortant, rend données puis réponse sur le bulk entrant (avec le paquet vide de fin quand la
 * taille est un multiple du paquet), et les événements sur le point d'interruption.
 */
class UsbSimulator(
    private val camera: FakeCamera,
    override val maxPacketSize: Int = 512,
) : UsbIo {
    override val name: String get() = camera.model
    @Volatile var closed = false
        private set

    private val inbound = ByteArrayOutputStream()
    private var pending: Pair<Int, List<Int>>? = null
    private var pendingTx = 0
    /** Segments à rendre sur le bulk entrant ; un segment vide = paquet de longueur nulle. */
    private val out = ArrayDeque<ByteArray>()
    private var outPos = 0
    private val events = LinkedBlockingQueue<ByteArray>()
    private val lock = Object()

    override fun bulkOut(data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int = synchronized(lock) {
        if (closed) return -1
        inbound.write(data, offset, length)
        while (true) {
            val bytes = inbound.toByteArray()
            if (bytes.size < UsbContainer.HEADER) break
            val h = UsbContainer.header(bytes, bytes.size)
            if (bytes.size < h.length) break
            val container = bytes.copyOfRange(0, h.length.toInt())
            inbound.reset(); inbound.write(bytes, h.length.toInt(), bytes.size - h.length.toInt())
            when (h.type) {
                UsbContainer.COMMAND -> { runPending(null); pending = h.code to UsbContainer.params(container, container.size); pendingTx = h.transactionId }
                UsbContainer.DATA -> runPending(container.copyOfRange(UsbContainer.HEADER, container.size))
            }
        }
        length
    }

    private fun runPending(data: ByteArray?) {
        val (code, params) = pending ?: return
        pending = null
        val r = camera.handle(code, params, data)
        r.data?.let { d ->
            val c = UsbContainer.encode(UsbContainer.DATA, code, pendingTx, payload = d)
            out += c
            if (c.size % maxPacketSize == 0) out += ByteArray(0)
        }
        out += UsbContainer.encode(UsbContainer.RESPONSE, r.code, pendingTx, r.params)
        r.events.forEach { (ev, p) -> events += UsbContainer.encode(UsbContainer.EVENT, ev, 0, p) }
    }

    override fun bulkIn(buffer: ByteArray, timeoutMs: Int): Int {
        synchronized(lock) {
            if (closed) return -1
            runPending(null)
            val seg = out.firstOrNull()
            if (seg != null) {
                val n = minOf(buffer.size, seg.size - outPos)
                System.arraycopy(seg, outPos, buffer, 0, n)
                outPos += n
                if (outPos >= seg.size) { out.removeFirst(); outPos = 0 }
                return n
            }
        }
        Thread.sleep(minOf(timeoutMs, 20).toLong())
        return -1
    }

    override fun interruptIn(buffer: ByteArray, timeoutMs: Int): Int {
        if (closed) return -1
        val e = events.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS) ?: return -1
        System.arraycopy(e, 0, buffer, 0, minOf(e.size, buffer.size))
        return minOf(e.size, buffer.size)
    }

    /** Changement fait sur le boîtier (molette) : l'événement part sur le point d'interruption. */
    fun changeFromCamera(code: Int, value: dev.zremote.ptp.PtpValue) {
        camera.changeFromCamera(code, value).forEach { (ev, p) -> events += UsbContainer.encode(UsbContainer.EVENT, ev, 0, p) }
    }

    override fun close() { closed = true }
}
