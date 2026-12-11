package dev.zremote.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.AutoTransfer

/** Outils du niveau Pro : studio, plusieurs boîtiers, sauvegarde (le Bluetooth est dans le Diagnostic). */
@Composable
fun ProTools(ui: CameraUi, actions: CameraActions) {
    StudioSection(ui, actions)
    MultiCameraSection(ui, actions)
    ZSection(stringResource(R.string.camera_settings)) {
        ZButtons {
            ZButton(stringResource(R.string.backup), actions::backupConfig, Modifier.weight(1f), enabled = ui.connected)
            ZButton(stringResource(R.string.restore), actions::restoreConfig, Modifier.weight(1f), enabled = ui.connected)
        }
        ZNote(stringResource(R.string.backup_help))
    }
    ui.restorePreview?.let { RestorePreview(it, actions) }
}

/** Aperçu de la restauration (bloc 11.6) : ce qui changerait, actuel → sauvegardé ; rien n'est appliqué avant « Restaurer ». */
@Composable
private fun RestorePreview(p: RestorePreviewUi, actions: CameraActions) = ZConfirm(
    stringResource(R.string.restore_preview, p.model), stringResource(R.string.restore), actions::confirmRestore, actions::cancelRestore,
    dismiss = stringResource(R.string.cancel_action),
) {
    Text(pluralStringResource(R.plurals.restore_diffs, p.diffs.size, p.diffs.size), style = MaterialTheme.typography.bodyMedium,
        color = Color.White.copy(alpha = 0.8f))
    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()).testTag("restore-diffs")) {
        p.diffs.forEach { d ->
            Text(stringResource(R.string.restore_line, d.label, d.current, d.saved), style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f))
        }
    }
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

/**
 * Plusieurs boîtiers (bloc 11.4) : découverte automatique sur le réseau (adresse à la main en repli), réglages du boîtier
 * principal copiés avant de déclencher, écart de synchronisation mesuré affiché.
 */
@Composable
private fun MultiCameraSection(ui: CameraUi, actions: CameraActions) = ZSection(stringResource(R.string.multi_camera)) {
    LaunchedEffect(ui.connected) { if (ui.connected && ui.foundCameras == null) actions.discoverCameras() }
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
    ui.foundCameras?.forEach { f ->
        ZCard(Modifier.testTag("found-camera")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = ZGap) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, style = MaterialTheme.typography.bodyMedium)
                    ZNote(f.host)
                }
                ZButton(stringResource(R.string.add), { actions.addCamera(f.host) })
            }
        }
    }
    if (ui.foundCameras?.isEmpty() == true && !ui.searchingCameras) ZNote(stringResource(R.string.cameras_none_found))
    ZButton(stringResource(if (ui.searchingCameras) R.string.cameras_searching else R.string.cameras_search), actions::discoverCameras,
        Modifier.fillMaxWidth(), enabled = ui.connected && !ui.searchingCameras)
    Row(horizontalArrangement = ZGap, verticalAlignment = Alignment.CenterVertically) {
        ZField(stringResource(R.string.other_camera_ip), host, { host = it.trim() }, Modifier.weight(1f))
        ZButton(stringResource(R.string.add), { actions.addCamera(host); host = "" }, enabled = host.isNotBlank())
    }
    ZNote(stringResource(R.string.cameras_copy_note))
    ZButton((1 + ui.extras.count { it.connected }).let { pluralStringResource(R.plurals.fire_all, it, it) }, actions::captureAll, Modifier.fillMaxWidth(),
        enabled = ui.connected && ui.extras.any { it.connected }, primary = true)
    ui.groupSkewMs?.let { ZNote(stringResource(R.string.cameras_skew, String.format(java.util.Locale.ROOT, "%.1f", it)), Modifier.testTag("group-skew")) }
}
