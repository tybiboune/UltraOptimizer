package dev.zremote.app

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
import dev.zremote.camera.ControllerState

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Après un plantage : écran de secours minimal (rapport partageable) avant toute initialisation lourde
        if ((application as ZRemoteApp).crashReporter.hasUnacknowledgedCrash()) {
            startActivity(android.content.Intent(this, CrashReportActivity::class.java))
            finish()
            return
        }
        enableEdgeToEdge()
        setContent { ZRemoteTheme { App(vm) } }
    }

    /** Boutons de volume = déclencheur, quand un appareil est connecté. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) && vm.isConnected) {
            if (event.repeatCount == 0) vm.capture()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

/** Bluetooth LE : SCAN/CONNECT (Android 12+), localisation avant. */
private val blePermissionList: Array<String> =
    if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

/** Permissions demandées à la connexion : Wi-Fi de l'appareil et notification du service (Android 13+). */
private fun permissionsFor(ssid: String): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    if (ssid.isNotBlank()) {
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        else { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION) }
    }
}.toTypedArray()

@Composable
private fun App(vm: AppViewModel) {
    val state by vm.controller.state.collectAsStateWithLifecycle()
    val screen by vm.screen.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    // Import / export (presets, scénarios, LUT, sauvegardes) via le sélecteur de fichiers du système
    val pendingExport = remember { mutableStateOf<FileRequest.Export?>(null) }
    val shareTitle = stringResource(R.string.share_title)
    val blePermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) vm.scanBleGranted()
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
    LaunchedEffect(Unit) {
        vm.fileRequests.collect { r ->
            when (r) {
                is FileRequest.Export -> { pendingExport.value = r; exporter.launch(r.fileName) }
                is FileRequest.Import -> { pendingImport.value = r.kind; importer.launch(arrayOf("*/*")) }
                is FileRequest.Share -> context.startActivity(android.content.Intent.createChooser(
                    android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, r.subject).putExtra(android.content.Intent.EXTRA_TEXT, r.text),
                    shareTitle))
                FileRequest.BlePermissions -> blePermissions.launch(blePermissionList)
                is FileRequest.OpenUrl -> context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, r.url.toUri()))
            }
        }
    }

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
        // Paramètres saisis, conservés le temps que l'utilisateur réponde à la demande de permission.
        val pending = remember { mutableStateOf<Triple<String, String, String>?>(null) }
        val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            pending.value?.let { (s, h, p) -> vm.connect(s, h, p) }
            pending.value = null
        }
        ConnectScreen(ui, onConnect = { ssid, host, pass ->
            val perms = permissionsFor(ssid)
            if (perms.isEmpty()) vm.connect(ssid, host, pass)
            else { pending.value = Triple(ssid, host, pass); permissions.launch(perms) }
        }, onDemo = vm::startDemo, passphrase = passphrase)
    }
}
