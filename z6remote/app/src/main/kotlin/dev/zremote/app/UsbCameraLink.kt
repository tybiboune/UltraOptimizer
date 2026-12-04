package dev.zremote.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import dev.zremote.ptpip.PtpIpException
import dev.zremote.ptpip.UsbIo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Identifiant USB de Nikon. */
const val NIKON_VENDOR_ID = 0x04B0

/**
 * Boîtiers Nikon branchés sur le port USB du téléphone (mode USB du boîtier : MTP/PTP).
 * Suit les branchements et débranchements, demande l'autorisation d'accès et ouvre l'interface
 * « Still Image » (classe 6) : bulk sortant, bulk entrant, interruption pour les événements.
 */
class UsbCameraLink(private val context: Context) {
    private val manager = context.getSystemService(UsbManager::class.java)
    private val _attached = MutableStateFlow<UsbDevice?>(null)
    /** Boîtier actuellement branché (le premier trouvé), ou null. */
    val attached: StateFlow<UsbDevice?> = _attached.asStateFlow()
    private var pendingPermission: CompletableDeferred<Boolean>? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> device?.let(::onAttached)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> if (device?.deviceName == _attached.value?.deviceName) _attached.value = null
                ACTION_PERMISSION -> pendingPermission?.complete(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            }
        }
    }

    init {
        manager?.let {
            ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                addAction(ACTION_PERMISSION)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            it.deviceList.values.firstOrNull(::isCamera)?.let { d -> _attached.value = d }
        }
    }

    /** Branchement signalé par le système (diffusion, ou lancement de l'application par le filtre USB). */
    fun onAttached(device: UsbDevice) {
        if (isCamera(device)) _attached.value = device
    }

    fun hasPermission(device: UsbDevice) = manager?.hasPermission(device) == true

    /** Demande d'accès au boîtier (fenêtre du système) ; inutile si l'application a été ouverte par le branchement. */
    suspend fun requestPermission(device: UsbDevice): Boolean {
        val m = manager ?: return false
        if (m.hasPermission(device)) return true
        val result = CompletableDeferred<Boolean>().also { pendingPermission = it }
        val intent = Intent(ACTION_PERMISSION).setPackage(context.packageName)
        m.requestPermission(device, PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        return result.await()
    }

    /** Ouvre l'interface PTP du boîtier. Échoue clairement si le boîtier n'est pas en mode MTP/PTP. */
    fun open(device: UsbDevice): UsbIo {
        val m = manager ?: throw PtpIpException("USB indisponible")
        val (iface, eps) = ptpInterface(device) ?: throw PtpIpException(context.getString(R.string.usb_err_mode))
        val conn = m.openDevice(device) ?: throw PtpIpException(context.getString(R.string.usb_err_open))
        if (!conn.claimInterface(iface, true)) { conn.close(); throw PtpIpException(context.getString(R.string.usb_err_open)) }
        return AndroidUsbIo(conn, iface, eps.first, eps.second, eps.third, device.productName ?: "Nikon")
    }

    companion object {
        const val ACTION_PERMISSION = "dev.zremote.app.USB_PERMISSION"

        fun isCamera(d: UsbDevice) = d.vendorId == NIKON_VENDOR_ID && ptpInterface(d) != null

        /** Interface classe 6 de préférence, sinon toute interface à deux bulk et une interruption. */
        private fun ptpInterface(d: UsbDevice): Pair<UsbInterface, Triple<UsbEndpoint, UsbEndpoint, UsbEndpoint?>>? {
            val ifaces = (0 until d.interfaceCount).map(d::getInterface)
            return ifaces.sortedByDescending { it.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE }.firstNotNullOfOrNull { i ->
                val eps = (0 until i.endpointCount).map(i::getEndpoint)
                val bulkOut = eps.firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }
                val bulkIn = eps.firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN }
                val irq = eps.firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_INT && it.direction == UsbConstants.USB_DIR_IN }
                if (bulkOut != null && bulkIn != null) i to Triple(bulkOut, bulkIn, irq) else null
            }
        }
    }
}

/** Points de terminaison réels (UsbDeviceConnection) ; -1 = délai dépassé ou erreur. */
private class AndroidUsbIo(
    private val conn: UsbDeviceConnection,
    private val iface: UsbInterface,
    private val out: UsbEndpoint,
    private val inp: UsbEndpoint,
    private val irq: UsbEndpoint?,
    override val name: String,
) : UsbIo {
    override val maxPacketSize: Int = inp.maxPacketSize.coerceAtLeast(64)
    override fun bulkOut(data: ByteArray, offset: Int, length: Int, timeoutMs: Int) = conn.bulkTransfer(out, data, offset, length, timeoutMs)
    override fun bulkIn(buffer: ByteArray, timeoutMs: Int) = conn.bulkTransfer(inp, buffer, buffer.size, timeoutMs)
    override fun interruptIn(buffer: ByteArray, timeoutMs: Int): Int {
        val ep = irq ?: run { Thread.sleep(timeoutMs.toLong()); return -1 }
        return conn.bulkTransfer(ep, buffer, buffer.size, timeoutMs)
    }
    override fun close() {
        runCatching { conn.releaseInterface(iface) }
        conn.close()
    }
}
