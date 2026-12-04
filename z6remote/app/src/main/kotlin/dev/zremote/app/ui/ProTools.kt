package dev.zremote.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.zremote.app.R
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.Script
import dev.zremote.camera.Step
import dev.zremote.camera.SunEvent

/** Modèles de scénarios prêts à l'emploi (modifiables par export / import JSON). */
object ScriptTemplates {
    @Composable
    fun all(lat: Double?, lon: Double?): List<Script> = listOfNotNull(
        Script(stringResource(R.string.tpl_trap), listOf(Step.Repeat(0, listOf(Step.WaitMotion(0.6f), Step.Capture(3, 300), Step.Wait(2_000))))),
        Script(stringResource(R.string.tpl_storm), listOf(Step.Repeat(0, listOf(Step.WaitFlash(), Step.Capture())))),
        if (lat != null && lon != null) Script(stringResource(R.string.tpl_sunset), listOf(Step.WaitSun(SunEvent.SUNSET, -45, lat, lon), Step.Repeat(180, listOf(Step.Capture(), Step.Wait(10_000))))) else null,
        Script(stringResource(R.string.tpl_macro), listOf(Step.Repeat(3, listOf(Step.FocusStack(15, 150), Step.Wait(5_000))))),
    )
}

/** Outils du niveau Pro : séquenceur, studio, plusieurs boîtiers, Bluetooth, sauvegarde (l'empilement est une séquence). */
@Composable
fun ProTools(ui: CameraUi, actions: CameraActions, onStarted: () -> Unit) {
    val canStart = ui.connected && !ui.sequenceRunning
    SequencerSection(canStart, actions, onStarted)
    StudioSection(ui, actions)
    MultiCameraSection(ui, actions)
    BleSection(ui.ble, actions)
    ZSection(stringResource(R.string.camera_settings)) {
        ZButtons {
            ZButton(stringResource(R.string.backup), actions::backupConfig, Modifier.weight(1f), enabled = ui.connected)
            ZButton(stringResource(R.string.restore), actions::restoreConfig, Modifier.weight(1f), enabled = ui.connected)
        }
        ZNote(stringResource(R.string.backup_help))
    }
}

@Composable
private fun SequencerSection(canStart: Boolean, actions: CameraActions, onStarted: () -> Unit) = ZSection(stringResource(R.string.sequencer)) {
    var lat by rememberSaveable { mutableStateOf("") }
    var lon by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = ZGap) {
        NumberField(stringResource(R.string.latitude), lat, { lat = it }, Modifier.weight(1f))
        NumberField(stringResource(R.string.longitude), lon, { lon = it }, Modifier.weight(1f))
    }
    ZNote(stringResource(R.string.sequencer_coords_help))
    ScriptTemplates.all(lat.seconds(), lon.seconds()).forEach { script ->
        ZCard {
            Text(script.name, style = MaterialTheme.typography.titleSmall)
            script.steps.forEach { st ->
                ZNote("• ${st.describe()}")
                if (st is Step.Repeat) st.steps.forEach { ZNote("    – ${it.describe()}") }
            }
            ZButtons {
                ZButton(stringResource(R.string.run), { actions.startScript(script); onStarted() }, Modifier.weight(1f), enabled = canStart, primary = true)
                ZButton(stringResource(R.string.export), { actions.exportScript(script) }, Modifier.weight(1f))
            }
        }
    }
    ZButton(stringResource(R.string.script_import), actions::importScript, Modifier.fillMaxWidth(), enabled = canStart)
}

@Composable
private fun StudioSection(ui: CameraUi, actions: CameraActions) = ZSection(stringResource(R.string.studio)) {
    val st = ui.studio
    if (st != null) {
        Text(pluralStringResource(R.plurals.studio_session_files, st.files, st.session, st.files) + (st.lastFile?.let { stringResource(R.string.studio_last, it) } ?: ""), style = MaterialTheme.typography.bodyMedium)
        st.uploadTarget?.let { ZNote(stringResource(R.string.studio_uploads, it, st.uploadsDone, st.uploadsPending, st.uploadsFailed)) }
        ZButtons {
            ZButton(stringResource(R.string.studio_check_card), actions::reconcileStudio, Modifier.weight(1f), enabled = ui.connected)
            if (st.uploadsFailed > 0) ZButton(stringResource(R.string.studio_resend), actions::retryUploads, Modifier.weight(1f))
            ZButton(stringResource(R.string.studio_close), actions::stopStudio, Modifier.weight(1f), danger = true)
        }
        return@ZSection
    }
    var form by rememberSaveable(stateSaver = StudioFormSaver) { mutableStateOf(StudioForm()) }
    val password = rememberTextFieldState() // hors du formulaire sauvegardé : jamais conservé
    Row(horizontalArrangement = ZGap) {
        ZField(stringResource(R.string.studio_session), form.session, { form = form.copy(session = it) }, Modifier.weight(1f))
        ZField(stringResource(R.string.studio_pattern), form.pattern, { form = form.copy(pattern = it) }, Modifier.weight(1f))
    }
    Row(horizontalArrangement = ZGap) {
        ZField(stringResource(R.string.studio_creator), form.creator, { form = form.copy(creator = it) }, Modifier.weight(1f))
        ZField(stringResource(R.string.studio_copyright), form.copyright, { form = form.copy(copyright = it) }, Modifier.weight(1f))
    }
    ZField(stringResource(R.string.studio_keywords), form.keywords, { form = form.copy(keywords = it) }, Modifier.fillMaxWidth())
    ZNote(stringResource(R.string.studio_files))
    ZChoices(listOf(
        MenuOption(stringResource(R.string.transfer_jpeg), form.formats == AutoTransfer.JPEG) { form = form.copy(formats = AutoTransfer.JPEG) },
        MenuOption(stringResource(R.string.studio_all_files), form.formats == AutoTransfer.ALL) { form = form.copy(formats = AutoTransfer.ALL) },
    ))
    ZNote(stringResource(R.string.studio_upload))
    ZChoices(UploadKind.entries.map { k ->
        MenuOption(when (k) { UploadKind.NONE -> stringResource(R.string.upload_none); UploadKind.FTP -> "FTP"; UploadKind.SMB -> stringResource(R.string.upload_smb) }, form.upload == k) {
            form = form.copy(upload = k)
        }
    })
    if (form.upload != UploadKind.NONE) {
        Row(horizontalArrangement = ZGap) {
            ZField(stringResource(R.string.server), form.host, { form = form.copy(host = it) }, Modifier.weight(2f))
            NumberField(stringResource(R.string.port), form.port, { form = form.copy(port = it) }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = ZGap) {
            ZField(stringResource(R.string.user), form.user, { form = form.copy(user = it) }, Modifier.weight(1f))
            ZSecureField(stringResource(R.string.password), password, Modifier.weight(1f))
        }
        ZField(stringResource(if (form.upload == UploadKind.SMB) R.string.smb_path else R.string.ftp_path), form.path, { form = form.copy(path = it) }, Modifier.fillMaxWidth())
    }
    ZNote(stringResource(R.string.studio_help))
    ZButton(stringResource(R.string.studio_open), { actions.startStudio(form.copy(password = password.text.toString())) }, Modifier.fillMaxWidth(),
        enabled = ui.connected && form.session.isNotBlank(), primary = true)
}

/** Le formulaire survit à la rotation ; le mot de passe n'est jamais conservé. */
private val StudioFormSaver = androidx.compose.runtime.saveable.listSaver<StudioForm, String>(
    save = { listOf(it.session, it.pattern, it.creator, it.copyright, it.keywords, it.formats.name, it.upload.name, it.host, it.port, it.user, it.path) },
    restore = { l -> StudioForm(l[0], l[1], l[2], l[3], l[4], AutoTransfer.valueOf(l[5]), UploadKind.valueOf(l[6]), l[7], l[8], l[9], "", l[10]) },
)

@Composable
private fun MultiCameraSection(ui: CameraUi, actions: CameraActions) = ZSection(stringResource(R.string.multi_camera)) {
    var host by rememberSaveable { mutableStateOf("") }
    ui.extras.forEach { c ->
        ZCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = ZGap) {
                Text("${c.host} — ${c.status}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = if (c.connected) OkGreen else Color.White.copy(alpha = 0.6f))
                ZButton(stringResource(R.string.remove), { actions.removeCamera(c.host) }, danger = true)
            }
        }
    }
    Row(horizontalArrangement = ZGap, verticalAlignment = Alignment.CenterVertically) {
        ZField(stringResource(R.string.other_camera_ip), host, { host = it.trim() }, Modifier.weight(1f))
        ZButton(stringResource(R.string.add), { actions.addCamera(host); host = "" }, enabled = host.isNotBlank())
    }
    ZButton((1 + ui.extras.count { it.connected }).let { pluralStringResource(R.plurals.fire_all, it, it) }, actions::captureAll, Modifier.fillMaxWidth(),
        enabled = ui.connected && ui.extras.any { it.connected }, primary = true)
}

/** Découverte Bluetooth LE des boîtiers Nikon et exploration GATT (outil de recherche). */
@Composable
private fun BleSection(ble: BleUi, actions: CameraActions) = ZSection(stringResource(R.string.ble_title)) {
    ZNote(stringResource(R.string.ble_help))
    ZButton(stringResource(if (ble.scanning) R.string.ble_scanning else R.string.ble_scan), actions::scanBle, Modifier.fillMaxWidth(), enabled = !ble.scanning)
    when {
        ble.devices == null -> Unit
        ble.devices.isEmpty() -> ZNote(stringResource(R.string.ble_none))
        else -> ble.devices.forEach { d ->
            ZCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = ZGap) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.ble_device, d.name ?: stringResource(R.string.unknown_name), d.rssi), style = MaterialTheme.typography.bodyMedium)
                        ZNote(d.address + (d.payload?.let { " · $it" } ?: ""))
                    }
                    ZButton(stringResource(R.string.ble_explore), { actions.exploreBle(d.address) })
                }
            }
        }
    }
}
