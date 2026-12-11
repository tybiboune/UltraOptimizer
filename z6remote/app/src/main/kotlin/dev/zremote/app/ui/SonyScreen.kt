package dev.zremote.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import dev.zremote.sony.SonyQr
import dev.zremote.app.R

enum class SonyStep { IDLE, CONNECTING }

/**
 * Connexion d'un appareil Sony (Camera Remote API). Une fois relié, il est piloté par l'interface de prise de vue
 * commune (visée, réglages, galerie), comme un boîtier Nikon : voir SonyPtpBridge.
 */
data class SonyUi(
    val step: SonyStep = SonyStep.IDLE, val ssid: String = "", val error: String? = null, val log: List<String> = emptyList(),
    /** Réseau de la dernière connexion réussie (reconnexion d'un appui), ou null. */
    val saved: String? = null,
)

interface SonyActions {
    fun connect(ssid: String, passphrase: String) {}
    /** Texte lu dans le QR code affiché par l'appareil. */
    fun qr(text: String) {}
    fun qrUnavailable(reason: String?) {}
    /** Reconnexion au dernier appareil relié (réseau et mot de passe retenus). */
    fun reconnect() {}
    /** Oublie le dernier appareil relié. */
    fun forget() {}
    fun back() {}
}

/** Réglages montrés, dans l'ordre : clé interne, intitulé. */
@Composable
fun SonyScreen(ui: SonyUi, actions: SonyActions) {
    var scanning by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) scanning = true else actions.qrUnavailable(null)
    }
    val scan = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
        else ask.launch(Manifest.permission.CAMERA)
    }
    if (scanning && ui.step == SonyStep.IDLE) {
        BackHandler { scanning = false }
        QrScanner(stringResource(R.string.sony_qr_hint), stringResource(R.string.sony_qr_invalid), accept = { SonyQr.parse(it) != null },
            onCode = { scanning = false; actions.qr(it) }, onClose = { scanning = false },
            onUnavailable = { scanning = false; actions.qrUnavailable(it ?: "?") })
        return
    }
    // Hors Surface : sans couleur de contenu fournie, les textes sortaient noirs sur le fond sombre
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.sony_title), style = MaterialTheme.typography.titleLarge)
            // Retour au Nikon d'un toucher
            CameraBrandSwitch(sony = true, onNikon = actions::back, onSony = {}, enabled = ui.step != SonyStep.CONNECTING)
            SonyConnect(ui, actions, scan)
            ui.error?.let { ZNote(it, Modifier.testTag("sony-error"), error = true) }
            ZButton(stringResource(R.string.sony_back), actions::back, Modifier.fillMaxWidth().testTag("sony-back"), quiet = true)
        }
    }
}

@Composable
private fun SonyConnect(ui: SonyUi, actions: SonyActions, scan: () -> Unit) {
    var ssid by rememberSaveable(ui.ssid) { mutableStateOf(ui.ssid) }
    val key: TextFieldState = rememberTextFieldState()
    val connecting = ui.step == SonyStep.CONNECTING
    ZNote(stringResource(R.string.sony_intro))
    // Dernier appareil relié : reconnexion d'un appui, comme pour les Nikon
    ui.saved?.let { net ->
        ZNote(stringResource(R.string.sony_saved, net), Modifier.testTag("sony-saved"))
        ZButtons {
            ZButton(stringResource(R.string.saved_reconnect), actions::reconnect, Modifier.weight(1f).height(56.dp).testTag("sony-reconnect"),
                enabled = !connecting, busy = connecting && ui.ssid == net, primary = true)
            ZButton(stringResource(R.string.saved_forget), actions::forget, Modifier.testTag("sony-forget"), enabled = !connecting, quiet = true)
        }
    }
    ZNote(stringResource(R.string.sony_steps))
    ZButton(stringResource(R.string.sony_qr_scan), scan, Modifier.fillMaxWidth().height(56.dp).testTag("sony-qr"), enabled = !connecting, primary = ui.saved == null)
    ZField(stringResource(R.string.sony_ssid), ssid, { ssid = it }, Modifier.testTag("sony-ssid"))
    ZSecureField(stringResource(R.string.sony_key), key, Modifier.testTag("sony-key"))
    ZButton(stringResource(R.string.sony_connect), { actions.connect(ssid.trim(), key.text.toString()) }, Modifier.fillMaxWidth().testTag("sony-connect"),
        enabled = ssid.isNotBlank() && !connecting, busy = connecting, primary = ssid.isNotBlank())
    ui.log.takeLast(4).forEach { ZNote(it) }
}
