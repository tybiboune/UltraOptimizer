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
import dev.zremote.app.ui.ExtraCameraUi
import dev.zremote.app.ui.StudioForm
import dev.zremote.app.ui.StudioUi
import dev.zremote.app.ui.UploadKind
import dev.zremote.camera.ConfigBackup
import dev.zremote.camera.CubeLut
import dev.zremote.camera.FalseColor
import dev.zremote.camera.FocusStackPlan
import dev.zremote.camera.Script
import dev.zremote.camera.ScriptCodec
import dev.zremote.camera.ScriptRunner
import dev.zremote.camera.backupConfig
import dev.zremote.camera.focusStack
import dev.zremote.camera.restoreConfig
import dev.zremote.studio.FtpUploader
import dev.zremote.studio.NamePattern
import dev.zremote.studio.SmbUploader
import dev.zremote.studio.StudioConfig
import dev.zremote.studio.StudioMeta
import dev.zremote.studio.UploadState
import dev.zremote.studio.Uploader
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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
    /** Demandes de sélection de fichier (import/export), servies par l'activité. */
    val fileRequests = MutableSharedFlow<FileRequest>(extraBufferCapacity = 2)

    val screen = MutableStateFlow(Screen.CAMERA)
    private val galleryHandles = MutableStateFlow<List<Int>?>(null)
    private val galleryError = MutableStateFlow<String?>(null)
    private val thumbs = LruCache<Int, ImageBitmap>(200)

    val connectUi: StateFlow<ConnectUi> = combine(session.settings, controller.state) { s, st ->
        ConnectUi(s.ssid, s.host, st is ControllerState.Connecting, (st as? ControllerState.Failed)?.cause?.let(::describe))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ConnectUi(session.settings.value.ssid, session.settings.value.host, false, null))

    private val extras = combine(session.runner.status, session.presets.presets, session.transfers.items) { a, b, c -> Triple(a, b, c) }

    private class Pro(val recording: Long?, val studio: StudioUi?, val cameras: List<ExtraCameraUi>, val lutName: String?)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val studioUi: Flow<StudioUi?> = session.studio.flatMapLatest { st ->
        if (st == null) flowOf(null) else combine(st.session.files, st.uploads?.items ?: flowOf(emptyList())) { files, ups ->
            StudioUi(
                st.session.config.session, files.size, files.lastOrNull()?.name, st.uploads?.uploader?.label,
                ups.count { it.state == UploadState.DONE }, ups.count { it.state == UploadState.QUEUED || it.state == UploadState.SENDING },
                ups.count { it.state == UploadState.FAILED },
            )
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val camerasUi: Flow<List<ExtraCameraUi>> = session.extras.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptyList()) else combine(list.map { e ->
            e.controller.state.map { st -> ExtraCameraUi(e.host, stateLabel(st), st is ControllerState.Connected) }
        }) { it.toList() }
    }

    private val pro = combine(controller.recording, studioUi, camerasUi, session.lut) { r, st, c, l -> Pro(r, st, c, l?.title?.ifBlank { "LUT" }) }
    private val extrasAndPro = combine(extras, pro) { a, b -> a to b }

    val cameraUi: StateFlow<CameraUi> = combine(controller.state, controller.properties, local, session.settings, extrasAndPro) { st, props, l, s, (ex, p) ->
        val (seq, presets, items) = ex
        CameraUi(
            status = st, properties = props, shutterCode = controller.shutterCode, frame = l.frame, overlay = l.overlay,
            histogram = l.histogram, assists = Assists(s.histogram, s.peaking, s.zebra, s.falseColor, s.lutOn), fps = l.fps,
            liveViewOn = l.liveViewOn, level = s.level, focus = l.focus, lastCaptureMs = l.lastCaptureMs, capturing = l.capturing,
            sequence = seq, presets = presets, autoTransfer = s.autoTransfer,
            pendingTransfers = items.count { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING },
            recordingSince = p.recording, studio = p.studio, extras = p.cameras, lutName = p.lutName,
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
                    val assists = session.settings.value.let { Assists(it.histogram, it.peaking, it.zebra, it.falseColor, it.lutOn && session.lut.value != null) }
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
        // Fausses couleurs ou LUT : remplacent l'image affichée ; histogramme et calques restent calculés sur l'image réelle
        val lut = session.lut.value
        val shown = when {
            assists.falseColor -> FalseColor.apply(px)
            assists.lut && lut != null -> lut.apply(px)
            else -> null
        }?.let { Bitmap.createBitmap(it, w, h, Bitmap.Config.ARGB_8888) }
        val hist = if (assists.histogram) ImageAnalysis.histogram(px) else null
        val ov = ImageAnalysis.overlay(px, w, h, peaking = assists.peaking, zebraThreshold = if (assists.zebra) 245 else null)
            ?.let { Bitmap.createBitmap(it, w, h, Bitmap.Config.ARGB_8888).asImageBitmap() }
        return Analyzed((shown ?: bmp).asImageBitmap(), ov, hist)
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
    override fun setAssists(assists: Assists) {
        if (assists.lut && session.lut.value == null) { importLut(); return }
        session.updateSettings { it.copy(histogram = assists.histogram, peaking = assists.peaking, zebra = assists.zebra, falseColor = assists.falseColor, lutOn = assists.lut) }
    }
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
    override fun importPresets() { fileRequests.tryEmit(FileRequest.Import(ImportKind.PRESETS)) }
    override fun exportPresets() { fileRequests.tryEmit(FileRequest.Export("zremote-presets.json", "application/json", session.presets.export())) }

    /** Contenu choisi par l'utilisateur dans le sélecteur de fichiers. */
    fun onImported(kind: ImportKind, text: String) {
        when (kind) {
            ImportKind.PRESETS -> runCatching { session.presets.import(text) }
                .onSuccess { _messages.tryEmit("$it preset(s) importé(s)") }.onFailure { _messages.tryEmit(it.message ?: "Import impossible") }
            ImportKind.LUT -> runCatching { CubeLut.parse(text) }
                .onSuccess { session.lut.value = it; session.updateSettings { s -> s.copy(lutOn = true, falseColor = false) }; _messages.tryEmit("LUT « ${it.title.ifBlank { "sans titre" }} » chargée (${it.size}³)") }
                .onFailure { _messages.tryEmit(it.message ?: "LUT illisible") }
            ImportKind.SCRIPT -> runCatching { ScriptCodec.decode(text) }
                .onSuccess { startScript(it) }.onFailure { _messages.tryEmit(it.message ?: "Scénario illisible") }
            ImportKind.CONFIG -> launchAction("Restauration") {
                _messages.tryEmit(controller.restoreConfig(ConfigBackup.decode(text)).summary())
            }
        }
    }

    // --- Pro ---

    override fun toggleRecording() = launchAction("Vidéo") {
        if (controller.recording.value != null) controller.stopRecording() else controller.startRecording()
    }

    override fun importLut() { fileRequests.tryEmit(FileRequest.Import(ImportKind.LUT)) }

    override fun startFocusStack(plan: FocusStackPlan) {
        plan.validate()?.let { _messages.tryEmit(it); return }
        startSequence("Empilement") { update ->
            controller.focusStack(plan) { i, n -> update(SequenceStatus.Running("Empilement", "Vue ${i + 1}/$n", i, n)) }.summary()
        }
    }

    override fun startScript(script: Script) = startSequence(script.name) { update ->
        val shots = ScriptRunner(ScriptEnvironment(controller)).run(script) { p ->
            update(SequenceStatus.Running(script.name, "Étape ${p.path} · ${p.description}", p.shots, null))
        }
        "$shots vue(s) prise(s)"
    }

    override fun importScript() { fileRequests.tryEmit(FileRequest.Import(ImportKind.SCRIPT)) }

    override fun exportScript(script: Script) {
        fileRequests.tryEmit(FileRequest.Export("${script.name.replace(Regex("[^\\w-]"), "_")}.json", "application/json", ScriptCodec.encode(script)))
    }

    override fun startStudio(form: StudioForm) {
        NamePattern.validate(form.pattern)?.let { _messages.tryEmit(it); return }
        if (form.session.isBlank()) { _messages.tryEmit("Nommez la séance"); return }
        val meta = StudioMeta(form.creator.trim(), form.copyright.trim(), keywords = form.keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() })
        val uploader: Uploader? = when (form.upload) {
            UploadKind.NONE -> null
            UploadKind.FTP -> FtpUploader(form.host.trim(), form.port.toIntOrNull() ?: 21, form.user.ifBlank { "anonymous" }, form.password, form.path)
            UploadKind.SMB -> form.path.trim('/').split('/', limit = 2).let { parts ->
                SmbUploader(form.host.trim(), parts[0], parts.getOrElse(1) { "" }, form.user, form.password, port = form.port.toIntOrNull() ?: 445)
            }
        }
        if (uploader != null && form.host.isBlank()) { _messages.tryEmit("Indiquez le serveur"); return }
        launchAction("Studio") {
            session.startStudio(StudioConfig(form.session.trim(), form.pattern.trim(), meta, formats = form.formats), uploader)
            _messages.tryEmit("Séance « ${form.session.trim()} » ouverte : Téléchargements/ZRemote/${NamePattern.sanitize(form.session.trim())}")
        }
    }

    override fun reconcileStudio() = launchAction("Rapprochement") {
        val n = session.reconcileStudio()
        _messages.tryEmit(if (n == 0) "Aucun fichier manquant" else "$n fichier(s) manquant(s) remis en transfert")
    }

    /** Clôture : rapprochement, attente des transferts (2 min au plus), puis retour à la galerie du téléphone. */
    override fun stopStudio() = launchAction("Studio") {
        val n = session.reconcileStudio()
        kotlinx.coroutines.withTimeoutOrNull(120_000) {
            session.transfers.items.first { l -> l.none { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING } }
        }
        val files = session.studio.value?.session?.files?.value?.size ?: 0
        session.stopStudio()
        _messages.tryEmit("Séance close : $files fichier(s)" + if (n > 0) ", dont $n rattrapé(s)" else "")
    }

    override fun retryUploads() { session.studio.value?.uploads?.retryFailed() }

    override fun backupConfig() = launchAction("Sauvegarde") {
        val b = controller.backupConfig()
        fileRequests.tryEmit(FileRequest.Export("${b.model}-reglages.json", "application/json", b.encode()))
    }

    override fun restoreConfig() { fileRequests.tryEmit(FileRequest.Import(ImportKind.CONFIG)) }

    override fun addCamera(host: String) = session.addExtraCamera(host)
    override fun removeCamera(host: String) { viewModelScope.launch { session.removeExtraCamera(host) } }
    override fun captureAll() = launchAction("Déclenchement groupé") { _messages.tryEmit(session.group().captureAll().summary()) }

    private fun stateLabel(st: ControllerState) = when (st) {
        is ControllerState.Connected -> st.info.model
        is ControllerState.Connecting -> "connexion…"
        is ControllerState.Reconnecting -> "reconnexion ${st.attempt}/${st.maxAttempts}"
        is ControllerState.Failed -> "échec : ${st.cause.message}"
        ControllerState.Idle -> "déconnecté"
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

enum class ImportKind { PRESETS, LUT, SCRIPT, CONFIG }

sealed interface FileRequest {
    data class Import(val kind: ImportKind) : FileRequest
    data class Export(val fileName: String, val mime: String, val content: String) : FileRequest
}
