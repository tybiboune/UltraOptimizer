package dev.zremote.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Rejoint le point d'accès Wi-Fi de l'appareil photo sans en faire le réseau par défaut :
 * le téléphone garde ses données mobiles, et les sockets PTP/IP sont liées à ce réseau
 * via [Network.getSocketFactory]. Le réseau obtenu est réutilisé tant qu'il n'est pas perdu
 * (une reconnexion PTP/IP ne redemande pas l'accord de l'utilisateur).
 */
class WifiConnector(private val context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var network: Network? = null
    private var ssid: String? = null

    suspend fun connect(ssid: String, passphrase: String?, timeoutMs: Long = 30_000): Network {
        network?.takeIf { this.ssid == ssid }?.let { return it }
        release()
        this.ssid = ssid
        val spec = WifiNetworkSpecifier.Builder().setSsid(ssid).apply {
            if (!passphrase.isNullOrEmpty()) setWpa2Passphrase(passphrase)
        }.build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()
        val result = CompletableDeferred<Network>()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { network = n; result.complete(n) }
            override fun onLost(n: Network) { if (network == n) network = null }
            override fun onUnavailable() { result.completeExceptionally(IllegalStateException(context.getString(R.string.err_wifi, ssid))) }
        }
        callback = cb
        cm.requestNetwork(request, cb)
        return try {
            withTimeout(timeoutMs) { result.await() }
        } catch (t: Throwable) {
            release(); throw t
        }
    }

    /**
     * Réseaux visibles : lance un balayage (limité par Android à quelques-uns par minute) et attend
     * ses résultats au plus [waitMs] ; à défaut, rend les derniers résultats connus. Vide sans permission.
     */
    suspend fun nearbyNetworks(waitMs: Long = 6_000): List<String> = scan(waitMs).orEmpty()

    /**
     * Le réseau [ssid] est-il à portée ? Sert pendant la veille du boîtier : on ne redemande le réseau
     * à Android que lorsqu'il réapparaît (pas de fenêtre système de recherche à répétition).
     * Nul si on ne peut pas le savoir (permission absente).
     */
    suspend fun visible(ssid: String, waitMs: Long = 3_000): Boolean? = scan(waitMs)?.contains(ssid)

    @Suppress("DEPRECATION")
    private suspend fun scan(waitMs: Long): List<String>? {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        val done = CompletableDeferred<Unit>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { done.complete(Unit) }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            if (runCatching { wm.startScan() }.getOrDefault(false)) withTimeoutOrNull(waitMs) { done.await() }
            return try { wm.scanResults.map(::ssidOf) } catch (_: SecurityException) { null }
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    @Suppress("DEPRECATION")
    private fun ssidOf(r: ScanResult): String =
        if (Build.VERSION.SDK_INT >= 33) r.wifiSsid?.toString()?.removeSurrounding("\"").orEmpty() else r.SSID.orEmpty()

    fun release() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        network = null
        ssid = null
    }
}
