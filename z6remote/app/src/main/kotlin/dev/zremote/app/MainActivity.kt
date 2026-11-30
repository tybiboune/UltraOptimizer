package dev.zremote.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ZRemoteTheme { ProbeScreen() } }
    }
}

@Composable
fun ZRemoteTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

private val wifiPermissions =
    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

@Composable
fun ProbeScreen(vm: ProbeViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val passphrase = rememberTextFieldState()
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.connect(passphrase.text.toString())
    }
    val logState = rememberLazyListState()
    LaunchedEffect(s.log.size) { if (s.log.isNotEmpty()) logState.animateScrollToItem(s.log.lastIndex) }

    Scaffold { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ZRemote · sonde phase 0", style = MaterialTheme.typography.titleLarge)
            if (!s.connected) {
                OutlinedTextField(s.ssid, { v -> vm.update { it.copy(ssid = v) } }, Modifier.fillMaxWidth(),
                    label = { Text("SSID de l'appareil (vide = réseau actuel)") }, singleLine = true)
                OutlinedSecureTextField(passphrase, Modifier.fillMaxWidth(), label = { Text("Mot de passe Wi-Fi") })
                OutlinedTextField(s.host, { v -> vm.update { it.copy(host = v) } }, Modifier.fillMaxWidth(),
                    label = { Text("Adresse IP de l'appareil") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Button(onClick = { if (s.ssid.isBlank()) vm.connect("") else permissions.launch(wifiPermissions) },
                    enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text(if (s.busy) "Connexion…" else "Connecter") }
            } else {
                s.frame?.let {
                    Image(it.asImageBitmap(), "Visée", Modifier.fillMaxWidth().aspectRatio(3f / 2f), contentScale = ContentScale.Fit)
                    Text("%.1f images/s".format(s.fps), style = MaterialTheme.typography.labelMedium)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::capture, enabled = !s.busy) { Text("Déclencher") }
                    OutlinedButton(onClick = vm::toggleLiveView) { Text(if (s.liveView) "Arrêter visée" else "Visée") }
                    OutlinedButton(onClick = vm::inventory, enabled = !s.busy && !s.liveView) { Text("Inventaire") }
                    OutlinedButton(onClick = vm::disconnect) { Text("Déconnecter") }
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = logState) {
                items(s.log) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
            }
        }
    }
}
