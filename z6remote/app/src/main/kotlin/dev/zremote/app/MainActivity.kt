package dev.zremote.app

import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zremote.app.ui.CameraScreen
import dev.zremote.app.ui.ConnectScreen
import dev.zremote.app.ui.GalleryScreen
import dev.zremote.app.ui.ZRemoteTheme
import dev.zremote.app.ui.PairingDialog
import dev.zremote.app.ui.UsbOfferDialog
import dev.zremote.camera.ControllerState

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val sony: SonyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Après un plantage : écran de secours minimal (rapport partageable) avant toute initialisation lourde
        if ((application as ZRemoteApp).crashReporter.hasUnacknowledgedCrash()) {
            startActivity(android.content.Intent(this, CrashReportActivity::class.java))
            finish()
            return
        }
        enableEdgeToEdge()
        handleUsbIntent(intent)
        setContent { ZRemoteTheme { App(vm, sony) } }
    }

    override fun onResume() {
        super.onResume()
        vm.autoConnect()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleUsbIntent(intent)
    }

    /** Ouverture par le branchement d'un boîtier : la proposition de pilotage par câble s'affiche. */
    private fun handleUsbIntent(intent: android.content.Intent?) {
        if (intent?.action != android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        androidx.core.content.IntentCompat.getParcelableExtra(intent, android.hardware.usb.UsbManager.EXTRA_DEVICE, android.hardware.usb.UsbDevice::class.java)
            ?.let(vm::onUsbAttached)
    }

    /** Boutons de volume = déclencheur, quand un appareil est connecté ; loupe ouverte : mise au point (+ loin, − près). */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) && vm.isConnected) {
            if (vm.loupeOpen) vm.loupeFocus(dev.zremote.camera.Loupe.volumeSteps(keyCode == KeyEvent.KEYCODE_VOLUME_UP, event.repeatCount > 0))
            else if (event.repeatCount == 0) vm.capture()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

/** Bluetooth LE : SCAN/CONNECT (Android 12+), localisation avant. */
private val blePermissionList: Array<String> =
    if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

/** Accès au Wi-Fi alentour : appareils à proximité (Android 13+), localisation avant. */
private val wifiPermissionList: List<String> =
    if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    else listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/** Permissions demandées à la connexion : Wi-Fi du boîtier (connexion directe) et notification du service (Android 13+). */
private fun permissionsFor(direct: Boolean): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    if (direct) addAll(wifiPermissionList)
}.toTypedArray()

@Composable
private fun App(vm: AppViewModel, sony: SonyViewModel) {
    val sonyOpen by sony.open.collectAsStateWithLifecycle()
    if (sonyOpen) {
        val sonyUi by sony.ui.collectAsStateWithLifecycle()
        androidx.activity.compose.BackHandler { if (sonyUi.step == dev.zremote.app.ui.SonyStep.READY) sony.disconnect() else sony.back() }
        dev.zremote.app.ui.SonyScreen(sonyUi, sony)
        return
    }
    val state by vm.controller.state.collectAsStateWithLifecycle()
    val screen by vm.screen.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    // Boîtier branché en USB : proposition de bascule, quel que soit l'écran
    val usbOffer by vm.usbOffer.collectAsStateWithLifecycle()
    usbOffer?.let { name -> UsbOfferDialog(name, onAccept = vm::acceptUsb, onDismiss = vm::declineUsb) }

    // Fin de série (bloc 0.10) et réglages laissés modifiés par une série interrompue (bloc 0.7), quel que soit l'écran
    val series by vm.series.collectAsStateWithLifecycle()
    (series as? dev.zremote.camera.SequenceStatus.Finished)?.let { f ->
        val tlShots by vm.timelapseShots.collectAsStateWithLifecycle()
        val retake by vm.dexpRetakable.collectAsStateWithLifecycle()
        dev.zremote.app.ui.SeriesEndDialog(f, onGallery = { vm.dismissSequence(); vm.openGallery() }, onClose = vm::dismissSequence,
            onVideo = if (tlShots != null && f.title == androidx.compose.ui.res.stringResource(R.string.seq_timelapse)) vm::makeTimelapseVideo else null,
            onRetake = if (retake && f.ok && f.title == androidx.compose.ui.res.stringResource(R.string.dexp_title)) vm::retakeDexp else null)
    }
    val preflight by vm.preflight.collectAsStateWithLifecycle()
    preflight?.let { pf ->
        dev.zremote.app.ui.PreflightSheet(pf, onLaunch = vm::launchPreflight, onBack = vm::cancelPreflight, onOverride = vm::overridePreflight, onFix = vm::fixPreflight)
    }
    val journal by vm.journalPrompt.collectAsStateWithLifecycle()
    val props by vm.controller.properties.collectAsStateWithLifecycle()
    journal?.let { entries ->
        dev.zremote.app.ui.JournalDialog(entries, props, onRestore = { vm.answerJournal(true) }, onKeep = { vm.answerJournal(false) }, onLater = vm::laterJournal)
    }

    // Appairage Wi-Fi demandé par le boîtier (une fois par profil réseau)
    val pairing by vm.pairing.collectAsStateWithLifecycle()
    pairing?.let { PairingDialog(it, onCancel = vm::disconnect) }

    // Import / export (presets, scénarios, LUT, sauvegardes) via le sélecteur de fichiers du système
    val pendingExport = remember { mutableStateOf<FileRequest.Export?>(null) }
    val shareTitle = stringResource(R.string.share_title)
    val blePermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) vm.scanBleGranted()
    }
    val pendingPerms = remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val askPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        pendingPerms.value?.invoke(granted.values.all { it })
        pendingPerms.value = null
    }
    val pendingImport = remember { mutableStateOf<ImportKind?>(null) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val e = pendingExport.value
        if (uri != null && e != null) runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(e.content.toByteArray()) } }
        pendingExport.value = null
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val kind = pendingImport.value
        if (uri != null && kind != null) {
            runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.onSuccess { vm.onImported(kind, it) }
        }
        pendingImport.value = null
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) vm.onAmbianceImage(uri) }
    val pendingPhoto = remember { mutableStateOf<((android.net.Uri) -> Unit)?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) pendingPhoto.value?.invoke(uri)
        pendingPhoto.value = null
    }
    LaunchedEffect(Unit) {
        vm.fileRequests.collect { r ->
            when (r) {
                is FileRequest.Export -> { pendingExport.value = r; exporter.launch(r.fileName) }
                is FileRequest.Import -> { pendingImport.value = r.kind; importer.launch(arrayOf("*/*")) }
                FileRequest.PickImage -> imagePicker.launch("image/*")
                is FileRequest.PickPhoto -> {
                    pendingPhoto.value = r.then
                    photoPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                is FileRequest.Share -> context.startActivity(android.content.Intent.createChooser(
                    android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, r.subject).putExtra(android.content.Intent.EXTRA_TEXT, r.text),
                    shareTitle))
                FileRequest.BlePermissions -> blePermissions.launch(blePermissionList)
                is FileRequest.Permissions -> { pendingPerms.value = r.then; askPerms.launch(r.perms) }
                is FileRequest.OpenUrl -> context.startActivity(
                    if (r.url == GuideActivity.LOCAL_URL) android.content.Intent(context, GuideActivity::class.java)   // guide embarqué
                    else android.content.Intent(android.content.Intent.ACTION_VIEW, r.url.toUri()))
            }
        }
    }

    val panelText = stringResource(R.string.wifi_panel)
    val panelKeyText = stringResource(R.string.wifi_panel_key)
    // Android n'a pas rejoint le réseau du boîtier : réglages Wi-Fi, clé dans le presse-papiers ; l'appli reprend d'elle-même
    LaunchedEffect(Unit) {
        vm.wifiPanel.collect { key ->
            if (key.isNotEmpty()) context.getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("Wi-Fi", key))
            val panel = android.content.Intent(android.provider.Settings.Panel.ACTION_WIFI)
            runCatching { context.startActivity(panel) }.onFailure {
                runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)) }
            }
            snackbar.showSnackbar(if (key.isNotEmpty()) panelKeyText else panelText)
        }
    }

    // Fin d'un calcul sur le téléphone (fusion…) : annoncée par-dessus la visée ou la galerie
    val finishedCalc by vm.processDone.collectAsStateWithLifecycle()
    finishedCalc?.let { d -> dev.zremote.app.ui.ProcessDoneDialog(d, { v -> vm.versionImage(v, 1024) }, vm::showProcessResult, vm::dismissProcessDone) }
    if ((state is ControllerState.Connected || state is ControllerState.Reconnecting) && screen == Screen.GALLERY) {
        val ui by vm.galleryUi.collectAsStateWithLifecycle()
        GalleryScreen(ui, vm, snackbar)
    } else if (state is ControllerState.Connected || state is ControllerState.Reconnecting) {
        val ui by vm.cameraUi.collectAsStateWithLifecycle()
        val view = LocalView.current
        DisposableEffect(Unit) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
        LifecycleResumeEffect(Unit) {
            vm.setLiveViewVisible(true)
            onPauseOrDispose { vm.setLiveViewVisible(false) }
        }
        CameraScreen(ui, vm, snackbar)
    } else {
        val ui by vm.connectUi.collectAsStateWithLifecycle()
        val passphrase = rememberTextFieldState()
        // Action en attente (connexion ou recherche), exécutée une fois la demande de permission répondue.
        val pending = remember { mutableStateOf<(() -> Unit)?>(null) }
        val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            pending.value?.invoke()
            pending.value = null
        }
        fun withPermissions(perms: Array<String>, action: () -> Unit) {
            val missing = perms.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isEmpty()) action() else { pending.value = action; permissions.launch(missing.toTypedArray()) }
        }
        ConnectScreen(ui,
            onConnect = { r -> withPermissions(permissionsFor(!r.routerMode)) { vm.connect(r) } },
            onDemo = vm::startDemo,
            onSony = { sony.show(true) },
            onUsb = vm::acceptUsb,
            onScan = {
                withPermissions(wifiPermissionList.toTypedArray()) {
                    vm.scanWifi(onEmpty = {
                        // Liste vide sous Android 13+ : localisation demandée une fois, puis nouvelle recherche
                        val loc = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                        if (Build.VERSION.SDK_INT >= 33 && loc.any { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }) {
                            withPermissions(loc) { vm.scanWifi() }
                        }
                    })
                }
            },
            onForget = vm::forgetCamera,
            onShareLog = vm::shareConnectLog,
            onRedoPairing = vm::redoPairing,
            passphrase = passphrase)
    }
}
