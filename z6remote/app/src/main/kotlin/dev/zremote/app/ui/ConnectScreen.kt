package dev.zremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
    Scaffold { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.app_tagline), style = MaterialTheme.typography.bodyMedium)
            Card(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.connect_help),
                    Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedTextField(ssid, { ssid = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.connect_ssid)) },
                supportingText = { Text(stringResource(R.string.connect_ssid_hint)) })
            OutlinedSecureTextField(passphrase, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.connect_password)) })
            OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.connect_host)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Button(
                onClick = { onConnect(ssid, host, passphrase.text.toString()) },
                enabled = !ui.connecting && host.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (ui.connecting) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(if (ui.connecting) R.string.connect_connecting else R.string.connect_button))
            }
            OutlinedButton(onClick = onDemo, enabled = !ui.connecting, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.demo_button))
            }
            Text(stringResource(R.string.demo_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ui.error?.let { Text(stringResource(R.string.connect_failed, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
