package dev.zremote.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.zremote.app.R

/** Paramètres saisis pour la connexion Wi-Fi. */
data class WifiRequest(val ssid: String, val host: String, val passphrase: String, val routerMode: Boolean)

/**
 * Connexion : le câble USB s'il est branché (le plus simple), sinon le Wi-Fi du boîtier en connexion
 * directe, guidé pas à pas selon le manuel du Z6III ; la démo en dernier recours.
 */
@Composable
fun ConnectScreen(
    ui: ConnectUi,
    onConnect: (WifiRequest) -> Unit,
    onDemo: () -> Unit = {},
    onUsb: () -> Unit = {},
    onScan: () -> Unit = {},
    passphrase: TextFieldState = rememberTextFieldState(),
) {
    var ssid by rememberSaveable(ui.ssid) { mutableStateOf(ui.ssid) }
    var host by rememberSaveable(ui.host) { mutableStateOf(ui.host) }
    var router by rememberSaveable(ui.routerMode) { mutableStateOf(ui.routerMode) }
    // Étapes dépliées tant qu'aucun boîtier n'a été configuré
    var steps by rememberSaveable { mutableStateOf(ui.ssid.isBlank() && !ui.routerMode) }
    var advanced by rememberSaveable { mutableStateOf(ui.routerMode) }
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                ApertureMark(44.dp, MaterialTheme.colorScheme.primary)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(R.string.app_tagline), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(24.dp))

            // Câble branché : la voie la plus simple, mise en tête
            ui.usbCamera?.let { name ->
                Surface(Modifier.fillMaxWidth().padding(bottom = 20.dp), color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(ZIcons.Usb, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(stringResource(R.string.usb_detected, name), Modifier.padding(start = 10.dp),
                                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Button(onClick = onUsb, enabled = !ui.connecting, modifier = Modifier.padding(top = 12.dp).fillMaxWidth().height(48.dp)) {
                            Text(stringResource(R.string.usb_offer_accept), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            Text(stringResource(R.string.connect_wifi_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(ZIcons.Wifi, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.connect_steps_title), Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { steps = !steps }) {
                            Text(stringResource(if (steps) R.string.connect_steps_hide else R.string.connect_steps_show))
                        }
                    }
                    AnimatedVisibility(steps) {
                        Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf(R.string.connect_step1, R.string.connect_step2, R.string.connect_step3, R.string.connect_step4)
                                .forEachIndexed { i, res -> Step(i + 1, stringResource(res)) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!router) {
                    OutlinedTextField(ssid, { ssid = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.connect_ssid)) },
                        supportingText = { Text(stringResource(R.string.connect_ssid_hint)) })
                    NearbyNetworks(ui, ssid, onPick = { ssid = it }, onScan = onScan)
                    OutlinedSecureTextField(passphrase, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.connect_password)) })
                }
                TextButton(onClick = { advanced = !advanced }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) {
                    Text(stringResource(R.string.connect_advanced), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AnimatedVisibility(advanced) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.connect_router), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(router, { router = it })
                        }
                        if (router) Text(stringResource(R.string.connect_router_hint), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(R.string.connect_host)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    }
                }
            }
            ui.error?.let {
                Surface(Modifier.padding(top = 14.dp).fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.small) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(ZIcons.Alert, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                        Text(stringResource(R.string.connect_failed, it), Modifier.padding(start = 10.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            val ready = if (router) host.isNotBlank() else ssid.isNotBlank() && host.isNotBlank()
            Button(
                onClick = { onConnect(WifiRequest(ssid.trim(), host.trim(), passphrase.text.toString(), router)) },
                enabled = !ui.connecting && ready,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (ui.connecting) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Text(stringResource(if (ui.connecting) R.string.connect_connecting else R.string.connect_button), style = MaterialTheme.typography.labelLarge)
            }
            Row(Modifier.padding(vertical = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
                Text(stringResource(R.string.connect_or), Modifier.padding(horizontal = 12.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
            }
            FilledTonalButton(onClick = onDemo, enabled = !ui.connecting, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text(stringResource(R.string.demo_button), style = MaterialTheme.typography.labelLarge)
            }
            Text(stringResource(R.string.demo_hint), Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Étape numérotée : l'ordre compte (menus du boîtier à parcourir dans cet ordre). */
@Composable
private fun Step(n: Int, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape, modifier = Modifier.size(22.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Text("$n", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        Text(text, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Réseaux Wi-Fi à proximité : un appui remplit le SSID (ceux qui ressemblent à un boîtier en tête). */
@Composable
private fun NearbyNetworks(ui: ConnectUi, ssid: String, onPick: (String) -> Unit, onScan: () -> Unit) {
    Column {
        TextButton(onClick = onScan, enabled = !ui.scanning, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) {
            if (ui.scanning) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(14.dp), strokeWidth = 2.dp)
            else Icon(ZIcons.Refresh, null, Modifier.padding(end = 6.dp).size(16.dp))
            Text(stringResource(if (ui.scanning) R.string.connect_scanning else R.string.connect_scan))
        }
        val nets = ui.nearby ?: return@Column
        if (nets.isEmpty() && !ui.scanning) {
            Text(stringResource(R.string.connect_scan_none), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            nets.forEach { n ->
                val chosen = n.ssid == ssid
                Surface(
                    onClick = { onPick(n.ssid) }, shape = CircleShape,
                    color = if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = if (n.likelyCamera) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)) else null,
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (chosen) Icon(ZIcons.Check, null, Modifier.padding(end = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(n.ssid, style = MaterialTheme.typography.labelLarge)
                        if (n.likelyCamera) Text(stringResource(R.string.connect_likely), Modifier.padding(start = 6.dp),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
