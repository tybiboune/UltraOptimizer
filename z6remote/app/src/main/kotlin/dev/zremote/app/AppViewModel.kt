package dev.zremote.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.sync.withLock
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
import dev.zremote.app.ui.LookVersion
import dev.zremote.app.ui.Handling
import dev.zremote.app.ui.UiLevel
import dev.zremote.camera.AfArea
import dev.zremote.camera.AfFrame
import dev.zremote.camera.AfServo
import dev.zremote.camera.AfSubject
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.DeleteReport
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
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import dev.zremote.camera.Look
import dev.zremote.camera.LookParams
import dev.zremote.camera.Txt
import dev.zremote.app.ui.ExtraCameraUi
import dev.zremote.app.ui.BleDeviceUi
import dev.zremote.app.ui.BleUi
import dev.zremote.app.ui.DiagnosticUi
import dev.zremote.camera.NikonBle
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
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

enum class Screen { CAMERA, GALLERY }

/** Texte localisé hors de l'interface (messages, séquences). */
private fun AndroidViewModel.str(@androidx.annotation.StringRes id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

/** Pluriel localisé (la quantité choisit la forme, puis sert d'argument). */
private fun AndroidViewModel.plural(@androidx.annotation.PluralsRes id: Int, count: Int, vararg args: Any): String =
    getApplication<Application>().resources.getQuantityString(id, count, *args)

/** État propre à l'interface (hors miroir de l'appareil). */
private data class LocalUi(
    val frame: ImageBitmap? = null,
    val overlay: ImageBitmap? = null,
    val histogram: Histogram? = null,
    val fps: Double = 0.0,
    val liveViewOn: Boolean = true,
    val focus: FocusMark? = null,
    val af: AfFrame? = null,
    val lastCaptureMs: Long? = null,
    val lastShot: ImageBitmap? = null,
    val lastHandle: Int? = null,
    val capturing: Boolean = false,
    /** Visée sans look, quand un look agit. */
    val original: ImageBitmap? = null,
    val lookBusy: Int = 0,
)

class AppViewModel(app: Application) : AndroidViewModel(app), CameraActions, GalleryActions {
    private val session = (app as ZRemoteApp).session
    val controller = session.controller
    val pairing = session.pairing
    val wifiPanel = session.wifiPanel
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
    private val previews = LruCache<Int, ImageBitmap>(6)
    /** Album du téléphone : versions au look (remplaçable dans les essais). */
    internal var album: PhotoAlbum = MediaStoreAlbum(app)
    private val albumFiles = MutableStateFlow<List<Pair<Long, String>>>(emptyList())
    /** Empilements de mises au point, montrés comme une seule photo dans la galerie. */
    internal var stackStore = StackStore(java.io.File(app.filesDir, "stacks.json"))
    private val stackGroups = MutableStateFlow<List<StackGroup>>(emptyList())
    private val versionImages = LruCache<String, ImageBitmap>(24)

    // --- Câble USB : proposition de bascule quand un boîtier est branché ---

    /** Branchement refusé (« Plus tard ») : pas de nouvelle proposition avant débranchement. */
    private val declinedUsb = MutableStateFlow<String?>(null)
    private val usbCamera: Flow<String?> = combine(session.usb.attached, session.link) { d, l ->
        d?.takeIf { l != Link.USB }?.let { it.productName ?: "Nikon" }
    }

    /** Nom du boîtier à proposer en USB (fenêtre de confirmation), ou null. */
    val usbOffer: StateFlow<String?> = combine(session.usb.attached, usbCamera, declinedUsb) { d, name, no ->
        name?.takeIf { d?.deviceName != no }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch { session.usb.attached.collect { if (it == null) declinedUsb.value = null } }
    }

    /** L'utilisateur accepte : tout passe par le câble. */
    fun acceptUsb() {
        val d = session.usb.attached.value ?: return
        viewModelScope.launch { if (!session.connectUsb(d)) _messages.tryEmit(str(R.string.usb_denied)) }
    }

    fun declineUsb() { declinedUsb.value = session.usb.attached.value?.deviceName }

    /** Application ouverte par le branchement du boîtier (filtre USB du manifeste). */
    fun onUsbAttached(device: android.hardware.usb.UsbDevice) {
        declinedUsb.value = null
        session.usb.onAttached(device)
    }

    private val nearby = MutableStateFlow<List<dev.zremote.app.ui.NearbyNetwork>?>(null)
    private val scanning = MutableStateFlow(false)
    private val scanIssue = MutableStateFlow<String?>(null)

    val connectUi: StateFlow<ConnectUi> = combine(combine(session.settings, controller.state, ::Pair), usbCamera, combine(nearby, scanIssue, ::Pair), scanning, session.connectLog) { (s, st), usb, (near, issue), scan, log ->
        ConnectUi(s.ssid, s.host, st is ControllerState.Connecting, (st as? ControllerState.Failed)?.cause?.let(::describe), usb,
            routerMode = s.routerMode, nearby = near, scanning = scan, savedKey = session.hasKey(s.ssid), log = log, scanIssue = issue)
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

    private val crash get() = getApplication<ZRemoteApp>().crashReporter
    private val diagnostic = MutableStateFlow(DiagnosticUi())
    private val ble = MutableStateFlow(BleUi())
    private val bleScanner by lazy { BleScanner(getApplication()) }

    private fun refreshDiagnostic() {
        val s = crash.stats
        diagnostic.update { it.copy(version = BuildConfig.VERSION_NAME, sessions = s.sessions, crashes = s.crashes, crashFreeRate = s.crashFreeRate, reports = crash.reports().size) }
    }

    private val pro = combine(controller.recording, studioUi, camerasUi, session.lut) { r, st, c, l -> Pro(r, st, c, l?.title?.ifBlank { "LUT" }) }
    private val finish = combine(diagnostic, ble, controller.control) { d, b, c -> Triple(d, b, c) }
    private val extrasAndPro = combine(extras, pro, finish) { a, b, c -> Triple(a, b, c) }

    val cameraUi: StateFlow<CameraUi> = combine(controller.state, controller.properties, local, session.settings, extrasAndPro) { st, props, l, s, (ex, p, fin) ->
        val (seq, presets, items) = ex
        CameraUi(
            status = st, properties = props, shutterCode = controller.shutterCode, frame = l.frame, overlay = l.overlay,
            histogram = l.histogram?.takeIf { s.histogram }, advice = dev.zremote.camera.ExposureAdvisor.advise(l.histogram, props), assists = Assists(s.histogram, s.peaking, s.zebra, s.falseColor, s.lutOn), fps = l.fps,
            liveViewOn = l.liveViewOn, level = s.level, handling = s.handling, focus = l.focus, af = l.af, demo = session.demoActive, usb = session.link.value == Link.USB, lastCaptureMs = l.lastCaptureMs, lastShot = l.lastShot, capturing = l.capturing,
            looks = s.looks, original = l.original, lookBusy = l.lookBusy,
            sequence = seq, presets = presets, autoTransfer = s.autoTransfer,
            pendingTransfers = items.count { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING },
            recordingSince = p.recording, studio = p.studio, extras = p.cameras, lutName = p.lutName,
            diagnostic = fin.first, ble = fin.second, phonePriority = s.phonePriority, control = fin.third,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, CameraUi())

    private val albumUi = combine(albumFiles, local.map { it.lookBusy }.distinctUntilChanged()) { a, b -> a to b }

    private val groupedHandles = combine(galleryHandles, stackGroups) { h, g -> StackStore.group(h, g) }

    val galleryUi: StateFlow<GalleryUi> = combine(groupedHandles, galleryError, session.transfers.items, session.settings, albumUi) { (h, stacks), e, items, s, (files, busy) ->
        val versions = LookAlbum.versions(files).groupBy({ it.key }) { v ->
            LookVersion(v.id, v.look, if (v.look == FUSION) str(R.string.stack_fusion_version) else s.looks.all.firstOrNull { it.id == v.look }?.name?.toString() ?: v.look)
        }
        GalleryUi(h, e, items.reversed(), s.autoTransfer, versions, s.looks, busy, stacks)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, GalleryUi())

    init {
        refreshDiagnostic()
        viewModelScope.launch(Dispatchers.IO) { stackGroups.value = stackStore.load() }
        // Priorité au téléphone demandée mais refusée (ou inconnue) du boîtier : le dire une fois par connexion
        viewModelScope.launch {
            controller.state.filterIsInstance<ControllerState.Connected>().distinctUntilChanged { a, b -> a.session == b.session }.collect {
                if (session.settings.value.phonePriority && controller.control.value == null) _messages.tryEmit(str(R.string.control_refused))
            }
        }
        viewModelScope.launch {
            controller.notices.collect { n ->
                when (n) {
                    is CameraNotice.Warning -> _messages.tryEmit(n.message)
                    is CameraNotice.ObjectRemoved -> {
                        galleryHandles.update { it?.minus(n.handle) }; thumbs.remove(n.handle); previews.remove(n.handle)
                        local.update { if (it.lastHandle == n.handle) it.copy(lastShot = null, lastHandle = null) else it }
                    }
                    is CameraNotice.ObjectAdded -> {
                        local.update { it.copy(lastHandle = n.handle) }
                        // Galerie ouverte : la nouvelle vue y paraît aussitôt
                        galleryHandles.update { l -> if (l == null || n.handle in l) l else listOf(n.handle) + l }   // la plus récente en tête
                        lookShot(n.handle)
                        // Vignette de la dernière prise, à côté du déclencheur
                        launch { thumbnail(n.handle)?.let { b -> local.update { if (it.lastHandle == n.handle) it.copy(lastShot = b) else it } } }
                    }
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            combine(liveViewVisible, local, controller.state, screen) { visible, l, st, sc ->
                visible && sc == Screen.CAMERA && l.liveViewOn && (st is ControllerState.Connected || st is ControllerState.Reconnecting)
            }.distinctUntilChanged().collectLatest { active ->
                if (!active) { local.update { it.copy(frame = null, original = null, overlay = null, histogram = null, fps = 0.0, af = null) }; return@collectLatest }
                var last = 0L
                controller.liveView().collect { f ->
                    val assists = session.settings.value.let { Assists(it.histogram, it.peaking, it.zebra, it.falseColor, it.lutOn && session.lut.value != null) }
                    val analyzed = withContext(Dispatchers.Default) { decode(f.jpeg, assists) } ?: return@collect
                    val now = System.nanoTime()
                    val inst = if (last == 0L) 0.0 else 1e9 / (now - last)
                    last = now
                    local.update {
                        it.copy(frame = analyzed.frame, original = analyzed.original, overlay = analyzed.overlay, histogram = analyzed.histogram, af = f.af,
                            fps = if (it.fps == 0.0) inst else it.fps * 0.85 + inst * 0.15)
                    }
                }
            }
        }
    }

    private class Analyzed(val frame: ImageBitmap, val overlay: ImageBitmap?, val histogram: Histogram?, val original: ImageBitmap? = null)

    /** Numéro d'image de visée : renouvelle le grain des looks. */
    private var frameNo = 0

    /**
     * Décode l'image de visée, applique look, fausses couleurs ou LUT, et calcule les aides et l'histogramme sur une
     * version réduite (320 px de large) : sur le GPU si possible, sinon sur le CPU.
     */
    private fun decode(jpeg: ByteArray, assists: Assists): Analyzed? {
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return null
        lastLive = bmp
        val looks = session.settings.value.looks
        val lut = session.lut.value
        // GPU : une seule copie de l'image, puis image affichée (look, fausses couleurs ou LUT) en pleine définition,
        // aides et image de l'histogramme en 320 px ; sinon calcul CPU ci-dessous
        if (LookGpu.available) {
            val mode = when {
                assists.falseColor -> LookGpu.FALSE_COLOR
                assists.lut && lut != null -> LookGpu.CUBE
                looks.active -> LookGpu.LOOK
                else -> LookGpu.NONE
            }
            val g = runCatching {
                LookImaging.live(bmp, looks.params, looks.k() / 100f, frameNo, mode, if (mode == LookGpu.CUBE) lut else null,
                    assists.peaking?.threshold, if (assists.zebra) 245 else null)
            }.getOrNull()
            if (g != null) {
                if (mode == LookGpu.LOOK) frameNo++
                val f = g.frame
                return Analyzed((f ?: bmp).asImageBitmap(), g.overlay?.asImageBitmap(), ImageAnalysis.histogram(g.small),
                    original = if (mode == LookGpu.LOOK && f != null) bmp.asImageBitmap() else null)
            }
        }
        val w = 320
        val h = (bmp.height * w / bmp.width).coerceAtLeast(1)
        val small = bmp.scale(w, h)
        val px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
        // Fausses couleurs ou LUT : remplacent l'image affichée ; histogramme et calques restent calculés sur l'image réelle
        val shown = when {
            assists.falseColor -> FalseColor.apply(px)
            assists.lut && lut != null -> lut.apply(px)
            else -> null
        }?.let { Bitmap.createBitmap(it, w, h, Bitmap.Config.ARGB_8888) }
        // Histogramme toujours calculé : il nourrit la suggestion d'exposition, même sans l'aide affichée
        val hist = ImageAnalysis.histogram(px)
        val ov = if (assists.peaking == null && !assists.zebra) null else ImageAnalysis.overlay(px, w, h, peaking = assists.peaking, zebraThreshold = if (assists.zebra) 245 else null)
            ?.let { Bitmap.createBitmap(it, w, h, Bitmap.Config.ARGB_8888).asImageBitmap() }
        // Look : rendu sur l'image de visée entière ; l'original reste disponible (avant · après, appui long)
        val look = if (shown == null && looks.active) runCatching { LookImaging.render(bmp, looks.params, looks.k() / 100f, frameNo++) }.getOrNull() else null
        return Analyzed((shown ?: look ?: bmp).asImageBitmap(), ov, hist, original = if (look != null) bmp.asImageBitmap() else null)
    }

    fun connect(r: dev.zremote.app.ui.WifiRequest) = session.connect(r.ssid, r.host, r.passphrase, r.routerMode)

    fun forgetCamera() { nearby.value = null; session.forgetCamera() }

    /** Recherche des réseaux Wi-Fi alentour (permission déjà accordée ou refusée : liste vide). */
    /** [onEmpty] : appelé si rien n'est trouvé (Android 13+ : certains constructeurs exigent alors la localisation). */
    fun scanWifi(onEmpty: (() -> Unit)? = null) {
        if (scanning.value) return
        scanning.value = true
        viewModelScope.launch {
            try {
                nearby.value = dev.zremote.app.ui.NearbyNetwork.sorted(session.nearbyNetworks())
                scanIssue.value = when (session.scanIssue) {
                    WifiConnector.ScanIssue.PERMISSION -> str(R.string.scan_permission)
                    WifiConnector.ScanIssue.LOCATION_OFF -> str(R.string.scan_location)
                    WifiConnector.ScanIssue.WIFI_OFF -> str(R.string.scan_wifi_off)
                    else -> null
                }
            } finally { scanning.value = false }
            if (nearby.value.isNullOrEmpty()) onEmpty?.invoke()
        }
    }

    fun startDemo() = session.startDemo()

    fun setLiveViewVisible(visible: Boolean) { liveViewVisible.value = visible }

    val isConnected get() = controller.state.value is ControllerState.Connected

    override fun capture() = capture(autofocus = true)

    override fun capture(autofocus: Boolean) {
        if (local.value.capturing || session.runner.isRunning) return
        launchAction(str(R.string.act_capture)) {
            local.update { it.copy(capturing = true) }
            try {
                val t = controller.capture(autofocus)
                local.update { it.copy(lastCaptureMs = t.commandMs) }
            } finally {
                local.update { it.copy(capturing = false) }
            }
        }
    }

    override fun focusAt(nx: Float, ny: Float) {
        // Suivi en cours : toucher le sujet suivi l'arrête ; ailleurs, le suivi repart sur le nouveau point
        val f = local.value.focus
        val wasTracking = trackJob?.isActive == true
        stopTracking()
        if (wasTracking && f != null && f.state == FocusState.TRACKING && kotlin.math.hypot(f.nx - nx, f.ny - ny) < .07f) {
            local.update { if (it.focus?.id == f.id) it.copy(focus = null) else it }
            return
        }
        val snap = dev.zremote.camera.Focus.snapshot(controller.properties.value)
        val area = snap.area
        if ((area == AfArea.TRACKING_3D || area == AfArea.SUBJECT_TRACKING) && snap.servo != AfServo.SINGLE && snap.servo != AfServo.MANUAL
            && lastLive != null) { startTracking(nx, ny, area); return }
        val mark = FocusMark(nx, ny, FocusState.PENDING, System.nanoTime())
        local.update { it.copy(focus = mark) }
        launchAction(str(R.string.act_focus)) {
            val ok = try { controller.focusAt(nx, ny) } catch (t: Throwable) { local.update { it.copy(focus = null) }; throw t }
            local.update { if (it.focus?.id == mark.id) it.copy(focus = mark.copy(state = if (ok) FocusState.OK else FocusState.FAILED)) else it }
            delay(1_500)
            local.update { if (it.focus?.id == mark.id) it.copy(focus = null) else it }
        }
    }

    override fun setServo(servo: AfServo) = launchAction(str(R.string.act_focus_settings)) { controller.setServo(servo) }
    override fun setAfArea(area: AfArea) = launchAction(str(R.string.act_focus_settings)) { controller.setAfArea(area) }
    override fun setSubject(subject: AfSubject) = launchAction(str(R.string.act_focus_settings)) { controller.setSubject(subject) }

    override fun autofocusNow() {
        val mark = FocusMark(local.value.af?.cx ?: 0.5f, local.value.af?.cy ?: 0.5f, FocusState.PENDING, System.nanoTime())
        local.update { it.copy(focus = mark) }
        launchAction(str(R.string.act_focus)) {
            val ok = try { controller.autofocus() } catch (t: Throwable) { local.update { it.copy(focus = null) }; throw t }
            local.update { if (it.focus?.id == mark.id) it.copy(focus = mark.copy(state = if (ok) FocusState.OK else FocusState.FAILED)) else it }
            delay(1_500)
            local.update { if (it.focus?.id == mark.id) it.copy(focus = null) else it }
        }
    }

    override fun manualFocus(steps: Int) = launchAction(str(R.string.act_focus)) {
        if (!controller.manualFocus(steps)) _messages.tryEmit(str(if (steps > 0) R.string.mf_limit_far else R.string.mf_limit_near))
    }

    override fun step(code: Int, delta: Int) = launchAction(str(R.string.act_setting)) { controller.step(code, delta) }
    override fun set(code: Int, value: PtpValue) = launchAction(str(R.string.act_setting)) { controller.setProperty(code, value) }
    override fun applyScene(scene: Scene) = launchAction(scene.name) { _messages.tryEmit(controller.applyScene(scene).summary()) }
    override fun setLevel(level: UiLevel) = session.updateSettings { it.copy(level = level) }
    override fun setHandling(handling: Handling) = session.updateSettings { it.copy(handling = handling) }

    override fun focusAndCapture(nx: Float, ny: Float) {
        if (local.value.capturing || session.runner.isRunning) return
        val mark = FocusMark(nx, ny, FocusState.PENDING, System.nanoTime())
        local.update { it.copy(focus = mark, capturing = true) }
        launchAction(str(R.string.act_capture)) {
            try {
                val ok = controller.focusAt(nx, ny)
                local.update { if (it.focus?.id == mark.id) it.copy(focus = mark.copy(state = if (ok) FocusState.OK else FocusState.FAILED)) else it }
                // Le point est fait à l'endroit touché : la vue part sans nouvelle mise au point
                val t = controller.capture(false)
                local.update { it.copy(lastCaptureMs = t.commandMs) }
            } finally {
                local.update { it.copy(capturing = false, focus = if (it.focus?.id == mark.id) null else it.focus) }
            }
        }
    }
    // --- Looks ---

    private fun updateLooks(f: (dev.zremote.app.ui.LookState) -> dev.zremote.app.ui.LookState) = session.updateSettings { it.copy(looks = f(it.looks)) }

    override fun setLook(id: String) = updateLooks { it.copy(current = id, edit = null) }
    override fun setLookIntensity(id: String, percent: Int) = updateLooks { it.copy(intensity = it.intensity + (id to percent.coerceIn(0, 100))) }
    override fun editLook(params: LookParams?) = updateLooks { it.copy(edit = params?.takeIf { p -> p != it.base() }) }

    private var trackJob: kotlinx.coroutines.Job? = null

    private fun stopTracking() { trackJob?.cancel(); trackJob = null }

    /**
     * Suivi 3D / suivi du sujet à distance : le boîtier ne suit le sujet que tant que l'AF est maintenu (AF-ON), ce que
     * PTP ne permet pas. L'appli suit donc le sujet sur la visée et y replace le collimateur, puis relance l'AF, quatre
     * fois par seconde au plus. S'arrête si le sujet est perdu (1,5 s), si la zone AF ou l'asservissement change, ou au
     * toucher du sujet.
     */
    private fun startTracking(nx: Float, ny: Float, area: AfArea) {
        val id = System.nanoTime()
        local.update { it.copy(focus = FocusMark(nx, ny, FocusState.TRACKING, id)) }
        trackJob = viewModelScope.launch {
            val tracker = dev.zremote.camera.SubjectTracker()
            var src = lastLive ?: return@launch
            val first = withContext(Dispatchers.Default) { LookImaging.luma(src) }
            if (first == null || !tracker.start(first, nx, ny)) { local.update { if (it.focus?.id == id) it.copy(focus = null) else it }; return@launch }
            val target = MutableStateFlow(nx to ny)
            // Le boîtier refait le point sur la position suivie
            val focuser = launch {
                while (true) {
                    val (x, y) = target.value
                    try { controller.focusAt(x, y) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
                    delay(250)
                }
            }
            var lost = false
            try {
                var lostAt = 0L; var seen = System.currentTimeMillis()
                while (true) {
                    delay(30)
                    val now = System.currentTimeMillis()
                    val b = lastLive
                    if (b == null || b === src) { if (now - seen > 3_000) break; continue }
                    src = b; seen = now
                    val s = dev.zremote.camera.Focus.snapshot(controller.properties.value)
                    if (s.area != area || s.servo == AfServo.SINGLE || s.servo == AfServo.MANUAL) break
                    val img = withContext(Dispatchers.Default) { LookImaging.luma(b) } ?: continue
                    val hit = withContext(Dispatchers.Default) { tracker.update(img) }
                    if (hit == null) {
                        if (lostAt == 0L) lostAt = now else if (now - lostAt > 1_500) { lost = true; break }
                        continue
                    }
                    lostAt = 0L
                    target.value = hit.nx to hit.ny
                    local.update { if (it.focus?.id == id) it.copy(focus = FocusMark(hit.nx, hit.ny, FocusState.TRACKING, id)) else it }
                }
            } finally {
                focuser.cancel()
                local.update { if (it.focus?.id == id) it.copy(focus = if (lost) it.focus.copy(state = FocusState.FAILED) else null) else it }
            }
            if (lost) {
                _messages.tryEmit(str(R.string.track_lost))
                delay(1_200)
                local.update { if (it.focus?.id == id) it.copy(focus = null) else it }
            }
        }
    }

    /** Dernière image de visée (originale), pour la pipette de la couleur partielle. */
    @Volatile private var lastLive: Bitmap? = null

    override fun pickLookColor(nx: Float, ny: Float) {
        val bmp = lastLive ?: return
        val hue = LookImaging.hueAt(bmp, nx, ny) ?: run { _messages.tryEmit(str(R.string.look_pick_neutral)); return }
        updateLooks { s -> if (s.edit != null) s.copy(edit = s.edit.copy(pcH = hue)) else s.copy(pick = s.pick + (s.current to hue)) }
        _messages.tryEmit(str(R.string.look_pick_done))
    }
    override fun setKeepOriginal(keep: Boolean) = updateLooks { it.copy(keepOriginal = keep) }

    override fun saveLookAs(params: LookParams) {
        val st = session.settings.value.looks
        val n = generateSequence(1) { it + 1 }.first { k -> st.custom.none { it.id == "c$k" } }
        val name = str(R.string.look_custom_name, n)
        val look = Look("c$n", Txt(name, name), Txt("", ""), params, custom = true)
        updateLooks { it.copy(custom = it.custom + look, current = look.id, edit = null, intensity = it.intensity + (look.id to 100)) }
        _messages.tryEmit(str(R.string.look_created, name))
    }

    override fun pickAmbiance() { fileRequests.tryEmit(FileRequest.PickImage) }

    /** Photo de référence choisie : sa mesure d'ambiance devient un look personnel « Ambiance n », choisi aussitôt. */
    fun onAmbianceImage(uri: android.net.Uri) {
        viewModelScope.launch {
            val stats = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= 256) sample *= 2
                    val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
                        ?: error(str(R.string.look_ambiance_unreadable))
                    LookImaging.stats(bmp).also { bmp.recycle() }
                }
            }
            stats.onSuccess { addAmbiance(it) }.onFailure { _messages.tryEmit(str(R.string.look_failed, it.message ?: it.javaClass.simpleName)) }
        }
    }

    internal fun addAmbiance(ref: dev.zremote.camera.LookStats) {
        val st = session.settings.value.looks
        val n = generateSequence(1) { it + 1 }.first { k -> st.custom.none { it.id == "a$k" } }
        val name = str(R.string.look_ambiance_name, n)
        val look = Look("a$n", Txt(name, name), Txt("", ""), LookParams(grain = .02f, ref = ref), custom = true)
        updateLooks { it.copy(custom = it.custom + look, current = look.id, edit = null, intensity = it.intensity + (look.id to 100)) }
        _messages.tryEmit(str(R.string.look_created, name))
    }

    override fun deleteLook(id: String) = updateLooks { s ->
        s.copy(custom = s.custom.filterNot { it.id == id }, intensity = s.intensity - id,
            current = if (s.current == id) dev.zremote.camera.Looks.NATURAL else s.current, edit = if (s.current == id) null else s.edit)
    }

    /** Original de la dernière prise rendue au look (gardé pour changer de look après coup sans le rapatrier à nouveau). */
    private class Shot(val handle: Int, val info: ObjectInfo, val bytes: ByteArray)
    @Volatile private var lastSource: Shot? = null
    @Volatile private var lastJpegAt = 0L

    /** Source pleine définition d'une prise : le JPEG ; pour un RAW seul, l'aperçu qu'il contient. */
    private suspend fun shotSource(handle: Int, info: ObjectInfo): Shot {
        lastSource?.takeIf { it.handle == handle }?.let { return it }
        val bytes = if (info.format == ObjectFormat.JPEG) withContext(Dispatchers.IO) { fullFile(handle, info).readBytes() }
        else controller.preview(handle)
        return Shot(handle, info, bytes).also { lastSource = it }
    }

    /** Rend [shot] au look et l'enregistre dans l'album ; avec [keepOriginal], l'original l'accompagne (s'il n'est pas déjà rapatrié). */
    private suspend fun saveLooked(shot: Shot, look: Look, params: LookParams, k: Float, keepOriginal: Boolean) {
        local.update { it.copy(lookBusy = it.lookBusy + 1) }
        try {
            val out = withContext(Dispatchers.Default) { LookImaging.renderJpeg(shot.bytes, params, k) }
            withContext(Dispatchers.IO) {
                album.save(LookAlbum.name(shot.info.filename, look.id), out)
                val jpeg = shot.info.format == ObjectFormat.JPEG
                if (keepOriginal && jpeg && !session.transfers.accepts(session.settings.value.autoTransfer, shot.info)) {
                    album.save(shot.info.filename, shot.bytes)
                }
            }
            reloadAlbum()
            _messages.tryEmit(str(R.string.look_saved, look.name.toString()))
        } finally {
            local.update { it.copy(lookBusy = it.lookBusy - 1) }
        }
    }

    /**
     * Nouvelle vue sur la carte avec un look actif : rapatriement, rendu pleine définition, enregistrement.
     * RAW + JPEG : seul le JPEG sert ; un RAW seul (pas de JPEG jumeau dans les 2,5 s) est rendu depuis son aperçu.
     */
    private fun lookShot(handle: Int) {
        val st = session.settings.value.looks
        if (!st.active) return
        val look = st.look(); val params = st.params; val k = st.k() / 100f
        viewModelScope.launch {
            try {
                val info = controller.objectInfo(handle)
                when (ObjectFormat.extension(info.format, info.filename)) {
                    "jpg", "jpeg" -> lastJpegAt = System.currentTimeMillis()
                    "nef", "nrw" -> { val t0 = System.currentTimeMillis(); delay(2_500); if (lastJpegAt >= t0 - 1_000) return@launch }
                    else -> return@launch
                }
                saveLooked(shotSource(handle, info), look, params, k, st.keepOriginal)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                _messages.tryEmit(str(R.string.look_failed, describe(t)))
            }
        }
    }

    override fun saveShotWithLook(id: String) {
        addLook(lastSource?.handle ?: local.value.lastHandle ?: return, id)
    }

    override fun saveShotWithLookAs(id: String, params: LookParams, k: Float) {
        addLookWith(lastSource?.handle ?: local.value.lastHandle ?: return, id, params, k)
    }

    /** Version au look [look] rendue avec une recette retouchée après la prise (le look lui-même ne change pas). */
    override fun addLookWith(handle: Int, look: String, params: LookParams, k: Float) {
        val l = session.settings.value.looks.look(look)
        if (params.neutral || k <= 0f) return
        launchAction(str(R.string.look_review_save)) {
            val info = controller.objectInfo(handle)
            saveLooked(shotSource(handle, info), l, params, k, keepOriginal = false)
        }
    }

    /** Nouvelle version d'une prise au look [id] (recette retouchée comprise s'il est en cours), rendue depuis l'original. */
    override fun addLook(handle: Int, look: String) {
        val st = session.settings.value.looks
        val l = st.look(look)
        if (l.id == dev.zremote.camera.Looks.NATURAL) return
        val params = if (l.id == st.current) st.params else st.base(l.id)
        launchAction(str(R.string.look_review_save)) {
            val info = controller.objectInfo(handle)
            saveLooked(shotSource(handle, info), l, params, st.k(l.id) / 100f, keepOriginal = false)
        }
    }

    /** Relit l'album du téléphone (versions au look). */
    private suspend fun reloadAlbum() {
        albumFiles.value = withContext(Dispatchers.IO) { runCatching { album.list() }.getOrDefault(albumFiles.value) }
    }

    // --- Pleine définition au zoom : fichiers JPEG de la carte rapatriés en cache, décodés par zones ---

    private val fullDir by lazy { java.io.File(getApplication<Application>().cacheDir, "full").apply { mkdirs() } }
    private val hdLock = kotlinx.coroutines.sync.Mutex()
    private val decoders = object : LruCache<dev.zremote.app.ui.HdSource, android.graphics.BitmapRegionDecoder>(2) {
        override fun entryRemoved(evicted: Boolean, key: dev.zremote.app.ui.HdSource, old: android.graphics.BitmapRegionDecoder, new: android.graphics.BitmapRegionDecoder?) {
            if (old !== new) old.recycle()
        }
    }

    /** JPEG complet d'une prise, rapatrié une fois dans le cache (les 8 derniers sont gardés). */
    private suspend fun fullFile(handle: Int, info: ObjectInfo): java.io.File {
        val f = java.io.File(fullDir, "$handle-${info.filename}")
        if (f.length() == info.compressedSize && info.compressedSize > 0) return f.also { it.setLastModified(System.currentTimeMillis()) }
        val tmp = java.io.File(fullDir, f.name + ".part")
        try {
            tmp.outputStream().buffered().use { controller.download(handle, it) }
            check(tmp.renameTo(f)) { "cache" }
        } finally { tmp.delete() }
        fullDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(8)?.forEach { it.delete() }
        return f
    }

    private suspend fun decoder(src: dev.zremote.app.ui.HdSource): android.graphics.BitmapRegionDecoder? {
        decoders[src]?.let { return it }
        val d = withContext(Dispatchers.IO) {
            runCatching {
                when (src) {
                    is dev.zremote.app.ui.HdSource.Card -> {
                        val info = controller.objectInfo(src.handle)
                        if (info.format != ObjectFormat.JPEG) return@runCatching null
                        regionDecoder(fullFile(src.handle, info).inputStream())
                    }
                    is dev.zremote.app.ui.HdSource.Version -> album.open(src.id)?.let(::regionDecoder)
                }
            }.getOrNull()
        } ?: return null
        decoders.put(src, d)
        return d
    }

    @Suppress("DEPRECATION")
    private fun regionDecoder(input: java.io.InputStream): android.graphics.BitmapRegionDecoder? = input.use {
        if (android.os.Build.VERSION.SDK_INT >= 31) android.graphics.BitmapRegionDecoder.newInstance(it)
        else android.graphics.BitmapRegionDecoder.newInstance(it, false)
    }

    override suspend fun hdSize(src: dev.zremote.app.ui.HdSource): androidx.compose.ui.unit.IntSize? = hdLock.withLock {
        decoder(src)?.let { androidx.compose.ui.unit.IntSize(it.width, it.height) }
    }

    override suspend fun hdRegion(src: dev.zremote.app.ui.HdSource, region: android.graphics.Rect, sample: Int): ImageBitmap? = hdLock.withLock {
        val d = decoder(src) ?: return@withLock null
        withContext(Dispatchers.Default) {
            runCatching { d.decodeRegion(region, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap() }.getOrNull()
        }
    }

    override suspend fun versionImage(version: LookVersion, max: Int): ImageBitmap? {
        val key = "${version.id}/$max"
        return versionImages[key] ?: withContext(Dispatchers.IO) { runCatching { album.image(version.id, max)?.asImageBitmap() }.getOrNull() }
            ?.also { versionImages.put(key, it) }
    }

    override fun deleteVersion(version: LookVersion) {
        launchAction(str(R.string.gallery_delete)) {
            hdLock.withLock { decoders.remove(dev.zremote.app.ui.HdSource.Version(version.id)) }
            val ok = withContext(Dispatchers.IO) { album.delete(version.id) }
            versionImages.snapshot().keys.filter { it.startsWith("${version.id}/") }.forEach { versionImages.remove(it) }
            reloadAlbum()
            _messages.tryEmit(str(if (ok) R.string.version_deleted else R.string.version_delete_failed, version.name))
        }
    }

    override fun toggleLiveView() = local.update { it.copy(liveViewOn = !it.liveViewOn) }
    override fun setAssists(assists: Assists) {
        if (assists.lut && session.lut.value == null) { importLut(); return }
        session.updateSettings { it.copy(histogram = assists.histogram, peaking = assists.peaking, zebra = assists.zebra, falseColor = assists.falseColor, lutOn = assists.lut) }
    }
    override fun disconnect() { viewModelScope.launch { session.disconnect() } }

    // --- Séquences ---

    private fun startSequence(title: String, block: suspend (update: (SequenceStatus.Running) -> Unit) -> String) {
        if (!session.runner.start(title, block)) _messages.tryEmit(str(R.string.seq_busy))
    }

    override fun startSelfTimer(seconds: Int) = startSequence(str(R.string.seq_self_timer)) { update ->
        for (s in seconds downTo 1) { update(SequenceStatus.Running(str(R.string.seq_self_timer), str(R.string.seq_self_timer_in, s))); delay(1_000) }
        val t = controller.capture()
        str(R.string.seq_photo_taken, t.commandMs.toInt())
    }

    override fun startInterval(plan: IntervalPlan) {
        plan.validate()?.let { _messages.tryEmit(it); return }
        val fmt = DateFormat.getTimeInstance(DateFormat.MEDIUM)
        startSequence(str(R.string.seq_timelapse)) { update ->
            val r = Intervalometer(plan, controller.shotTarget()).run { p ->
                val pos = "${p.done + p.missed}/${p.total ?: "∞"}"
                val next = p.nextShotAtMs?.let { str(R.string.seq_next_at, fmt.format(Date(it))) } ?: ""
                val missed = if (p.missed > 0) str(R.string.seq_missed, p.missed) else ""
                update(SequenceStatus.Running(str(R.string.seq_timelapse), str(R.string.seq_shot_pos, pos) + next + missed, p.done + p.missed, p.total))
            }
            str(R.string.seq_timelapse_done, r.done, r.missed) + (r.errors.lastOrNull()?.let { " — $it" } ?: "")
        }
    }

    override fun startBracket(plan: BracketPlan) {
        plan.validate()?.let { _messages.tryEmit(it); return }
        startSequence(str(R.string.seq_bracketing)) { update ->
            controller.bracket(plan) { i, n -> update(SequenceStatus.Running(str(R.string.seq_bracketing), str(R.string.seq_shot_n, i + 1, n), i, n)) }.summary()
        }
    }

    override fun startLongExposure(seconds: Int) {
        if (seconds < 1) { _messages.tryEmit(str(R.string.seq_min_duration)); return }
        startSequence(str(R.string.seq_long_exposure)) { update ->
            coroutineScope {
                val ticker = launch {
                    for (s in 0..seconds) { update(SequenceStatus.Running(str(R.string.seq_long_exposure), "$s / $seconds s", s, seconds)); delay(1_000) }
                }
                try { controller.longExposure(seconds * 1_000L) } finally { ticker.cancel() }
            }
            str(R.string.seq_long_exposure_done, seconds)
        }
    }

    /** Arrêt demandé de la rafale : elle finit sa vue en cours et se clôt normalement (pas d'échec affiché). */
    private val burstStop = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun startBurst() {
        burstStop.set(false)
        val title = str(R.string.seq_burst)
        startSequence(title) { update ->
            var n = 0
            // Mise au point à la première vue, puis cadence maximale ; plafond de sécurité (carte, batterie)
            while (!burstStop.get() && n < BURST_MAX) {
                controller.capture(autofocus = n == 0)
                n++
                update(SequenceStatus.Running(title, str(R.string.seq_burst_n, n), n))
            }
            plural(R.plurals.seq_script_done, n, n)
        }
    }

    override fun cancelSequence() {
        if ((session.runner.status.value as? SequenceStatus.Running)?.title == str(R.string.seq_burst)) burstStop.set(true) else session.runner.cancel()
    }
    override fun dismissSequence() = session.runner.dismiss()

    // --- Presets ---

    override fun savePreset(name: String) {
        if (name.isBlank()) { _messages.tryEmit(str(R.string.preset_name_needed)); return }
        runCatching { session.presets.put(controller.capturePreset(name)) }
            .onSuccess { _messages.tryEmit(str(R.string.preset_saved, name.trim())) }
            .onFailure { _messages.tryEmit(it.message ?: str(R.string.preset_save_failed)) }
    }

    override fun applyPreset(preset: Preset) = launchAction(preset.name) { _messages.tryEmit(controller.applyPreset(preset).summary()) }
    override fun deletePreset(name: String) = session.presets.delete(name)
    override fun importPresets() { fileRequests.tryEmit(FileRequest.Import(ImportKind.PRESETS)) }
    override fun exportPresets() { fileRequests.tryEmit(FileRequest.Export("zremote-presets.json", "application/json", session.presets.export())) }

    /** Contenu choisi par l'utilisateur dans le sélecteur de fichiers. */
    fun onImported(kind: ImportKind, text: String) {
        when (kind) {
            ImportKind.PRESETS -> runCatching { session.presets.import(text) }
                .onSuccess { _messages.tryEmit(plural(R.plurals.presets_imported, it, it)) }.onFailure { _messages.tryEmit(it.message ?: str(R.string.import_failed)) }
            ImportKind.LUT -> runCatching { CubeLut.parse(text) }
                .onSuccess { session.lut.value = it; session.updateSettings { s -> s.copy(lutOn = true, falseColor = false) }; _messages.tryEmit(str(R.string.lut_loaded, it.title.ifBlank { str(R.string.untitled) }, it.size)) }
                .onFailure { _messages.tryEmit(it.message ?: str(R.string.lut_unreadable)) }
            ImportKind.SCRIPT -> runCatching { ScriptCodec.decode(text) }
                .onSuccess { startScript(it) }.onFailure { _messages.tryEmit(it.message ?: str(R.string.script_unreadable)) }
            ImportKind.CONFIG -> launchAction(str(R.string.act_restore)) {
                _messages.tryEmit(controller.restoreConfig(ConfigBackup.decode(text)).summary())
            }
        }
    }

    // --- Pro ---

    override fun toggleRecording() = launchAction(str(R.string.act_video)) {
        if (controller.recording.value != null) controller.stopRecording() else controller.startRecording()
    }

    override fun importLut() { fileRequests.tryEmit(FileRequest.Import(ImportKind.LUT)) }

    override fun startFocusStack(plan: FocusStackPlan) {
        plan.validate()?.let { _messages.tryEmit(it); return }
        startSequence(str(R.string.seq_focus_stack)) { update ->
            // Vues de l'empilement, d'après les fichiers que le boîtier annonce
            val handles = java.util.Collections.synchronizedList(mutableListOf<Int>())
            val watch = viewModelScope.launch {
                controller.notices.collect { n -> if (n is dev.zremote.camera.CameraNotice.ObjectAdded) handles += n.handle }
            }
            val report = try {
                controller.focusStack(plan) { i, n -> update(SequenceStatus.Running(str(R.string.seq_focus_stack), str(R.string.seq_shot_n, i + 1, n), i, n)) }
            } finally {
                delay(1_500) // annonce de la dernière vue
                watch.cancel()
            }
            report.summary() + if (report.frames >= 2) fuseStack(handles.toList(), update) else ""
        }
    }

    /**
     * Fusion de l'empilement sur le téléphone : JPEG de chaque vue (RAW + JPEG : le JPEG ; RAW seul : son aperçu), réduit
     * à [FUSE_PX] px au plus, aligné et fusionné vue par vue ; l'image est enregistrée comme version de la première vue.
     * Mémoire insuffisante : nouvel essai à demi-définition.
     */
    private suspend fun fuseStack(handles: List<Int>, update: (SequenceStatus.Running) -> Unit): String = try {
        val infos = handles.distinct().map { it to controller.objectInfo(it) }
        val jpegs = infos.filter { it.second.format == ObjectFormat.JPEG }
        val use = jpegs.takeIf { it.size >= 2 } ?: infos.filter { ObjectFormat.extension(it.second.format, it.second.filename) in setOf("nef", "nrw") }
        if (use.size < 2) "" else {
            // La galerie montrera l'empilement comme une seule photo : la fusion, et chacune de ses vues
            val group = StackGroup(use.first().first, use.first().second.filename, use.map { it.first }, infos.map { it.first })
            stackGroups.update { l -> listOf(group) + l.filter { it.lead != group.lead } }
            withContext(Dispatchers.IO) { runCatching { stackStore.save(stackGroups.value) } }
            val (w, h, px) = try { fuse(use, FUSE_PX, update) } catch (_: OutOfMemoryError) { System.gc(); fuse(use, FUSE_PX / 2, update) }
            val bytes = withContext(Dispatchers.Default) {
                val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it); bmp.recycle() }.toByteArray()
            }
            withContext(Dispatchers.IO) { album.save(LookAlbum.name(use.first().second.filename, FUSION), bytes) }
            reloadAlbum()
            str(R.string.stack_fused, String.format(java.util.Locale.ROOT, "%.1f", w * h / 1e6))
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
        str(R.string.stack_fuse_failed, describe(t))
    }

    private suspend fun fuse(use: List<Pair<Int, ObjectInfo>>, maxPx: Int, update: (SequenceStatus.Running) -> Unit): Triple<Int, Int, IntArray> {
        var fusion: dev.zremote.camera.FocusFusion? = null
        for ((i, shot) in use.withIndex()) {
            val (handle, info) = shot
            update(SequenceStatus.Running(str(R.string.seq_focus_stack), str(R.string.stack_fusing, i + 1, use.size), i, use.size))
            val (tw, th, px) = withContext(Dispatchers.IO) {
                val bytes = if (info.format == ObjectFormat.JPEG) null else controller.preview(handle)
                val file = if (bytes == null) fullFile(handle, info) else null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (file != null) BitmapFactory.decodeFile(file.path, bounds) else BitmapFactory.decodeByteArray(bytes, 0, bytes!!.size, bounds)
                val opts = BitmapFactory.Options().apply { inSampleSize = MediaStoreAlbum.sampleFor(bounds.outWidth, bounds.outHeight, maxPx) }
                var bmp = (if (file != null) BitmapFactory.decodeFile(file.path, opts) else BitmapFactory.decodeByteArray(bytes, 0, bytes!!.size, opts))
                    ?: throw java.io.IOException(info.filename)
                val f = fusion
                val tw = f?.w ?: if (maxOf(bmp.width, bmp.height) > maxPx) bmp.width * maxPx / maxOf(bmp.width, bmp.height) else bmp.width
                val th = f?.h ?: if (maxOf(bmp.width, bmp.height) > maxPx) bmp.height * maxPx / maxOf(bmp.width, bmp.height) else bmp.height
                if (bmp.width != tw || bmp.height != th) { val s = bmp.scale(tw, th); bmp.recycle(); bmp = s }
                Triple(tw, th, IntArray(tw * th).also { bmp.getPixels(it, 0, tw, 0, 0, tw, th); bmp.recycle() })
            }
            val f = fusion ?: dev.zremote.camera.FocusFusion(tw, th).also { fusion = it } // dimensions de la première vue
            withContext(Dispatchers.Default) { f.add(px) }
        }
        val f = fusion!!
        return Triple(f.w, f.h, f.result())
    }

    override fun startScript(script: Script) = startSequence(script.name) { update ->
        val shots = ScriptRunner(ScriptEnvironment(controller)).run(script) { p ->
            update(SequenceStatus.Running(script.name, str(R.string.seq_script_step, p.path, p.description), p.shots, null))
        }
        plural(R.plurals.seq_script_done, shots, shots)
    }

    override fun importScript() { fileRequests.tryEmit(FileRequest.Import(ImportKind.SCRIPT)) }

    override fun exportScript(script: Script) {
        fileRequests.tryEmit(FileRequest.Export("${script.name.replace(Regex("[^\\w-]"), "_")}.json", "application/json", ScriptCodec.encode(script)))
    }

    override fun startStudio(form: StudioForm) {
        NamePattern.validate(form.pattern)?.let { _messages.tryEmit(it); return }
        if (form.session.isBlank()) { _messages.tryEmit(str(R.string.studio_name_needed)); return }
        val meta = StudioMeta(form.creator.trim(), form.copyright.trim(), keywords = form.keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() })
        val uploader: Uploader? = when (form.upload) {
            UploadKind.NONE -> null
            UploadKind.FTP -> FtpUploader(form.host.trim(), form.port.toIntOrNull() ?: 21, form.user.ifBlank { "anonymous" }, form.password, form.path)
            UploadKind.SMB -> form.path.trim('/').split('/', limit = 2).let { parts ->
                SmbUploader(form.host.trim(), parts[0], parts.getOrElse(1) { "" }, form.user, form.password, port = form.port.toIntOrNull() ?: 445)
            }
        }
        if (uploader != null && form.host.isBlank()) { _messages.tryEmit(str(R.string.studio_server_needed)); return }
        launchAction(str(R.string.studio)) {
            session.startStudio(StudioConfig(form.session.trim(), form.pattern.trim(), meta, formats = form.formats), uploader)
            _messages.tryEmit(str(R.string.studio_opened, form.session.trim(), NamePattern.sanitize(form.session.trim())))
        }
    }

    override fun reconcileStudio() = launchAction(str(R.string.act_reconcile)) {
        val n = session.reconcileStudio()
        _messages.tryEmit(if (n == 0) str(R.string.reconcile_none) else plural(R.plurals.reconcile_some, n, n))
    }

    /** Clôture : rapprochement, attente des transferts (2 min au plus), puis retour à la galerie du téléphone. */
    override fun stopStudio() = launchAction(str(R.string.studio)) {
        val n = session.reconcileStudio()
        kotlinx.coroutines.withTimeoutOrNull(120_000) {
            session.transfers.items.first { l -> l.none { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING } }
        }
        val files = session.studio.value?.session?.files?.value?.size ?: 0
        session.stopStudio()
        _messages.tryEmit(plural(R.plurals.studio_closed, files, files) + if (n > 0) plural(R.plurals.studio_closed_recovered, n, n) else "")
    }

    override fun retryUploads() { session.studio.value?.uploads?.retryFailed() }

    override fun backupConfig() = launchAction(str(R.string.act_backup)) {
        val b = controller.backupConfig()
        fileRequests.tryEmit(FileRequest.Export("${b.model}-reglages.json", "application/json", b.encode()))
    }

    override fun restoreConfig() { fileRequests.tryEmit(FileRequest.Import(ImportKind.CONFIG)) }

    override fun addCamera(host: String) = session.addExtraCamera(host)
    override fun removeCamera(host: String) { viewModelScope.launch { session.removeExtraCamera(host) } }
    override fun captureAll() = launchAction(str(R.string.act_group)) { _messages.tryEmit(session.group().captureAll().summary()) }

    // --- Diagnostic et Bluetooth ---

    override fun shareDiagnostic() {
        fileRequests.tryEmit(FileRequest.Share("ZRemote — diagnostic", crash.shareText() + "\n\n" + controller.report() + connectLogText()))
    }

    private fun connectLogText() = session.connectLog.value.takeIf { it.isNotEmpty() }
        ?.joinToString("\n", "\n\n${str(R.string.log_title)} (${BuildConfig.VERSION_NAME}, Android ${android.os.Build.VERSION.RELEASE}, ${android.os.Build.MODEL})\n").orEmpty()

    /** Journal de connexion seul, depuis l'écran de connexion (échec). */
    fun shareConnectLog() {
        val s = session.settings.value
        fileRequests.tryEmit(FileRequest.Share("ZRemote — ${str(R.string.log_title)}",
            "${connectUi.value.error.orEmpty()}\nSSID ${s.ssid}, hôte ${s.host}, routeur ${s.routerMode}" + connectLogText()))
    }

    /** Retour au premier plan : reconnexion automatique si le téléphone est sur le Wi-Fi du boîtier retenu. */
    fun autoConnect() { session.autoConnect() }

    fun redoPairing() { session.forgetPairing(); _messages.tryEmit(str(R.string.pair_redo_done)) }

    override fun clearDiagnostic() { crash.clear(); refreshDiagnostic() }

    override fun sendFeedback() {
        fileRequests.tryEmit(FileRequest.Share("ZRemote ${BuildConfig.VERSION_NAME} — feedback", crash.shareText().lineSequence().take(2).joinToString("\n")))
    }

    override fun scanBle() { fileRequests.tryEmit(FileRequest.BlePermissions) }

    override fun checkUpdate() {
        if (diagnostic.value.checkingUpdate) return
        diagnostic.update { it.copy(checkingUpdate = true) }
        viewModelScope.launch {
            val (text, url) = runCatching { UpdateCheck.check(BuildConfig.VERSION_CODE) }.fold(
                { u -> if (u == null) str(R.string.update_none) to null else str(R.string.update_available, u.versionName) to u.apkUrl },
                { e -> str(R.string.update_failed, e.message ?: e.javaClass.simpleName) to null },
            )
            diagnostic.update { it.copy(checkingUpdate = false, update = text, updateUrl = url) }
        }
    }

    override fun openUrl(url: String) { fileRequests.tryEmit(FileRequest.OpenUrl(url)) }

    /** Appelé par l'activité une fois les permissions Bluetooth accordées. */
    fun scanBleGranted() {
        if (ble.value.scanning) return
        ble.value = ble.value.copy(scanning = true, gatt = null)
        viewModelScope.launch {
            runCatching { bleScanner.scan() }
                .onSuccess { list -> ble.value = BleUi(false, list.map { BleDeviceUi(it.address, it.name, it.rssi, NikonBle.payloadHex(it)) }) }
                .onFailure { ble.value = ble.value.copy(scanning = false); _messages.tryEmit(it.message ?: str(R.string.ble_off)) }
        }
    }

    override fun exploreBle(address: String) = launchAction(str(R.string.ble_explore)) {
        val text = bleScanner.explore(address)
        ble.value = ble.value.copy(gatt = text)
        fileRequests.tryEmit(FileRequest.Share("ZRemote — GATT $address", text))
    }

    private fun stateLabel(st: ControllerState) = when (st) {
        is ControllerState.Connected -> st.info.model
        is ControllerState.Connecting -> str(R.string.cam_connecting)
        is ControllerState.Reconnecting -> if (st.standby) str(R.string.cam_standby) else str(R.string.cam_reconnecting, st.attempt, st.maxAttempts)
        is ControllerState.Failed -> str(R.string.cam_failed, st.cause.message ?: "")
        ControllerState.Idle -> str(R.string.cam_disconnected)
    }

    // --- Galerie et transferts ---

    override fun setAutoTransfer(mode: AutoTransfer) = session.updateSettings { it.copy(autoTransfer = mode) }

    override fun setPhonePriority(on: Boolean) = session.updateSettings { it.copy(phonePriority = on) }

    override fun openGallery() { screen.value = Screen.GALLERY; refresh() }

    override fun back() { screen.value = Screen.CAMERA }

    override fun refresh() {
        galleryError.value = null
        viewModelScope.launch { reloadAlbum() }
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
            _messages.tryEmit(str(R.string.transfer_added, info?.filename ?: "#$handle"))
        }
    }

    override fun clearFinished() = session.transfers.clearFinished()

    /** Supprime de la carte ; les fichiers en cours de transfert sont épargnés. */
    override fun delete(handles: List<Int>) {
        val busy = session.transfers.items.value.filter { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING }.map { it.handle }.toSet()
        val targets = handles.filter { it !in busy }
        val spared = handles.size - targets.size
        launchAction(str(R.string.act_delete)) {
            val r = if (targets.isEmpty()) DeleteReport(emptyList(), emptyMap()) else controller.deleteObjects(targets)
            galleryHandles.update { it?.minus(r.deleted.toSet()) }
            r.deleted.forEach { thumbs.remove(it); previews.remove(it) }
            val parts = buildList {
                if (r.deleted.isNotEmpty()) add(plural(R.plurals.deleted_files, r.deleted.size, r.deleted.size))
                if (r.failed.isNotEmpty()) add(plural(R.plurals.delete_failed, r.failed.size, r.failed.size, r.failed.values.distinct().joinToString(", ")))
                if (spared > 0) add(plural(R.plurals.delete_spared, spared, spared))
            }
            _messages.tryEmit(parts.joinToString(" · "))
        }
    }

    override suspend fun lastShotPreview(): ImageBitmap? {
        val handle = local.value.lastHandle ?: return null
        return runCatching {
            val bytes = controller.preview(handle)
            withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
        }.getOrNull()
    }

    override suspend fun thumbnail(handle: Int): ImageBitmap? = thumbs[handle] ?: runCatching {
        val bytes = controller.thumbnail(handle)
        withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
    }.getOrNull()?.also { thumbs.put(handle, it) }

    override suspend fun preview(handle: Int): ImageBitmap? = previews[handle] ?: runCatching {
        val bytes = controller.preview(handle)
        withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
    }.getOrNull()?.also { previews.put(handle, it) } ?: thumbnail(handle)

    override suspend fun shot(handle: Int): dev.zremote.camera.ShotMeta? = runCatching { controller.shotMeta(handle) }.getOrNull()

    override suspend fun info(handle: Int): ObjectInfo? = runCatching { controller.objectInfo(handle) }.getOrNull()

    private fun launchAction(label: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                _messages.tryEmit(str(R.string.error_label, label, describe(t)))
            }
        }
    }

    private fun describe(t: Throwable): String = when (t) {
        is java.net.ConnectException, is java.net.SocketTimeoutException -> str(R.string.err_unreachable, t.message ?: "")
        is dev.zremote.ptpip.PtpIpInitFailedException -> str(if (t.reason == 1) R.string.err_paired_elsewhere else R.string.err_refused)
        is dev.zremote.camera.PairingRefusedException -> str(R.string.pair_cancelled)
        else -> t.message ?: t.javaClass.simpleName
    }
}

/** Plafond de la rafale (vues), garde-fou carte et batterie. */
private const val BURST_MAX = 200

enum class ImportKind { PRESETS, LUT, SCRIPT, CONFIG }

sealed interface FileRequest {
    /** Partage d'un texte (rapport de diagnostic, avis, exploration GATT). */
    data class Share(val subject: String, val text: String) : FileRequest
    /** Permissions Bluetooth à obtenir avant un balayage. */
    data object BlePermissions : FileRequest
    /** Ouverture d'un lien dans le navigateur (téléchargement de l'APK). */
    data class OpenUrl(val url: String) : FileRequest
    data class Import(val kind: ImportKind) : FileRequest
    /** Choix d'une image du téléphone (photo de référence d'une ambiance). */
    data object PickImage : FileRequest
    data class Export(val fileName: String, val mime: String, val content: String) : FileRequest
}
/** Fusion d'un empilement : grand côté de l'image fusionnée (≈ 6 Mpx pour un capteur 3:2), et look de sa version. */
private const val FUSE_PX = 3024
internal const val FUSION = "fusion"
