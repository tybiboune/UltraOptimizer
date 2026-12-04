package dev.zremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import dev.zremote.app.R
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.FocusDirection
import dev.zremote.camera.FocusStackPlan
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

/** Outils du niveau Pro : empilement, séquenceur, studio, plusieurs boîtiers, sauvegarde. */
@Composable
fun ProTools(ui: CameraUi, actions: CameraActions, onStarted: () -> Unit) {
    val canStart = ui.connected && !ui.sequenceRunning
    HorizontalDivider()
    FocusStackSection(canStart) { actions.startFocusStack(it); onStarted() }
    HorizontalDivider()
    SequencerSection(canStart, actions, onStarted)
    HorizontalDivider()
    StudioSection(ui, actions)
    HorizontalDivider()
    MultiCameraSection(ui, actions)
    HorizontalDivider()
    BleSection(ui.ble, actions)
    HorizontalDivider()
    Section(stringResource(R.string.camera_settings)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = actions::backupConfig, enabled = ui.connected) { Text(stringResource(R.string.backup)) }
            OutlinedButton(onClick = actions::restoreConfig, enabled = ui.connected) { Text(stringResource(R.string.restore)) }
        }
        Text(stringResource(R.string.backup_help), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FocusStackSection(canStart: Boolean, onStart: (FocusStackPlan) -> Unit) = Section(stringResource(R.string.focus_stack)) {
    var frames by rememberSaveable { mutableStateOf("20") }
    var step by rememberSaveable { mutableStateOf("150") }
    var settle by rememberSaveable { mutableStateOf("0.3") }
    var towardInfinity by rememberSaveable { mutableStateOf(true) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(stringResource(R.string.shots), frames, { frames = it }, Modifier.weight(1f))
        NumberField(stringResource(R.string.motor_step), step, { step = it }, Modifier.weight(1f))
        NumberField(stringResource(R.string.pause_s), settle, { settle = it }, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(towardInfinity, { towardInfinity = true }, label = { Text(stringResource(R.string.toward_infinity)) })
        FilterChip(!towardInfinity, { towardInfinity = false }, label = { Text(stringResource(R.string.toward_near)) })
    }
    val plan = FocusStackPlan(frames.toIntOrNull() ?: 0, step.toIntOrNull() ?: 0,
        if (towardInfinity) FocusDirection.TOWARD_INFINITY else FocusDirection.TOWARD_NEAR, ((settle.seconds() ?: 0.0) * 1000).toLong())
    val error = plan.validate()
    Text(error ?: pluralStringResource(R.plurals.focus_stack_help, plan.frames, plan.frames),
        style = MaterialTheme.typography.bodySmall, color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = { onStart(plan) }, enabled = canStart && error == null) { Text(stringResource(R.string.focus_stack_start)) }
}

@Composable
private fun SequencerSection(canStart: Boolean, actions: CameraActions, onStarted: () -> Unit) = Section(stringResource(R.string.sequencer)) {
    var lat by rememberSaveable { mutableStateOf("") }
    var lon by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(stringResource(R.string.latitude), lat, { lat = it }, Modifier.weight(1f))
        NumberField(stringResource(R.string.longitude), lon, { lon = it }, Modifier.weight(1f))
    }
    Text(stringResource(R.string.sequencer_coords_help),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    ScriptTemplates.all(lat.seconds(), lon.seconds()).forEach { script ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text(script.name, style = MaterialTheme.typography.titleSmall)
                script.steps.forEach { st ->
                    Text("• ${st.describe()}", style = MaterialTheme.typography.bodySmall)
                    if (st is Step.Repeat) st.steps.forEach { Text("    – ${it.describe()}", style = MaterialTheme.typography.bodySmall) }
                }
                Row {
                    TextButton(onClick = { actions.startScript(script); onStarted() }, enabled = canStart) { Text(stringResource(R.string.run)) }
                    TextButton(onClick = { actions.exportScript(script) }) { Text(stringResource(R.string.export)) }
                }
            }
        }
    }
    OutlinedButton(onClick = actions::importScript, enabled = canStart) { Text(stringResource(R.string.script_import)) }
}

@Composable
private fun StudioSection(ui: CameraUi, actions: CameraActions) = Section(stringResource(R.string.studio)) {
    val st = ui.studio
    if (st != null) {
        Text(pluralStringResource(R.plurals.studio_session_files, st.files, st.session, st.files) + (st.lastFile?.let { stringResource(R.string.studio_last, it) } ?: ""), style = MaterialTheme.typography.bodyMedium)
        st.uploadTarget?.let {
            Text(stringResource(R.string.studio_uploads, it, st.uploadsDone, st.uploadsPending, st.uploadsFailed), style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = actions::reconcileStudio, enabled = ui.connected) { Text(stringResource(R.string.studio_check_card)) }
            if (st.uploadsFailed > 0) OutlinedButton(onClick = actions::retryUploads) { Text(stringResource(R.string.studio_resend)) }
            Button(onClick = actions::stopStudio) { Text(stringResource(R.string.studio_close)) }
        }
        return@Section
    }
    var form by rememberSaveable(stateSaver = StudioFormSaver) { mutableStateOf(StudioForm()) }
    val password = rememberTextFieldState() // hors du formulaire sauvegardé : jamais conservé
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(form.session, { form = form.copy(session = it) }, Modifier.weight(1f), label = { Text(stringResource(R.string.studio_session)) }, singleLine = true)
        OutlinedTextField(form.pattern, { form = form.copy(pattern = it) }, Modifier.weight(1f), label = { Text(stringResource(R.string.studio_pattern)) }, singleLine = true)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(form.creator, { form = form.copy(creator = it) }, Modifier.weight(1f), label = { Text(stringResource(R.string.studio_creator)) }, singleLine = true)
        OutlinedTextField(form.copyright, { form = form.copy(copyright = it) }, Modifier.weight(1f), label = { Text(stringResource(R.string.studio_copyright)) }, singleLine = true)
    }
    OutlinedTextField(form.keywords, { form = form.copy(keywords = it) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.studio_keywords)) }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.studio_files), style = MaterialTheme.typography.labelMedium)
        FilterChip(form.formats == AutoTransfer.JPEG, { form = form.copy(formats = AutoTransfer.JPEG) }, label = { Text(stringResource(R.string.transfer_jpeg)) })
        FilterChip(form.formats == AutoTransfer.ALL, { form = form.copy(formats = AutoTransfer.ALL) }, label = { Text(stringResource(R.string.studio_all_files)) })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.studio_upload), style = MaterialTheme.typography.labelMedium)
        UploadKind.entries.forEach { k -> FilterChip(form.upload == k, { form = form.copy(upload = k) }, label = { Text(when (k) { UploadKind.NONE -> stringResource(R.string.upload_none); UploadKind.FTP -> "FTP"; UploadKind.SMB -> stringResource(R.string.upload_smb) }) }) }
    }
    if (form.upload != UploadKind.NONE) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(form.host, { form = form.copy(host = it) }, Modifier.weight(2f), label = { Text(stringResource(R.string.server)) }, singleLine = true)
            NumberField(stringResource(R.string.port), form.port, { form = form.copy(port = it) }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(form.user, { form = form.copy(user = it) }, Modifier.weight(1f), label = { Text(stringResource(R.string.user)) }, singleLine = true)
            OutlinedSecureTextField(password, Modifier.weight(1f), label = { Text(stringResource(R.string.password)) })
        }
        OutlinedTextField(form.path, { form = form.copy(path = it) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(if (form.upload == UploadKind.SMB) R.string.smb_path else R.string.ftp_path)) })
    }
    Text(stringResource(R.string.studio_help),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = { actions.startStudio(form.copy(password = password.text.toString())) }, enabled = ui.connected && form.session.isNotBlank()) { Text(stringResource(R.string.studio_open)) }
}

/** Le formulaire survit à la rotation ; le mot de passe n'est jamais conservé. */
private val StudioFormSaver = androidx.compose.runtime.saveable.listSaver<StudioForm, String>(
    save = { listOf(it.session, it.pattern, it.creator, it.copyright, it.keywords, it.formats.name, it.upload.name, it.host, it.port, it.user, it.path) },
    restore = { l -> StudioForm(l[0], l[1], l[2], l[3], l[4], AutoTransfer.valueOf(l[5]), UploadKind.valueOf(l[6]), l[7], l[8], l[9], "", l[10]) },
)

@Composable
private fun MultiCameraSection(ui: CameraUi, actions: CameraActions) = Section(stringResource(R.string.multi_camera)) {
    var host by rememberSaveable { mutableStateOf("") }
    ui.extras.forEach { c ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${c.host} — ${c.status}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = if (c.connected) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { actions.removeCamera(c.host) }) { Text(stringResource(R.string.remove)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(host, { host = it.trim() }, Modifier.weight(1f), label = { Text(stringResource(R.string.other_camera_ip)) }, singleLine = true)
        OutlinedButton(onClick = { actions.addCamera(host); host = "" }, enabled = host.isNotBlank()) { Text(stringResource(R.string.add)) }
    }
    Button(onClick = actions::captureAll, enabled = ui.connected && ui.extras.any { it.connected }) {
        Text((1 + ui.extras.count { it.connected }).let { pluralStringResource(R.plurals.fire_all, it, it) })
    }
}


/** Découverte Bluetooth LE des boîtiers Nikon et exploration GATT (outil de recherche). */
@Composable
private fun BleSection(ble: BleUi, actions: CameraActions) = Section(stringResource(R.string.ble_title)) {
    Text(stringResource(R.string.ble_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton(onClick = actions::scanBle, enabled = !ble.scanning) {
        Text(stringResource(if (ble.scanning) R.string.ble_scanning else R.string.ble_scan))
    }
    when {
        ble.devices == null -> Unit
        ble.devices.isEmpty() -> Text(stringResource(R.string.ble_none), style = MaterialTheme.typography.bodySmall)
        else -> ble.devices.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.ble_device, d.name ?: stringResource(R.string.unknown_name), d.rssi), style = MaterialTheme.typography.bodyMedium)
                    Text(d.address + (d.payload?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { actions.exploreBle(d.address) }) { Text(stringResource(R.string.ble_explore)) }
            }
        }
    }
}
