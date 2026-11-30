package dev.zremote.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.zremote.camera.NikonCamera
import dev.zremote.ptp.PtpNames
import dev.zremote.ptpip.PTPIP_PORT
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.net.SocketFactory

data class ProbeUiState(
    val ssid: String = "",
    val host: String = "192.168.1.1",
    val busy: Boolean = false,
    val connected: Boolean = false,
    val liveView: Boolean = false,
    val fps: Double = 0.0,
    val frame: Bitmap? = null,
    val log: List<String> = emptyList(),
)

/** Sonde de phase 0 : valide sur téléphone la chaîne Wi-Fi → PTP/IP → appareil. */
class ProbeViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("probe", 0)
    private val wifi = WifiConnector(app)
    private var camera: NikonCamera? = null
    private var liveJob: Job? = null

    private val _state = MutableStateFlow(
        ProbeUiState(
            ssid = prefs.getString("ssid", "") ?: "",
            host = prefs.getString("host", "192.168.1.1") ?: "192.168.1.1",
        ),
    )
    val state: StateFlow<ProbeUiState> = _state.asStateFlow()

    fun update(transform: (ProbeUiState) -> ProbeUiState) = _state.update(transform)

    /** GUID stable : si l'appairage Nikon repose sur l'identité de l'initiateur, il doit survivre aux redémarrages. */
    private val guid: ByteArray by lazy {
        prefs.getString("guid", null)?.let { h -> ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
            ?: PtpIpConfig.randomGuid().also { g -> prefs.edit { putString("guid", g.joinToString("") { "%02x".format(it) }) } }
    }

    /** [passphrase] n'est jamais conservé : ni dans l'état, ni dans les préférences. */
    fun connect(passphrase: String) = action("Connexion") {
        val s = _state.value
        prefs.edit { putString("ssid", s.ssid); putString("host", s.host) }
        val factory: SocketFactory = if (s.ssid.isNotBlank()) {
            log("Wi-Fi : demande du réseau « ${s.ssid} »")
            wifi.connect(s.ssid, passphrase).socketFactory
        } else {
            SocketFactory.getDefault()
        }
        val client = PtpIpClient(PtpIpConfig(s.host, PTPIP_PORT, guid, "ZRemote Android"), factory)
        client.connect()
        val cam = NikonCamera(client)
        val info = cam.open()
        camera = cam
        _state.update { it.copy(connected = true) }
        log("Connecté : ${info.manufacturer} ${info.model}, firmware ${info.deviceVersion}")
        log("${info.operationsSupported.size} opérations, ${info.devicePropertiesSupported.size} propriétés annoncées")
        viewModelScope.launch {
            client.events.collect { e -> log("Événement ${PtpNames.evt(e.code)} ${e.params}") }
        }
    }

    fun capture() = action("Déclenchement") {
        val t0 = System.nanoTime()
        requireCamera().capture()
        log("Déclenchement en ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    fun inventory() = action("Inventaire") {
        val cam = requireCamera()
        val codes = (cam.deviceInfo.devicePropertiesSupported + runCatching { cam.vendorPropCodes() }.getOrDefault(emptyList())).distinct().sorted()
        var ok = 0
        for (c in codes) runCatching { cam.propDesc(c) }.onSuccess { ok++; log("${PtpNames.prop(c)} = ${it.current}${if (it.writable) " (rw)" else ""}") }
        log("Inventaire : $ok/${codes.size} propriétés décrites")
    }

    fun toggleLiveView() {
        val cam = camera ?: return
        if (liveJob != null) {
            liveJob?.cancel(); liveJob = null
            viewModelScope.launch { runCatching { cam.stopLiveView() } }
            _state.update { it.copy(liveView = false, frame = null) }
            return
        }
        liveJob = viewModelScope.launch {
            try {
                cam.startLiveView()
                _state.update { it.copy(liveView = true) }
                var n = 0
                val t0 = System.nanoTime()
                while (isActive) {
                    val jpeg = cam.liveViewFrame().jpeg
                    val bmp = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }
                    n++
                    _state.update { it.copy(frame = bmp, fps = n / ((System.nanoTime() - t0) / 1e9)) }
                }
            } catch (t: Throwable) {
                if (isActive) log("Visée interrompue : ${t.message}")
                _state.update { it.copy(liveView = false) }
                liveJob = null
            }
        }
    }

    fun disconnect() {
        liveJob?.cancel(); liveJob = null
        val cam = camera
        camera = null
        viewModelScope.launch {
            runCatching { cam?.close() }
            wifi.release()
            _state.update { it.copy(connected = false, liveView = false, frame = null) }
            log("Déconnecté")
        }
    }

    override fun onCleared() {
        camera?.client?.close()
        wifi.release()
    }

    private fun requireCamera() = camera ?: error("Non connecté")

    private fun action(label: String, block: suspend () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                block()
            } catch (t: Throwable) {
                log("$label : échec — ${t.message ?: t.javaClass.simpleName}")
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun log(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date())
        _state.update { it.copy(log = (it.log + "$ts  $line").takeLast(500)) }
    }
}
