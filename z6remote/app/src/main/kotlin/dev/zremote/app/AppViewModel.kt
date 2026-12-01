package dev.zremote.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.zremote.app.ui.Assists
import dev.zremote.app.ui.CameraActions
import dev.zremote.app.ui.CameraUi
import dev.zremote.app.ui.ConnectUi
import dev.zremote.app.ui.FocusMark
import dev.zremote.app.ui.FocusState
import dev.zremote.app.ui.GalleryActions
import dev.zremote.app.ui.GalleryUi
import dev.zremote.app.ui.UiLevel
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.BracketPlan
import dev.zremote.camera.CameraNotice
import dev.zremote.camera.ControllerState
import dev.zremote.camera.Histogram
import dev.zremote.camera.ImageAnalysis
import dev.zremote.camera.IntervalPlan
import dev.zremote.camera.Intervalometer
import dev.zremote.camera.Preset
import dev.zremote.camera.Scene
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.TransferState
import dev.zremote.camera.applyPreset
import dev.zremote.camera.bracket
import dev.zremote.camera.capturePreset
import dev.zremote.ptp.ObjectInfo
import dev.zremote.ptp.PtpValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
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
import java.text.DateFormat
import java.util.Date

enum class Screen { CAMERA, GALLERY }

/** État propre à l'interface (hors miroir de l'appareil). */
private data class LocalUi(
    val frame: ImageBitmap? = null,
    val overlay: ImageBitmap? = null,
    val histogram: Histogram? = null,
    val fps: Double = 0.0,
    val liveViewOn: Boolean = true,
    val focus: FocusMark? = null,
    val lastCaptureMs: Long? = null,
    val capturing: Boolean = false,
)

class AppViewModel(app: Application) : AndroidViewModel(app), CameraActions, GalleryActions {
    private val session = (app as ZRemoteApp).session
    val controller = session.controller
    private val local = MutableStateFlow(LocalUi())
    private val liveViewVisible = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()
    /** Demandes de sélection de fichier (import/export de presets), servies par l'activité. */
    val fileRequests = MutableSharedFlow<FileRequest>(extraBufferCapacity = 2)

    val screen = MutableStateFlow(Screen.CAMERA)
    private val galleryHandles = MutableStateFlow<List<Int>?>(null)
    private val galleryError = MutableStateFlow<String?>(null)
    private val thumbs = LruCache<Int, ImageBitmap>(200)

    val connectUi: StateFlow<ConnectUi> = combine(session.settings, controller.state) { s, st ->
        ConnectUi(s.ssid, s.host, st is ControllerState.Connecting, (st as? ControllerState.Failed)?.cause?.let(::describe))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ConnectUi(session.settings.value.ssid, session.settings.value.host, false, null))

    private val extras = combine(session.runner.status, session.presets.presets, session.transfers.items) { a, b, c -> Triple(a, b, c) }

    val cameraUi: StateFlow<CameraUi> = combine(controller.state, controller.properties, local, session.settings, extras) { st, props, l, s, (seq, presets, items) ->
        CameraUi(
            status = st, properties = props, shutterCode = controller.shutterCode, frame = l.frame, overlay = l.overlay,
            histogram = l.histogram, assists = Assists(s.histogram, s.peaking, s.zebra), fps = l.fps,
            liveViewOn = l.liveViewOn, level = s.level, focus = l.focus, lastCaptureMs = l.lastCaptureMs, capturing = l.capturing,
            sequence = seq, presets = presets, autoTransfer = s.autoTransfer,
            pendingTransfers = items.count { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, CameraUi())

    val galleryUi: StateFlow<GalleryUi> = combine(galleryHandles, galleryError, session.transfers.items, session.settings) { h, e, items, s ->
        GalleryUi(h, e, items.reversed(), s.autoTransfer)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, GalleryUi())

    init {
        viewModelScope.launch {
            controller.notices.collect { n -> if (n is CameraNotice.Warning) _messages.tryEmit(n.message) }
        }
        viewModelScope.launch {
            combine(liveViewVisible, local, controller.state, screen) { visible, l, st, sc ->
                visible && sc == Screen.CAMERA && l.liveViewOn && (st is ControllerState.Connected || st is ControllerState.Reconnecting)
            }.distinctUntilChanged().collectLatest { active ->
                if (!active) { local.update { it.copy(frame = null, overlay = null, histogram = null, fps = 0.0) }; return@collectLatest }
                var last = 0L
                controller.liveView().collect { f ->
                    val assists = session.settings.value.let { Assists(it.histogram, it.peaking, it.zebra) }
                    val analyzed = withContext(Dispatchers.Default) { decode(f.jpeg, assists) } ?: return@collect
                    val now = System.nanoTime()
                    val inst = if (last == 0L) 0.0 else 1e9 / (now - last)
                    last = now
                    local.update {
                        it.copy(frame = analyzed.frame, overlay = analyzed.overlay, histogram = analyzed.histogram,
                            fps = if (it.fps == 0.0) inst else it.fps * 0.85 + inst * 0.15)
                    }
                }
            }
        }
    }

    private class Analyzed(val frame: ImageBitmap, val overlay: ImageBitmap?, val histogram: Histogram?)

    /** Décode l'image de visée et calcule les aides sur une version réduite (320 px de large). */
    private fun decode(jpeg: ByteArray, assists: Assists): Analyzed? {
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return null
        if (!assists.any) return Analyzed(bmp.asImageBitmap(), null, null)
        val w = 320
        val h = (bmp.height * w / bmp.width).coerceAtLeast(1)
        val small = bmp.scale(w, h)
        val px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
        val hist = if (assists.histogram) ImageAnalysis.histogram(px) else null
        val ov = ImageAnalysis.overlay(px, w, h, peaking = assists.peaking, zebraThreshold = if (assists.zebra) 245 else null)
            ?.let { Bitmap.createBitmap(it, w, h, Bitmap.Config.ARGB_8888).asImageBitmap() }
        return Analyzed(bmp.asImageBitmap(), ov, hist)
    }

    fun connect(ssid: String, host: String, pass: String) = session.connect(ssid, host, pass)

    fun setLiveViewVisible(visible: Boolean) { liveViewVisible.value = visible }

    val isConnected get() = controller.state.value is ControllerState.Connected

    override fun capture() {
        if (local.value.capturing || session.runner.isRunning) return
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
    override fun setLevel(level: UiLevel) = session.updateSettings { it.copy(level = level) }
    override fun toggleLiveView() = local.update { it.copy(liveViewOn = !it.liveViewOn) }
    override fun setAssists(assists: Assists) = session.updateSettings { it.copy(histogram = assists.histogram, peaking = assists.peaking, zebra = assists.zebra) }
    override fun disconnect() { viewModelScope.launch { session.disconnect() } }

    // --- Séquences ---

    private fun startSequence(title: String, block: suspend (update: (SequenceStatus.Running) -> Unit) -> String) {
        if (!session.runner.start(title, block)) _messages.tryEmit("Une séquence est déjà en cours")
    }

    override fun startSelfTimer(seconds: Int) = startSequence("Retardateur") { update ->
        for (s in seconds downTo 1) { update(SequenceStatus.Running("Retardateur", "Déclenchement dans $s s")); delay(1_000) }
        val t = controller.capture()
        "Photo prise (${t.commandMs} ms)"
    }

    override fun startInterval(plan: IntervalPlan) {
        plan.validate()?.let { _messages.tryEmit(it); return }
        val fmt = DateFormat.getTimeInstance(DateFormat.MEDIUM)
        startSequence("Timelapse") { update ->
            val r = Intervalometer(plan, controller.shotTarget()).run { p ->
                val pos = "${p.done + p.missed}/${p.total ?: "∞"}"
                val next = p.nextShotAtMs?.let { " · suivante à ${fmt.format(Date(it))}" } ?: ""
                val missed = if (p.missed > 0) " · ${p.missed} manquée(s)" else ""
                update(SequenceStatus.Running("Timelapse", "Vue $pos$next$missed", p.done + p.missed, p.total))
            }
            "${r.done} vue(s) prise(s), ${r.missed} manquée(s)" + (r.errors.lastOrNull()?.let { " — $it" } ?: "")
        }
    }

    override fun startBracket(plan: BracketPlan) {
        plan.validate()?.let { _messages.tryEmit(it); return }
        startSequence("Bracketing") { update ->
            controller.bracket(plan) { i, n -> update(SequenceStatus.Running("Bracketing", "Vue ${i + 1}/$n", i, n)) }.summary()
        }
    }

    override fun startLongExposure(seconds: Int) {
        if (seconds < 1) { _messages.tryEmit("Durée minimale : 1 s"); return }
        startSequence("Pose longue") { update ->
            coroutineScope {
                val ticker = launch {
                    for (s in 0..seconds) { update(SequenceStatus.Running("Pose longue", "$s / $seconds s", s, seconds)); delay(1_000) }
                }
                try { controller.longExposure(seconds * 1_000L) } finally { ticker.cancel() }
            }
            "Pose de $seconds s terminée"
        }
    }

    override fun cancelSequence() = session.runner.cancel()
    override fun dismissSequence() = session.runner.dismiss()

    // --- Presets ---

    override fun savePreset(name: String) {
        if (name.isBlank()) { _messages.tryEmit("Donnez un nom au preset"); return }
        runCatching { session.presets.put(controller.capturePreset(name)) }
            .onSuccess { _messages.tryEmit("Preset « ${name.trim()} » enregistré") }
            .onFailure { _messages.tryEmit(it.message ?: "Enregistrement impossible") }
    }

    override fun applyPreset(preset: Preset) = launchAction(preset.name) { _messages.tryEmit(controller.applyPreset(preset).summary()) }
    override fun deletePreset(name: String) = session.presets.delete(name)
    override fun importPresets() { fileRequests.tryEmit(FileRequest.IMPORT_PRESETS) }
    override fun exportPresets() { fileRequests.tryEmit(FileRequest.EXPORT_PRESETS) }

    fun presetsJson(): String = session.presets.export()

    fun importPresetsText(text: String) {
        runCatching { session.presets.import(text) }
            .onSuccess { _messages.tryEmit("$it preset(s) importé(s)") }
            .onFailure { _messages.tryEmit(it.message ?: "Import impossible") }
    }

    // --- Galerie et transferts ---

    override fun setAutoTransfer(mode: AutoTransfer) = session.updateSettings { it.copy(autoTransfer = mode) }

    override fun openGallery() { screen.value = Screen.GALLERY; refresh() }

    override fun back() { screen.value = Screen.CAMERA }

    override fun refresh() {
        galleryError.value = null
        viewModelScope.launch {
            runCatching { controller.objectHandles() }
                .onSuccess { galleryHandles.value = it }
                .onFailure { galleryError.value = describe(it) }
        }
    }

    override fun download(handle: Int) {
        viewModelScope.launch {
            val info = runCatching { controller.objectInfo(handle) }.getOrNull()
            session.transfers.enqueue(handle, info)
            _messages.tryEmit("Ajouté aux transferts : ${info?.filename ?: "#$handle"}")
        }
    }

    override fun clearFinished() = session.transfers.clearFinished()

    override suspend fun thumbnail(handle: Int): ImageBitmap? = thumbs[handle] ?: runCatching {
        val bytes = controller.thumbnail(handle)
        withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
    }.getOrNull()?.also { thumbs.put(handle, it) }

    override suspend fun info(handle: Int): ObjectInfo? = runCatching { controller.objectInfo(handle) }.getOrNull()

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

enum class FileRequest { IMPORT_PRESETS, EXPORT_PRESETS }
