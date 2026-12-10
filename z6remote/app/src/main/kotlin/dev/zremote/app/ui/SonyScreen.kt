package dev.zremote.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import dev.zremote.sony.SonyParams
import dev.zremote.sony.SonyState

enum class SonyStep { IDLE, CONNECTING, READY }

/** Pilotage d'un appareil Sony par la Camera Remote API : état de connexion, de l'appareil et dernière image de visée. */
data class SonyUi(
    val step: SonyStep = SonyStep.IDLE, val ssid: String = "", val error: String? = null, val busy: Boolean = false,
    val state: SonyState = SonyState(), val frame: ImageBitmap? = null, val shots: Int = 0, val log: List<String> = emptyList(),
)

interface SonyActions {
    fun connect(ssid: String, passphrase: String) {}
    /** Texte lu dans le QR code affiché par l'appareil. */
    fun qr(text: String) {}
    fun qrUnavailable(reason: String?) {}
    fun set(key: String, value: String) {}
    fun setEv(index: Int) {}
    fun shutter() {}
    fun zoom(direction: String, start: Boolean) {}
    fun touchAf(x: Double, y: Double) {}
    fun share() {}
    fun disconnect() {}
    fun back() {}
}

/** Réglages montrés, dans l'ordre : clé interne, intitulé. */
private val SONY_ROWS = listOf(
    "exposureMode" to R.string.sony_exposure_mode, "fNumber" to R.string.sony_fnumber, "shutter" to R.string.sony_shutter, "iso" to R.string.sony_iso,
    SonyParams.EV to R.string.sony_ev, SonyParams.WB to R.string.sony_wb, "focusMode" to R.string.sony_focus, "flashMode" to R.string.sony_flash,
    "contShootingMode" to R.string.sony_drive, "selfTimer" to R.string.sony_timer, "shootMode" to R.string.sony_shoot_mode,
)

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
            // Retour au Nikon d'un toucher tant qu'aucun Sony n'est relié
            if (ui.step != SonyStep.READY) CameraBrandSwitch(sony = true, onNikon = actions::back, onSony = {}, enabled = ui.step != SonyStep.CONNECTING)
            if (ui.step == SonyStep.READY) SonyControls(ui, actions) else SonyConnect(ui, actions, scan)
            ui.error?.let { ZNote(it, Modifier.testTag("sony-error"), error = true) }
            ZButton(stringResource(R.string.sony_back), { if (ui.step == SonyStep.READY) actions.disconnect() else actions.back() }, Modifier.fillMaxWidth().testTag("sony-back"), quiet = true)
        }
    }
}

@Composable
private fun SonyConnect(ui: SonyUi, actions: SonyActions, scan: () -> Unit) {
    var ssid by rememberSaveable(ui.ssid) { mutableStateOf(ui.ssid) }
    val key: TextFieldState = rememberTextFieldState()
    val connecting = ui.step == SonyStep.CONNECTING
    ZNote(stringResource(R.string.sony_intro))
    ZNote(stringResource(R.string.sony_steps))
    ZButton(stringResource(R.string.sony_qr_scan), scan, Modifier.fillMaxWidth().height(56.dp).testTag("sony-qr"), enabled = !connecting, primary = true)
    ZField(stringResource(R.string.sony_ssid), ssid, { ssid = it }, Modifier.testTag("sony-ssid"))
    ZSecureField(stringResource(R.string.sony_key), key, Modifier.testTag("sony-key"))
    ZButton(stringResource(R.string.sony_connect), { actions.connect(ssid.trim(), key.text.toString()) }, Modifier.fillMaxWidth().testTag("sony-connect"),
        enabled = ssid.isNotBlank() && !connecting, busy = connecting, primary = ssid.isNotBlank())
    ui.log.takeLast(4).forEach { ZNote(it) }
}

@Composable
private fun SonyControls(ui: SonyUi, a: SonyActions) {
    val s = ui.state
    Box(Modifier.fillMaxWidth().aspectRatio(3f / 2f).clip(MaterialTheme.shapes.large).background(Color.Black).testTag("sony-view"), contentAlignment = Alignment.Center) {
        ui.frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: Text(stringResource(R.string.sony_no_view), color = Color.White.copy(alpha = 0.6f))
    }
    ZNote(stringResource(R.string.sony_status, s.status.ifEmpty { "?" }, s.batteryPercent?.toString() ?: "?", ui.shots), Modifier.testTag("sony-status"))
    ZButton(stringResource(R.string.sony_shutter_button), a::shutter, Modifier.fillMaxWidth().height(64.dp).testTag("sony-shutter"),
        enabled = s.can("actTakePicture") && !ui.busy, busy = ui.busy, primary = true)
    if (s.can("actZoom")) ZButtons {
        ZButton(stringResource(R.string.sony_zoom_out), { a.zoom("out", true) }, Modifier.weight(1f).testTag("sony-zoom-out"))
        ZButton(stringResource(R.string.sony_zoom_in), { a.zoom("in", true) }, Modifier.weight(1f).testTag("sony-zoom-in"))
    }
    ZSection(stringResource(R.string.sony_settings)) {
        SONY_ROWS.forEach { (key, label) ->
            val p = s.param(key) ?: return@forEach
            // Flèches seulement si l'appareil laisse modifier ce réglage (le RX10 IV garde ouverture et vitesse au boîtier)
            val setter = when (key) { SonyParams.EV -> "setExposureCompensation"; SonyParams.WB -> "setWhiteBalance"; else -> SonyParams.BY_KEY[key]?.setMethod }
            val values = if (setter != null && s.can(setter)) p.candidates else emptyList()
            SonyParamRow(key, stringResource(label), p.current, values) { v -> if (key == SonyParams.EV) a.setEv(v.toInt()) else a.set(key, v) }
        }
    }
    ZButton(stringResource(R.string.sony_share), a::share, Modifier.fillMaxWidth().testTag("sony-share"), quiet = true)
}

/** Un réglage : valeur actuelle entre deux flèches qui parcourent les valeurs permises. */
@Composable
private fun SonyParamRow(key: String, label: String, current: String, candidates: List<String>, onPick: (String) -> Unit) {
    val i = candidates.indexOf(current)
    Row(Modifier.fillMaxWidth().testTag("sony-row-$key"), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        ZButton("‹", { candidates.getOrNull(i - 1)?.let(onPick) }, Modifier.testTag("sony-prev-$key"), enabled = i > 0, quiet = true)
        Text(current, Modifier.padding(horizontal = 12.dp).testTag("sony-val-$key"), style = MaterialTheme.typography.titleMedium)
        ZButton("›", { candidates.getOrNull(i + 1)?.let(onPick) }, Modifier.testTag("sony-next-$key"), enabled = i in 0 until candidates.lastIndex, quiet = true)
    }
}
