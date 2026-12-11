package dev.zremote.app

import android.app.Application
import android.graphics.BitmapFactory
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.zremote.app.ui.SonyActions
import dev.zremote.app.ui.SonyStep
import dev.zremote.app.ui.SonyUi
import dev.zremote.sony.SonyCamera
import dev.zremote.sony.SonyDiscovery
import dev.zremote.sony.SonyExposure
import dev.zremote.sony.SonyException
import dev.zremote.sony.SonyHttp
import dev.zremote.sony.SonyPtpBridge
import dev.zremote.sony.SonyQr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Connexion d'un appareil Sony (RX10 IV…) par la Camera Remote API : le téléphone rejoint le Wi-Fi de l'appareil
 * (« Ctrl avec smartphone »), trouve son service, puis le confie à la session de prise de vue : l'appareil, présenté
 * comme un boîtier PTP (SonyPtpBridge), est piloté par la même interface que les Nikon.
 */
class SonyViewModel(app: Application) : AndroidViewModel(app), SonyActions {
    /** Dernière connexion réussie : réseau (préférences) et mot de passe (chiffré, comme les clés des Nikon). */
    private val prefs = app.getSharedPreferences("zremote", 0)
    private val keys = WifiKeys(app)
    private fun saved() = prefs.getString(SAVED, null)?.takeIf { it.isNotBlank() }
    private val _ui = MutableStateFlow(SonyUi(saved = saved()))
    val ui: StateFlow<SonyUi> = _ui
    /** Écran ouvert depuis la page de connexion. */
    val open = MutableStateFlow(false)
    private val session get() = (getApplication<Application>() as ZRemoteApp).session

    fun show(on: Boolean) { open.value = on }
    override fun back() { open.value = false }

    private fun log(t: String) = _ui.update { it.copy(log = (it.log + t).takeLast(20)) }
    private fun fail(t: Throwable) = _ui.update { it.copy(error = (t as? SonyException)?.message ?: t.message ?: t.javaClass.simpleName) }

    override fun qr(text: String) {
        val wifi = SonyQr.parse(text) ?: return _ui.update { it.copy(error = getApplication<Application>().getString(R.string.sony_qr_invalid)) }
        connect(wifi.ssid, wifi.password)
    }

    /** [reason] null : accès à la caméra refusé. */
    override fun qrUnavailable(reason: String?) = _ui.update {
        val app = getApplication<Application>()
        it.copy(error = if (reason == null) app.getString(R.string.sony_qr_denied) else app.getString(R.string.sony_qr_unavailable, reason))
    }

    override fun reconnect() { saved()?.let { connect(it, keys.get(it).orEmpty()) } }

    override fun forget() {
        saved()?.let(keys::remove)
        prefs.edit().remove(SAVED).apply()
        _ui.update { it.copy(saved = null) }
    }

    override fun connect(ssid: String, passphrase: String) {
        if (_ui.value.step == SonyStep.CONNECTING) return
        _ui.update { it.copy(step = SonyStep.CONNECTING, ssid = ssid, error = null, log = emptyList()) }
        viewModelScope.launch {
            var w: WifiConnector? = null
            try {
                w = WifiConnector(getApplication()).also { it.onStep = ::log }
                val net = w.connect(ssid, passphrase.ifEmpty { null }, "192.168.122.1")
                val viaNet: (URL) -> java.net.URLConnection = { net.openConnection(it) }
                log("Wi-Fi obtenu, recherche de l'appareil")
                val dev = SonyDiscovery.fetchDescription(SonyDiscovery.DEFAULT_DD, open = viaNet)
                val base = dev?.camera ?: SonyDiscovery.DEFAULT_BASE
                val model = dev?.name?.takeIf { it.isNotEmpty() } ?: ssid.substringAfter(':', "Sony")
                log("API : $base ($model)")
                // Essai avant de confier l'appareil : une erreur reste affichée ici
                val probe = SonyCamera(SonyHttp(base, open = viaNet)).also { it.connect() }
                // Appareil joint : retenu pour la reconnexion d'un appui
                prefs.edit().putString(SAVED, ssid).apply()
                if (passphrase.isNotEmpty()) keys.put(ssid, passphrase)
                val wifi = w
                session.connectSony(_ui.value.log + probe.report().lines().filter { it.isNotBlank() }, release = { wifi.release() }) {
                    val cam = SonyCamera(SonyHttp(base, open = viaNet))
                    SonyPtpBridge(cam, fetch = { download(it, viaNet) }, frames = { cam.liveview(it, viaNet) }, model = model,
                        meter = ::meter, initialMode = prefs.getLong(MODE, SonyExposure.M),
                        onMode = { prefs.edit().putLong(MODE, it).apply() }, note = session::log).also { it.connect() }
                }
                w = null
                _ui.value = SonyUi(saved = ssid)
                open.value = false
            } catch (e: CancellationException) {
                w?.release(); throw e
            } catch (t: Throwable) {
                w?.release()
                _ui.update { it.copy(step = SonyStep.IDLE) }
                fail(t)
            }
        }
    }

    private suspend fun download(url: String, open: (URL) -> java.net.URLConnection): ByteArray = withContext(Dispatchers.IO) {
        val c = open(URL(url)) as HttpURLConnection
        try { c.connectTimeout = 5_000; c.readTimeout = 15_000; c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
    }

    /** Mesure d'une image de visée (640×424) : réduite au quart, grille 8×8 de luminances linéaires. */
    private fun meter(jpeg: ByteArray): FloatArray? {
        val b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = 4 }) ?: return null
        try {
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            return SonyExposure.grid(px, b.width, b.height)
        } finally { b.recycle() }
    }

    private companion object { const val SAVED = "sony_ssid"; const val MODE = "sony_mode" }
}
