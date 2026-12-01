package dev.zremote.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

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

    fun release() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        network = null
        ssid = null
    }
}
