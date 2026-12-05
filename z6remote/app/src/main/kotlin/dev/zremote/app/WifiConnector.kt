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
    private companion object { val IPV4 = Regex("\\d{1,3}(\\.\\d{1,3}){3}") }
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var network: Network? = null
    private var ssid: String? = null

    /** Réseau adopté (rejoint par le téléphone lui-même, p. ex. dans ses réglages) plutôt que demandé par l'appli. */
    @Volatile private var adopted = false

    /** Le téléphone a déjà rejoint le réseau du boîtier une fois (il y revient seul après une coupure). */
    @Volatile var everAdopted = false
        private set

    /** Étapes notables (journal de connexion). */
    var onStep: (String) -> Unit = {}

    /**
     * Réseau Wi-Fi du boîtier déjà rejoint par le téléphone : même sous-réseau que [host] et sans accès Internet validé
     * (écarte une box domestique en 192.168.1.x) ; si Android révèle le SSID, il doit être [ssid].
     */
    @Suppress("DEPRECATION")
    fun existing(ssid: String, host: String): Network? {
        val target = host.takeIf { IPV4.matches(it) }?.let { runCatching { java.net.InetAddress.getByName(it) }.getOrNull() } ?: return null
        return cm.allNetworks.firstOrNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return@firstOrNull false
            val seen = (caps.transportInfo as? android.net.wifi.WifiInfo)?.ssid?.removeSurrounding("\"")
            if (seen != null && seen != WifiManager.UNKNOWN_SSID && seen != "<unknown ssid>" && seen != ssid) return@firstOrNull false
            cm.getLinkProperties(n)?.linkAddresses?.any { la -> sameSubnet(la.address, target, la.prefixLength) } == true
        }
    }

    private fun sameSubnet(a: java.net.InetAddress, b: java.net.InetAddress, prefix: Int): Boolean {
        val x = a.address; val y = b.address
        if (x.size != 4 || y.size != 4) return false
        val bits = prefix.coerceIn(8, 32)
        val mask = if (bits == 32) -1 else ((-1) shl (32 - bits))
        fun v(z: ByteArray) = z.fold(0) { acc, by -> (acc shl 8) or (by.toInt() and 0xFF) }
        return v(x) and mask == v(y) and mask
    }

    private fun adopt(n: Network): Network { network = n; adopted = true; everAdopted = true; return n }

    /** Attend que le téléphone rejoigne lui-même le réseau du boîtier (réglages Wi-Fi, reconnexion automatique). */
    suspend fun awaitExisting(ssid: String, host: String, timeoutMs: Long): Network? = withTimeoutOrNull(timeoutMs) {
        while (true) { existing(ssid, host)?.let { return@withTimeoutOrNull adopt(it) }; kotlinx.coroutines.delay(1_000) }
        @Suppress("UNREACHABLE_CODE") null
    }

    /**
     * Réseau du boîtier, par ordre de préférence : déjà rejoint par le téléphone ; retour automatique après une coupure
     * (si le téléphone l'avait rejoint lui-même) ; demande à Android ([WifiNetworkSpecifier], [specifierTimeoutMs]) ;
     * à défaut, [askUser] (ouverture des réglages Wi-Fi) puis attente que l'utilisateur le rejoigne ([userTimeoutMs]).
     */
    suspend fun connect(
        ssid: String, passphrase: String?, host: String,
        askUser: () -> Unit = {}, specifierTimeoutMs: Long = 20_000, userTimeoutMs: Long = 90_000,
    ): Network {
        network?.takeIf { this.ssid == ssid && (!adopted || cm.getLinkProperties(it) != null) }?.let { return it }
        release()
        this.ssid = ssid
        existing(ssid, host)?.let { onStep("réseau du boîtier déjà rejoint par le téléphone"); return adopt(it) }
        if (everAdopted) {
            onStep("attente du retour automatique du téléphone sur « $ssid »")
            awaitExisting(ssid, host, 30_000)?.let { return it }
        }
        onStep("demande du réseau « $ssid » à Android")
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
        val viaApp = try {
            withTimeoutOrNull(specifierTimeoutMs) { result.await() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            release(); throw e
        } catch (t: Throwable) {
            onStep("Android n'a pas rejoint le réseau : ${t.message}"); null
        }
        if (viaApp != null) return viaApp
        release()
        this.ssid = ssid
        onStep("ouverture des réglages Wi-Fi : touchez « $ssid »")
        askUser()
        return awaitExisting(ssid, host, userTimeoutMs) ?: throw IllegalStateException(context.getString(R.string.err_wifi, ssid))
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
    suspend fun visible(ssid: String, waitMs: Long = 3_000): Boolean? = scan(waitMs)?.takeIf { it.isNotEmpty() }?.contains(ssid)

    /** Pourquoi le dernier balayage n'a rien donné (null : pas de problème identifié). */
    enum class ScanIssue { PERMISSION, LOCATION_OFF, WIFI_OFF, EMPTY }
    @Volatile var lastScanIssue: ScanIssue? = null
        private set

    @Suppress("DEPRECATION")
    private suspend fun scan(waitMs: Long): List<String>? {
        val r = scanRaw(waitMs)
        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
        val lm = context.getSystemService(android.location.LocationManager::class.java)
        val locationOn = lm?.isLocationEnabled != false
        lastScanIssue = when {
            r == null -> ScanIssue.PERMISSION
            r.isNotEmpty() -> null
            wm?.isWifiEnabled == false -> ScanIssue.WIFI_OFF
            !locationOn || ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED -> ScanIssue.LOCATION_OFF
            else -> ScanIssue.EMPTY
        }
        return r
    }

    @Suppress("DEPRECATION")
    private suspend fun scanRaw(waitMs: Long): List<String>? {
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

    /** Réseau Wi-Fi actuel du téléphone (mode routeur). */
    fun active(): Network? = cm.activeNetwork?.takeIf { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    /** Adresses du téléphone sur [n] (journal de connexion). */
    fun localAddresses(n: Network): String =
        cm.getLinkProperties(n)?.linkAddresses?.joinToString(", ") { it.address.hostAddress.orEmpty() }.orEmpty().ifEmpty { "?" }

    /** Le réseau obtenu est-il toujours là ? (le boîtier coupe son Wi-Fi après l'appairage) */
    val connected: Boolean get() = network?.let { cm.getLinkProperties(it) != null } == true

    /**
     * Services PTP/IP annoncés en mDNS sur [n] (adresse, port, état d'appairage) ; liste vide si rien n'a répondu.
     */
    suspend fun discoverPtp(n: Network, waitMs: Int = 1_500): List<dev.zremote.ptpip.Mdns.Service> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                java.net.DatagramSocket().use { sock ->
                    n.bindSocket(sock)
                    sock.soTimeout = 300
                    val q = dev.zremote.ptpip.Mdns.query()
                    val dest = java.net.InetAddress.getByName(dev.zremote.ptpip.Mdns.ADDRESS)
                    val found = linkedMapOf<String, dev.zremote.ptpip.Mdns.Service>()
                    val end = System.currentTimeMillis() + waitMs
                    var sent = 0
                    val buf = ByteArray(1500)
                    while (System.currentTimeMillis() < end) {
                        if (sent < 3) { sock.send(java.net.DatagramPacket(q, q.size, dest, dev.zremote.ptpip.Mdns.PORT)); sent++ }
                        try {
                            val pk = java.net.DatagramPacket(buf, buf.size); sock.receive(pk)
                            dev.zremote.ptpip.Mdns.parse(buf.copyOf(pk.length)).forEach { sv ->
                                found[sv.instance] = if (sv.ip == null) sv.copy(ip = pk.address.hostAddress) else sv
                            }
                        } catch (_: java.net.SocketTimeoutException) {}
                    }
                    found.values.toList()
                }
            }.getOrDefault(emptyList())
        }

    fun release() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        network = null
        adopted = false
        ssid = null
    }
}
