package dev.zremote.app

import android.app.Application
import androidx.core.net.toUri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import dev.zremote.camera.AutoTrigger
import dev.zremote.camera.TriggerZone
import dev.zremote.camera.DexpLayer
import dev.zremote.camera.DexpSettings
import dev.zremote.camera.DoubleExposure
import dev.zremote.app.ui.DexpUi
import dev.zremote.app.ui.SkyUi
import dev.zremote.camera.median
import dev.zremote.camera.allowedValues
import dev.zremote.camera.nearest
import dev.zremote.camera.rampExposure
import dev.zremote.camera.TriggerKind
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.asCoroutineDispatcher
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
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
import dev.zremote.app.ui.FileKind
import dev.zremote.app.ui.PhoneFile
import dev.zremote.app.ui.GalleryCreation
import dev.zremote.app.ui.GalleryDay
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
import dev.zremote.camera.bracketNeedsDial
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
import dev.zremote.app.ui.StudioFolderUi
import dev.zremote.app.ui.StudioUi
import dev.zremote.app.ui.UploadKind
import dev.zremote.camera.ConfigBackup
import dev.zremote.camera.restoreDiff
import dev.zremote.camera.CubeLut
import dev.zremote.camera.FalseColor
import dev.zremote.camera.FocusStackPlan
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
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    val space: dev.zremote.camera.LvSpace? = null,
    val loupe: dev.zremote.app.ui.LoupeUi? = null,
    val lastCaptureMs: Long? = null,
    val lastShot: ImageBitmap? = null,
    val lastHandle: Int? = null,
    /** Pose cumulée : l'empilement en cours (plus clair gardé), sur la visée coupée. */
    val stackPreview: ImageBitmap? = null,
    /** Dernier test haute ISO (bloc 4.3). */
    val isoTest: dev.zremote.app.ui.IsoTestUi? = null,
    val capturing: Boolean = false,
    /** Visée sans look, quand un look agit. */
    val original: ImageBitmap? = null,
    val lookBusy: Int = 0,
    val dexp: DexpUi? = null,
    val lightPaint: dev.zremote.app.ui.LightPaintUi? = null,
    /** Déclencheur automatique en cours : jauge, seuil, zone, essai (bloc 7). */
    val auto: dev.zremote.app.ui.AutoUi? = null,
    val stackRange: dev.zremote.app.ui.StackRangeUi? = null,
    val ready: String? = null,
    val restore: dev.zremote.app.ui.RestorePreviewUi? = null,
    val found: List<dev.zremote.app.ui.FoundCameraUi>? = null,
    val searching: Boolean = false,
    val groupSkewMs: Double? = null,
    val processing: dev.zremote.app.ui.ProcessingUi? = null,
    val timerLeft: Int? = null,
    val viewAsleep: Boolean = false,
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
    /** Galerie ouverte pour choisir la première vue d'une double exposition. */
    private val dexpPicking = MutableStateFlow(false)
    /** Effacées du téléphone, encore sur la carte. */
    private val phoneDeleted = MutableStateFlow<List<Int>>(emptyList())
    private val galleryError = MutableStateFlow<String?>(null)
    private val thumbs = LruCache<Int, ImageBitmap>(200)
    private val previews = LruCache<Int, ImageBitmap>(6)
    /** Album du téléphone : versions au look (remplaçable dans les essais). */
    internal var album: PhotoAlbum = MediaStoreAlbum(app)
    private val albumFiles = MutableStateFlow<List<Pair<Long, String>>>(emptyList())
    /** Tous les fichiers de l'album du téléphone (copies de la carte, versions, créations), avec date et taille. */
    private val phoneFiles = MutableStateFlow<List<AlbumFile>>(emptyList())
    /** Séances Studio rangées sur le téléphone (bloc 11.2). */
    private val studioFolders = MutableStateFlow<List<StudioFolder>>(emptyList())
    /** Empilements de mises au point, montrés comme une seule photo dans la galerie. */
    internal var stackStore = StackStore(java.io.File(app.filesDir, "stacks.json"))
    internal val stackGroups = MutableStateFlow<List<StackGroup>>(emptyList())
    /** Vues marquées d'un éclair (bloc 7.6) : noms de fichier en capitales, gardés sur le téléphone, les plus récents à la fin. */
    private val flashFile = java.io.File(app.filesDir, "flashes.txt")
    internal val flashNames = MutableStateFlow<Set<String>>(emptySet())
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
        viewModelScope.launch { session.notes.collect { _messages.tryEmit(it) } }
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
    init { watchProbeOnConnect() }   // après [diagnostic] : le premier état peut arriver aussitôt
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
            liveViewOn = l.liveViewOn, level = s.level, handling = s.handling, focus = l.focus, af = l.af, space = l.space, loupe = l.loupe.takeIf { st is ControllerState.Connected }, demo = session.demoActive, usb = session.link.value == Link.USB, lastCaptureMs = l.lastCaptureMs, lastShot = l.lastShot, capturing = l.capturing,
            looks = s.looks, original = l.original, lookBusy = l.lookBusy, processing = l.processing, dexp = l.dexp, lightPaint = l.lightPaint, auto = l.auto, stackRange = l.stackRange, readyBadge = l.ready, restorePreview = l.restore,
            sequence = seq, presets = presets, autoTransfer = s.autoTransfer,
            pendingTransfers = items.count { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING },
            recordingSince = p.recording, studio = p.studio, extras = p.cameras, foundCameras = l.found?.filter { f -> p.cameras.none { it.host == f.host } }, searchingCameras = l.searching, groupSkewMs = l.groupSkewMs, lutName = p.lutName,
            diagnostic = fin.first, ble = fin.second, control = fin.third, geotag = s.geotag,
            electronicShutter = s.electronicShutter, timerLeft = l.timerLeft, viewAsleep = l.viewAsleep,
            sceneEv = l.histogram?.let { dev.zremote.camera.BracketSetup.sceneEv(it) }, stackPreview = l.stackPreview, isoTest = l.isoTest,
            opticalZoom = st is ControllerState.Connected && controller.canZoom(),
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, CameraUi())

    private class AlbumView(val files: List<Pair<Long, String>>, val busy: Int, val gone: List<Int>, val phone: List<AlbumFile>)
    private val albumUi = combine(albumFiles, local.map { it.lookBusy }.distinctUntilChanged(), phoneDeleted, phoneFiles) { a, b, d, p -> AlbumView(a, b, d, p) }

    /** Galerie : informations des fichiers lues jusqu'ici (connexion en cours), pour l'ordre de prise. */
    private val galleryInfos = MutableStateFlow<Map<Int, ObjectInfo>>(emptyMap())
    /** Prises annoncées pendant la connexion, la dernière en tête : toujours en haut de la galerie, même avant d'être lues. */
    private val sessionShots = MutableStateFlow<List<Int>>(emptyList())
    /** Instant de l'annonce de chaque prise de la session : sans fichier listé passé [SESSION_GRACE_MS], elle est oubliée. */
    private val sessionSince = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private val galleryReading = MutableStateFlow<Pair<Int, Int>?>(null)
    /** Création à ouvrir à l'arrivée dans la galerie (« Voir » de l'annonce de fin d'un calcul). */
    private val galleryFocus = MutableStateFlow<GalleryCreation?>(null)

    private class GalleryView(val handles: List<Int>?, val stacks: Map<Int, List<Int>>, val kinds: Map<Int, String>, val days: List<GalleryDay>, val infos: Map<Int, ObjectInfo>,
                              val flashes: Set<Int>)

    private val groupedHandles = combine(galleryHandles, galleryInfos, sessionShots, stackGroups, flashNames) { h, inf, rec, g, fl ->
        val (shown, stacks) = StackStore.group(h?.let { GalleryOrder.order(it, inf, rec) }, g)
        val today = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
        val flashes = if (fl.isEmpty()) emptySet() else inf.filterValues { it.filename.uppercase(java.util.Locale.ROOT) in fl }.keys
        GalleryView(shown, stacks, g.associate { it.lead to it.kind }, shown?.let { GalleryOrder.days(it, inf, rec.toSet(), today) }.orEmpty(), inf, flashes)
    }

    val galleryUi: StateFlow<GalleryUi> = combine(groupedHandles, galleryError, session.transfers.items, session.settings, albumUi) { v, e, items, s, album ->
        val files = album.files; val busy = album.busy; val gone = album.gone
        val h = v.handles; val stacks = v.stacks
        fun named(id: Long, look: String) = LookVersion(id, look, mergedName(look) ?: s.looks.all.firstOrNull { it.id == look }?.name?.toString() ?: look)
        val all = LookAlbum.versions(files)
        val versions = all.groupBy({ it.key }) { named(it.id, it.look) }
        // Créations du téléphone, reliées à la photo de la carte qu'elles accompagnent quand elle est montrée
        val byKey = h.orEmpty().mapNotNull { hd -> v.infos[hd]?.let { LookAlbum.key(it.filename) to hd } }.toMap()
        val creations = all.filter { it.look in MERGED }.sortedByDescending { it.id }.map { GalleryCreation(named(it.id, it.look), byKey[it.key]) }
        // Carte et téléphone : ce qui a sa copie de l'autre côté (même nom de fichier ; « (1) » ajouté par le téléphone ignoré)
        val cardNames = v.infos.values.mapTo(HashSet()) { it.filename.uppercase(java.util.Locale.ROOT) }
        val phoneNames = album.phone.mapTo(HashSet()) { phoneName(it.name) }
        val onPhone = h.orEmpty().filterTo(HashSet()) { hd -> v.infos[hd]?.let { it.filename.uppercase(java.util.Locale.ROOT) in phoneNames } == true }
        val phone = album.phone.map { f ->
            val look = LookAlbum.parse(f.name)?.second
            PhoneFile(f.id, f.name, f.dateMs, f.size, FileKind.of(f.name), look, look in MERGED, look?.let { named(f.id, it).name },
                onCard = look == null && phoneName(f.name) in cardNames)
        }.sortedWith(compareByDescending<PhoneFile> { it.dateMs }.thenByDescending { it.id })
        GalleryUi(h, e, items.reversed(), s.autoTransfer, versions, s.looks, busy, stacks, v.kinds.filterKeys { it in stacks },
            phoneDeleted = gone.filter { g -> h?.contains(g) == true || stacks.values.any { g in it } }, days = v.days, creations = creations,
            types = v.infos.mapValues { FileKind.of(it.value.filename) }, onPhone = onPhone, phone = phone, flashes = v.flashes)
    }.combine(dexpPicking) { g, p -> g.copy(pickingDexp = p) }.combine(galleryReading) { g, r -> g.copy(reading = r) }
        .combine(local.map { it.processing }.distinctUntilChanged()) { g, p -> g.copy(processing = p) }
        .combine(combine(studioFolders, studioUi) { f, st -> f to st }) { g, (folders, st) -> g.copy(studioSessions = studioSessions(folders, st), studioOpen = st?.session) }
        .combine(galleryFocus) { g, f -> g.copy(focus = f) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, GalleryUi())

    // --- Calculs sur le téléphone : en cours (icône animée), puis annoncés (fenêtre) ---

    private val _processDone = MutableStateFlow<dev.zremote.app.ui.ProcessDoneUi?>(null)
    /** Calcul terminé à annoncer (fenêtre par-dessus la visée ou la galerie), ou null. */
    val processDone: StateFlow<dev.zremote.app.ui.ProcessDoneUi?> = _processDone

    /**
     * Calcul de [kind] (fusion, HDR, ND, double exposition, pinceau lumineux) : montré en cours ([LocalUi.processing],
     * avancement repris de [update]), puis annoncé, réussi (l'image enregistrée, image de [lead]) ou non.
     */
    private suspend fun <T> processing(kind: String, update: (SequenceStatus.Running) -> Unit,
                                       block: suspend (update: (SequenceStatus.Running) -> Unit) -> T): T {
        val name = mergedName(kind) ?: kind
        local.update { it.copy(processing = dev.zremote.app.ui.ProcessingUi(name)) }
        try {
            return block { s -> update(s); local.update { it.copy(processing = dev.zremote.app.ui.ProcessingUi(name, s.done, s.total)) } }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            _processDone.value = dev.zremote.app.ui.ProcessDoneUi(false, name, describe(t))
            throw t
        } finally {
            local.update { it.copy(processing = null) }
        }
    }

    /** Annonce la fin réussie d'un calcul : l'image enregistrée de [filename] ([kind]), version de la photo [lead]. */
    private suspend fun announce(kind: String, filename: String, lead: Int?, detail: String) {
        reloadAlbum()
        val name = mergedName(kind) ?: kind
        val key = LookAlbum.key(filename)
        val v = LookAlbum.versions(albumFiles.value).firstOrNull { it.key == key && it.look == kind }
        _processDone.value = dev.zremote.app.ui.ProcessDoneUi(true, name, detail, v?.let { GalleryCreation(LookVersion(it.id, kind, name), lead) })
    }

    fun dismissProcessDone() { _processDone.value = null }

    /** « Voir » : la galerie, la création ouverte (avec sa photo si elle est sur la carte). */
    fun showProcessResult() {
        val c = _processDone.value?.creation
        _processDone.value = null
        galleryFocus.value = c
        openGallery()
    }

    override fun focusShown() { galleryFocus.value = null }

    init {
        refreshDiagnostic()
        // Géolocalisation : position du téléphone tenue à jour (chaque minute) tant que l'option est active et le boîtier relié
        viewModelScope.launch {
            combine(session.settings.map { it.geotag }, controller.state.map { it is ControllerState.Connected }) { g, c -> g && c }
                .distinctUntilChanged().collectLatest { on ->
                    if (!on) { Geotag.current = null; return@collectLatest }
                    while (true) {
                        PhoneLocation.get(getApplication(), maxAgeMs = 2 * 60_000L)?.let { here = it; Geotag.current = it }
                        delay(60_000)
                    }
                }
        }
        viewModelScope.launch(Dispatchers.IO) { stackGroups.value = stackStore.load() }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { if (flashFile.exists()) flashNames.value = flashFile.readLines().filter { it.isNotBlank() }.toCollection(LinkedHashSet()) }
        }
        // Galerie ouverte : informations des fichiers lues au fil de l'eau (ordre de prise)
        viewModelScope.launch {
            combine(galleryHandles, screen) { h, sc -> h.takeIf { sc == Screen.GALLERY } }.collectLatest { h -> if (h != null) readGalleryInfos(h) else galleryReading.value = null }
        }
        // Copie terminée : l'onglet Téléphone et les pastilles « sur le téléphone » la montrent
        viewModelScope.launch {
            session.transfers.items.map { l -> l.count { it.state == TransferState.DONE } }.distinctUntilChanged().collect { if (it > 0) reloadAlbum() }
        }
        // Nouvelle connexion
        viewModelScope.launch {
            controller.state.filterIsInstance<ControllerState.Connected>().distinctUntilChanged { a, b -> a.session == b.session }.collect {
                // Nouvelle connexion : les numéros d'objet peuvent avoir changé, la galerie est relue
                galleryInfos.value = emptyMap(); sessionShots.value = emptyList(); sessionSince.clear()
                if (screen.value == Screen.GALLERY) refresh()
            }
        }
        viewModelScope.launch {
            controller.notices.collect { n ->
                when (n) {
                    is CameraNotice.Warning -> _messages.tryEmit(n.message)
                    is CameraNotice.ObjectRemoved -> {
                        relistSoon()
                        forget(listOf(n.handle))
                        local.update { if (it.lastHandle == n.handle) it.copy(lastShot = null, lastHandle = null) else it }
                    }
                    // Vues de test (essai du boîtier) : ni look, ni galerie, ni vignette ; effacées de la carte ensuite
                    is CameraNotice.ObjectAdded -> if (controller.testShooting) Unit else {
                        dexpFromCamera(n.handle)
                        relistSoon()
                        local.update { it.copy(lastHandle = n.handle) }
                        sessionSince[n.handle] = nowMs()
                        sessionShots.update { listOf(n.handle) + (it - n.handle) }
                        galleryInfos.update { it - n.handle }
                        launch { runCatching { controller.objectInfo(n.handle) }.onSuccess { i -> galleryInfos.update { it + (n.handle to i) } } }
                        // Galerie ouverte : la nouvelle vue y paraît aussitôt, en tête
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
                visible && sc == Screen.CAMERA && l.liveViewOn && !l.viewAsleep && (st is ControllerState.Connected || st is ControllerState.Reconnecting)
            }.distinctUntilChanged().collectLatest { active ->
                if (!active) { local.update { it.copy(frame = null, original = null, overlay = null, histogram = null, fps = 0.0, af = null, space = null) }; return@collectLatest }
                var last = 0L
                controller.liveView().collect { f ->
                    val assists = session.settings.value.let { Assists(it.histogram, it.peaking, it.zebra, it.falseColor, it.lutOn && session.lut.value != null) }
                    val analyzed = withContext(Dispatchers.Default) { decode(f.jpeg, assists) } ?: return@collect
                    // Exposition multiple : la visée montrée déjà fusionnée avec le montage
                    val dexpFrame = dexpAcc?.let { acc -> lastLive?.let { b -> withContext(Dispatchers.Default) { dexpPreview(b, acc) } } }
                    val now = System.nanoTime()
                    val inst = if (last == 0L) 0.0 else 1e9 / (now - last)
                    last = now
                    local.update {
                        it.copy(frame = analyzed.frame, original = analyzed.original, overlay = analyzed.overlay, histogram = analyzed.histogram, af = f.af, space = f.space ?: it.space,
                            fps = if (it.fps == 0.0) inst else it.fps * 0.85 + inst * 0.15,
                            dexp = it.dexp?.let { d -> if (dexpFrame != null) d.copy(preview = dexpFrame) else d })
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
        local.value.dexp?.let { d -> if (!d.loading) { shootDexp(autofocus); return } }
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
        if (local.value.stackRange?.atB == true) return   // A posé : la mise au point ne bouge plus que par les boutons (pas comptés)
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

    // ── Loupe de mise au point (maquette loupe-mise-au-point) ──
    /** Loupe ouverte : les touches de volume règlent la mise au point au lieu de déclencher. */
    val loupeOpen get() = isConnected && local.value.loupe != null
    /** Mode AF à rétablir en fermant la loupe (boîtier passé en MF par la bague). */
    @Volatile private var loupeServo: AfServo? = null
    /** Centre demandé au dernier glissement (la visée suit en retard), oublié peu après le dernier. */
    @Volatile private var loupeTarget: Pair<Int, Int>? = null
    private var loupeTargetReset: kotlinx.coroutines.Job? = null
    private var loupeLimitAt = 0L
    private val loupeLevelQueue = kotlinx.coroutines.channels.Channel<Long>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val loupeMoveQueue = kotlinx.coroutines.channels.Channel<Pair<Int, Int>>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val loupeStepQueue = kotlinx.coroutines.channels.Channel<Int>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    init {
        // Cran du zoom du boîtier : le dernier demandé seulement ; refusé, la loupe passe au téléphone
        viewModelScope.launch {
            for (level in loupeLevelQueue) {
                if (local.value.loupe?.phone == true && level != 0L) continue
                val ok = try { controller.setLoupe(level) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (t: Throwable) { false }
                if (!ok && level != 0L) local.update { s -> s.copy(loupe = s.loupe?.copy(phone = true)) }
            }
        }
        viewModelScope.launch {
            for ((x, y) in loupeMoveQueue) try { controller.moveAfPoint(x, y) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (t: Throwable) { }
        }
        // Pas de la bague regroupés : un seul ordre au boîtier à la fois, la somme des pas arrivés entre-temps
        viewModelScope.launch {
            for (first in loupeStepQueue) {
                var steps = first
                while (true) steps += loupeStepQueue.tryReceive().getOrNull() ?: break
                if (steps != 0 && local.value.loupe != null) driveLoupe(steps)
            }
        }
        // Liaison perdue : la loupe se ferme (le boîtier reprend sa vue entière à la reconnexion)
        viewModelScope.launch {
            controller.state.collect { st -> if (st !is ControllerState.Connected && st !is ControllerState.Reconnecting) { local.update { it.copy(loupe = null) }; loupeServo = null } }
        }
    }

    private suspend fun driveLoupe(steps: Int) {
        try {
            val servo = dev.zremote.camera.Focus.snapshot(controller.properties.value).servo
            if (loupeServo == null && servo != null && servo != AfServo.MANUAL) {
                controller.setServo(AfServo.MANUAL)
                loupeServo = servo
                _messages.tryEmit(str(R.string.loupe_mf))
            }
            if (!controller.manualFocus(steps)) {
                val now = System.currentTimeMillis()
                if (now - loupeLimitAt > 2_000) _messages.tryEmit(str(if (steps > 0) R.string.mf_limit_far else R.string.mf_limit_near))
                loupeLimitAt = now
                while (loupeStepQueue.tryReceive().isSuccess) { }   // en butée : l'élan de la bague s'arrête là
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            _messages.tryEmit(str(R.string.error_label, str(R.string.act_focus), describe(t)))
        }
    }

    /** Ouvre ou change la loupe : l'écran d'abord, le boîtier ensuite (le dernier cran demandé). */
    private fun showLoupe(level: Long, cx: Float? = null, cy: Float? = null) {
        if (level == 0L) { closeLoupe(); return }
        val af = local.value.af
        local.update { s ->
            val cur = s.loupe
            val x = cx ?: cur?.cx ?: af?.cx ?: 0.5f
            val y = cy ?: cur?.cy ?: af?.cy ?: 0.5f
            // Démo : le simulateur n'agrandit pas sa visée, la loupe du téléphone la remplace
            s.copy(loupe = dev.zremote.app.ui.LoupeUi(level, cur?.phone ?: session.demoActive, x, y))
        }
        loupeLevelQueue.trySend(level)
    }

    override fun opticalZoom(tele: Boolean) {
        if (!isConnected) return
        viewModelScope.launch { runCatching { controller.zoom(tele) }.onFailure { _messages.tryEmit(it.message ?: it.javaClass.simpleName) } }
    }

    override fun loupeZoom(dir: Int) {
        if (!isConnected) return
        val cur = local.value.loupe
        val allowed = if (cur?.phone == true || session.demoActive) dev.zremote.camera.Loupe.LEVELS
            else controller.loupeLevels().ifEmpty { dev.zremote.camera.Loupe.LEVELS }
        val next = dev.zremote.camera.Loupe.next(cur?.level ?: 0L, dir, allowed) ?: return
        showLoupe(next)
    }

    override fun loupeToggle(nx: Float, ny: Float) {
        if (!isConnected) return
        if (local.value.loupe != null) { closeLoupe(); return }
        // Le boîtier agrandit autour du point AF : il est d'abord posé là où l'on a touché
        controller.lastSpace?.let { sp -> loupeMoveQueue.trySend(sp.toCamera(nx, ny)) }
        showLoupe(dev.zremote.camera.Loupe.CHECK, nx, ny)
    }

    override fun loupePan(dx: Float, dy: Float) {
        val l = local.value.loupe ?: return
        if (l.phone) {
            val s = dev.zremote.camera.Loupe.phoneScale(l.level)
            local.update { st ->
                st.copy(loupe = st.loupe?.let { c -> c.copy(
                    cx = dev.zremote.camera.Loupe.clampCenter(c.cx - dx / s, s), cy = dev.zremote.camera.Loupe.clampCenter(c.cy - dy / s, s)) })
            }
            return
        }
        val sp = controller.lastSpace ?: return
        val t = dev.zremote.camera.Loupe.pan(sp, dx, dy, loupeTarget ?: (sp.dcx to sp.dcy))
        loupeTarget = t
        loupeMoveQueue.trySend(t)
        loupeTargetReset?.cancel()
        loupeTargetReset = viewModelScope.launch { delay(800); loupeTarget = null }
    }

    override fun loupeFocus(steps: Int) {
        if (local.value.loupe != null && steps != 0) loupeStepQueue.trySend(steps)
    }

    override fun closeLoupe() {
        val l = local.value.loupe ?: return
        local.update { it.copy(loupe = null) }
        loupeTarget = null
        while (loupeStepQueue.tryReceive().isSuccess) { }
        if (!l.phone) loupeLevelQueue.trySend(0L)
        loupeServo?.let { s -> loupeServo = null; launchAction(str(R.string.act_focus_settings)) { controller.setServo(s) } }
    }

    override fun step(code: Int, delta: Int) = launchAction(str(R.string.act_setting)) { controller.step(code, delta) }
    override fun set(code: Int, value: PtpValue) = launchAction(str(R.string.act_setting)) { controller.setProperty(code, value) }
    override fun applyScene(scene: Scene) = launchAction(scene.name) {
        val report = controller.applyScene(scene)
        _messages.tryEmit(report.summary())
        if (report.outcomes.any { it is dev.zremote.camera.StepOutcome.Applied }) markReady(scene.name)
        // Bloc 0.13 : sujets rapides (déformation de l'obturateur électronique) en mécanique, signalé ; électronique sinon
        if (session.settings.value.electronicShutter) {
            val fast = scene.id == "sport" || scene.id == "animals"
            if (controller.setElectronicShutter(!fast) && fast) _messages.tryEmit(str(R.string.shutter_mech_scene, scene.name))
        }
    }

    override fun setElectronicShutter(on: Boolean) {
        session.updateSettings { it.copy(electronicShutter = on) }
        if (isConnected) launchAction(str(R.string.act_setting)) {
            if (!controller.setElectronicShutter(on)) _messages.tryEmit(str(R.string.shutter_elec_refused))
        }
    }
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
            // Profil de mouvement d'après la détection de sujet du boîtier, en attendant que le sujet touché soit reconnu
            val tracker = dev.zremote.camera.SubjectTracker(
                dev.zremote.camera.TrackProfile.of(dev.zremote.camera.Focus.snapshot(controller.properties.value).subject))
            var src = lastLive ?: return@launch
            val first = withContext(Dispatchers.Default) { LookImaging.luma(src) }
            if (first == null || !tracker.start(first, nx, ny)) { local.update { if (it.focus?.id == id) it.copy(focus = null) else it }; return@launch }
            val target = MutableStateFlow(nx to ny)
            // Dernière image vue et position du sujet sur celle-ci : de quoi reconnaître ce qui est suivi
            val view = MutableStateFlow(src to (nx to ny))
            val recognize = launch { recognizeSubject(tracker, view) }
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
                    // Sujet masqué (hit.predicted) : le collimateur suit sa trajectoire prolongée
                    lostAt = 0L
                    target.value = hit.nx to hit.ny
                    if (!hit.predicted) view.value = b to (hit.nx to hit.ny)
                    local.update { if (it.focus?.id == id) it.copy(focus = FocusMark(hit.nx, hit.ny, FocusState.TRACKING, id)) else it }
                }
            } finally {
                focuser.cancel(); recognize.cancel()
                local.update { if (it.focus?.id == id) it.copy(focus = if (lost) it.focus.copy(state = FocusState.FAILED) else null) else it }
            }
            if (lost) {
                _messages.tryEmit(str(R.string.track_lost))
                delay(1_200)
                local.update { if (it.focus?.id == id) it.copy(focus = null) else it }
            }
        }
    }

    /**
     * Reconnaissance des objets de la visée, chargée au premier suivi puis gardée ; toujours sur le même fil (contexte
     * GPU du modèle compilé), un appel à la fois.
     */
    private var recognizer: ObjectRecognizer? = null
    private val recognizerThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "zremote-recognizer") }
    private val recognizerDispatcher = recognizerThread.asCoroutineDispatcher()

    /**
     * Reconnaît le sujet suivi (personne, animal, oiseau, véhicule, avion) sur l'image touchée puis, si besoin, sur
     * quelques images suivantes à sa position ; une fois le type retenu, règle le profil de mouvement du suivi et force
     * la détection de sujet correspondante sur le boîtier.
     */
    private suspend fun recognizeSubject(tracker: dev.zremote.camera.SubjectTracker, view: StateFlow<Pair<Bitmap, Pair<Float, Float>>>) {
        val vote = dev.zremote.camera.SubjectGuess.Vote()
        var seen: Bitmap? = null
        while (!vote.done) {
            val (b, p) = view.first { it.first !== seen }
            seen = b
            val found = withContext(recognizerDispatcher) {
                runCatching { (recognizer ?: ObjectRecognizer(getApplication()).also { recognizer = it }).at(b, p.first, p.second) }
            }
            // Détecteur indisponible : le réglage du boîtier reste celui de l'utilisateur
            if (found.isFailure) return
            vote.add(found.getOrNull())
            if (!vote.done) delay(400)
        }
        val kind = vote.decided ?: return
        tracker.profile = dev.zremote.camera.TrackProfile.of(kind)
        val d = controller.properties.value[dev.zremote.ptp.NikonProp.AF_SUBJECT_DETECTION] ?: return
        val want = dev.zremote.camera.SubjectGuess.applicable(kind, dev.zremote.camera.Focus.subjectOptions(d)) ?: return
        if (dev.zremote.camera.Focus.subject(d.current) == want) return
        try {
            controller.setSubject(want)
            _messages.tryEmit(str(R.string.track_subject_set, dev.zremote.camera.Focus.subjectLabel(want)))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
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

    /** Séances de l'onglet Téléphone : l'ouverte en tête, avec son compte à jour (même avant d'être listée). */
    private fun studioSessions(folders: List<StudioFolder>, st: StudioUi?): List<StudioFolderUi> {
        val open = st?.let { NamePattern.sanitize(it.session) }
        val list = folders.map { StudioFolderUi(it.name, if (it.name == open) maxOf(it.files, st?.files ?: 0) else it.files, it.name == open) }
        return (if (open != null && list.none { it.open }) listOf(StudioFolderUi(open, st?.files ?: 0, true)) + list else list).sortedByDescending { it.open }
    }

    /** Relit l'album du téléphone (versions au look) et les séances Studio. */
    private suspend fun reloadAlbum() {
        studioFolders.value = withContext(Dispatchers.IO) { runCatching { album.studioSessions() }.getOrDefault(emptyList()) }
        val all = withContext(Dispatchers.IO) { runCatching { album.files() }.getOrNull() } ?: return
        phoneFiles.value = all
        albumFiles.value = all.map { it.id to it.name }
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

    private fun isRaw(info: ObjectInfo) = ObjectFormat.extension(info.format, info.filename) in setOf("nef", "nrw")

    /** JPEG pleine définition rangé dans un NEF (voir [dev.zremote.camera.EmbeddedJpeg]), ou null. */
    private fun rawJpeg(file: java.io.File): ByteArray? = java.io.RandomAccessFile(file, "r").use { raf ->
        val src = dev.zremote.camera.EmbeddedJpeg.Source { pos, n ->
            if (pos < 0 || pos >= raf.length()) null else ByteArray(minOf(n.toLong(), raf.length() - pos).toInt()).also { raf.seek(pos); raf.readFully(it) }
        }
        dev.zremote.camera.EmbeddedJpeg.largest(src, raf.length())?.let { (pos, len) -> src.read(pos, len) }
    }

    /**
     * Calcul en pleine définition : [block] reçoit la taille la plus grande permise (grand côté, en pixels) ; à court de
     * mémoire, il est repris plus petit.
     */
    private suspend fun <T> fullRes(cap: Int = Int.MAX_VALUE, block: suspend (maxPx: Int) -> T): T {
        var last: OutOfMemoryError? = null
        for (px in FUSE_LADDER.filter { it <= cap }.ifEmpty { listOf(cap) }) {
            try { return block(px) } catch (e: OutOfMemoryError) { last = e; System.gc() }
        }
        throw last ?: OutOfMemoryError()
    }

    private suspend fun decoder(src: dev.zremote.app.ui.HdSource): android.graphics.BitmapRegionDecoder? {
        decoders[src]?.let { return it }
        val d = withContext(Dispatchers.IO) {
            runCatching {
                when (src) {
                    is dev.zremote.app.ui.HdSource.Card -> {
                        val info = controller.objectInfo(src.handle)
                        // NEF : son JPEG pleine définition intégré, zoomable comme un JPEG
                        if (isRaw(info)) return@runCatching rawJpeg(fullFile(src.handle, info))?.let { regionDecoder(it.inputStream()) }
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

    /** Contrôle avant départ affiché (bloc 0.1), et la série qu'il lance sur « Lancer ». */
    val preflight = MutableStateFlow<dev.zremote.camera.Preflight?>(null)
    private var preflightStart: (() -> Unit)? = null
    /** Corrections proposées par les lignes du contrôle (clé de la ligne → relance corrigée). */
    private var preflightFixes: Map<String, () -> Unit> = emptyMap()

    /**
     * Série précédée du contrôle avant départ : carte et batterie lues, feuille montrée seulement si une ligne n'est pas
     * verte ; sinon la série part aussitôt. [adjusted] : réglages que l'outil change le temps de la série.
     */
    private fun startChecked(title: String, plan: dev.zremote.camera.SeriesPlan, adjusted: List<String> = emptyList(),
                             extra: List<dev.zremote.camera.PreflightCheck> = emptyList(),
                             block: suspend (update: (SequenceStatus.Running) -> Unit) -> String) {
        if (session.runner.isRunning) { _messages.tryEmit(str(R.string.seq_busy)); return }
        viewModelScope.launch {
            val storage = try { controller.storage() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
            val pf = dev.zremote.camera.Preflight.evaluate(title, plan, storage, controller.batteryPercent(), adjusted, extra)
            val start = { startSequence(title, block) }
            if (!pf.needsSheet) start() else { preflightStart = start; preflight.value = pf }
        }
    }

    /** Ce que toute série change le temps de son exécution, pour la ligne « réglé pour la série » du contrôle. */
    private fun seriesAdjusted(focus: Boolean): List<String> = listOfNotNull(
        str(R.string.pf_adj_focus).takeIf { focus && dev.zremote.camera.Focus.snapshot(controller.properties.value).servo != AfServo.MANUAL },
        str(R.string.pf_adj_transfers).takeIf { session.transfers.auto != dev.zremote.camera.AutoTransfer.OFF },
    )

    fun launchPreflight() {
        val pf = preflight.value ?: return
        if (pf.blocked) return
        preflight.value = null
        preflightStart?.invoke(); preflightStart = null
    }

    fun cancelPreflight() { preflight.value = null; preflightStart = null; preflightFixes = emptyMap() }

    /** Correction proposée par une ligne du contrôle : la feuille se ferme, la série est relancée corrigée (nouveau contrôle). */
    fun fixPreflight(key: String) {
        val fix = preflightFixes[key]
        cancelPreflight()
        fix?.invoke()
    }
    fun overridePreflight(key: String) { preflight.value = preflight.value?.overridden(key) }

    /**
     * Retardateur (bloc 1) : décompte par le boîtier (voyant avant, bip) quand l'essai l'a confirmé et que le boîtier a ce
     * délai, sinon par le téléphone (bips, vibration) ; dans les deux cas, décompte en grand à l'écran. Mise au point sur
     * la première vue (un nouvel essai si elle échoue, puis la vue part quoi qu'il arrive), puis les suivantes à 1 s.
     */
    override fun startSelfTimer(seconds: Int, shots: Int) {
        val title = str(R.string.seq_self_timer)
        val plan = dev.zremote.camera.SelfTimerPlan(seconds, shots)
        startChecked(title, dev.zremote.camera.SeriesPlan(shots, null)) { update ->
            var done = 0
            fun show(text: String) = update(SequenceStatus.Running(title, text, done, shots.takeIf { it > 1 }))
            val target = object : dev.zremote.camera.TimerTarget {
                override suspend fun focus() = dev.zremote.camera.Focus.snapshot(controller.properties.value).servo == AfServo.MANUAL || controller.autofocus()
                override suspend fun shoot() { controller.capture(autofocus = false) }
            }
            fun tick(left: Int, beep: Boolean) {
                local.update { it.copy(timerLeft = left.takeIf { l -> l > 0 }) }
                show(if (left > 0) str(R.string.seq_self_timer_in, left) else str(R.string.timer_shooting))
                if (beep && left > 0) session.timerTick(left)
            }
            try {
                // Décompte du boîtier : mise au point d'abord, décompte en miroir pendant que le boîtier compte
                val onCamera = session.settings.value.cameraTimer == true && dev.zremote.camera.SelfTimer.cameraDelayCode(seconds) != null
                var camFocused = true
                val camShot = if (!onCamera) false else {
                    camFocused = dev.zremote.camera.SelfTimer.focusTwice(target)
                    val ms = kotlinx.coroutines.coroutineScope {
                        val mirror = launch { for (s in seconds downTo 1) { tick(s, beep = false); delay(1_000) }; tick(0, beep = false) }
                        try { controller.captureWithCameraTimer(seconds) } finally { mirror.cancel() }
                    }
                    if (ms == null) _messages.tryEmit(str(R.string.timer_camera_refused)) else { done = 1; show(str(R.string.seq_shot_n, 1, shots)) }
                    ms != null
                }
                val focused = dev.zremote.camera.SelfTimer.run(plan, target, { tick(it, beep = true) }, { done = it; show(str(R.string.seq_shot_n, it, shots)) },
                    firstDone = camShot).let { if (camShot) camFocused else it }
                plural(R.plurals.timer_done, done, done) + if (focused) "" else str(R.string.timer_no_focus)
            } finally {
                local.update { it.copy(timerLeft = null) }
            }
        }
    }

    /** Pause du timelapse en cours (bloc 2.12) : l'horaire repart de la reprise. */
    private val tlPaused = MutableStateFlow(false)
    override fun pauseSequence() { tlPaused.update { !it } }

    /** Visée coupée pendant un timelapse (bloc 2.7) : « Rallumer la visée » la rend, le temps de cadrer. */
    override fun wakeView(on: Boolean) { local.update { it.copy(viewAsleep = !on) } }

    /**
     * Timelapse (bloc 2). Contrôle avant départ : pose plus longue que l'intervalle (rouge, intervalle mini proposé), mode
     * A, P ou S sans « suit la lumière » (orange, scintillement), mode M refusé à distance (rouge). Le temps de la série,
     * rétablis à la fin : obturateur électronique, ISO auto coupé, mode M pour « suit la lumière », mise au point
     * verrouillée, transferts en pause, visée coupée (départ différé compris). Pause et reprise.
     */
    override fun startInterval(plan: IntervalPlan, dayNight: Boolean, fps: Int) {
        plan.validate()?.let { _messages.tryEmit(it); return }
        val props = controller.properties.value
        val program = (props[dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE]?.current as? PtpValue.Num)?.value
        val modeDesc = props[dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE]
        val canSetM = modeDesc != null && modeDesc.writable && modeDesc.allowedValues()?.contains(PtpValue.Num(1)) != false
        val exposureS = if (program == 1L || program == 4L) controller.expectedExposureS() else null
        val longNr = (props[dev.zremote.camera.CapabilityProbe.LONG_EXPOSURE_NR]?.current as? PtpValue.Num)?.value?.let { it != 0L } ?: false
        val extra = dev.zremote.camera.TimelapseSetup.checks(plan.intervalMs / 1000.0, exposureS, longNr, program, dayNight, canSetM)
        val toM = dayNight && program != 1L
        val isoAuto = (props[dev.zremote.ptp.NikonProp.ISO_AUTO]?.current as? PtpValue.Num)?.value == 1L
        val electronic = (props[dev.zremote.ptp.NikonProp.SILENT_PHOTOGRAPHY]?.current as? PtpValue.Num)?.value?.let { it != 1L } ?: false
        val adjusted = listOfNotNull(str(R.string.pf_adj_electronic).takeIf { electronic }, str(R.string.pf_adj_mode_m).takeIf { toM },
            str(R.string.pf_adj_iso_auto).takeIf { isoAuto }) + seriesAdjusted(focus = true) + str(R.string.pf_adj_view)
        preflightFixes = mapOf(
            "tl_interval" to {
                val minMs = (exposureS?.let { dev.zremote.camera.TimelapseSetup.minIntervalS(it, longNr) } ?: 1) * 1000L
                val count = if (plan.count > 0) maxOf(2, Math.round(plan.count.toDouble() * plan.intervalMs / minMs).toInt()) else 0
                startInterval(plan.copy(intervalMs = minMs, count = count), dayNight, fps)
            },
            "tl_follow" to { startInterval(plan, true, fps) },
        )
        val fmt = DateFormat.getTimeInstance(DateFormat.MEDIUM)
        val shots = plan.count.takeIf { it > 0 }
        startChecked(str(R.string.seq_timelapse), dev.zremote.camera.SeriesPlan(shots, shots?.let { it * plan.intervalMs + plan.startDelayMs }),
            adjusted, extra) { update ->
            tlPaused.value = false
            local.update { it.copy(viewAsleep = true) }
            // Vues prises, pour l'aperçu vidéo de la fin (même après un arrêt)
            timelapseShots.value = null
            val taken = java.util.Collections.synchronizedList(mutableListOf<Int>())
            val watch = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                controller.notices.collect { n -> if (n is dev.zremote.camera.CameraNotice.ObjectAdded) taken += n.handle }
            }
            try {
                controller.setElectronicShutter(true)
                if (isoAuto) runCatching { controller.setProperty(dev.zremote.ptp.NikonProp.ISO_AUTO, PtpValue.Num(0)) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                if (toM) switchToManual()
                val base = controller.shotTarget(autofocus = !controller.lockFocus())
                val r = if (!dayNight) Intervalometer(plan, base, tlPaused).run { p -> progress(p, fmt, update) }
                    else ramped(plan, base, longNr) { target -> Intervalometer(plan, target, tlPaused).run { p -> progress(p, fmt, update) } }
                str(R.string.seq_timelapse_done, r.done, r.missed) + (r.errors.lastOrNull()?.let { " — $it" } ?: "")
            } finally {
                tlPaused.value = false
                local.update { it.copy(viewAsleep = false) }
                viewModelScope.launch {
                    delay(1_500)   // annonce de la dernière vue
                    watch.cancel()
                    timelapseShots.value = TimelapseShots(taken.toList(), fps).takeIf { it.handles.size >= 2 }
                }
            }
        }
    }

    /** Vues du dernier timelapse et cadence voulue : « Aperçu vidéo » dans la fenêtre de fin (bloc 2.10). */
    data class TimelapseShots(val handles: List<Int>, val fps: Int)
    val timelapseShots = MutableStateFlow<TimelapseShots?>(null)

    /**
     * Aperçu vidéo du dernier timelapse (bloc 2.10) : une image par vue (le JPEG d'une prise RAW + JPEG, l'aperçu du
     * boîtier), 1080p, MP4 dans Images/ZRemote. Calculé en fond, avec le témoin de travail en cours.
     */
    fun makeTimelapseVideo() {
        val t = timelapseShots.value ?: return
        timelapseShots.value = null
        session.runner.dismiss()
        val title = str(R.string.tl_video_title)
        viewModelScope.launch {
            runCatching {
                processing(title, {}) { up ->
                    val frames = oneFilePerShot(t.handles)
                    val file = java.io.File(getApplication<Application>().cacheDir, "timelapse.mp4")
                    try {
                        withContext(Dispatchers.IO) {
                            TimelapseVideo.encode(file, frames.size, t.fps, frame = { i ->
                                runCatching { controller.preview(frames[i]) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
                                    ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                            }) { n -> up(SequenceStatus.Running(title, "", n, frames.size)) }
                        }
                        val name = "ZRemote_timelapse_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT).format(Date()) + ".mp4"
                        withContext(Dispatchers.IO) { album.saveVideo(name, file) }
                        _processDone.value = dev.zremote.app.ui.ProcessDoneUi(true, title, str(R.string.tl_video_saved, frames.size, name))
                    } finally {
                        file.delete()
                    }
                }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }   // échec : annoncé par processing
        }
    }

    /** Une vue par prise : le JPEG quand la prise a aussi un RAW (même nom de fichier), dans l'ordre de prise. */
    private suspend fun oneFilePerShot(handles: List<Int>): List<Int> {
        val infos = handles.distinct().mapNotNull { h -> runCatching { h to controller.objectInfo(h) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull() }
        return infos.groupBy { it.second.filename.substringBeforeLast('.') }.values
            .map { g -> (g.firstOrNull { it.second.format == ObjectFormat.JPEG } ?: g.first()).first }
            .sortedBy { handles.indexOf(it) }
    }

    /**
     * Passage en M pour « suit la lumière » (noté au journal, rétabli à la fin) : la vitesse lue avant le passage est
     * reprise si le boîtier l'accepte, pour que la première vue garde l'exposition mesurée.
     */
    private suspend fun switchToManual() {
        val code = controller.shutterCode
        val before = code?.let { controller.properties.value[it]?.current }
        controller.setProperty(dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE, PtpValue.Num(1))
        val c = controller.shutterCode ?: return
        val d = controller.properties.value[c] ?: return
        if (before != null && before != d.current && before != PtpValue.Num(dev.zremote.camera.PropFormat.BULB) && d.allowedValues()?.contains(before) == true)
            runCatching { controller.setProperty(c, before) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }

    private fun progress(p: dev.zremote.camera.IntervalProgress, fmt: DateFormat, update: (SequenceStatus.Running) -> Unit) {
        val pos = "${p.done + p.missed}/${p.total ?: "∞"}"
        val next = if (p.paused) str(R.string.seq_paused) else p.nextShotAtMs?.let { str(R.string.seq_next_at, fmt.format(Date(it))) } ?: ""
        val missed = if (p.missed > 0) str(R.string.seq_missed, p.missed) else ""
        update(SequenceStatus.Running(str(R.string.seq_timelapse), str(R.string.seq_shot_pos, pos) + next + missed, p.done + p.missed, p.total, paused = p.paused))
    }

    /**
     * Timelapse jour → nuit : avant chaque vue, la vignette de la précédente est mesurée (luminance médiane) et
     * l'exposition corrigée d'au plus ⅓ IL ([dev.zremote.camera.DayNightRamp]) : pose allongée jusqu'à l'intervalle moins
     * 1,5 s (25 s au plus), puis ISO jusqu'à [DAYNIGHT_MAX_ISO]. Réglages d'origine restaurés à la fin.
     */
    private suspend fun <T> ramped(plan: IntervalPlan, base: dev.zremote.camera.ShotTarget, longNr: Boolean, run: suspend (dev.zremote.camera.ShotTarget) -> T): T {
        val props = controller.properties.value
        val sCode = controller.shutterCode
        val saved = listOfNotNull(sCode, dev.zremote.ptp.Prop.EXPOSURE_INDEX).mapNotNull { c -> props[c]?.let { c to it.current } }
        val baseIso = props[dev.zremote.ptp.Prop.EXPOSURE_INDEX]?.let { dev.zremote.camera.PropFormat.physical(dev.zremote.ptp.Prop.EXPOSURE_INDEX, it.current) } ?: 100.0
        // La nuit, la pose s'allonge jusqu'à 25 s et l'intervalle avec elle (bloc 2.6)
        val maxShutter = 25.0
        val ramp = dev.zremote.camera.DayNightRamp()
        val last = java.util.concurrent.atomic.AtomicInteger(0)
        val target = object : dev.zremote.camera.ShotTarget {
            override val ready = base.ready
            override suspend fun shoot(exposureMs: Long?) {
                val h = last.getAndSet(0)
                if (h != 0) runCatching {
                    val bytes = controller.thumbnail(h)
                    val median = withContext(Dispatchers.Default) {
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { b -> LookImaging.luma(b).also { b.recycle() } }?.let { it.median() }
                    }
                    if (median != null) {
                        val ev = ramp.correction(median)
                        if (ev != 0.0) ramp.applied(controller.rampExposure(ev, maxShutter, baseIso, DAYNIGHT_MAX_ISO))
                    }
                }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it } // mesure manquée : la vue part quand même
                base.shoot(exposureMs)
            }
            override fun minIntervalMs(): Long {
                val c = controller.shutterCode ?: return 0
                val s = controller.properties.value[c]?.let { dev.zremote.camera.PropFormat.physical(c, it.current) } ?: return 0
                return dev.zremote.camera.TimelapseSetup.minIntervalS(s, longNr) * 1000L
            }
        }
        val watch = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { // abonné avant la première prise
            controller.notices.collect { n -> if (n is dev.zremote.camera.CameraNotice.ObjectAdded) last.set(n.handle) }
        }
        return try { run(target) } finally {
            watch.cancel()
            withContext(kotlinx.coroutines.NonCancellable) {
                saved.forEach { (c, v) -> runCatching { if (controller.properties.value[c]?.current != v) controller.setProperty(c, v) } }
            }
        }
    }

    /**
     * Bracketing (bloc 3). Contrôle avant départ : mode P ou S que le boîtier refuse de quitter à distance (rouge). Le
     * temps de la série, rétablis à la fin : obturateur électronique, mode A au lieu de P ou S, ISO auto coupé en M, pose
     * B au-delà de 30 s, mise au point verrouillée, transferts en pause. Fusion HDR en fond, anti-fantôme ([deghost]) :
     * zones mobiles prises dans la vue centrale.
     */
    override fun startBracket(plan: BracketPlan, hdr: Boolean, deghost: Boolean) {
        plan.validate()?.let { _messages.tryEmit(it); return }
        val title = str(R.string.seq_bracketing)
        val props = controller.properties.value
        val modeDesc = props[dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE]
        val program = (modeDesc?.current as? PtpValue.Num)?.value
        val needsDial = controller.bracketNeedsDial()
        val toA = (program == 2L || program == 4L) && !needsDial
        val isoAuto = program == 1L && (props[dev.zremote.ptp.NikonProp.ISO_AUTO]?.current as? PtpValue.Num)?.value == 1L
        val electronic = (props[dev.zremote.ptp.NikonProp.SILENT_PHOTOGRAPHY]?.current as? PtpValue.Num)?.value?.let { it != 1L } ?: false
        val shutterS = controller.shutterCode?.let { c -> props[c]?.current?.let { dev.zremote.camera.PropFormat.physical(c, it) } }
        val bulb = program == 1L && shutterS != null && controller.bulbAvailable() &&
            shutterS * Math.pow(2.0, dev.zremote.camera.BracketSetup.half(plan.frames, plan.stepEv)) > dev.zremote.camera.BracketSetup.BULB_OVER_S
        val adjusted = listOfNotNull(str(R.string.pf_adj_electronic).takeIf { electronic },
            modeDesc?.takeIf { toA }?.let { str(R.string.pf_adj_mode_a, dev.zremote.camera.PropFormat.format(dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE, it.current)) },
            str(R.string.pf_adj_iso_auto).takeIf { isoAuto }, str(R.string.pf_adj_bulb).takeIf { bulb }) + seriesAdjusted(focus = true)
        startChecked(title, dev.zremote.camera.SeriesPlan(plan.frames, null), adjusted + jpegAdjusted(hdr), dev.zremote.camera.BracketSetup.checks(needsDial)) { update ->
            controller.setElectronicShutter(true)
            if (isoAuto) runCatching { controller.setProperty(dev.zremote.ptp.NikonProp.ISO_AUTO, PtpValue.Num(0)) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            val locked = controller.lockFocus()
            val (report, handles) = collectShots {
                val shoot: suspend () -> dev.zremote.camera.BracketReport = {
                    controller.bracket(plan, autofocusFirst = !locked) { i, n -> update(SequenceStatus.Running(title, str(R.string.seq_shot_n, i + 1, n), i, n)) }
                }
                if (hdr) controller.withMergeJpeg { shoot() } else shoot()   // bloc 5.4
            }
            report.summary() + if (hdr && report.frames.size >= 2) mergeInBackground(handles, HDR, title, deghost) else ""
        }
    }

    /**
     * Pose longue simulée (bloc 5) : vues enchaînées réglées par l'effet voulu (« comme une pose de » [effectS] s) : en
     * M, ISO puis ouverture ajustées pour que la vitesse couvre l'écart entre deux vues, jusqu'à ce que l'effet soit
     * couvert ; mise au point verrouillée, réduction du bruit coupée, RAW + JPEG fin si le boîtier est en RAW seul.
     * L'aperçu se lisse en direct ; puis fusion pleine définition : moyenne (« Lisser ») ou médiane ([median],
     * « Effacer les passants »). « Arrêter » garde les vues prises et les fusionne. Exposition illisible : réglages du
     * boîtier gardés.
     */
    override fun startSimulatedLong(effectS: Int, median: Boolean) {
        val title = str(R.string.seq_nd)
        val p = dev.zremote.camera.SimulatedLong.plan(effectS, controller.properties.value)
        val s = p.shutterS
        val nr = s != null && longNr()
        val adjusted = (if (s != null) longAdjusted(nrOff = nr) + listOfNotNull(p.iso?.let { iso ->
                str(R.string.pf_adj_sim, iso, p.fNumber?.let { f -> dev.zremote.camera.PropFormat.format(dev.zremote.ptp.Prop.F_NUMBER, PtpValue.Num(kotlin.math.round(f * 100).toLong())) } ?: "–",
                    dev.zremote.camera.PropFormat.shutter(s)) })
            else seriesAdjusted(focus = true)) + jpegAdjusted(true)
        val extra = if (s != null) dev.zremote.camera.LongExposure.checks(controller.manualNeedsDial()) else emptyList()
        val durationMs = (((s ?: 0.5) + dev.zremote.camera.SimulatedLong.GAP_S) * p.frames * 1000).toLong()
        startChecked(title, dev.zremote.camera.SeriesPlan(p.frames, durationMs), adjusted, extra) { update ->
            cumStop.set(false)
            val handles = java.util.Collections.synchronizedList(mutableListOf<Int>())
            val watch = livePreview(handles) { w, h -> dev.zremote.camera.Averager(w, h) }
            try {
                val n = controller.withMergeJpeg {
                    val step = { i: Int -> update(SequenceStatus.Running(title, str(R.string.sim_running, i + 1, p.frames, dev.zremote.camera.LongExposure.text(effectS)), i, p.frames)) }
                    if (s != null) {
                        controller.setElectronicShutter(true)
                        if (nr) runCatching { controller.setProperty(dev.zremote.camera.CapabilityProbe.LONG_EXPOSURE_NR, PtpValue.Num(0)) }
                            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                        controller.lockFocus()
                        val t0 = System.currentTimeMillis()
                        // Jusqu'à ce que l'effet soit couvert (le temps mort réel peut différer de l'estimation), deux vues
                        // au moins, deux fois le plan au plus
                        val cap = minOf(dev.zremote.camera.SimulatedLong.MAX_FRAMES, p.frames * 2)
                        controller.lightPaintFrames(s, p.iso, p.fNumber, onOpen = { i, _ -> step(i) }) { next ->
                            !cumStop.get() && next < cap &&
                                (next < 2 || System.currentTimeMillis() - t0 + s * 1000 <= effectS * 1000 + SIM_SLACK_MS)
                        }
                    } else {
                        val locked = controller.lockFocus()
                        var k = 0
                        while (k < p.frames && !cumStop.get()) {
                            val i = k
                            step(i)
                            dev.zremote.camera.retryOnce(i, p.frames) { controller.capture(autofocus = !locked && i == 0) }   // bloc 0.3
                            k++
                        }
                        k
                    }
                }
                delay(1_500)   // annonce de la dernière vue
                val shots = handles.toList()
                str(R.string.sim_done, n, dev.zremote.camera.LongExposure.text(effectS)) + if (n >= 2) mergeInBackground(shots, if (median) MEDIAN else ND, title) else ""
            } finally {
                watch.cancel()
                local.update { it.copy(viewAsleep = false, stackPreview = null) }
            }
        }
    }

    /** Ligne « RAW + JPEG fin le temps de la série » (bloc 5.4), si la série fusionne ([merge]) et que le boîtier est en RAW seul. */
    private fun jpegAdjusted(merge: Boolean): List<String> = listOfNotNull(str(R.string.pf_adj_jpeg).takeIf { merge && controller.rawOnly() })

    /** Grand côté le plus grand (px) pour une médiane de [frames] vues : 3 octets par pixel et par vue, la moitié du tas au plus. */
    private fun medianMaxPx(frames: Int): Int {
        val px = Runtime.getRuntime().maxMemory() * 0.5 / (3.0 * frames + 16)
        return kotlin.math.sqrt(px * 1.5).toInt().coerceAtLeast(640)
    }

    private fun mergedName(look: String) = when (look) {
        FUSION -> str(R.string.stack_fusion_version)
        HDR -> str(R.string.hdr_version)
        ND -> str(R.string.nd_version)
        MEDIAN -> str(R.string.median_version)
        TRAILS -> str(R.string.trails_version)
        DEXP -> str(R.string.dexp_version)
        LP -> str(R.string.lp_version)
        else -> null
    }

    private val _sky = MutableStateFlow<SkyUi?>(null)
    override val sky: StateFlow<SkyUi?> = _sky
    private var skyJob: kotlinx.coroutines.Job? = null

    override fun loadSky(ask: Boolean) {
        val app = getApplication<Application>()
        if (!PhoneLocation.granted(app)) {
            if (ask) fileRequests.tryEmit(FileRequest.Permissions(PhoneLocation.permissions) { ok -> if (ok) loadSky(false) else _messages.tryEmit(str(R.string.location_denied)) })
            return
        }
        if (skyJob?.isActive == true || _sky.value?.let { it.today.date == java.time.LocalDate.now() } == true) return
        skyJob = viewModelScope.launch {
            val loc = PhoneLocation.get(app) ?: run { if (ask) _messages.tryEmit(str(R.string.location_unavailable)); return@launch }
            here = loc
            val zone = java.time.ZoneId.systemDefault()
            val today = java.time.LocalDate.now(zone)
            _sky.value = SkyUi(dev.zremote.camera.Sun.day(today, loc.latitude, loc.longitude, zone),
                dev.zremote.camera.Sun.day(today.plusDays(1), loc.latitude, loc.longitude, zone), dev.zremote.camera.Sun.moon(java.time.Instant.now()))
        }
    }

    /** Dernière position connue du téléphone (calendrier, géolocalisation des photos). */
    @Volatile private var here: android.location.Location? = null

    private fun granted(perm: String) =
        androidx.core.content.ContextCompat.checkSelfPermission(getApplication(), perm) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Déclencheur automatique : la visée (mouvement, éclair ; visages, geste reconnus par le téléphone) ou le micro du
     * téléphone (son) est surveillé, et chaque détection déclenche une vue sans mise au point (réactivité), suivie d'une
     * pause [cooldownMs]. Après un geste, [people] peut demander un compte à rebours. Jusqu'à [maxShots] vues
     * (0 : sans limite) ou l'arrêt demandé. Mouvement, éclair, son : [perHit] vues par détection (bloc 7.4), seuil et
     * zone réglés en direct ([autoThreshold], [autoZone]). [test] : détections montrées sans photo (bloc 7.3), jusqu'à
     * [autoGoLive].
     */
    override fun startAutoTrigger(kind: TriggerKind, sensitivity: Int, cooldownMs: Long, maxShots: Int, people: dev.zremote.camera.PeopleRule,
                                  perHit: Int, test: Boolean, nightS: Int) {
        if (kind == TriggerKind.SOUND && !granted(android.Manifest.permission.RECORD_AUDIO)) {
            fileRequests.tryEmit(FileRequest.Permissions(arrayOf(android.Manifest.permission.RECORD_AUDIO)) { ok ->
                if (ok) startAutoTrigger(kind, sensitivity, cooldownMs, maxShots, people, perHit, test, nightS) else _messages.tryEmit(str(R.string.mic_denied))
            })
            return
        }
        burstStop.set(false)
        val title = str(R.string.seq_auto)
        val what = str(when (kind) {
            TriggerKind.MOTION -> R.string.trigger_motion; TriggerKind.LIGHTNING -> R.string.trigger_lightning; TriggerKind.SOUND -> R.string.trigger_sound
            TriggerKind.FACE -> R.string.trigger_face; TriggerKind.GESTURE -> R.string.trigger_gesture
        })
        if (kind == TriggerKind.LIGHTNING && nightS > 0) { startNightLightning(title, nightS, maxShots); return }
        val smartKind = !kind.gauge
        autoTest = test
        startSequence(title) { update ->
            local.update { it.copy(auto = dev.zremote.app.ui.AutoUi(kind, threshold = autoThresholds[kind] ?: AutoTrigger.DEFAULT_THRESHOLD,
                zone = autoZones[kind] ?: TriggerZone.FULL, test = test)) }
            try {
            var shots = 0
            var hits = 0
            fun basic() = AutoTrigger(kind, autoThresholds[kind] ?: AutoTrigger.DEFAULT_THRESHOLD, autoZones[kind] ?: TriggerZone.FULL).also { autoLive = it }
            var t = if (smartKind) null else basic()
            val smart = if (smartKind) dev.zremote.camera.SmartTrigger(kind, people, sensitivity) else null
            // Visages, geste : les vues de chaque rafale, pour la série à « meilleure photo »
            var batch: MutableList<Int>? = null
            if (smart != null) autoCollect = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                controller.notices.collect { n -> if (n is dev.zremote.camera.CameraNotice.ObjectAdded) batch?.add(n.handle) }
            }
            var shown = 0L
            var gauged = 0L
            fun more() = !burstStop.get() && (autoTest || maxShots == 0 || shots < maxShots)
            fun status(force: Boolean = false) {
                val now = System.currentTimeMillis()
                // Jauge (bloc 7.2) : plus fluide que le texte
                if (smart == null && now - gauged > AUTO_GAUGE_MS) {
                    gauged = now
                    val lv = t?.level ?: 0
                    local.update { l -> if (l.auto == null || l.auto.level == lv) l else l.copy(auto = l.auto.copy(level = lv)) }
                }
                if (!force && now - shown <= 250) return
                shown = now
                val text = when {
                    smart == null && autoTest -> str(R.string.trigger_test, what, t?.level ?: 0, hits)
                    smart == null -> str(R.string.trigger_level, what, t?.level ?: 0, shots)
                    kind == TriggerKind.FACE -> str(R.string.trigger_faces_ready, smart.ready, smart.faces, shots)
                    else -> str(R.string.trigger_gesture_wait, smart.level, shots)
                }
                update(SequenceStatus.Running(title, text, shots, maxShots.takeIf { it > 0 }))
            }
            // Visée perdue (bloc 0.8 : plus d'image depuis VIEW_LOST_MS, écran quitté, visée coupée) : vibration, pause,
            // puis reprise au retour des images, sur une nouvelle référence
            var lost = false
            var since = android.os.SystemClock.elapsedRealtime()
            fun nextFrame(prev: Bitmap?): Bitmap? {
                val b = lastLive
                val now = android.os.SystemClock.elapsedRealtime()
                if (b == null || b === prev) {
                    if (!lost && now - since > VIEW_LOST_MS) {
                        lost = true
                        session.nudge(false)
                        update(SequenceStatus.Running(title, str(R.string.trigger_view_lost, shots), shots, maxShots.takeIf { it > 0 }))
                    }
                    return null
                }
                since = now
                if (lost) {
                    lost = false
                    session.nudge(true)
                    if (smart != null) smart.reset() else t = basic()
                    status(true)
                }
                return b
            }
            suspend fun fire() {
                if (autoTest) {
                    // Essai : la détection est montrée (flash à l'écran, bip), sans photo
                    hits++
                    local.update { it.copy(auto = it.auto?.copy(hits = hits)) }
                    status(true)
                    delay(maxOf(cooldownMs, AUTO_TEST_PAUSE_MS))
                } else if (smart != null) {
                    // Visages, geste (bloc 7.7) : mise au point du boîtier (détection du sujet), puis rafale de 5 vues sur 1 s
                    val t0 = android.os.SystemClock.elapsedRealtime()
                    val burst = java.util.Collections.synchronizedList(mutableListOf<Int>()).also { batch = it }
                    repeat(if (maxShots == 0) SMART_BURST else minOf(SMART_BURST, maxShots - shots)) { i ->
                        val wait = t0 + i * SMART_BURST_MS / SMART_BURST - android.os.SystemClock.elapsedRealtime()
                        if (wait > 0) delay(wait)
                        controller.capture(autofocus = i == 0)
                        shots++
                    }
                    bestSeries(burst)
                    status(true)
                    delay(cooldownMs)
                } else {
                    val n = perHit.coerceIn(1, 5)
                    repeat(if (maxShots == 0) n else minOf(n, maxShots - shots)) { controller.capture(autofocus = false); shots++ }
                    status(true)
                    delay(cooldownMs)
                }
                if (smart != null) smart.reset() else t = basic() // nouvelle référence : la visée a pu changer pendant la prise
                since = android.os.SystemClock.elapsedRealtime()   // la visée reprend après la prise
            }
            status(true)
            if (kind == TriggerKind.SOUND) {
                val mic = openMic() ?: throw java.io.IOException(str(R.string.mic_failed))
                val buf = ShortArray(MIC_RATE / 20) // 50 ms
                try {
                    mic.startRecording()
                    while (more()) {
                        val n = withContext(Dispatchers.IO) { mic.read(buf, 0, buf.size) }
                        if (n <= 0) { delay(20); continue }
                        if (t!!.feed(buf, n)) fire() else status()
                    }
                } finally { runCatching { mic.stop() }; mic.release() }
            } else if (smart != null) {
                // Visages, geste : reconnus sur le téléphone, image de visée après image de visée
                val detector = runCatching { PeopleDetector(getApplication(), kind, people.gesture) }.getOrElse { throw java.io.IOException(str(R.string.detector_failed), it) }
                try {
                    var src: Bitmap? = null
                    while (more()) {
                        delay(30)
                        val b = nextFrame(src) ?: continue
                        src = b
                        val now = android.os.SystemClock.elapsedRealtime()
                        val hit = if (kind == TriggerKind.FACE) smart.feedFaces(detector.faces(b), now)
                            else detector.gesture(b).let { (pose, hands) -> smart.feedPose(pose, now, hands) }
                        if (!hit) { status(); continue }
                        if (kind == TriggerKind.GESTURE && people.countdownMs > 0) {
                            var left = ((people.countdownMs + 999) / 1000).toInt()
                            while (left > 0 && more()) {
                                update(SequenceStatus.Running(title, str(R.string.trigger_countdown, left), shots, maxShots.takeIf { it > 0 }))
                                delay(minOf(1_000L, people.countdownMs - (left - 1) * 1_000L).coerceAtLeast(1))
                                left--
                            }
                            if (!more()) break
                        }
                        fire()
                    }
                } finally { detector.close() }
            } else {
                var src: Bitmap? = null
                while (more()) {
                    delay(15)
                    val b = nextFrame(src) ?: continue
                    src = b
                    val img = withContext(Dispatchers.Default) { LookImaging.luma(b) } ?: continue
                    if (t!!.feed(img)) fire() else status()
                }
            }
            if (shots == 0 && hits > 0) plural(R.plurals.auto_test_done, hits, hits) else plural(R.plurals.seq_auto_done, shots, shots)
            } finally {
                autoLive = null
                autoCollect?.cancel(); autoCollect = null
                local.update { it.copy(auto = null) }
            }
        }
    }

    /**
     * Éclair de nuit (bloc 7.6) : poses de [frameS] s enchaînées (boîtier en M, vitesse fixe, sans AF) jusqu'à l'arrêt ou
     * [maxShots] ; toutes gardées. Chaque vue annoncée est mesurée sur son aperçu : celles avec un éclair sont marquées.
     */
    private fun startNightLightning(title: String, frameS: Int, maxShots: Int) {
        startSequence(title) { update ->
            val calm = mutableListOf<Double>()
            var flashes = 0
            val lock = kotlinx.coroutines.sync.Mutex()
            val watch = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { // abonné avant la première prise
                controller.notices.collect { n ->
                    if (n !is dev.zremote.camera.CameraNotice.ObjectAdded) return@collect
                    launch {
                        val bmp = thumbnail(n.handle)?.asAndroidBitmap() ?: return@launch
                        val mean = withContext(Dispatchers.Default) { LookImaging.luma(bmp)?.px?.average() } ?: return@launch
                        val flash = lock.withLock {
                            dev.zremote.camera.NightFlash.isFlash(mean, calm).also { if (it) flashes++ else calm += mean }
                        }
                        if (flash) markFlash(n.handle)
                    }
                }
            }
            try {
                val n = controller.lightPaintFrames(frameS.toDouble(), null, null, onOpen = { i, _ ->
                    update(SequenceStatus.Running(title, str(R.string.night_running, i + 1, flashes), i, maxShots.takeIf { it > 0 }))
                }) { next -> !burstStop.get() && (maxShots == 0 || next < maxShots) }
                delay(1_500)   // aperçu de la dernière vue
                str(R.string.night_done, n, flashes)
            } finally {
                watch.cancel()
            }
        }
    }

    private suspend fun markFlash(handle: Int) {
        val name = info(handle)?.filename?.uppercase(java.util.Locale.ROOT) ?: return
        val all = flashNames.updateAndGet { (it + name).toList().takeLast(FLASH_MAX).toCollection(LinkedHashSet()) }
        withContext(Dispatchers.IO) { runCatching { flashFile.writeText(all.joinToString("\n")) } }
    }

    /** Seuil (jauge) et zone de chaque déclencheur, retrouvés au lancement suivant (le temps de la séance). */
    private val autoThresholds = java.util.concurrent.ConcurrentHashMap<TriggerKind, Int>()
    private val autoZones = java.util.concurrent.ConcurrentHashMap<TriggerKind, TriggerZone>()
    @Volatile private var autoLive: AutoTrigger? = null
    @Volatile private var autoCollect: kotlinx.coroutines.Job? = null

    /**
     * Série à « meilleure photo » (bloc 7) : les vues d'une rafale ([handles], annoncées pendant la prise) sont analysées
     * sur leur aperçu (yeux ouverts, sourires, netteté) ; la galerie ne montre que la meilleure, avec la série derrière.
     */
    private fun bestSeries(handles: List<Int>) {
        viewModelScope.launch {
            delay(BEST_SETTLE_MS)   // dernières vues annoncées
            val infos = synchronized(handles) { handles.toList() }.distinct().mapNotNull { h -> info(h)?.let { h to it } }
            val jpegs = infos.filter { it.second.format == ObjectFormat.JPEG }
            val use = jpegs.takeIf { it.size >= 2 } ?: infos.filter { ObjectFormat.extension(it.second.format, it.second.filename) in setOf("nef", "nrw") }
            if (use.size < 2) return@launch
            val detector = runCatching { PeopleDetector(getApplication(), TriggerKind.FACE, dev.zremote.camera.Gesture.HAND_UP) }.getOrNull()
            val shots = try {
                use.map { (h, _) ->
                    val bmp = (preview(h) ?: thumbnail(h))?.asAndroidBitmap() ?: return@map dev.zremote.camera.BestShot.Shot(emptyList(), 0.0)
                    val faces = detector?.let { d -> runCatching { d.faces(bmp) }.getOrNull() }.orEmpty()
                    val sharp = withContext(Dispatchers.Default) { LookImaging.luma(bmp)?.let(dev.zremote.camera.BestShot::sharpness) ?: 0.0 }
                    dev.zremote.camera.BestShot.Shot(faces, sharp)
                }
            } finally { detector?.close() }
            val best = use[dev.zremote.camera.BestShot.pick(shots)]
            val group = StackGroup(best.first, best.second.filename, use.map { it.first }, infos.map { it.first }, BEST)
            stackGroups.update { l -> listOf(group) + l.filter { g -> g.lead !in group.all } }
            withContext(Dispatchers.IO) { runCatching { stackStore.save(stackGroups.value) } }
        }
    }

    /** Autre vue « préférée » d'une série : c'est elle que la galerie montre. */
    override fun seriesFavorite(lead: Int, handle: Int) {
        viewModelScope.launch {
            val g = stackGroups.value.firstOrNull { it.lead == lead && it.kind == BEST } ?: return@launch
            if (handle !in g.members || handle == lead) return@launch
            val name = info(handle)?.filename ?: return@launch
            stackGroups.update { l -> l.map { if (it.lead == lead && it.kind == BEST) it.copy(lead = handle, name = name) else it } }
            withContext(Dispatchers.IO) { runCatching { stackStore.save(stackGroups.value) } }
            _messages.tryEmit(str(R.string.favorite_set, name))
        }
    }

    /**
     * Suppression qui garde la préférée de chaque série ([handles] : vues montrées par la galerie) : ses autres vues
     * partent (avec leurs RAW), la préférée et son RAW restent, seuls. Le reste de [handles] s'efface comme d'habitude.
     */
    override fun deleteKeepingFavorites(handles: List<Int>) {
        val present = galleryHandles.value.orEmpty().toSet()
        val infos = galleryInfos.value
        fun stem(name: String?) = name?.substringBeforeLast('.')?.uppercase(java.util.Locale.ROOT)
        val drop = mutableListOf<Int>()
        val series = stackGroups.value.filter { it.kind == BEST && it.lead in handles }
        handles.forEach { h ->
            val g = series.firstOrNull { it.lead == h }
            if (g == null) drop += h
            else g.all.filter { it in present && it != h && stem(infos[it]?.filename) != stem(g.name) }.forEach { drop += it }
        }
        stackGroups.update { l -> l.filter { it !in series } }
        viewModelScope.launch(Dispatchers.IO) { runCatching { stackStore.save(stackGroups.value) } }
        delete(drop)
    }
    @Volatile private var autoTest = false

    override fun autoThreshold(value: Int) {
        val a = local.value.auto ?: return
        val v = value.coerceIn(1, 100)
        autoThresholds[a.kind] = v
        autoLive?.threshold = v
        local.update { it.copy(auto = it.auto?.copy(threshold = v)) }
    }

    override fun autoZone(zone: TriggerZone) {
        val a = local.value.auto ?: return
        if (!a.kind.zoned) return
        val z = zone.normalized()
        autoZones[a.kind] = z
        autoLive?.zone = z
        local.update { it.copy(auto = it.auto?.copy(zone = z)) }
    }

    override fun autoGoLive() {
        autoTest = false
        local.update { it.copy(auto = it.auto?.copy(test = false)) }
    }

    /** Micro du téléphone, 16 kHz mono ; null sans permission ou s'il est occupé. */
    private fun openMic(): android.media.AudioRecord? {
        if (!granted(android.Manifest.permission.RECORD_AUDIO)) return null
        val fmt = android.media.AudioFormat.ENCODING_PCM_16BIT; val ch = android.media.AudioFormat.CHANNEL_IN_MONO
        val size = maxOf(android.media.AudioRecord.getMinBufferSize(MIC_RATE, ch, fmt), MIC_RATE / 5)
        return try {
            android.media.AudioRecord(android.media.MediaRecorder.AudioSource.MIC, MIC_RATE, ch, fmt, size)
                .takeIf { it.state == android.media.AudioRecord.STATE_INITIALIZED || run { it.release(); false } }
        } catch (_: SecurityException) { null } catch (_: IllegalArgumentException) { null }
    }

    // --- Pinceau lumineux ---

    /** Dernier dessin et réglages, retrouvés à la prochaine ouverture (le temps de la séance). */
    private var lpKept = dev.zremote.app.ui.LightPaintUi()
    private var lpRehearsal: kotlinx.coroutines.Job? = null

    private fun lpUpdate(f: (dev.zremote.app.ui.LightPaintUi) -> dev.zremote.app.ui.LightPaintUi) =
        local.update { l -> l.copy(lightPaint = l.lightPaint?.let(f)?.also { lpKept = it.copy(frame = null, run = null) }) }

    private fun nowMs() = System.nanoTime() / 1_000_000

    override fun openLightPainting() {
        val l = local.value
        val aspect = l.frame?.let { it.width.toFloat() / it.height } ?: 1.5f
        val keep = lpKept.drawing.takeIf { kotlin.math.abs(it.aspect - aspect) < 0.01f } ?: dev.zremote.camera.LightDrawing(emptyList(), aspect)
        // Placement (bloc 8.1) : focale du boîtier ; ambiance (8.3) : la visée et les réglages qui l'ont donnée
        val props = controller.properties.value
        val focal = (props[dev.zremote.ptp.Prop.FOCAL_LENGTH]?.current as? PtpValue.Num)?.value?.takeIf { it > 0 }?.div(100.0)
        local.update { it.copy(lightPaint = lpKept.copy(drawing = keep, frame = l.frame, run = null, focal35 = focal ?: lpKept.focal35, lv = null)) }
        viewModelScope.launch {
            if (focal == null) l.lastHandle?.let { h -> runCatching { controller.shotMeta(h) }.getOrNull() }
                ?.let { m -> m.focal35?.toDouble() ?: m.focalMm }?.takeIf { it > 0 }?.let { f -> lpUpdate { it.copy(focal35 = f) } }
            val s0 = controller.shutterCode?.let { c -> props[c]?.current?.let { dev.zremote.camera.PropFormat.physical(c, it) } }
            val iso0 = props[dev.zremote.ptp.Prop.EXPOSURE_INDEX]?.current?.let { dev.zremote.camera.PropFormat.physical(dev.zremote.ptp.Prop.EXPOSURE_INDEX, it) }
            val f0 = props[dev.zremote.ptp.Prop.F_NUMBER]?.current?.let { dev.zremote.camera.PropFormat.physical(dev.zremote.ptp.Prop.F_NUMBER, it) }
            val b = lastLive
            if (s0 != null && iso0 != null && f0 != null && b != null) {
                val mean = withContext(Dispatchers.Default) { LookImaging.luma(b)?.px?.average() }
                if (mean != null) lpUpdate { it.copy(lv = dev.zremote.app.ui.LpLv(mean, s0, iso0, f0)) }
            }
        }
    }

    override fun lpScene(sceneM: Double) = lpUpdate { it.copy(sceneM = sceneM) }

    private var lpPlaceJob: kotlinx.coroutines.Job? = null

    /**
     * Calage par la visée (bloc 8.1) : la torche du téléphone s'allume (dos vers l'appareil), et chaque image de visée
     * la repère ; l'écran, tourné vers le peintre, montre où elle est par rapport au départ de la figure.
     */
    override fun lpPlacing(on: Boolean) {
        lpPlaceJob?.cancel(); lpPlaceJob = null
        torch(on)
        lpUpdate { it.copy(placing = on, spot = null) }
        if (!on) return
        lpPlaceJob = viewModelScope.launch {
            var src: Bitmap? = null
            while (true) {
                delay(80)
                val b = lastLive ?: continue
                if (b === src) continue
                src = b
                val spot = withContext(Dispatchers.Default) { LookImaging.luma(b)?.let(dev.zremote.camera.TorchSpot::find) }
                lpUpdate { if (it.spot == spot) it else it.copy(spot = spot) }
            }
        }
    }

    override fun onCleared() {
        if (lpPlaceJob != null) torch(false)   // la torche ne reste pas allumée après l'appli
        recognizerThread.execute { recognizer?.close(); recognizer = null }
        recognizerThread.shutdown()
        super.onCleared()
    }

    /** Torche du téléphone (flash du dos) ; sans flash ou occupée : rien. */
    private fun torch(on: Boolean) {
        runCatching {
            val cm = getApplication<Application>().getSystemService(android.hardware.camera2.CameraManager::class.java) ?: return
            val id = cm.cameraIdList.firstOrNull { id ->
                val c = cm.getCameraCharacteristics(id)
                c.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
            } ?: return
            cm.setTorchMode(id, on)
        }
    }

    /**
     * Vue test (bloc 8.2) : une pose de [dev.zremote.camera.LightTrace.TEST_S] s aux réglages du pinceau, un bip à
     * l'ouverture ; la trace est mesurée sur l'aperçu de la photo, et l'ISO puis l'ouverture ajustées.
     */
    override fun lpTestShot() {
        val lp = local.value.lightPaint ?: return
        if (lp.run != null || lp.testing) return
        val title = str(R.string.lp_test_title)
        startSequence(title) { update ->
            val handles = java.util.Collections.synchronizedList(mutableListOf<Int>())
            val watch = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { // abonné avant la prise
                controller.notices.collect { n -> if (n is dev.zremote.camera.CameraNotice.ObjectAdded) handles += n.handle }
            }
            lpUpdate { it.copy(testing = true, testNote = null) }
            try {
                update(SequenceStatus.Running(title, str(R.string.lp_test_running), 0, 1))
                controller.lightPaintFrames(dev.zremote.camera.LightTrace.TEST_S.toDouble(), lp.iso, lp.fNumber, onOpen = { _, _ -> beep() }) { it < 1 }
                delay(1_500)   // vue annoncée
            } finally {
                watch.cancel()
                lpUpdate { it.copy(testing = false) }
            }
            val bmp = synchronized(handles) { handles.toList() }.firstNotNullOfOrNull { preview(it) }?.asAndroidBitmap()
            val stats = bmp?.let { b -> withContext(Dispatchers.Default) { LookImaging.luma(b)?.let(dev.zremote.camera.LightTrace::measure) } }
            val note = when {
                bmp == null -> str(R.string.lp_test_unread)
                stats == null -> str(R.string.lp_test_none)
                else -> {
                    val ev = dev.zremote.camera.LightTrace.correction(stats)
                    // Ouverture « du boîtier » : seul l'ISO change
                    val fRef = lp.fNumber ?: controller.properties.value[dev.zremote.ptp.Prop.F_NUMBER]?.current
                        ?.let { dev.zremote.camera.PropFormat.physical(dev.zremote.ptp.Prop.F_NUMBER, it) } ?: 8.0
                    val (iso, f) = dev.zremote.camera.LpSetup.nearest(lp.iso, fRef, ev, dev.zremote.camera.LpSetup.ISOS,
                        if (lp.fNumber == null) listOf(fRef) else dev.zremote.camera.LpSetup.APERTURES)
                    val fText = if (f % 1.0 == 0.0) "${f.toInt()}" else "$f"
                    when {
                        iso == lp.iso && (lp.fNumber == null || f == lp.fNumber) -> str(if (kotlin.math.abs(ev) < 0.3) R.string.lp_test_ok else R.string.lp_test_limit)
                        else -> {
                            lpExposure(iso, if (lp.fNumber == null) null else f)
                            str(if (ev > 0) R.string.lp_test_brighter else R.string.lp_test_darker, iso, fText)
                        }
                    }
                }
            }
            lpUpdate { it.copy(testNote = note) }
            note
        }
    }

    private fun beep() {
        runCatching {
            val tone = android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 90)
            tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 200)
            viewModelScope.launch { delay(400); tone.release() }
        }
    }

    override fun lpDraw(drawing: dev.zremote.camera.LightDrawing) = lpUpdate { it.copy(drawing = drawing) }

    override fun lpSettings(pace: dev.zremote.camera.LpPace, durationS: Int, mirror: Boolean) =
        lpUpdate { it.copy(pace = pace, durationS = durationS, mirror = mirror) }

    /** Suivi de la lumière de l'essai en cours (créé au premier relevé), et son verdict d'abandon. */
    @Volatile private var lpFollower: dev.zremote.camera.LightFollower? = null
    private val lpVerdict = MutableStateFlow<dev.zremote.camera.LpFollow?>(null)

    private fun lpResetFollow() { lpFollower = null; lpVerdict.value = null }

    /**
     * Guide du pinceau lumineux : 3 s pour se placer, puis le tracé. Répétition : sans déclencher. Pose : la durée du
     * tracé, le guide recalé à l'ouverture de l'obturateur. Avec le suivi de la lumière, un écart au motif (ou la lumière
     * perdue) annule l'essai : pose B refermée aussitôt (vitesse fixe : à son terme), photo ratée effacée de la carte,
     * et l'on recommence au début.
     */
    override fun startLightPainting(rehearsal: Boolean) {
        val lp = local.value.lightPaint ?: return
        if (lp.run != null) return
        val plan = lp.drawing.plan(lp.pace, lp.durationS * 1_000L) ?: return
        if (lp.brush.on) { lpBrushStart(plan, lp, rehearsal); return }
        // Poses enchaînées : suivi sur les vues du boîtier (la caméra frontale n'y est pour rien)
        val follow = lp.follow && (!lp.followUnavailable || lp.chain && !rehearsal)
        if (rehearsal) {
            lpRehearsal = viewModelScope.launch {
                try {
                    var attempt = 1
                    var why: dev.zremote.camera.LpFollow? = null
                    while (true) {
                        lpResetFollow()
                        lpUpdate { it.copy(run = dev.zremote.app.ui.LpRun(plan, nowMs() + LP_LEAD_MS, rehearsal = true, open = true, attempt = attempt, restarted = why)) }
                        why = withTimeoutOrNull(LP_LEAD_MS + plan.totalMs + 1_000) { lpVerdict.filterNotNull().first() } ?: break
                        if (!follow) break
                        attempt++
                    }
                } finally { lpResetFollow(); lpUpdate { it.copy(run = null) } }
            }
            return
        }
        val title = str(R.string.seq_lp)
        startSequence(title) { update ->
            // Les essais ratés ne partent pas vers le téléphone : transfert automatique suspendu, repris pour la réussie
            val auto = session.transfers.auto
            // Poses enchaînées : des dizaines de vues, seule leur fusion compte ; elles restent sur la carte
            if (follow || lp.chain) session.transfers.auto = dev.zremote.camera.AutoTransfer.OFF
            try {
                var attempt = 1
                var why: dev.zremote.camera.LpFollow? = null
                var unseen = 0
                var done: String? = null
                while (done == null) {
                    val r = if (lp.chain) lpChainAttempt(plan, lp, follow, attempt, why, title, update) else lpAttempt(plan, lp, follow, attempt, why, title, update)
                    if (r.verdict == null && r.frames != null) {
                        done = processing(LP, update) { up -> lpFuse(plan, r, title, up) } + if (attempt > 1) " · " + str(R.string.lp_attempts, attempt) else ""
                        continue
                    }
                    if (r.verdict == null) {
                        if (follow) for (h in r.added) runCatching { controller.objectInfo(h) }.getOrNull()
                            ?.takeIf { session.transfers.accepts(auto, it) }?.let { session.transfers.enqueue(h, it) }
                        val msg = str(R.string.seq_lp_done, String.format(java.util.Locale.getDefault(), "%.0f", r.ms / 1000.0))
                        done = if (attempt > 1) msg + " · " + str(R.string.lp_attempts, attempt) else msg
                        continue
                    }
                    // Essai annulé : la photo ratée est effacée de la carte
                    lpDiscard(r.added)
                    unseen = if (r.seen) 0 else unseen + 1
                    if (unseen >= 2) throw java.io.IOException(str(R.string.lp_not_seen))
                    if (attempt >= LP_MAX_ATTEMPTS) throw java.io.IOException(str(R.string.lp_gave_up, attempt))
                    why = r.verdict
                    attempt++
                }
                done.orEmpty()
            } catch (e: dev.zremote.camera.CameraController.ManualModeRequired) {
                throw java.io.IOException(str(R.string.lp_needs_m) + (e.reason?.let { " ($it)" } ?: ""))
            } finally {
                session.transfers.auto = auto
                lpResetFollow()
                lpUpdate { it.copy(run = null) }
            }
        }
    }

    private class LpAttempt(
        val ms: Long, val added: List<Int>, val verdict: dev.zremote.camera.LpFollow?, val seen: Boolean,
        /** Poses enchaînées : chaque vue (instants du tracé) et son fichier lisible, dans l'ordre. */
        val frames: List<LpFrame>? = null, val files: List<Int> = emptyList(),
    )

    /** Vue d'un pinceau lumineux enchaîné : ouverte de [openMs] à [closeMs] (ms depuis le début du tracé). */
    private class LpFrame(val openMs: Long, val closeMs: Long)

    /**
     * Un essai en poses enchaînées : une vue de fond pendant le compte à rebours (lumière éteinte), puis des vues de
     * [LightPaintUi.frameS] s jusqu'au bout du tracé. Chaque vue reçue (vignette) s'ajoute à la pose en direct, temps
     * morts comblés, et la lumière y est comparée au dessin (même cadre : pas de recalage) ; avec [follow], un écart
     * arrête l'essai.
     */
    private suspend fun lpChainAttempt(
        plan: dev.zremote.camera.LightPlan, lp: dev.zremote.app.ui.LightPaintUi, follow: Boolean, attempt: Int,
        why: dev.zremote.camera.LpFollow?, title: String, update: (SequenceStatus.Running) -> Unit,
    ): LpAttempt = kotlinx.coroutines.coroutineScope {
        lpResetFollow()
        val ready = str(R.string.lp_get_ready)
        update(SequenceStatus.Running(title, if (attempt > 1) ready + " · " + str(R.string.lp_attempts, attempt) else ready))
        val leadEnd = nowMs() + LP_LEAD_MS
        lpUpdate { it.copy(run = dev.zremote.app.ui.LpRun(plan, leadEnd, rehearsal = false, open = false, attempt = attempt, restarted = why,
            warp = LP_IDENTITY, frames = 0)) }
        var startAt = leadEnd
        val frames = java.util.concurrent.CopyOnWriteArrayList<LpFrame>()
        val added = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val watch = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            controller.notices.filterIsInstance<dev.zremote.camera.CameraNotice.ObjectAdded>().collect { added += it.handle }
        }
        val tol = dev.zremote.camera.LightFollower.tolerance(plan.drawing, lp.followLevel)
        var verdict: dev.zremote.camera.LpFollow? = null
        var seen = false
        var shooting = true
        // Fichier lisible de chaque vue, dans l'ordre de prise (numéro du fichier) : les JPEG, sinon (RAW seul) les RAW
        suspend fun files(): List<Int> {
            val infos = added.toList().distinct().mapNotNull { h -> runCatching { h to controller.objectInfo(h) }.getOrNull() }
                .sortedWith(compareBy<Pair<Int, ObjectInfo>> { it.second.parent.toUInt() }.thenBy { it.second.filename.uppercase() })
            val jpeg = infos.filter { it.second.format == ObjectFormat.JPEG }.map { it.first }
            return jpeg.ifEmpty { infos.filter { ObjectFormat.extension(it.second.format, it.second.filename) in setOf("nef", "nrw") }.map { it.first } }
        }
        // Pose en direct : chaque vue reçue (vignette) s'ajoute, dans l'ordre
        val live = launch {
            var stack: dev.zremote.camera.LightStack? = null
            var i = 0
            var offFrames = 0
            var darkSince: Long? = null
            while (true) {
                val f = frames.getOrNull(i)
                val closed = f != null && (frames.size > i + 1 || !shooting)
                val file = if (closed) files().getOrNull(i) else null
                if (f == null || file == null) {
                    if (!shooting && (f == null || withTimeoutOrNull(3_000) { while (files().size <= i) delay(150) } == null)) break
                    delay(120); continue
                }
                val px = lpLiveFrame(file, plan.drawing.aspect, stack?.let { it.w to it.h })
                if (px != null) {
                    val st = stack ?: dev.zremote.camera.LightStack(plan, px.first, px.second).also { stack = it }
                    val streak = withContext(Dispatchers.Default) { st.add(px.third, f.openMs, f.closeMs) }
                    val img = withContext(Dispatchers.Default) { Bitmap.createBitmap(st.image, st.w, st.h, Bitmap.Config.ARGB_8888).asImageBitmap() }
                    // Suivi : la traînée de la vue comparée au dessin pendant sa pose
                    var state: dev.zremote.camera.LpFollow? = null
                    if (i > 0) {
                        val expected = plan.at(f.openMs).on || plan.at(f.closeMs).on
                        if (streak != null) {
                            seen = true; darkSince = null
                            val gap = dev.zremote.camera.LightTrail.deviation(streak, f.openMs, f.closeMs, plan, st.w, st.h)
                            offFrames = if (gap != null && gap > tol) offFrames + 1 else 0
                            // Trois vues de suite hors du motif : une seule peut être mal lue (reflet, flou de bougé)
                            state = if (offFrames >= 3) dev.zremote.camera.LpFollow.OFF_TRACK else dev.zremote.camera.LpFollow.ON_TRACK
                        } else if (expected) {
                            val since = darkSince ?: f.openMs.also { darkSince = it }
                            state = if (f.closeMs - since >= LP_LOST_MS) dev.zremote.camera.LpFollow.LOST else dev.zremote.camera.LpFollow.WARMING
                        }
                    }
                    val at = streak?.let { it.ex / st.w to it.ey / st.h }
                    lpUpdate { u -> u.copy(run = u.run?.let { r -> r.copy(liveImage = img, frames = i, follow = state ?: r.follow, seen = at ?: r.seen) }) }
                    if (follow && verdict == null && (state == dev.zremote.camera.LpFollow.OFF_TRACK || state == dev.zremote.camera.LpFollow.LOST)) {
                        verdict = state
                        update(SequenceStatus.Running(title, str(if (state == dev.zremote.camera.LpFollow.LOST) R.string.lp_lost else R.string.lp_off_track)))
                    }
                }
                i++
            }
        }
        var n = 0
        try {
            delay(200)
            update(SequenceStatus.Running(title, str(R.string.lp_preparing)))
            n = controller.lightPaintFrames(lp.frameS.toDouble(), lp.iso, lp.fNumber, onOpen = { i, secs ->
                val now = nowMs()
                if (i == 1) {
                    startAt = now
                    lpUpdate { it.copy(run = it.run?.copy(startAtMs = now, open = true)) }
                    update(SequenceStatus.Running(title, str(R.string.lp_chain_running)))
                }
                val open = now - startAt
                frames += LpFrame(open, open + (secs * 1000).toLong())
            }) { next ->
                when {
                    next == 0 -> true
                    next == 1 -> { delay((leadEnd - nowMs()).coerceAtLeast(0)); true }    // fond pris : fin du compte à rebours
                    else -> verdict == null && nowMs() - startAt < plan.totalMs
                }
            }
        } finally {
            shooting = false
        }
        withTimeoutOrNull(5_000) { while (files().size < n) delay(150) }
        live.join()
        watch.cancel()
        val fs = files()
        LpAttempt(nowMs() - startAt, added.distinct(), verdict, seen, frames.toList().take(fs.size), fs)
    }

    /**
     * Vue d'une pose enchaînée pour la pose en direct : le grand aperçu du boîtier (la vignette standard, 160 × 120 avec
     * bandes noires, à défaut), recadré au format de la photo (bandes ôtées), à 480 px de large ou à [size].
     */
    private suspend fun lpLiveFrame(handle: Int, aspect: Float, size: Pair<Int, Int>?): Triple<Int, Int, IntArray>? {
        val info = runCatching { controller.objectInfo(handle) }.getOrNull()
        val bytes = runCatching { controller.preview(handle) }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: runCatching { controller.thumbnail(handle) }.getOrNull() ?: return null
        val ratio = info?.takeIf { it.imageWidth > 0 && it.imageHeight > 0 }?.let { it.imageWidth.toFloat() / it.imageHeight } ?: aspect
        return withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply { inSampleSize = MediaStoreAlbum.sampleFor(bounds.outWidth, bounds.outHeight, 960) }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@withContext null
            // Au format de la photo : la vignette standard est en 4:3 avec des bandes noires
            val (cw, ch) = if (bmp.width.toFloat() / bmp.height > ratio) (bmp.height * ratio).toInt() to bmp.height else bmp.width to (bmp.width / ratio).toInt()
            val (w, h) = size ?: (480 to (480 / ratio).toInt())
            val crop = Bitmap.createBitmap(bmp, (bmp.width - cw) / 2, (bmp.height - ch) / 2, cw.coerceAtLeast(1), ch.coerceAtLeast(1))
            val sized = crop.scale(w, h)
            val px = IntArray(w * h).also { sized.getPixels(it, 0, w, 0, 0, w, h) }
            if (crop !== bmp) crop.recycle(); if (sized !== crop) sized.recycle(); bmp.recycle()
            Triple(w, h, px)
        }
    }

    /**
     * Fusion finale des poses enchaînées : chaque vue en pleine définition (en pleine définition, plus petite si la mémoire manque), cumulée en
     * « éclaircir », temps morts comblés ; enregistrée dans l'album comme version de la première vue, la série étant
     * une seule photo dans la galerie.
     */
    private suspend fun lpFuse(plan: dev.zremote.camera.LightPlan, r: LpAttempt, title: String, update: (SequenceStatus.Running) -> Unit): String {
        val frames = r.frames.orEmpty()
        if (r.files.size < 2 || frames.size < 2) throw java.io.IOException(str(R.string.lp_chain_no_frames))
        suspend fun fuse(maxPx: Int): Pair<dev.zremote.camera.LightStack, ByteArray> {
            var stack: dev.zremote.camera.LightStack? = null
            for ((i, h) in r.files.withIndex()) {
                update(SequenceStatus.Running(title, str(R.string.lp_fusing, i + 1, r.files.size), i, r.files.size))
                val info = controller.objectInfo(h)
                val (w, hh, px) = decodeShot(h, info, maxPx, stack?.let { it.w to it.h })
                val st = stack ?: dev.zremote.camera.LightStack(plan, w, hh).also { stack = it }
                withContext(Dispatchers.Default) { st.add(px, frames[i].openMs, frames[i].closeMs) }
            }
            val st = stack!!
            val bytes = withContext(Dispatchers.Default) {
                val bmp = Bitmap.createBitmap(st.image, st.w, st.h, Bitmap.Config.ARGB_8888)
                java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, MERGED_QUALITY, it); bmp.recycle() }.toByteArray()
            }
            return st to bytes
        }
        val (st, bytes) = fullRes { fuse(it) }
        val lead = r.files.first()
        val leadInfo = controller.objectInfo(lead)
        val group = StackGroup(lead, leadInfo.filename, r.files, r.added, LP)
        stackGroups.update { l -> listOf(group) + l.filter { it.lead != group.lead } }
        withContext(Dispatchers.IO) { runCatching { stackStore.save(stackGroups.value) } }
        withContext(Dispatchers.IO) { album.save(LookAlbum.name(leadInfo.filename, LP), bytes) }
        return str(R.string.seq_lp_chain_done, r.files.size, st.bridges).also { announce(LP, leadInfo.filename, lead, it) }
    }

    /** Un essai de pose : compte à rebours, réglages, pose ; interrompu si le suivi juge la lumière hors du motif. */
    private suspend fun lpAttempt(
        plan: dev.zremote.camera.LightPlan, lp: dev.zremote.app.ui.LightPaintUi, follow: Boolean, attempt: Int,
        why: dev.zremote.camera.LpFollow?, title: String, update: (SequenceStatus.Running) -> Unit,
    ): LpAttempt = kotlinx.coroutines.coroutineScope {
        lpResetFollow()
        val ready = str(R.string.lp_get_ready)
        update(SequenceStatus.Running(title, if (attempt > 1) ready + " · " + str(R.string.lp_attempts, attempt) else ready))
        lpUpdate { it.copy(run = dev.zremote.app.ui.LpRun(plan, nowMs() + LP_LEAD_MS, rehearsal = false, open = false, attempt = attempt, restarted = why)) }
        val added = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val watch = launch { controller.notices.filterIsInstance<dev.zremote.camera.CameraNotice.ObjectAdded>().collect { added += it.handle } }
        var stoppable = false
        var verdict: dev.zremote.camera.LpFollow? = null
        val exposure = async {
            delay(LP_LEAD_MS)
            update(SequenceStatus.Running(title, str(R.string.lp_preparing)))
            controller.lightPaintExposure(plan.totalMs, lp.iso, lp.fNumber, stoppable = follow) { s ->
                stoppable = s
                lpUpdate { it.copy(run = it.run?.copy(startAtMs = nowMs(), open = true)) }
                update(SequenceStatus.Running(title, str(R.string.lp_bulb)))
            }
        }
        val judge = if (follow) launch {
            verdict = lpVerdict.filterNotNull().first()
            update(SequenceStatus.Running(title, str(if (verdict == dev.zremote.camera.LpFollow.LOST) R.string.lp_lost else R.string.lp_off_track)))
            if (stoppable) exposure.cancel()
        } else null
        val ms = try { exposure.await() } catch (e: kotlinx.coroutines.CancellationException) {
            currentCoroutineContext().ensureActive()
            if (verdict == null) throw e
            0L
        }
        judge?.cancel()
        // La photo arrive sur la carte un peu après la fermeture (NEF puis JPEG)
        if (verdict != null || follow) { withTimeoutOrNull(5_000) { while (added.isEmpty()) delay(100) }; delay(800) }
        watch.cancel()
        LpAttempt(ms, added.distinct(), verdict, lpFollower?.seen ?: false)
    }

    private suspend fun lpDiscard(handles: List<Int>) {
        if (handles.isEmpty()) return
        val r = runCatching { controller.deleteObjects(handles) }.getOrNull() ?: return
        forget(r.deleted)
    }

    override fun lpFollow(on: Boolean, level: Int) = lpUpdate { it.copy(follow = on, followLevel = level, followUnavailable = if (on) false else it.followUnavailable) }

    override fun lpFollowUnavailable() = lpUpdate { it.copy(followUnavailable = true) }

    override fun lpSeen(x: Float?, y: Float?, aspect: Float) {
        val lp = local.value.lightPaint ?: return
        val run = lp.run ?: return
        if (!run.open || run.frozenAtMs != null) return
        val t = nowMs() - run.startAtMs
        if (t < 0) return
        val f = lpFollower ?: dev.zremote.camera.LightFollower(run.plan, aspect, dev.zremote.camera.LightFollower.tolerance(run.plan.drawing, lp.followLevel))
            .also { lpFollower = it }
        val v = f.add(t, x, y)
        val p = f.position
        val w = f.warp()?.toList()
        // Sans « recommencer », le suivi s'affiche (sur le trait ou non) mais n'annule pas la pose
        lpUpdate { it.copy(run = it.run?.copy(follow = v, seen = p?.let { q -> q[0] to q[1] }, warp = w)) }
        if (lp.follow && (v == dev.zremote.camera.LpFollow.OFF_TRACK || v == dev.zremote.camera.LpFollow.LOST)) lpVerdict.value = v
    }

    override fun lpChain(chain: Boolean, frameS: Float) = lpUpdate { it.copy(chain = chain, frameS = frameS) }

    // --- Pinceau-téléphone : le téléphone est la lumière ---

    private var brushArmed: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    private var brushDone: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override fun lpBrush(brush: dev.zremote.app.ui.LpBrush) = lpUpdate { it.copy(brush = brush) }

    override fun lpBrushReady() {
        val run = local.value.lightPaint?.run ?: return
        if (!run.brush || run.armed) return
        lpUpdate { it.copy(run = it.run?.copy(armed = true, startAtMs = nowMs() + LP_LEAD_MS)) }
        brushArmed?.complete(Unit)
    }

    override fun lpBrushDone(result: dev.zremote.app.ui.LpBrushResult?) {
        if (result != null) lpUpdate { it.copy(brushResult = result) }
        brushDone?.complete(Unit)
    }

    /**
     * Pinceau-téléphone : la visée se calibre (le téléphone pointe le centre du cadre, immobile), compte à rebours, puis
     * une seule pose B : l'écran du téléphone ne s'allume que sur le tracé ; rythme libre, la pose se referme quand le
     * dessin est fini (ou au plus [BRUSH_MAX_MS]) ; minuté, à la durée du tracé. Répétition : sans déclencher, avec bilan.
     */
    private fun lpBrushStart(plan: dev.zremote.camera.LightPlan, lp: dev.zremote.app.ui.LightPaintUi, rehearsal: Boolean) {
        val armed = kotlinx.coroutines.CompletableDeferred<Unit>().also { brushArmed = it }
        val done = kotlinx.coroutines.CompletableDeferred<Unit>().also { brushDone = it }
        val waiting = Long.MAX_VALUE / 4
        val limit = if (lp.brush.timed) plan.totalMs + 1_500 else BRUSH_MAX_MS
        if (rehearsal) {
            lpRehearsal = viewModelScope.launch {
                try {
                    lpUpdate { it.copy(brushResult = null, run = dev.zremote.app.ui.LpRun(plan, waiting, rehearsal = true, open = true, brush = true, armed = false)) }
                    armed.await()
                    withTimeoutOrNull(LP_LEAD_MS + limit) { done.await() }
                } finally { lpUpdate { it.copy(run = null) } }
            }
            return
        }
        val title = str(R.string.seq_lp)
        startSequence(title) { update ->
            try {
                update(SequenceStatus.Running(title, str(R.string.lp_brush_aim)))
                lpUpdate { it.copy(run = dev.zremote.app.ui.LpRun(plan, waiting, rehearsal = false, open = false, brush = true, armed = false)) }
                armed.await()
                update(SequenceStatus.Running(title, str(R.string.lp_get_ready)))
                delay(LP_LEAD_MS)
                update(SequenceStatus.Running(title, str(R.string.lp_preparing)))
                val ms = kotlinx.coroutines.coroutineScope {
                    var finished = false
                    var openAt = 0L
                    val exposure = async {
                        controller.lightPaintExposure(if (lp.brush.timed) plan.totalMs else BRUSH_MAX_MS, lp.iso, lp.fNumber, stoppable = true) {
                            openAt = nowMs()
                            lpUpdate { it.copy(run = it.run?.copy(startAtMs = openAt, open = true)) }
                            update(SequenceStatus.Running(title, str(R.string.lp_bulb)))
                        }
                    }
                    // Dessin fini : la pose B se referme aussitôt (la photo est gardée)
                    val stop = launch { done.await(); finished = true; exposure.cancel() }
                    try { exposure.await() } catch (e: kotlinx.coroutines.CancellationException) {
                        currentCoroutineContext().ensureActive()
                        if (!finished) throw e
                        nowMs() - openAt
                    } finally { stop.cancel() }
                }
                str(R.string.seq_lp_done, String.format(java.util.Locale.getDefault(), "%.0f", ms / 1000.0))
            } catch (e: dev.zremote.camera.CameraController.ManualModeRequired) {
                throw java.io.IOException(str(R.string.lp_needs_m) + (e.reason?.let { " ($it)" } ?: ""))
            } finally {
                lpUpdate { it.copy(run = null) }
            }
        }
    }

    override fun lpLiveBack(on: Boolean) = lpUpdate { it.copy(liveBack = on, followUnavailable = if (on) false else it.followUnavailable) }

    override fun lpExposure(iso: Int, fNumber: Double?) = lpUpdate { it.copy(iso = iso, fNumber = fNumber) }

    override fun stopLightPainting() {
        val run = local.value.lightPaint?.run ?: return
        if (run.rehearsal) lpRehearsal?.cancel() else cancelSequence()
    }

    override fun closeLightPainting() {
        if (local.value.lightPaint?.placing == true) lpPlacing(false)
        stopLightPainting()
        local.update { it.copy(lightPaint = null) }
    }

    // --- Double exposition ---

    /**
     * Première vue de l'exposition multiple : pixels réduits ; [handle] : fichier de la carte (null : photo du
     * téléphone) ; [fresh] : prise pour l'occasion ([all] : ses fichiers) ; [load] : pixels à [maxPx] px au plus.
     */
    private class DexpSource(val handle: Int?, val w: Int, val h: Int, val px: IntArray, val fresh: Boolean, val all: List<Int>,
                             val load: suspend (maxPx: Int) -> Triple<Int, Int, IntArray>)
    /** Vue ajoutée au montage : fichier lisible, ses fichiers, sa place et sa fusion (bloc 6.6). */
    private class DexpShot(val handle: Int, val info: ObjectInfo, val all: List<Int>, val step: dev.zremote.camera.DexpStep)
    /** Exposition multiple enregistrée, gardée pour en reprendre la dernière vue (bloc 6.7). */
    private class DexpRetake(val first: DexpSource, val shots: List<DexpShot>, val acc: dev.zremote.camera.DexpImage,
                             val mask: dev.zremote.camera.DexpMask?, val ui: DexpUi)

    @Volatile private var dexpA: DexpSource? = null
    /** Vues ajoutées après la première, dans l'ordre. */
    @Volatile private var dexpShots: List<DexpShot> = emptyList()
    /** Montage réduit (visée), mis à jour à chaque vue. */
    @Volatile private var dexpAcc: dev.zremote.camera.DexpImage? = null
    /** Détourage de la personne du montage (bloc 6.2), calculé en fond après chaque vue ; null : aucune. */
    @Volatile private var dexpMask: dev.zremote.camera.DexpMask? = null
    private var dexpMaskJob: kotlinx.coroutines.Job? = null
    /** « Appliquer les réglages à la visée » forcé le temps de l'outil (bloc 6.1), à rétablir. */
    private var dexpLv: List<Pair<Int, PtpValue>> = emptyList()
    private var dexpLvJob: kotlinx.coroutines.Job? = null
    /** Nombre de vues choisi au départ (bloc 6.3), pour une première vue choisie dans une galerie. */
    private var dexpTotal = 2
    private var dexpRetake: DexpRetake? = null
    /** La dernière exposition multiple peut être reprise (bouton de la fenêtre de fin). */
    val dexpRetakable = MutableStateFlow(false)

    /**
     * Exposition multiple de [total] vues : [fromHandle] (photo de la carte) devient la première ; sans elle, la visée
     * s'ouvre et l'utilisateur déclenche la première vue (appli ou boîtier). Chaque vue suivante se voit fusionnée en
     * direct avec le montage, selon le mode conseillé d'après lui.
     */
    override fun startDoubleExposure(fromHandle: Int?, total: Int) {
        if (session.runner.isRunning) return
        dexpTotal = total.coerceIn(2, DEXP_MAX)
        clearDexp()
        dexpRetake = null; dexpRetakable.value = false
        dexpLvOn()
        screen.value = Screen.CAMERA
        if (fromHandle == null) {
            local.update { it.copy(dexp = DexpUi(waiting = true, total = dexpTotal)) }
            return
        }
        launchAction(str(R.string.dexp_title)) {
            local.update { it.copy(dexp = DexpUi(loading = true, total = dexpTotal)) }
            try {
                val info = controller.objectInfo(fromHandle)
                dexpFirst(fromHandle, false, listOf(fromHandle)) { max -> decodeShot(fromHandle, info, max) }
            } catch (t: Throwable) {
                clearDexp()
                throw t
            }
        }
    }

    /** Première vue lue ([load]) : aperçu réduit, fusion conseillée, visée en mélange direct. */
    private suspend fun dexpFirst(handle: Int?, fresh: Boolean, all: List<Int>, load: suspend (Int) -> Triple<Int, Int, IntArray>) {
        val (w, h, px) = load(DEXP_PREVIEW_PX)
        val sug = DoubleExposure.suggest(dev.zremote.camera.Luma.ofArgb(w, h, px))
        val acc = withContext(Dispatchers.Default) { dexpSmall(dev.zremote.camera.DexpImage(w, h, px), DEXP_LIVE_PX) }
        val thumb = withContext(Dispatchers.Default) { dexpThumb(acc) }
        dexpA = DexpSource(handle, w, h, px, fresh, all, load)
        dexpShots = emptyList()
        dexpAcc = acc
        local.update { it.copy(dexp = DexpUi(settings = sug.settings, suggestion = sug, first = thumb, total = dexpTotal, taken = 1)) }
        dexpSegment(acc, sug)
        _messages.tryEmit(str(R.string.dexp_ready))
    }

    /** Image réduite à [max] px au plus sur le grand côté. */
    private fun dexpSmall(img: dev.zremote.camera.DexpImage, max: Int): dev.zremote.camera.DexpImage {
        val big = maxOf(img.w, img.h)
        if (big <= max) return img
        val w = maxOf(1, img.w * max / big); val h = maxOf(1, img.h * max / big)
        val src = Bitmap.createBitmap(img.px, img.w, img.h, Bitmap.Config.ARGB_8888)
        val s = src.scale(w, h); src.recycle()
        return dev.zremote.camera.DexpImage(w, h, IntArray(w * h).also { s.getPixels(it, 0, w, 0, 0, w, h); s.recycle() })
    }

    private fun dexpThumb(img: dev.zremote.camera.DexpImage): ImageBitmap =
        Bitmap.createBitmap(img.px, img.w, img.h, Bitmap.Config.ARGB_8888)
            .scale(maxOf(1, img.w * 160 / maxOf(img.w, img.h)), maxOf(1, img.h * 160 / maxOf(img.w, img.h))).asImageBitmap()

    /**
     * Détourage du montage [acc] en fond (bloc 6.2) : une personne trouvée, la silhouette par détourage devient le
     * conseil (et le réglage, s'il suivait le conseil). Le détourage indisponible ou en échec laisse le seuil.
     */
    private fun dexpSegment(acc: dev.zremote.camera.DexpImage, sug: dev.zremote.camera.DexpSuggestion) {
        dexpMaskJob?.cancel()
        dexpMask = null
        dexpMaskJob = viewModelScope.launch {
            val m = (try { PersonMask.of(acc) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }) ?: return@launch
            if (dexpAcc !== acc) return@launch
            dexpMask = m
            val person = DoubleExposure.suggestPerson(sug)
            local.update { st -> st.copy(dexp = st.dexp?.let { d ->
                d.copy(person = true, suggestion = person, settings = if (d.settings == sug.settings) person.settings else d.settings) }) }
        }
    }

    /** « Appliquer les réglages à la visée » le temps de l'outil (bloc 6.1), en silence, si le boîtier l'accepte. */
    private fun dexpLvOn() {
        val prev = dexpLvJob
        dexpLvJob = viewModelScope.launch {
            prev?.join()
            if (dexpLv.isNotEmpty()) return@launch
            dexpLv = try {
                controller.forceSettings(listOf(dev.zremote.camera.CapabilityProbe.APPLY_LV_SETTING to PtpValue.Num(1),
                    dev.zremote.camera.CapabilityProbe.VIEW_SHOW_EFFECTS to PtpValue.Num(1)))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { emptyList() }
        }
    }

    private fun dexpLvOff() {
        val prev = dexpLvJob
        dexpLvJob = viewModelScope.launch {
            prev?.join()
            val l = dexpLv
            dexpLv = emptyList()
            if (l.isNotEmpty()) try { controller.restoreSettings(l) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { }
        }
    }

    /** Fin ou abandon : plus de montage en cours, réglage de la visée rétabli. */
    private fun clearDexp() {
        dexpMaskJob?.cancel()
        dexpA = null; dexpShots = emptyList(); dexpAcc = null; dexpMask = null
        local.update { it.copy(dexp = null) }
        dexpLvOff()
    }

    /**
     * Exposition multiple à partir d'une photo existante : galerie de l'appli (photos du boîtier, choisies d'un toucher)
     * ou, [phone], une photo du téléphone (sélecteur du système).
     */
    override fun pickDoubleExposure(phone: Boolean, total: Int) {
        if (session.runner.isRunning) return
        dexpTotal = total.coerceIn(2, DEXP_MAX)
        if (phone) { fileRequests.tryEmit(FileRequest.PickPhoto { uri -> startDoubleExposureFrom(uri) }); return }
        dexpPicking.value = true
        openGallery()
    }

    override fun cancelPick() { dexpPicking.value = false }

    /** Première vue : une photo du téléphone ([uri]), redressée selon son EXIF. */
    private fun startDoubleExposureFrom(uri: android.net.Uri) {
        clearDexp()
        dexpRetake = null; dexpRetakable.value = false
        dexpLvOn()
        screen.value = Screen.CAMERA
        launchAction(str(R.string.dexp_title)) {
            local.update { it.copy(dexp = DexpUi(loading = true, total = dexpTotal)) }
            try {
                dexpFirst(null, false, emptyList()) { max -> decodePhone(uri, max) }
            } catch (t: Throwable) {
                clearDexp()
                throw t
            }
        }
    }

    /** Pixels d'une photo du téléphone, [maxPx] px au plus sur le grand côté, orientation EXIF appliquée. */
    private suspend fun decodePhone(uri: android.net.Uri, maxPx: Int): Triple<Int, Int, IntArray> = withContext(Dispatchers.IO) {
        val src = android.graphics.ImageDecoder.createSource(getApplication<Application>().contentResolver, uri)
        val bmp = android.graphics.ImageDecoder.decodeBitmap(src) { d, info, _ ->
            d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            val big = maxOf(info.size.width, info.size.height)
            if (big > maxPx) d.setTargetSize(maxOf(1, info.size.width * maxPx / big), maxOf(1, info.size.height * maxPx / big))
        }
        val w = bmp.width; val h = bmp.height
        Triple(w, h, IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h); bmp.recycle() })
    }

    override fun dexpMove(dx: Float, dy: Float, zoom: Float, turn: Float) =
        local.update { it.copy(dexp = it.dexp?.let { d -> d.copy(layer = d.layer.moved(dx, dy, zoom, turn)) }) }

    override fun dexpSettings(settings: DexpSettings) = local.update { it.copy(dexp = it.dexp?.copy(settings = settings)) }

    override fun dexpReset() = local.update { it.copy(dexp = it.dexp?.let { d -> d.copy(layer = DexpLayer(), settings = d.suggestion?.settings ?: d.settings) }) }

    override fun dexpSwap() = local.update { it.copy(dexp = it.dexp?.let { d -> d.copy(moveNew = !d.moveNew, layer = DexpLayer()) }) }

    override val doubleExposureReady: Boolean
        get() = controller.state.value is ControllerState.Connected   // tous niveaux (bloc 6.4)

    override fun doubleExposure(handle: Int) { dexpPicking.value = false; startDoubleExposure(handle, dexpTotal) }

    override fun cancelDoubleExposure() = clearDexp()

    /** Aperçu : la visée (réduite) fusionnée avec le montage, selon la pose, les réglages et le calque déplacé. */
    private fun dexpPreview(live: Bitmap, acc: dev.zremote.camera.DexpImage): ImageBitmap? {
        val d = local.value.dexp ?: return null
        val w = minOf(live.width, DEXP_LIVE_PX); val h = live.height * w / live.width
        val b = if (live.width == w) live else live.scale(w, h)
        val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h); if (b !== live) b.recycle() }
        val out = DoubleExposure.step(acc, dev.zremote.camera.DexpImage(w, h, px), dev.zremote.camera.DexpStep(d.layer, d.settings, d.moveNew, dexpMask), shotSpare = true)
        return Bitmap.createBitmap(out.px, out.w, out.h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    /** Vue prise avec le déclencheur de l'appli. */
    private fun shootDexp(autofocus: Boolean) = dexpShot { collectShots { controller.capture(autofocus) }.second }

    /** Vues annoncées pendant une exposition multiple sans prise de l'appli : le déclencheur du boîtier. */
    private val dexpOutside = java.util.Collections.synchronizedList(mutableListOf<Int>())
    private var dexpOutsideJob: kotlinx.coroutines.Job? = null

    /**
     * Vue déclenchée sur le boîtier : elle entre dans le montage aussi (le temps que RAW et JPEG soient annoncés).
     * Rien si l'appli prend elle-même une vue (séquence en cours) ou si une vue est en cours de lecture.
     */
    private fun dexpFromCamera(handle: Int) {
        val d = local.value.dexp
        if (d == null || d.loading || session.runner.isRunning || local.value.capturing) return
        dexpOutside += handle
        if (dexpOutsideJob?.isActive == true) return
        dexpOutsideJob = viewModelScope.launch {
            delay(1_500)
            val hs = synchronized(dexpOutside) { dexpOutside.toList().also { dexpOutside.clear() } }
            dexpShot { hs }
        }
    }

    /**
     * Une vue ([shoot] : ses fichiers) : la première (prise par l'utilisateur), une vue intermédiaire (ajoutée au
     * montage réduit, avec sa place et sa fusion, bloc 6.6), ou la dernière : montage en pleine définition,
     * enregistré comme version de la dernière vue.
     */
    private fun dexpShot(shoot: suspend () -> List<Int>) {
        val d = local.value.dexp ?: return
        if (d.loading) return
        val title = str(R.string.dexp_title)
        if (d.waiting) {
            launchAction(title) {
                local.update { it.copy(dexp = it.dexp?.copy(loading = true)) }
                try {
                    val hs = shoot()
                    val pick = pickReadable(hs) ?: throw java.io.IOException(str(R.string.dexp_no_file))
                    val info = controller.objectInfo(pick)
                    dexpFirst(pick, true, hs) { max -> decodeShot(pick, info, max) }
                } catch (t: Throwable) {
                    local.update { it.copy(dexp = it.dexp?.copy(loading = false)) }
                    throw t
                }
            }
            return
        }
        val a = dexpA ?: return
        val acc = dexpAcc ?: return
        val mask = dexpMask
        val step = dev.zremote.camera.DexpStep(d.layer, d.settings, d.moveNew, mask?.takeIf { d.settings.useMask })
        if (d.taken + 1 < d.total) {
            launchAction(title) {
                local.update { it.copy(dexp = it.dexp?.copy(loading = true)) }
                try {
                    val hs = shoot()
                    val b = pickReadable(hs) ?: throw java.io.IOException(str(R.string.dexp_no_file))
                    val info = controller.objectInfo(b)
                    val (w, h, px) = decodeShot(b, info, DEXP_LIVE_PX)
                    val next = withContext(Dispatchers.Default) { DoubleExposure.step(acc, dev.zremote.camera.DexpImage(w, h, px), step, shotSpare = true) }
                    val sug = DoubleExposure.suggest(dev.zremote.camera.Luma.ofArgb(next.w, next.h, next.px))
                    val thumb = withContext(Dispatchers.Default) { dexpThumb(next) }
                    dexpShots = dexpShots + DexpShot(b, info, hs, step)
                    dexpAcc = next
                    local.update { st -> st.copy(dexp = st.dexp?.let { x -> x.copy(loading = false, taken = d.taken + 1, layer = DexpLayer(), moveNew = false,
                        suggestion = sug, first = thumb, person = false, settings = x.settings.copy(useMask = false)) }) }
                    dexpSegment(next, sug)
                    _messages.tryEmit(str(R.string.dexp_added, d.taken + 1, d.total))
                } catch (t: Throwable) {
                    local.update { it.copy(dexp = it.dexp?.copy(loading = false)) }
                    throw t
                }
            }
            return
        }
        val before = dexpShots
        startSequence(title) { update ->
            update(SequenceStatus.Running(title, str(R.string.dexp_shooting, d.total, d.total), d.taken, d.total))
            val hs = shoot()
            val b = pickReadable(hs) ?: throw java.io.IOException(str(R.string.dexp_no_file))
            val bInfo = controller.objectInfo(b)
            val shots = before + DexpShot(b, bInfo, hs, step)
            processing(DEXP, update) { up ->
                up(SequenceStatus.Running(title, str(R.string.dexp_merging), d.total - 1, d.total))
                val bytes = fullRes { mergeDexp(a, shots, it) }
                // Groupe de la galerie : la dernière vue en tête, puis les précédentes ; vues prises pour l'occasion masquées
                val members = shots.asReversed().map { it.handle } + listOfNotNull(a.handle)
                val files = shots.flatMap { it.all } + if (a.fresh) a.all else emptyList()
                val group = StackGroup(b, bInfo.filename, members, files, DEXP)
                stackGroups.update { l -> listOf(group) + l.filter { it.lead != group.lead } }
                withContext(Dispatchers.IO) { runCatching { stackStore.save(stackGroups.value) } }
                withContext(Dispatchers.IO) { album.save(LookAlbum.name(bInfo.filename, DEXP), bytes.second) }
                dexpRetake = DexpRetake(a, before, acc, mask, d.copy(loading = false, preview = null))
                clearDexp()
                dexpRetakable.value = true
                str(R.string.dexp_saved, String.format(java.util.Locale.ROOT, "%.1f", bytes.first / 1e6), d.total).also { announce(DEXP, bInfo.filename, b, it) }
            }
        }
    }

    /** Reprendre la dernière vue (bloc 6.7) : le montage revient avant elle, avec sa place et sa fusion. */
    fun retakeDexp() {
        val r = dexpRetake ?: return
        if (session.runner.isRunning) return
        session.runner.dismiss()
        dexpRetake = null; dexpRetakable.value = false
        dexpA = r.first; dexpShots = r.shots; dexpAcc = r.acc; dexpMask = r.mask
        dexpTotal = r.ui.total
        dexpLvOn()
        screen.value = Screen.CAMERA
        local.update { it.copy(dexp = r.ui) }
    }

    /** Montage en pleine définition : la première vue, puis chaque vue avec sa place et sa fusion. */
    private suspend fun mergeDexp(a: DexpSource, shots: List<DexpShot>, maxPx: Int): Pair<Int, ByteArray> {
        val (aw, ah, apx) = a.load(maxPx)
        var acc = dev.zremote.camera.DexpImage(aw, ah, apx)
        for (shot in shots) {
            val (w, h, px) = decodeShot(shot.handle, shot.info, maxPx)
            val prev = acc
            acc = withContext(Dispatchers.Default) { DoubleExposure.step(prev, dev.zremote.camera.DexpImage(w, h, px), shot.step, accSpare = true, shotSpare = true) }
        }
        val out = acc
        return withContext(Dispatchers.Default) {
            val bmp = Bitmap.createBitmap(out.px, out.w, out.h, Bitmap.Config.ARGB_8888)
            (out.w * out.h) to java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, MERGED_QUALITY, it); bmp.recycle() }.toByteArray()
        }
    }

    /** Fichier lisible d'une prise : le JPEG (RAW + JPEG), sinon le RAW (son aperçu). */
    private suspend fun pickReadable(handles: List<Int>): Int? {
        val infos = handles.distinct().map { it to controller.objectInfo(it) }
        return (infos.firstOrNull { it.second.format == ObjectFormat.JPEG }
            ?: infos.firstOrNull { ObjectFormat.extension(it.second.format, it.second.filename) in setOf("nef", "nrw") })?.first
    }

    /** Pixels d'une vue (JPEG, ou aperçu d'un RAW), réduite à [maxPx] px au plus sur le grand côté, ou à [size]. */
    private suspend fun decodeShot(handle: Int, info: ObjectInfo, maxPx: Int, size: Pair<Int, Int>? = null): Triple<Int, Int, IntArray> = withContext(Dispatchers.IO) {
        // JPEG : le fichier ; NEF : le JPEG pleine définition qu'il contient ; autre (ou NEF illisible) : l'aperçu du boîtier
        val bytes = when {
            info.format == ObjectFormat.JPEG -> null
            isRaw(info) -> runCatching { rawJpeg(fullFile(handle, info)) }.getOrNull() ?: controller.preview(handle)
            else -> controller.preview(handle)
        }
        val file = if (bytes == null) fullFile(handle, info) else null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (file != null) BitmapFactory.decodeFile(file.path, bounds) else BitmapFactory.decodeByteArray(bytes, 0, bytes!!.size, bounds)
        val opts = BitmapFactory.Options().apply { inSampleSize = MediaStoreAlbum.sampleFor(bounds.outWidth, bounds.outHeight, maxPx) }
        var bmp = (if (file != null) BitmapFactory.decodeFile(file.path, opts) else BitmapFactory.decodeByteArray(bytes, 0, bytes!!.size, opts))
            ?: throw java.io.IOException(info.filename)
        val big = maxOf(bmp.width, bmp.height)
        val tw = size?.first ?: if (big > maxPx) bmp.width * maxPx / big else bmp.width
        val th = size?.second ?: if (big > maxPx) bmp.height * maxPx / big else bmp.height
        if (bmp.width != tw || bmp.height != th) { val s = bmp.scale(tw, th); bmp.recycle(); bmp = s }
        Triple(tw, th, IntArray(tw * th).also { bmp.getPixels(it, 0, tw, 0, 0, tw, th); bmp.recycle() })
    }

    /** Exécute [block] en relevant les fichiers que le boîtier annonce (les vues prises), dans l'ordre. */
    private suspend fun <T> collectShots(block: suspend () -> T): Pair<T, List<Int>> {
        val handles = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val watch = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { // abonné avant la première prise
            controller.notices.collect { n -> if (n is dev.zremote.camera.CameraNotice.ObjectAdded) handles += n.handle }
        }
        val r = try { block() } finally {
            delay(1_500) // annonce de la dernière vue
            watch.cancel()
        }
        return r to handles.toList()
    }

    /** Pose B en cours : « Arrêter » la referme avant le terme, photo gardée (bloc 4). */
    private var longStop: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    /** Pose cumulée : « Arrêter » finit la vue en cours, garde et empile les vues faites (bloc 4.6). */
    private val cumStop = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Réglages changés le temps d'une pose longue ou d'une pose cumulée, pour le contrôle avant départ. */
    private fun longAdjusted(nrOff: Boolean): List<String> {
        val props = controller.properties.value
        val modeDesc = props[dev.zremote.ptp.Prop.EXPOSURE_PROGRAM_MODE]
        val program = (modeDesc?.current as? PtpValue.Num)?.value
        val electronic = (props[dev.zremote.ptp.NikonProp.SILENT_PHOTOGRAPHY]?.current as? PtpValue.Num)?.value?.let { it != 1L } ?: false
        val isoAuto = (props[dev.zremote.ptp.NikonProp.ISO_AUTO]?.current as? PtpValue.Num)?.value == 1L
        return listOfNotNull(str(R.string.pf_adj_electronic).takeIf { electronic },
            str(R.string.pf_adj_mode_m).takeIf { program != null && program != 1L && !controller.manualNeedsDial() },
            str(R.string.pf_adj_iso_auto).takeIf { isoAuto }, str(R.string.pf_adj_nr_off).takeIf { nrOff }) +
            seriesAdjusted(focus = true) + str(R.string.pf_adj_view)
    }

    private fun longNr(): Boolean = (controller.properties.value[dev.zremote.camera.CapabilityProbe.LONG_EXPOSURE_NR]?.current as? PtpValue.Num)?.value?.let { it != 0L } ?: false

    /**
     * Pose longue (bloc 4). Boîtier en M le temps de la pose (ligne rouge s'il refuse), ISO auto coupé, autofocus juste
     * avant d'ouvrir sauf en MF (s'il échoue, la pose part quand même), puis mise au point verrouillée ; jusqu'à 30 s
     * vitesse du boîtier, au-delà pose B. « Arrêter » referme la pose B : photo gardée. Réduction du bruit du boîtier
     * respectée, phase affichée. De nuit (visée sombre, soleil sous l'horizon), le contrôle avant départ propose le point
     * sur l'infini ([infinity], bloc 4.2) : butée infini puis réglage fin sur les étoiles de la visée, puis MF.
     */
    override fun startLongExposure(seconds: Int, infinity: Boolean) {
        if (seconds < 1) { _messages.tryEmit(str(R.string.seq_min_duration)); return }
        val title = str(R.string.seq_long_exposure)
        val nr = longNr()
        val sun = here?.let { dev.zremote.camera.Sun.elevation(java.time.ZonedDateTime.now(), it.latitude, it.longitude) }
        val mf = dev.zremote.camera.Focus.snapshot(controller.properties.value).servo == AfServo.MANUAL
        val night = if (infinity) emptyList() else dev.zremote.camera.Night.check(dev.zremote.camera.Night.isNight(local.value.histogram, sun), mf, sun)
        preflightFixes = mapOf("long_night" to { startLongExposure(seconds, infinity = true) })
        startChecked(title, dev.zremote.camera.SeriesPlan(1, seconds * (if (nr) 2_000L else 1_000L)), longAdjusted(nrOff = false),
            dev.zremote.camera.LongExposure.checks(controller.manualNeedsDial()) + night) { update ->
            val stop = kotlinx.coroutines.CompletableDeferred<Unit>()
            val focusNote = if (infinity) infinityFocus(title, update) else ""
            local.update { it.copy(viewAsleep = true) }
            try {
                controller.setElectronicShutter(true)
                if (infinity) runCatching { controller.setServo(AfServo.MANUAL) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                else controller.lockFocus()
                val opened = java.util.concurrent.atomic.AtomicLong(0)
                val closedMs = java.util.concurrent.atomic.AtomicLong(-1)
                val ms = coroutineScope {
                    val ticker = launch {
                        while (true) {
                            val open = opened.get()
                            if (open > 0) {
                                val el = (System.currentTimeMillis() - open) / 1000
                                val c = closedMs.get()
                                val poseS = if (c >= 0) c / 1000 else seconds.toLong()
                                update(when {
                                    c < 0 && el < seconds -> SequenceStatus.Running(title, str(R.string.long_running, dev.zremote.camera.LongExposure.clock(el),
                                        dev.zremote.camera.LongExposure.text(seconds)), el.toInt(), seconds)
                                    nr && el < poseS * 2 -> SequenceStatus.Running(title, str(R.string.long_nr, dev.zremote.camera.LongExposure.clock(poseS * 2 - el)), seconds, seconds)
                                    else -> SequenceStatus.Running(title, str(R.string.long_saving), seconds, seconds)
                                })
                            }
                            delay(500)
                        }
                    }
                    try {
                        controller.timedExposure(seconds, stop, onClosed = { closedMs.set(it) }) { bulb ->
                            opened.set(System.currentTimeMillis())
                            if (bulb) longStop = stop
                        }
                    } finally { ticker.cancel() }
                }
                (if (ms < seconds * 1000L - 1_500) str(R.string.long_stopped, dev.zremote.camera.LongExposure.text((ms / 1000).toInt().coerceAtLeast(1)),
                    dev.zremote.camera.LongExposure.ev(dev.zremote.camera.LongExposure.shortfallEv(ms, seconds)))
                else str(R.string.seq_long_exposure_done, dev.zremote.camera.LongExposure.text(seconds))) + focusNote
            } finally {
                longStop = null
                local.update { it.copy(viewAsleep = false) }
            }
        }
    }

    /**
     * Point sur l'infini (bloc 4.2) : butée infini, puis réglage fin vers le proche en mesurant la netteté des étoiles
     * sur des images de visée prises à part. Rend la note du résumé.
     */
    private suspend fun infinityFocus(title: String, update: (SequenceStatus.Running) -> Unit): String {
        val r = dev.zremote.camera.InfinityFocus(
            drive = { s -> controller.manualFocus(s) },
            sharpness = {
                runCatching {
                    val jpeg = controller.liveViewSnapshot().jpeg
                    withContext(Dispatchers.Default) {
                        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let { b ->
                            val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
                            dev.zremote.camera.StarSharpness.score(px, b.width, b.height).also { b.recycle() }
                        }
                    }
                }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
            },
        ).run { f, rel ->
            update(SequenceStatus.Running(title, if (rel == null) str(R.string.inf_stop) else str(R.string.inf_fine, (rel * 100).toInt()), (f * 100).toInt(), 100))
        }
        return " — " + str(if (r.found) R.string.inf_done else R.string.inf_none)
    }

    /**
     * Test haute ISO de nuit (bloc 4.3) : une vue d'essai courte (4 s) à très haute ISO, même ouverture, en M ; sa
     * luminance médiane corrige la règle ISO × durée. Le tableau des durées s'affiche dans la tuile ; la vue d'essai est
     * supprimée de la carte.
     */
    override fun startIsoTest() {
        val title = str(R.string.iso_test)
        val iso = controller.properties.value[dev.zremote.ptp.Prop.EXPOSURE_INDEX]?.allowedValues().orEmpty()
            .mapNotNull { dev.zremote.camera.PropFormat.physical(dev.zremote.ptp.Prop.EXPOSURE_INDEX, it) }
            .filter { it <= dev.zremote.camera.IsoTest.TEST_ISO }.maxOrNull()?.toInt() ?: dev.zremote.camera.IsoTest.TEST_ISO
        startSequence(title) { update ->
            update(SequenceStatus.Running(title, str(R.string.iso_test_run, iso, dev.zremote.camera.LongExposure.text(dev.zremote.camera.IsoTest.TEST_S.toInt()))))
            val (ms, handles) = collectShots { controller.lightPaintExposure((dev.zremote.camera.IsoTest.TEST_S * 1000).toLong(), iso, null) }
            val bmp = handles.asReversed().firstNotNullOfOrNull { thumbnail(it) }?.asAndroidBitmap() ?: error(str(R.string.iso_test_failed))
            val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
            val err = dev.zremote.camera.IsoTest.errorEv(ImageAnalysis.histogram(px))
            runCatching { controller.deleteObjects(handles) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            local.update { it.copy(isoTest = dev.zremote.app.ui.IsoTestUi(iso, ms / 1000.0, err)) }
            str(R.string.iso_test_done, iso, dev.zremote.camera.LongExposure.text((ms / 1000).toInt()), dev.zremote.camera.IsoTest.verdict(err))
        }
    }

    /** ISO choisie dans le tableau du test : réglée sur le boîtier (ISO auto coupé) ; la tuile règle la durée. */
    override fun useIsoTest(iso: Int, seconds: Int) {
        viewModelScope.launch {
            runCatching {
                val props = controller.properties.value
                if ((props[dev.zremote.ptp.NikonProp.ISO_AUTO]?.current as? PtpValue.Num)?.value == 1L) controller.setProperty(dev.zremote.ptp.NikonProp.ISO_AUTO, PtpValue.Num(0))
                props[dev.zremote.ptp.Prop.EXPOSURE_INDEX]?.nearest(iso.toDouble())?.let { controller.setProperty(dev.zremote.ptp.Prop.EXPOSURE_INDEX, it) }
            }.onSuccess { _messages.tryEmit(str(R.string.iso_set, iso, dev.zremote.camera.LongExposure.text(seconds))) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; _messages.tryEmit(describe(it)) }
        }
    }

    /**
     * Pose cumulée (bloc 4.6) : vues de [subS] s enchaînées pendant [totalS] s (boîtier en M, vitesse fixe, sans AF après
     * la mise au point verrouillée), empilées sur le téléphone en gardant le plus clair : aperçu qui grandit pendant la
     * prise (vignettes), image pleine définition en fond à la fin. Réduction du bruit coupée le temps de la série.
     */
    override fun startCumulative(totalS: Int, subS: Int) {
        val title = str(R.string.seq_cumulative)
        val count = dev.zremote.camera.LongExposure.cumulativeCount(totalS, subS)
        val nr = longNr()
        startChecked(title, dev.zremote.camera.SeriesPlan(count, count * (subS + 1) * 1_000L), longAdjusted(nrOff = nr),
            dev.zremote.camera.LongExposure.checks(controller.manualNeedsDial())) { update ->
            cumStop.set(false)
            val handles = java.util.Collections.synchronizedList(mutableListOf<Int>())
            val watch = livePreview(handles) { w, h -> dev.zremote.camera.Lighten(w, h) }
            try {
                controller.setElectronicShutter(true)
                if (nr) runCatching { controller.setProperty(dev.zremote.camera.CapabilityProbe.LONG_EXPOSURE_NR, PtpValue.Num(0)) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                controller.lockFocus()
                val t0 = System.currentTimeMillis()
                val n = controller.lightPaintFrames(subS.toDouble(), null, null, onOpen = { i, _ ->
                    update(SequenceStatus.Running(title, str(R.string.cum_running, i + 1, count,
                        dev.zremote.camera.LongExposure.clock((System.currentTimeMillis() - t0) / 1000), dev.zremote.camera.LongExposure.text(totalS)), i, count))
                }) { next -> next < count && !cumStop.get() }
                delay(1_500)   // annonce de la dernière vue
                val shots = handles.toList()
                str(R.string.cum_done, n, subS) + if (n >= 2) mergeInBackground(shots, TRAILS, title) else ""
            } finally {
                watch.cancel()
                local.update { it.copy(viewAsleep = false, stackPreview = null) }
            }
        }
    }

    /**
     * Aperçu d'une série qui se construit en direct (visée en veille) : chaque vue annoncée est notée dans [handles] et
     * son aperçu du boîtier ajouté à un [make] (moyenne, éclaircir), montré à la place de la visée. À annuler à la fin.
     */
    private fun livePreview(handles: MutableList<Int>, make: (Int, Int) -> dev.zremote.camera.ShotMerger): kotlinx.coroutines.Job {
        local.update { it.copy(viewAsleep = true, stackPreview = null) }
        val lock = kotlinx.coroutines.sync.Mutex()
        var merger: dev.zremote.camera.ShotMerger? = null
        return viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { // abonné avant la première prise
            controller.notices.collect { n ->
                if (n !is dev.zremote.camera.CameraNotice.ObjectAdded) return@collect
                handles += n.handle
                launch {
                    val bmp = thumbnail(n.handle)?.asAndroidBitmap() ?: return@launch
                    val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
                    lock.withLock {
                        val m = merger ?: make(bmp.width, bmp.height).also { merger = it }
                        if (m.w == bmp.width && m.h == bmp.height) {
                            val out = withContext(Dispatchers.Default) { m.add(px); Bitmap.createBitmap(m.result(), m.w, m.h, Bitmap.Config.ARGB_8888) }
                            local.update { it.copy(stackPreview = out.asImageBitmap()) }
                        }
                    }
                }
            }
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
        val title = (session.runner.status.value as? SequenceStatus.Running)?.title
        val bulb = longStop
        when {
            title == str(R.string.seq_burst) || title == str(R.string.seq_auto) -> burstStop.set(true)
            title == str(R.string.seq_long_exposure) && bulb != null && !bulb.isCompleted -> bulb.complete(Unit)   // photo gardée
            (title == str(R.string.seq_cumulative) || title == str(R.string.seq_nd)) && !cumStop.get() -> cumStop.set(true)   // vues gardées
            else -> session.runner.cancel()
        }
    }
    override fun dismissSequence() = session.runner.dismiss()

    /** État de la série (la fenêtre de fin est affichée sur tous les écrans). */
    val series: StateFlow<SequenceStatus> get() = session.runner.status
    /** Réglages laissés modifiés par une série interrompue (appli fermée) : à rétablir ou garder. */
    val journalPrompt get() = session.journalPrompt
    fun answerJournal(restore: Boolean) = session.answerJournal(restore)
    fun laterJournal() { session.journalPrompt.value = null }

    // --- Presets ---

    override fun savePreset(name: String) {
        if (name.isBlank()) { _messages.tryEmit(str(R.string.preset_name_needed)); return }
        runCatching { session.presets.put(controller.capturePreset(name)) }
            .onSuccess { _messages.tryEmit(str(R.string.preset_saved, name.trim())) }
            .onFailure { _messages.tryEmit(it.message ?: str(R.string.preset_save_failed)) }
    }

    override fun applyPreset(preset: Preset) = launchAction(preset.name) {
        val report = controller.applyPreset(preset)
        _messages.tryEmit(report.summary())
        if (report.outcomes.any { it is dev.zremote.camera.StepOutcome.Applied }) markReady(preset.name)
    }

    private var readyWatch: kotlinx.coroutines.Job? = null

    /**
     * Pastille du réglage prêt sur la visée (bloc 10.6) : posée après l'application, effacée au premier réglage qui
     * change ensuite (ceux d'un préréglage, vitesse comprise), d'où qu'il vienne.
     */
    private fun markReady(name: String) {
        readyWatch?.cancel()
        local.update { it.copy(ready = name) }
        readyWatch = viewModelScope.launch {
            delay(READY_SETTLE_MS)   // relectures du boîtier qui suivent l'application
            val codes = dev.zremote.camera.PresetCodec.CODES
            val base = controller.properties.value.let { p -> codes.associateWith { p[it]?.current } }
            controller.properties.first { p -> codes.any { p[it]?.current != base[it] } }
            local.update { if (it.ready == name) it.copy(ready = null) else it }
        }
    }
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
            ImportKind.CONFIG -> launchAction(str(R.string.act_restore)) {
                // Aperçu d'abord (bloc 11.6) : rien n'est appliqué avant « Restaurer »
                val backup = ConfigBackup.decode(text)
                val diffs = controller.restoreDiff(backup)
                if (diffs.isEmpty()) _messages.tryEmit(str(R.string.restore_same))
                else { pendingBackup = backup; local.update { it.copy(restore = dev.zremote.app.ui.RestorePreviewUi(backup.model, diffs)) } }
            }
        }
    }

    // --- Pro ---

    override fun toggleRecording() = launchAction(str(R.string.act_video)) {
        if (controller.recording.value != null) controller.stopRecording() else controller.startRecording()
    }

    override fun importLut() { fileRequests.tryEmit(FileRequest.Import(ImportKind.LUT)) }

    override fun openStackRange(gap: Int, settleMs: Int) {
        local.update { it.copy(stackRange = dev.zremote.app.ui.StackRangeUi(gap = gap, settleMs = settleMs), liveViewOn = true) }
    }

    override fun stackRangeA() = local.update { l -> l.copy(stackRange = l.stackRange?.copy(atB = true, steps = 0, limit = false)) }

    override fun stackRangeMove(steps: Int) = launchAction(str(R.string.act_focus)) {
        val ok = controller.manualFocus(steps)
        local.update { l ->
            l.copy(stackRange = l.stackRange?.let { r -> r.copy(steps = if (ok && r.atB) r.steps + steps else r.steps, limit = !ok) })
        }
    }

    override fun closeStackRange() = local.update { it.copy(stackRange = null) }

    /**
     * Empilement de B vers A (bloc 9) : obturateur électronique le temps de la série (9.4) ; écart mesuré sur la visée
     * avant la première vue (9.2), à défaut [STACK_GAP_FALLBACK] ; les vues réparties également sur la plage.
     * Le décalage de mise au point du boîtier n'est pas pilotable à distance (9.3) : vue par vue par l'appli.
     */
    override fun stackRangeGo() {
        val r = local.value.stackRange ?: return
        if (!r.atB || r.steps == 0) return
        local.update { it.copy(stackRange = null) }
        val dir = if (r.steps > 0) dev.zremote.camera.FocusDirection.TOWARD_NEAR else dev.zremote.camera.FocusDirection.TOWARD_INFINITY
        val sign = if (dir == dev.zremote.camera.FocusDirection.TOWARD_INFINITY) 1 else -1
        val range = kotlin.math.abs(r.steps)
        val title = str(R.string.seq_focus_stack)
        val electronic = (controller.properties.value[dev.zremote.ptp.NikonProp.SILENT_PHOTOGRAPHY]?.current as? PtpValue.Num)?.value?.let { it != 1L } ?: false
        val adjusted = listOfNotNull(str(R.string.pf_adj_electronic).takeIf { electronic }) + jpegAdjusted(true)
        val estimate = dev.zremote.camera.FocusGap.frames(range, if (r.gap > 0) r.gap else STACK_GAP_FALLBACK)
        startChecked(title, dev.zremote.camera.SeriesPlan(estimate, null), adjusted) { update ->
            controller.setElectronicShutter(true)
            var note = ""
            val gap = if (r.gap > 0) r.gap else {
                update(SequenceStatus.Running(title, str(R.string.stack_measuring), 0, null))
                val g = dev.zremote.camera.FocusGap(drive = { controller.manualFocus(it) }, cells = { lvCells() }, sign = sign).run()
                if (g == null) { note = str(R.string.stack_gap_none, STACK_GAP_FALLBACK) + " · "; STACK_GAP_FALLBACK }
                else { note = str(R.string.stack_gap_measured, g.stepPerShot) + " · "; g.stepPerShot }
            }
            val frames = dev.zremote.camera.FocusGap.frames(range, gap)
            val even = ((range + frames - 2) / (frames - 1)).coerceIn(1, 10_000)
            val plan = FocusStackPlan(frames, even, dir, r.settleMs.toLong())
            val (report, handles) = collectShots {
                controller.withMergeJpeg { controller.focusStack(plan) { i, n -> update(SequenceStatus.Running(title, str(R.string.seq_shot_n, i + 1, n), i, n)) } }
            }
            note + report.summary() + if (report.frames >= 2) mergeInBackground(handles, FUSION, title) else ""
        }
    }

    /** Netteté par case d'une image de visée prise à part, après un temps de pose du moteur (écart auto, bloc 9.2). */
    private suspend fun lvCells(): DoubleArray? = runCatching {
        delay(STACK_PROBE_SETTLE_MS)
        val jpeg = controller.liveViewSnapshot().jpeg
        withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let { b ->
                LookImaging.luma(b, 320)?.let { dev.zremote.camera.FocusGap.cells(it) }.also { b.recycle() }
            }
        }
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()

    override fun startFocusStack(plan: FocusStackPlan) {
        plan.validate()?.let { _messages.tryEmit(it); return }
        val title = str(R.string.seq_focus_stack)
        startChecked(title, dev.zremote.camera.SeriesPlan(plan.frames, null), jpegAdjusted(true)) { update ->
            val (report, handles) = collectShots {
                controller.withMergeJpeg { controller.focusStack(plan) { i, n -> update(SequenceStatus.Running(title, str(R.string.seq_shot_n, i + 1, n), i, n)) } }
            }
            report.summary() + if (report.frames >= 2) mergeInBackground(handles, FUSION, title) else ""
        }
    }

    /**
     * Fusion d'une série sur le téléphone ([kind] : [FUSION] empilement, [HDR], [ND]) : JPEG de chaque vue (RAW + JPEG :
     * le JPEG ; RAW seul : son aperçu), en pleine définition (plus petit si la mémoire manque), aligné et fusionné vue par vue ; l'image est
     * enregistrée comme version de la première vue, et la galerie montre la série comme une seule photo.
     * Mémoire insuffisante : nouvel essai à demi-définition.
     */
    /**
     * Bloc 0.11b : la fusion part en fond dès la dernière vue ; la série se termine aussitôt (réglages rétablis, boîtier
     * libre, transferts repris). Témoin de calcul pendant la fusion, fenêtre de résultat à la fin (ou message d'échec).
     */
    private fun mergeInBackground(handles: List<Int>, kind: String, title: String, deghost: Boolean = true): String {
        viewModelScope.launch {
            val before = _processDone.value
            val r = mergeShots(handles, kind, title, deghost) { }
            if (_processDone.value === before && r.isNotBlank()) _messages.tryEmit(r.removePrefix(" — "))   // échec avant le calcul
        }
        return str(R.string.fusion_background)
    }

    private suspend fun mergeShots(handles: List<Int>, kind: String, title: String, deghost: Boolean = true, update: (SequenceStatus.Running) -> Unit): String = try {
        val infos = handles.distinct().map { it to controller.objectInfo(it) }
        val jpegs = infos.filter { it.second.format == ObjectFormat.JPEG }
        val use = jpegs.takeIf { it.size >= 2 } ?: infos.filter { ObjectFormat.extension(it.second.format, it.second.filename) in setOf("nef", "nrw") }
        if (use.size < 2) "" else {
            // La galerie montrera l'empilement comme une seule photo : la fusion, et chacune de ses vues
            val group = StackGroup(use.first().first, use.first().second.filename, use.map { it.first }, infos.map { it.first }, kind)
            stackGroups.update { l -> listOf(group) + l.filter { it.lead != group.lead } }
            withContext(Dispatchers.IO) { runCatching { stackStore.save(stackGroups.value) } }
            // Médiane : chaque vue est gardée en mémoire, quelques-unes réparties sur la série
            val fused = if (kind == MEDIAN) dev.zremote.camera.SimulatedLong.medianPick(use.size).map { use[it] } else use
            val cap = if (kind == MEDIAN) medianMaxPx(fused.size) else Int.MAX_VALUE
            processing(kind, update) { up ->
                val (w, h, px) = fullRes(cap) { fuse(fused, kind, title, it, deghost, up) }
                val bytes = withContext(Dispatchers.Default) {
                    val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                    java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, MERGED_QUALITY, it); bmp.recycle() }.toByteArray()
                }
                withContext(Dispatchers.IO) { album.save(LookAlbum.name(use.first().second.filename, kind), bytes) }
                str(R.string.stack_fused, String.format(java.util.Locale.ROOT, "%.1f", w * h / 1e6))
                    .also { announce(kind, use.first().second.filename, use.first().first, it) }
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
        str(R.string.stack_fuse_failed, describe(t))
    }

    private suspend fun fuse(use: List<Pair<Int, ObjectInfo>>, kind: String, title: String, maxPx: Int, deghost: Boolean,
                             update: (SequenceStatus.Running) -> Unit): Triple<Int, Int, IntArray> {
        var fusion: dev.zremote.camera.ShotMerger? = null
        for ((i, shot) in use.withIndex()) {
            val (handle, info) = shot
            update(SequenceStatus.Running(title, str(R.string.stack_fusing, i + 1, use.size), i, use.size))
            // Dimensions de la première vue pour toutes
            val (tw, th, px) = decodeShot(handle, info, maxPx, fusion?.let { it.w to it.h })
            val f = fusion ?: when (kind) { // dimensions de la première vue
                HDR -> dev.zremote.camera.ExposureFusion(tw, th, deghost)   // première vue : la centrale (bloc 3.5)
                ND -> dev.zremote.camera.Averager(tw, th)
                MEDIAN -> dev.zremote.camera.MedianStack(tw, th)
                TRAILS -> dev.zremote.camera.Lighten(tw, th)
                else -> dev.zremote.camera.FocusFusion(tw, th)
            }.also { fusion = it }
            withContext(Dispatchers.Default) { f.add(px) }
        }
        val f = fusion!!
        return Triple(f.w, f.h, f.result())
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
        reloadAlbum()
        _messages.tryEmit(plural(R.plurals.studio_closed, files, files) + if (n > 0) plural(R.plurals.studio_closed_recovered, n, n) else "")
    }

    override fun retryUploads() { session.studio.value?.uploads?.retryFailed() }

    override fun backupConfig() = launchAction(str(R.string.act_backup)) {
        val b = controller.backupConfig()
        fileRequests.tryEmit(FileRequest.Export("${b.model}-reglages.json", "application/json", b.encode()))
    }

    override fun restoreConfig() { fileRequests.tryEmit(FileRequest.Import(ImportKind.CONFIG)) }

    /** Sauvegarde lue, en attente de l'accord donné sur l'aperçu. */
    private var pendingBackup: ConfigBackup? = null

    override fun confirmRestore() {
        val backup = pendingBackup ?: return
        cancelRestore()
        launchAction(str(R.string.act_restore)) { _messages.tryEmit(controller.restoreConfig(backup).summary()) }
    }

    override fun cancelRestore() {
        pendingBackup = null
        local.update { it.copy(restore = null) }
    }

    override fun addCamera(host: String) = session.addExtraCamera(host)
    override fun removeCamera(host: String) { viewModelScope.launch { session.removeExtraCamera(host) } }
    /** Réglages du principal copiés, puis déclenchement groupé ; l'écart mesuré reste affiché (bloc 11.4). */
    override fun captureAll() = launchAction(str(R.string.act_group)) {
        val group = session.group()
        val missing = group.copyFromMain()
        val r = group.captureAll().copy(copied = missing)
        local.update { it.copy(groupSkewMs = r.skewMs) }
        _messages.tryEmit(r.summary())
    }

    override fun discoverCameras() {
        if (local.value.searching) return
        local.update { it.copy(searching = true) }
        viewModelScope.launch {
            val found = runCatching { session.discoverCameras() }.getOrDefault(emptyList())
            local.update { it.copy(searching = false, found = found.map { s -> dev.zremote.app.ui.FoundCameraUi(s.instance, s.ip!!) }) }
        }
    }

    // --- Diagnostic et Bluetooth ---

    override fun shareDiagnostic() {
        val probe = listOfNotNull(diagnostic.value.probe.results.values.joinToString("\n") { it.text() }.ifEmpty { null }, diagnostic.value.cycle?.let { "${it.label} : ${it.detail}" },
            diagnostic.value.timer?.let { "${it.label} : ${it.detail}" }, finderText.ifEmpty { null }).joinToString("\n", "\n")
        fileRequests.tryEmit(FileRequest.Share("ZRemote — diagnostic", crash.shareText() + "\n\n" + controller.report() + probe + connectLogText()))
    }

    /** Arrêt demandé pendant l'essai du boîtier. */
    @Volatile private var probeStop = false

    override fun probeCamera(options: dev.zremote.camera.ProbeOptions) {
        if (diagnostic.value.probe.running || diagnostic.value.measuring || session.runner.isRunning || local.value.capturing) return
        probeStop = false
        val info = (controller.state.value as? ControllerState.Connected)?.info
        val link = session.link.value.name
        val phases = listOfNotNull(dev.zremote.camera.ProbePhase.READ, dev.zremote.camera.ProbePhase.WRITES.takeIf { options.writes },
            dev.zremote.camera.ProbePhase.PRIORITY.takeIf { options.priority }, dev.zremote.camera.ProbePhase.PHOTOS.takeIf { options.photos })
        diagnostic.update { it.copy(probe = it.probe.copy(phases = phases, running = true, progress = null, log = emptyList(), stopping = false,
            choosing = false, offer = null, link = link)) }
        // Vues de test : le déclencheur de l'appli attend la fin de l'essai
        if (options.photos) local.update { it.copy(capturing = true) }
        launchAction(str(R.string.probe_run)) {
            try {
                val r = controller.probeCapabilities(options, stop = { probeStop }) { p ->
                    diagnostic.update { d -> d.copy(probe = d.probe.copy(progress = p, log = p.line?.let { l -> (d.probe.log + l).takeLast(40) } ?: d.probe.log)) }
                }
                // Essai allé au bout : enregistré pour ce boîtier et cette liaison, rechargé à la prochaine connexion
                val rec = dev.zremote.camera.ProbeRecord.of(r, info?.model.orEmpty(), info?.serialNumber.orEmpty(), info?.deviceVersion.orEmpty(),
                    link, System.currentTimeMillis()).keeping(diagnostic.value.probe.results[link])
                if (link != Link.DEMO.name) withContext(Dispatchers.IO) { runCatching { session.probes.save(rec) } }
                diagnostic.update { it.copy(probe = it.probe.copy(results = it.probe.results + (link to rec))) }
                if (r.leftOnCard.isNotEmpty()) _messages.tryEmit(str(R.string.probe_left, r.leftOnCard.size))
            } finally {
                if (options.photos) local.update { it.copy(capturing = false) }
                diagnostic.update { it.copy(probe = it.probe.copy(running = false, stopping = false)) }
            }
        }
    }

    // --- Recherche d'un réglage par comparaison ---

    private var finderBase: Map<Int, dev.zremote.ptp.DevicePropDesc>? = null
    private var finderNoise: Set<Int> = emptySet()
    private var finderLast: Map<Int, dev.zremote.ptp.DevicePropDesc> = emptyMap()
    private var finderFirst: List<dev.zremote.camera.SettingChange> = emptyList()
    @Volatile private var finderText: String = ""

    private fun finder(block: (dev.zremote.app.ui.FinderUi) -> dev.zremote.app.ui.FinderUi) =
        diagnostic.update { d -> d.probe.finder?.let { d.copy(probe = d.probe.copy(finder = block(it))) } ?: d }

    override fun openFinder(on: Boolean) {
        if (diagnostic.value.probe.running) return
        if (!on) { finderBase = null; finderLast = emptyMap(); finderFirst = emptyList() }
        diagnostic.update { it.copy(probe = it.probe.copy(finder = if (on) dev.zremote.app.ui.FinderUi() else null)) }
    }

    override fun finderPick(target: String) {
        finderBase = null; finderLast = emptyMap(); finderFirst = emptyList()
        finder { it.copy(step = dev.zremote.app.ui.FinderStep.BEFORE, target = target, round = 1, total = 0, done = 0, changes = emptyList(), confirmed = emptyList(), noisy = 0, failed = false) }
    }

    /** Relevé du boîtier : tout le balayage, puis seconde lecture des réglages trouvés pour repérer ceux qui bougent seuls. */
    override fun finderBefore() {
        val f = diagnostic.value.probe.finder ?: return
        if (f.reading) return
        finder { it.copy(total = 1, done = 0, failed = false) }
        launchAction(str(R.string.finder_open)) {
            try {
                val first = controller.snapshotProps { d, t -> finder { f2 -> f2.copy(done = d, total = t) } }
                delay(1500)
                val second = controller.snapshotProps(first.keys)
                finderBase = first
                finderNoise = dev.zremote.camera.SettingFinder.noisy(first, second)
                finder { it.copy(step = dev.zremote.app.ui.FinderStep.CHANGE, total = 0, done = 0, noisy = finderNoise.size) }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                finder { it.copy(total = 0, done = 0, failed = true) }
            }
        }
    }

    /** Relevé après le changement fait sur le boîtier, puis comparaison ; au tour 2, seuls les candidats revenus sont gardés. */
    override fun finderAfter() {
        val f = diagnostic.value.probe.finder ?: return
        val base = finderBase ?: return
        if (f.step != dev.zremote.app.ui.FinderStep.CHANGE) return
        finder { it.copy(step = dev.zremote.app.ui.FinderStep.AFTER, total = 1, done = 0, failed = false) }
        launchAction(str(R.string.finder_open)) {
            try {
                val after = controller.snapshotProps { d, t -> finder { f2 -> f2.copy(done = d, total = t) } }
                val changes = dev.zremote.camera.SettingFinder.diff(base, after, finderNoise)
                if (f.round == 1) {
                    finderFirst = changes; finderLast = after
                    finderText = dev.zremote.camera.SettingFinder.text(changes, finderNoise.size)
                    finder { it.copy(step = dev.zremote.app.ui.FinderStep.RESULT, total = 0, done = 0, changes = changes, confirmed = emptyList()) }
                } else {
                    // Tour 2 : la base était l'état « après » ; est confirmé ce qui revient à sa valeur d'origine
                    val first = finderFirst.associateBy { it.code }
                    val back = changes.filter { c -> first[c.code]?.let { it.before == c.after } == true }
                    finderText = dev.zremote.camera.SettingFinder.text(finderFirst, finderNoise.size) +
                        "Confirmés (retour à la première valeur) : " + back.joinToString { "%X".format(it.code) }.ifEmpty { "aucun" } + "\n"
                    finder { it.copy(step = dev.zremote.app.ui.FinderStep.RESULT, total = 0, done = 0, confirmed = back) }
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                finder { it.copy(step = dev.zremote.app.ui.FinderStep.CHANGE, total = 0, done = 0, failed = true) }
            }
        }
    }

    override fun finderConfirm() {
        val f = diagnostic.value.probe.finder ?: return
        if (f.round != 1 || f.step != dev.zremote.app.ui.FinderStep.RESULT) return
        finderBase = finderLast   // état « après » : le retour en arrière est comparé à lui
        finder { it.copy(step = dev.zremote.app.ui.FinderStep.CHANGE, round = 2, failed = false) }
    }

    override fun finderRestart() { finder { dev.zremote.app.ui.FinderUi() } }

    override fun stopProbe() {
        if (!diagnostic.value.probe.running) return
        probeStop = true
        diagnostic.update { it.copy(probe = it.probe.copy(stopping = true)) }
    }

    override fun chooseProbe(on: Boolean) {
        if (!diagnostic.value.probe.running) diagnostic.update { it.copy(probe = it.probe.copy(choosing = on)) }
    }

    override fun probeLater() { diagnostic.update { it.copy(probe = it.probe.copy(offer = null)) } }

    override fun probeNever() {
        val info = (controller.state.value as? ControllerState.Connected)?.info ?: return probeLater()
        viewModelScope.launch(Dispatchers.IO) { runCatching { session.probes.decline(info.model, info.serialNumber) } }
        probeLater()
    }

    /**
     * Connexion d'un boîtier (Wi-Fi ou USB) : ses essais enregistrés sont rechargés, et l'essai proposé s'il n'a jamais
     * été fait sur cette liaison ou si le firmware a changé depuis. Une fois par boîtier et liaison tant que la
     * liaison tient (une reconnexion ne repropose pas).
     */
    private fun watchProbeOnConnect() = viewModelScope.launch {
        combine(controller.state, session.link) { st, l ->
            when (st) {
                is ControllerState.Connected -> Triple(st.info, l, true)
                is ControllerState.Reconnecting, ControllerState.Connecting -> null
                else -> Triple(null, l, false)
            }
        }.filterNotNull().distinctUntilChanged { a, b -> a.first?.serialNumber == b.first?.serialNumber && a.first?.model == b.first?.model && a.second == b.second && a.third == b.third }
            .collect { (info, l, on) ->
                if (!on || info == null || l == Link.DEMO) {
                    if (!diagnostic.value.probe.running) diagnostic.update { it.copy(camModel = "", camFirmware = "", probe = dev.zremote.app.ui.ProbeUi()) }
                    return@collect
                }
                val (records, declined) = withContext(Dispatchers.IO) {
                    runCatching { session.probes.all(info.model, info.serialNumber) }.getOrDefault(emptyList()) to
                        runCatching { session.probes.declined(info.model, info.serialNumber) }.getOrDefault(false)
                }
                // L'essai du boîtier sonde des réglages Nikon : sans objet pour un appareil Sony (pont)
                val offer = if (info.vendorExtensionId == dev.zremote.sony.SonyPtpBridge.SONY_VENDOR) null
                    else dev.zremote.camera.ProbeOffer.decide(info.model, info.deviceVersion, l.name, records, declined)
                diagnostic.update { it.copy(camModel = info.model, camFirmware = info.deviceVersion, probe = it.probe.copy(results = records.associateBy { r -> r.link }, link = l.name, offer = offer, choosing = false)) }

            }
    }

    override fun measureCycle() {
        if (diagnostic.value.measuring || diagnostic.value.probe.running || session.runner.isRunning || local.value.capturing) return
        diagnostic.update { it.copy(measuring = true) }
        local.update { it.copy(capturing = true) }
        launchAction(str(R.string.probe_cycle)) {
            // Vues prises pour la mesure : relevées puis effacées de la carte (rien n'est gardé sur le téléphone)
            val made = java.util.Collections.synchronizedList(mutableListOf<Int>())
            val watch = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                controller.notices.collect { n -> if (n is CameraNotice.ObjectAdded) made += n.handle }
            }
            try { controller.testShots {
                val took = ArrayList<Long>()
                val item = dev.zremote.camera.CapabilityProbe.measureCycle(3, controller.expectedExposureS(), {
                    val t0 = System.nanoTime()
                    controller.capture(autofocus = false).also { took += (System.nanoTime() - t0) / 1_000_000 }
                })
                diagnostic.update { it.copy(cycle = item) }
                // Décompte du boîtier (bloc 1.1) : une vue en retardateur 2 s, réglages rétablis ensuite
                controller.beginSeries()
                val ms = try { controller.captureWithCameraTimer(2) } finally { withContext(kotlinx.coroutines.NonCancellable) { controller.endSeries() } }
                val timer = dev.zremote.camera.SelfTimer.verdict(ms, took.average().toLong())
                session.updateSettings { it.copy(cameraTimer = timer.verdict == dev.zremote.camera.Verdict.YES) }
                diagnostic.update { it.copy(timer = timer) }
            } } finally {
                withContext(kotlinx.coroutines.NonCancellable) {
                    kotlinx.coroutines.delay(dev.zremote.camera.CapabilityProbe.SETTLE_MS)
                    watch.cancel()
                    val shots = made.toList().distinct()
                    val failed = if (shots.isEmpty()) emptyList() else runCatching { controller.deleteObjects(shots).failed.keys.toList() }.getOrDefault(shots)
                    if (failed.isNotEmpty()) _messages.tryEmit(str(R.string.probe_left, failed.size))
                }
                local.update { it.copy(capturing = false) }
                diagnostic.update { it.copy(measuring = false) }
            }
        }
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


    override fun setGeotag(on: Boolean) {
        if (on && !PhoneLocation.granted(getApplication())) {
            fileRequests.tryEmit(FileRequest.Permissions(PhoneLocation.permissions) { ok -> if (ok) setGeotag(true) else _messages.tryEmit(str(R.string.location_denied)) })
            return
        }
        session.updateSettings { it.copy(geotag = on) }
    }

    override fun openGallery() { screen.value = Screen.GALLERY; refresh() }

    override fun back() { dexpPicking.value = false; screen.value = Screen.CAMERA }

    override fun refresh() {
        galleryError.value = null
        viewModelScope.launch { reloadAlbum() }
        viewModelScope.launch {
            runCatching { controller.objectHandles() }
                .onSuccess { checkGroups(it); galleryHandles.value = withSession(it); checkPhoneDeleted(it) }
                .onFailure { galleryError.value = describe(it) }
        }
    }

    private var relistJob: kotlinx.coroutines.Job? = null

    /**
     * Galerie ouverte : la liste est relue de la carte peu après chaque vue ajoutée ou retirée. Le boîtier annonce
     * parfois un numéro provisoire (vue en mémoire tampon), puis enregistre le fichier sous un autre numéro sans le dire.
     */
    private fun relistSoon() {
        if (screen.value != Screen.GALLERY) return
        relistJob?.cancel()
        relistJob = viewModelScope.launch {
            delay(RELIST_MS)
            runCatching { controller.objectHandles() }.onSuccess { checkGroups(it); galleryHandles.value = withSession(it) }
        }
    }

    /**
     * Liste de la carte complétée des prises de la session qu'elle n'a pas (encore) : la photo qu'on vient de prendre
     * est dans la galerie même si le boîtier ne la liste pas tout de suite. Celles que le boîtier ne connaît plus sont
     * retirées par la lecture des informations ([readGalleryInfos]).
     */
    private fun withSession(listed: List<Int>): List<Int> {
        val now = nowMs()
        val listedSet = listed.toSet()
        // Numéro provisoire (vue en mémoire tampon, enregistrée ensuite sous un autre numéro) ou vue effacée sans
        // annonce : absente de la carte passé le délai de grâce, elle sort de la galerie (sinon, vignette grise)
        val stale = sessionShots.value.filter { it !in listedSet && now - (sessionSince[it] ?: 0L) > SESSION_GRACE_MS }
        if (stale.isNotEmpty()) forget(stale)
        return sessionShots.value.filter { it !in listedSet } + listed
    }

    /** Fichiers qui ne sont plus sur la carte (effacés, ou numéros provisoires) : hors de la galerie et des caches. */
    private fun forget(handles: Collection<Int>) {
        if (handles.isEmpty()) return
        val gone = handles.toSet()
        galleryHandles.update { it?.minus(gone) }
        sessionShots.update { it - gone }
        galleryInfos.update { it - gone }
        gone.forEach { thumbs.remove(it); previews.remove(it); sessionSince.remove(it) }
    }

    /**
     * Lit, en tâche de fond, les informations des fichiers de la galerie qui manquent (les prises de la session d'abord,
     * puis les numéros d'objet les plus grands) : leurs dates donnent l'ordre de prise. Publiées par paquets ; un
     * fichier que le boîtier ne connaît plus sort de la galerie.
     */
    private suspend fun readGalleryInfos(handles: List<Int>) {
        val have = galleryInfos.value
        val todo = (sessionShots.value.filter { it in handles } + handles.sortedByDescending { it.toUInt() }).distinct().filter { it !in have }
        if (todo.isEmpty()) { galleryReading.value = null; return }
        val got = HashMap<Int, ObjectInfo>()
        val gone = ArrayList<Int>()
        var last = nowMs()
        fun publish() {
            if (got.isNotEmpty()) { galleryInfos.update { it + got }; got.clear() }
            if (gone.isNotEmpty()) { forget(gone.toList()); gone.clear() }
        }
        try {
            for ((i, h) in todo.withIndex()) {
                galleryReading.value = i to todo.size
                runCatching { controller.objectInfo(h) }
                    .onSuccess { got[h] = it }
                    .onFailure { e -> if ((e as? dev.zremote.ptpip.PtpResponseException)?.code == dev.zremote.ptp.Resp.INVALID_OBJECT_HANDLE) gone += h }
                if (got.size >= 40 || nowMs() - last > 300) { publish(); last = nowMs() }
            }
        } finally {
            publish()
            galleryReading.value = null
        }
    }

    /**
     * Séries mémorisées (empilement, HDR, ND, double exposition) dont la première vue n'a plus le même nom : numéros
     * repris par d'autres photos (carte formatée ou changée, vues effacées sur le boîtier). Oubliées, sinon elles
     * masqueraient de nouvelles photos dans la galerie.
     */
    private suspend fun checkGroups(handles: List<Int>) {
        val present = handles.toSet()
        val stale = stackGroups.value.filter { g ->
            g.lead in present && g.name.isNotEmpty() &&
                runCatching { controller.objectInfo(g.lead).filename }.getOrNull()?.let { !it.equals(g.name, ignoreCase = true) } == true
        }
        if (stale.isEmpty()) return
        stackGroups.update { it - stale.toSet() }
        withContext(Dispatchers.IO) { runCatching { stackStore.save(stackGroups.value) } }
    }

    /** Photos copiées dans la galerie du téléphone : la copie existe-t-elle encore (pas effacée, pas à la corbeille) ? */
    internal var phoneCopyExists: (String) -> Boolean = { uri ->
        runCatching {
            getApplication<Application>().contentResolver.query(uri.toUri(), arrayOf(android.provider.MediaStore.MediaColumns._ID), null, null, null)
                ?.use { it.moveToFirst() } ?: false
        }.getOrDefault(true)
    }

    /**
     * Effacées du téléphone, encore sur la carte : la copie a disparu de la galerie, et la carte a toujours le fichier
     * (même numéro, nom et taille). Les copies dont la carte n'a plus le fichier sont oubliées.
     */
    /** Vérifications lancées de près (relectures de la galerie) : seule la dernière commencée publie. */
    private val phoneCheckSeq = java.util.concurrent.atomic.AtomicLong()

    private suspend fun checkPhoneDeleted(handles: List<Int>) {
        val seq = phoneCheckSeq.incrementAndGet()
        val present = handles.toSet()
        val gone = withContext(Dispatchers.IO) { session.transferLog.all().filterNot { phoneCopyExists(it.uri) } }
        val stale = ArrayList<Int>()
        val hits = gone.mapNotNull { e ->
            if (e.handle !in present) { stale += e.handle; return@mapNotNull null }
            val info = runCatching { controller.objectInfo(e.handle) }.getOrNull() ?: return@mapNotNull null
            if (info.filename == e.name && info.compressedSize == e.size) e.handle else { stale += e.handle; null }
        }
        withContext(Dispatchers.IO) { session.transferLog.remove(stale) }
        if (seq == phoneCheckSeq.get()) phoneDeleted.value = hits.distinct()
    }

    override fun keepOnCamera(handles: List<Int>) {
        phoneDeleted.update { it - handles.toSet() }
        viewModelScope.launch(Dispatchers.IO) { session.transferLog.remove(handles) }
    }

    override fun download(handle: Int) {
        viewModelScope.launch {
            val info = runCatching { controller.objectInfo(handle) }.getOrNull()
            session.transfers.enqueue(handle, info)
            _messages.tryEmit(str(R.string.transfer_added, info?.filename ?: "#$handle"))
        }
    }

    override fun download(handles: List<Int>) {
        if (handles.isEmpty()) return
        viewModelScope.launch {
            for (h in handles) session.transfers.enqueue(h, runCatching { controller.objectInfo(h) }.getOrNull())
            _messages.tryEmit(plural(R.plurals.transfers_added, handles.size, handles.size))
        }
    }

    override suspend fun phoneImage(file: PhoneFile, max: Int): ImageBitmap? {
        val key = "p${file.id}/$max"
        return versionImages[key] ?: withContext(Dispatchers.IO) {
            // Petite taille : la vignette du système (NEF : son aperçu) ; grande : le fichier décodé, l'aperçu à défaut
            runCatching { (if (max <= 512 || file.kind == FileKind.RAW) album.thumb(file.id, max) else album.image(file.id, max) ?: album.thumb(file.id, max))?.asImageBitmap() }.getOrNull()
        }?.also { versionImages.put(key, it) }
    }

    override fun deletePhone(files: List<PhoneFile>) {
        if (files.isEmpty()) return
        launchAction(str(R.string.gallery_delete)) {
            var ok = 0
            for (f in files) {
                hdLock.withLock { decoders.remove(dev.zremote.app.ui.HdSource.Version(f.id)) }
                if (withContext(Dispatchers.IO) { runCatching { album.delete(f.id) }.getOrDefault(false) }) ok++
                versionImages.snapshot().keys.filter { it.startsWith("${f.id}/") || it.startsWith("p${f.id}/") }.forEach { versionImages.remove(it) }
            }
            reloadAlbum()
            _messages.tryEmit(plural(R.plurals.phone_files_deleted, ok, ok))
        }
    }

    override fun clearFinished() = session.transfers.clearFinished()

    /** Supprime de la carte ; les fichiers en cours de transfert sont épargnés. */
    override fun delete(handles: List<Int>) {
        // Un empilement s'efface entier : sa première vue (seule visible) emporte ses autres vues
        val groups = stackGroups.value
        val present = galleryHandles.value.orEmpty().toSet()
        @Suppress("NAME_SHADOWING") val handles = handles.flatMap { h -> groups.firstOrNull { it.lead == h }?.all?.filter { it in present }?.plus(h) ?: listOf(h) }.distinct()
        val busy = session.transfers.items.value.filter { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING }.map { it.handle }.toSet()
        val targets = handles.filter { it !in busy }
        val spared = handles.size - targets.size
        launchAction(str(R.string.act_delete)) {
            val r = if (targets.isEmpty()) DeleteReport(emptyList(), emptyMap()) else controller.deleteObjects(targets)
            // Journal des copies d'abord : l'affichage publié ensuite est cohérent avec lui
            withContext(Dispatchers.IO) { session.transferLog.remove(r.deleted) }
            forget(r.deleted)
            phoneDeleted.update { it - r.deleted.toSet() }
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

enum class ImportKind { PRESETS, LUT, CONFIG }

sealed interface FileRequest {
    /** Partage d'un texte (rapport de diagnostic, avis, exploration GATT). */
    data class Share(val subject: String, val text: String) : FileRequest
    /** Permissions à demander, puis [then] (true : toutes accordées). */
    class Permissions(val perms: Array<String>, val then: (Boolean) -> Unit) : FileRequest
    /** Permissions Bluetooth à obtenir avant un balayage. */
    data object BlePermissions : FileRequest
    /** Ouverture d'un lien dans le navigateur (téléchargement de l'APK). */
    data class OpenUrl(val url: String) : FileRequest
    data class Import(val kind: ImportKind) : FileRequest
    /** Choix d'une image du téléphone (photo de référence d'une ambiance). */
    data object PickImage : FileRequest
    /** Choix d'une photo du téléphone, puis [then] (première vue d'une double exposition). */
    class PickPhoto(val then: (android.net.Uri) -> Unit) : FileRequest
    data class Export(val fileName: String, val mime: String, val content: String) : FileRequest
}
/** Fusion d'un empilement : grand côté de l'image fusionnée (≈ 6 Mpx pour un capteur 3:2), et look de sa version. */
/**
 * Calculs du téléphone (fusion, HDR, ND, double exposition, pinceau lumineux) : en pleine définition d'abord (jusqu'à
 * 8 256 px de grand côté), puis plus petit si la mémoire manque.
 */
private val FUSE_LADDER = intArrayOf(8256, 4536, 3024, 1512)
/** Qualité JPEG des images calculées. */
private const val MERGED_QUALITY = 97
private const val MIC_RATE = 16_000
/** Déclencheur auto : sans image de visée depuis ce délai, la visée est perdue (pause). */
private const val VIEW_LOST_MS = 3_000L
/** Déclencheur auto : jauge rafraîchie (ms) ; pause après une détection d'essai, le temps de la voir. */
private const val AUTO_GAUGE_MS = 100L
private const val AUTO_TEST_PAUSE_MS = 1_000L
/** Visages, geste : vues par détection et leur durée (bloc 7.7). */
private const val SMART_BURST = 5
private const val SMART_BURST_MS = 1_000L
/** Vues marquées d'un éclair gardées en mémoire. */
private const val FLASH_MAX = 2_000
/** Série à « meilleure photo » : attente des dernières vues annoncées avant l'analyse. */
private const val BEST_SETTLE_MS = 2_000L
/** Empilement A–B : écart sans mesure possible (pas) ; temps laissé au moteur avant une image de mesure. */
private const val STACK_GAP_FALLBACK = 150
private const val READY_SETTLE_MS = 1_500L
private const val STACK_PROBE_SETTLE_MS = 300L
/** Pinceau lumineux : temps pour se placer, lumière éteinte, avant le tracé. */
private const val LP_LEAD_MS = 3_000L
/** Pinceau-téléphone, rythme libre : pose la plus longue (le dessin fini la referme avant). */
private const val BRUSH_MAX_MS = 180_000L
/** Au-delà, le suivi abandonne (la tolérance est sans doute trop stricte pour la scène). */
private const val LP_MAX_ATTEMPTS = 10
/** Première vue de la double exposition gardée pour l'aperçu, et visée fusionnée en direct (grand côté). */
private const val DEXP_PREVIEW_PX = 1280
private const val DEXP_LIVE_PX = 640
/** Exposition multiple : vues au plus (bloc 6.3). */
private const val DEXP_MAX = 9
/** Relecture de la galerie après une vue ajoutée ou retirée (le boîtier finit d'écrire). */
private const val RELIST_MS = 2_500L
/** Nom d'un fichier du téléphone comparé à ceux de la carte : en capitales, sans le « (1) » d'un doublon. */
private fun phoneName(name: String) = name.replace(Regex(""" \(\d+\)(?=\.[^.]+$)"""), "").uppercase(java.util.Locale.ROOT)

/** Prise annoncée qu'aucune liste de la carte ne contient encore : gardée en tête de galerie ce temps-là (ms). */
private const val SESSION_GRACE_MS = 20_000L
private const val DAYNIGHT_MAX_ISO = 6400.0
/** Looks des images calculées d'une série : empilement, HDR, ND virtuel, double exposition. */
internal const val FUSION = "fusion"
internal const val HDR = "hdr"
internal const val ND = "nd"
/** Pose longue simulée, « Effacer les passants » (médiane). */
internal const val MEDIAN = "median"
internal const val DEXP = "dexp"
internal const val LP = "lp"
internal const val TRAILS = "trails"
/** Série à « meilleure photo » (visages, geste) : pas d'image calculée, la meilleure vue montrée. */
internal const val BEST = "best"
internal val MERGED = setOf(FUSION, HDR, ND, MEDIAN, DEXP, LP, TRAILS)
/** Pose longue simulée : marge (ms) au-delà de l'effet voulu pour lancer une vue de plus. */
private const val SIM_SLACK_MS = 250L
/** Pinceau lumineux enchaîné : recalage identité (les vues du boîtier sont dans le cadre du dessin). */
private val LP_IDENTITY = listOf(1f, 0f, 0f, 0f, 1f, 0f)
/** Vues sans lumière, pendant un trait, au-delà desquelles la lumière est perdue (poses enchaînées). */
private const val LP_LOST_MS = 2_500L
