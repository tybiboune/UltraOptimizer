package dev.zremote.app

import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.zremote.app.ui.SonyActions
import dev.zremote.app.ui.SonyStep
import dev.zremote.app.ui.SonyUi
import dev.zremote.sony.SonyCamera
import dev.zremote.sony.SonyDiscovery
import dev.zremote.sony.SonyException
import dev.zremote.sony.SonyHttp
import dev.zremote.sony.SonyQr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

/**
 * Appareil Sony (RX10 IV) piloté par la Camera Remote API : le téléphone rejoint le Wi-Fi de l'appareil (« Ctrl avec
 * smartphone »), les requêtes HTTP passent par ce réseau, la visée arrive en JPEG. Indépendant du pilotage Nikon.
 */
class SonyViewModel(app: Application) : AndroidViewModel(app), SonyActions {
    private val _ui = MutableStateFlow(SonyUi())
    val ui: StateFlow<SonyUi> = _ui
    /** Écran ouvert depuis la page de connexion. */
    val open = MutableStateFlow(false)

    private var wifi: WifiConnector? = null
    private var camera: SonyCamera? = null
    private var jobs: List<Job> = emptyList()

    fun show(on: Boolean) { open.value = on }
    override fun back() { open.value = false }

    private fun log(t: String) = _ui.update { it.copy(log = (it.log + t).takeLast(20)) }
    private fun fail(t: Throwable) = _ui.update { it.copy(error = (t as? SonyException)?.message ?: t.message ?: t.javaClass.simpleName, busy = false) }

    override fun qr(text: String) {
        val wifi = SonyQr.parse(text) ?: return _ui.update { it.copy(error = getApplication<Application>().getString(R.string.sony_qr_invalid)) }
        connect(wifi.ssid, wifi.password)
    }

    /** [reason] null : accès à la caméra refusé. */
    override fun qrUnavailable(reason: String?) = _ui.update {
        val app = getApplication<Application>()
        it.copy(error = if (reason == null) app.getString(R.string.sony_qr_denied) else app.getString(R.string.sony_qr_unavailable, reason))
    }

    override fun connect(ssid: String, passphrase: String) {
        if (_ui.value.step == SonyStep.CONNECTING) return
        _ui.update { it.copy(step = SonyStep.CONNECTING, ssid = ssid, error = null, log = emptyList()) }
        viewModelScope.launch {
            try {
                val w = WifiConnector(getApplication()).also { wifi = it; it.onStep = ::log }
                val net = w.connect(ssid, passphrase.ifEmpty { null }, "192.168.122.1")
                val open: (URL) -> java.net.URLConnection = { net.openConnection(it) }
                log("Wi-Fi obtenu, recherche de l'appareil")
                val dev = SonyDiscovery.fetchDescription(SonyDiscovery.DEFAULT_DD, open = open)
                val base = dev?.camera ?: SonyDiscovery.DEFAULT_BASE
                log("API : $base" + (dev?.name?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""))
                val cam = SonyCamera(SonyHttp(base, open = open)).also { camera = it }
                cam.connect()
                _ui.update { it.copy(step = SonyStep.READY, state = cam.state.value) }
                startLoops(cam, open)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                stop()
                _ui.update { it.copy(step = SonyStep.IDLE) }
                fail(t)
            }
        }
    }

    private fun startLoops(cam: SonyCamera, open: (URL) -> java.net.URLConnection) {
        jobs = listOf(
            viewModelScope.launch(Dispatchers.IO) {                    // état : getEvent en attente longue
                while (isActive) {
                    try { _ui.update { it.copy(state = cam.refresh(longPoll = true)) } }
                    catch (e: CancellationException) { throw e }
                    catch (e: SonyException) { if (e.code == -1) { fail(e); delay(1500) } else delay(500) }
                }
            },
            viewModelScope.launch(Dispatchers.IO) {                    // visée : relancée tant que l'écran est ouvert
                var told = false
                while (isActive) {
                    try {
                        // L'appareil n'annonce startLiveview qu'une fois prêt (quelques secondes après la connexion)
                        if (!cam.awaitApi("startLiveview")) { if (!told) log("visée : en attente de l'appareil"); told = true; continue }
                        val url = cam.startLiveview()
                        log("visée démarrée")
                        cam.liveview(url, open).collect { jpeg ->
                            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap()
                            if (bmp != null) _ui.update { it.copy(frame = bmp) }
                        }
                    } catch (e: CancellationException) { throw e } catch (t: Throwable) { log("visée : ${t.message}") }
                    delay(1500)
                }
            },
        )
    }

    private fun run(block: suspend (SonyCamera) -> Unit) {
        val cam = camera ?: return
        viewModelScope.launch {
            try { block(cam); _ui.update { it.copy(error = null) } } catch (e: CancellationException) { throw e } catch (t: Throwable) { fail(t) }
        }
    }

    override fun set(key: String, value: String) = run { it.set(key, value) }
    override fun setEv(index: Int) = run { it.setExposureCompensation(index) }
    override fun zoom(direction: String, start: Boolean) = run { it.zoom(direction, "1shot") }
    override fun touchAf(x: Double, y: Double) = run { it.touchAf(x, y) }

    override fun shutter() {
        val cam = camera ?: return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            try { cam.takePicture(); _ui.update { it.copy(busy = false, shots = it.shots + 1, error = null) } }
            catch (e: CancellationException) { throw e } catch (t: Throwable) { fail(t) }
        }
    }

    override fun share() {
        val cam = camera ?: return
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, cam.report() + _ui.value.log.joinToString("\n", "\n"))
        getApplication<Application>().startActivity(Intent.createChooser(i, "ZRemote — Sony").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun disconnect() { stop(); _ui.update { SonyUi() } }

    private fun stop() {
        jobs.forEach { it.cancel() }; jobs = emptyList()
        val cam = camera; camera = null
        if (cam != null) viewModelScope.launch(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { runCatching { cam.stopLiveview() } }
        wifi?.release(); wifi = null
    }

    override fun onCleared() { stop() }
}
