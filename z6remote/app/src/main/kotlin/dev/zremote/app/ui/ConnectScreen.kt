package dev.zremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.res.stringResource
import dev.zremote.app.R
import androidx.compose.ui.unit.dp

@Composable
fun ConnectScreen(
    ui: ConnectUi,
    onConnect: (ssid: String, host: String, passphrase: String) -> Unit,
    onDemo: () -> Unit = {},
    passphrase: TextFieldState = rememberTextFieldState(),
) {
    var ssid by rememberSaveable(ui.ssid) { mutableStateOf(ui.ssid) }
    var host by rememberSaveable(ui.host) { mutableStateOf(ui.host) }
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            // En-tête : marque, nom, promesse
            Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                ApertureMark(44.dp, MaterialTheme.colorScheme.primary)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(R.string.app_tagline), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(28.dp))
            // Marche à suivre sur le boîtier
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                    Icon(ZIcons.Wifi, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.connect_help), Modifier.padding(start = 12.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Spacer(Modifier.height(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(ssid, { ssid = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.connect_ssid)) },
                    supportingText = { Text(stringResource(R.string.connect_ssid_hint)) })
                OutlinedSecureTextField(passphrase, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.connect_password)) })
                OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.connect_host)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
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
            Button(
                onClick = { onConnect(ssid, host, passphrase.text.toString()) },
                enabled = !ui.connecting && host.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (ui.connecting) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Text(stringResource(if (ui.connecting) R.string.connect_connecting else R.string.connect_button), style = MaterialTheme.typography.labelLarge)
            }
            // Démo : alternative clairement secondaire, avec ce qu'elle promet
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
