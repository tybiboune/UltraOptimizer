package dev.zremote.app

import android.app.Application
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.zremote.app.ui.CameraActions
import dev.zremote.app.ui.CameraUi
import dev.zremote.app.ui.ConnectUi
import dev.zremote.app.ui.FocusMark
import dev.zremote.app.ui.FocusState
import dev.zremote.app.ui.UiLevel
import dev.zremote.camera.CameraController
import dev.zremote.camera.CameraNotice
import dev.zremote.camera.ControllerState
import dev.zremote.camera.Scene
import dev.zremote.ptp.PtpValue
import dev.zremote.ptpip.PTPIP_PORT
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.net.SocketFactory

/** État propre à l'interface (hors miroir de l'appareil). */
private data class LocalUi(
    val frame: androidx.compose.ui.graphics.ImageBitmap? = null,
    val fps: Double = 0.0,
    val liveViewOn: Boolean = true,
    val focus: FocusMark? = null,
    val lastCaptureMs: Long? = null,
    val capturing: Boolean = false,
)

data class Settings(val ssid: String, val host: String, val level: UiLevel)

class AppViewModel(app: Application) : AndroidViewModel(app), CameraActions {
    private val prefs = app.getSharedPreferences("zremote", 0)
    private val wifi = WifiConnector(app)
    /** Mot de passe Wi-Fi : en mémoire uniquement, jamais persisté. */
    private var passphrase = ""

    private val settings = MutableStateFlow(
        Settings(
            ssid = prefs.getString("ssid", "") ?: "",
            host = prefs.getString("host", "192.168.1.1") ?: "192.168.1.1",
            level = runCatching { UiLevel.valueOf(prefs.getString("level", "SIMPLE")!!) }.getOrDefault(UiLevel.SIMPLE),
        ),
    )
    private val local = MutableStateFlow(LocalUi())
    private val liveViewVisible = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    val controller = CameraController(viewModelScope, ::openClient)

    /** GUID stable : si l'appairage Nikon repose sur l'identité de l'initiateur, il doit survivre aux redémarrages. */
    private val guid: ByteArray by lazy {
        prefs.getString("guid", null)?.let { h -> ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
            ?: PtpIpConfig.randomGuid().also { g -> prefs.edit { putString("guid", g.joinToString("") { "%02x".format(it) }) } }
    }

    val connectUi: StateFlow<ConnectUi> = combine(settings, controller.state) { s, st ->
        ConnectUi(s.ssid, s.host, st is ControllerState.Connecting, (st as? ControllerState.Failed)?.cause?.let(::describe))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ConnectUi(settings.value.ssid, settings.value.host, false, null))

    val cameraUi: StateFlow<CameraUi> = combine(controller.state, controller.properties, local, settings) { st, props, l, s ->
        CameraUi(
            status = st, properties = props, shutterCode = controller.shutterCode, frame = l.frame, fps = l.fps,
            liveViewOn = l.liveViewOn, level = s.level, focus = l.focus, lastCaptureMs = l.lastCaptureMs, capturing = l.capturing,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, CameraUi())

    init {
        viewModelScope.launch {
            controller.notices.collect { n -> if (n is CameraNotice.Warning) _messages.tryEmit(n.message) }
        }
        viewModelScope.launch {
            combine(liveViewVisible, local, controller.state) { visible, l, st ->
                visible && l.liveViewOn && (st is ControllerState.Connected || st is ControllerState.Reconnecting)
            }.distinctUntilChanged().collectLatest { active ->
                if (!active) { local.update { it.copy(frame = null, fps = 0.0) }; return@collectLatest }
                var last = 0L
                controller.liveView().collect { f ->
                    val bmp = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size)?.asImageBitmap() }
                    val now = System.nanoTime()
                    val inst = if (last == 0L) 0.0 else 1e9 / (now - last)
                    last = now
                    if (bmp != null) local.update { it.copy(frame = bmp, fps = if (it.fps == 0.0) inst else it.fps * 0.85 + inst * 0.15) }
                }
            }
        }
    }

    private suspend fun openClient(): PtpIpClient {
        val s = settings.value
        val factory = if (s.ssid.isBlank()) SocketFactory.getDefault() else wifi.connect(s.ssid, passphrase.ifEmpty { null }).socketFactory
        val client = PtpIpClient(PtpIpConfig(s.host.trim(), PTPIP_PORT, guid, "ZRemote Android", readTimeoutMs = 10_000), factory)
        try {
            client.connect()
        } catch (t: Throwable) {
            client.close(); throw t
        }
        return client
    }

    fun connect(ssid: String, host: String, pass: String) {
        passphrase = pass
        settings.update { it.copy(ssid = ssid.trim(), host = host.trim()) }
        prefs.edit { putString("ssid", ssid.trim()); putString("host", host.trim()) }
        controller.connect()
    }

    fun setLiveViewVisible(visible: Boolean) { liveViewVisible.value = visible }

    val isConnected get() = controller.state.value is ControllerState.Connected

    override fun capture() {
        if (local.value.capturing) return
        launchAction("Déclenchement") {
            local.update { it.copy(capturing = true) }
            try {
                val t = controller.capture()
                local.update { it.copy(lastCaptureMs = t.commandMs) }
            } finally {
                local.update { it.copy(capturing = false) }
            }
        }
    }

    override fun focusAt(nx: Float, ny: Float) {
        val mark = FocusMark(nx, ny, FocusState.PENDING, System.nanoTime())
        local.update { it.copy(focus = mark) }
        launchAction("Mise au point") {
            val ok = try { controller.focusAt(nx, ny) } catch (t: Throwable) { local.update { it.copy(focus = null) }; throw t }
            local.update { if (it.focus?.id == mark.id) it.copy(focus = mark.copy(state = if (ok) FocusState.OK else FocusState.FAILED)) else it }
            delay(1_500)
            local.update { if (it.focus?.id == mark.id) it.copy(focus = null) else it }
        }
    }

    override fun step(code: Int, delta: Int) = launchAction("Réglage") { controller.step(code, delta) }

    override fun set(code: Int, value: PtpValue) = launchAction("Réglage") { controller.setProperty(code, value) }

    override fun applyScene(scene: Scene) = launchAction(scene.name) { _messages.tryEmit(controller.applyScene(scene).summary()) }

    override fun setLevel(level: UiLevel) {
        settings.update { it.copy(level = level) }
        prefs.edit { putString("level", level.name) }
    }

    override fun toggleLiveView() = local.update { it.copy(liveViewOn = !it.liveViewOn) }

    override fun disconnect() {
        viewModelScope.launch {
            controller.disconnect()
            wifi.release()
        }
    }

    override fun onCleared() {
        wifi.release()
    }

    private fun launchAction(label: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                _messages.tryEmit("$label : ${describe(t)}")
            }
        }
    }

    private fun describe(t: Throwable): String = when (t) {
        is java.net.ConnectException, is java.net.SocketTimeoutException -> "appareil injoignable (${t.message})"
        is dev.zremote.ptpip.PtpIpInitFailedException -> "connexion refusée par l'appareil (appairage ?)"
        else -> t.message ?: t.javaClass.simpleName
    }
}
