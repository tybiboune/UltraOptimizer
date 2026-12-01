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
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zremote.app.ui.CameraScreen
import dev.zremote.app.ui.ConnectScreen
import dev.zremote.app.ui.ZRemoteTheme
import dev.zremote.camera.ControllerState

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

private val wifiPermissions =
    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

@Composable
private fun App(vm: AppViewModel) {
    val state by vm.controller.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    if (state is ControllerState.Connected || state is ControllerState.Reconnecting) {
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
            if (ssid.isBlank()) vm.connect(ssid, host, pass)
            else { pending.value = Triple(ssid, host, pass); permissions.launch(wifiPermissions) }
        }, passphrase = passphrase)
    }
}
