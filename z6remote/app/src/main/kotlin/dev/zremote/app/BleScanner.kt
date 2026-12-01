package dev.zremote.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.util.SparseArray
import androidx.core.util.size
import dev.zremote.camera.BleAdvert
import dev.zremote.camera.NikonBle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/**
 * Découverte Bluetooth basse consommation des boîtiers Nikon et exploration GATT : outil de
 * recherche (hypothèses H21-H22), le protocole SnapBridge n'étant pas documenté.
 * Les permissions (BLUETOOTH_SCAN / CONNECT) sont demandées par l'interface avant l'appel.
 */
@SuppressLint("MissingPermission")
class BleScanner(private val context: Context) {
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    val available get() = adapter?.isEnabled == true

    /** Balayage de [durationMs] ; renvoie les annonces Nikon (identifiant constructeur ou nom). */
    suspend fun scan(durationMs: Long = 8_000): List<BleAdvert> {
        val scanner = adapter?.bluetoothLeScanner ?: error(context.getString(R.string.ble_off))
        val found = linkedMapOf<String, BleAdvert>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, r: ScanResult) {
                val md = r.scanRecord?.manufacturerSpecificData ?: SparseArray()
                val data = (0 until md.size).associate { md.keyAt(it) to md.valueAt(it) }
                val ad = BleAdvert(r.device.address, r.scanRecord?.deviceName ?: r.device.name, r.rssi, data)
                if (NikonBle.isNikon(ad)) synchronized(found) { found[ad.address] = ad }
            }
        }
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        try { delay(durationMs) } finally { scanner.stopScan(cb) }
        return synchronized(found) { found.values.sortedByDescending { it.rssi } }
    }

    /** Connexion GATT en Bluetooth LE : API de réglages sur Android 17+, ancienne signature avant. */
    private fun connect(device: android.bluetooth.BluetoothDevice, cb: BluetoothGattCallback): BluetoothGatt? =
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            val settings = android.bluetooth.BluetoothGattConnectionSettings.Builder()
                .setAutoConnectEnabled(false).setTransport(android.bluetooth.BluetoothDevice.TRANSPORT_LE).build()
            device.connectGatt(settings, context.mainExecutor, cb)
        } else {
            @Suppress("DEPRECATION")
            device.connectGatt(context, false, cb, android.bluetooth.BluetoothDevice.TRANSPORT_LE)
        }

    /** Liste des services et caractéristiques GATT d'un appareil (texte à partager). */
    suspend fun explore(address: String): String {
        val device = adapter?.getRemoteDevice(address) ?: error(context.getString(R.string.ble_off))
        val done = CompletableDeferred<String>()
        var gatt: BluetoothGatt? = null
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
                else if (!done.isCompleted) done.completeExceptionally(IllegalStateException("GATT $status"))
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                done.complete(buildString {
                    appendLine("GATT ${g.device.address} (${g.device.name})")
                    g.services.forEach { s ->
                        appendLine("Service ${s.uuid}")
                        s.characteristics.forEach { c -> appendLine("  Characteristic ${c.uuid} properties=0x%02X".format(c.properties)) }
                    }
                })
            }
        }
        return try {
            gatt = connect(device, cb)
            withTimeout(15_000) { done.await() }
        } finally {
            gatt?.disconnect(); gatt?.close()
        }
    }
}
