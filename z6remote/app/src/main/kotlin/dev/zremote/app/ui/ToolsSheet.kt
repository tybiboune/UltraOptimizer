package dev.zremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import dev.zremote.app.R
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.BracketPlan
import dev.zremote.camera.IntervalPlan
import java.util.Locale

/** Outils : retardateur et timelapse pour tous ; bracketing, pose longue et presets en mode Avancé. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsSheet(ui: CameraUi, actions: CameraActions, onDismiss: () -> Unit) {
    // Feuille entièrement déployée : pas d'état intermédiaire
    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        ToolsContent(ui, actions, onStarted = onDismiss)
    }
}

@Composable
fun ToolsContent(ui: CameraUi, actions: CameraActions, scroll: Boolean = true, onStarted: () -> Unit) {
    val advanced = ui.level.advanced
    val canStart = ui.connected && !ui.sequenceRunning
    Column(Modifier.fillMaxWidth().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (advanced) {
            Section(stringResource(R.string.wheel_scenes)) { ScenePanel(ui, actions, inset = false) }
            HorizontalDivider()
        }
        Section(stringResource(R.string.self_timer)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2, 5, 10).forEach { s ->
                    OutlinedButton(onClick = { actions.startSelfTimer(s); onStarted() }, enabled = canStart) { Text("$s s") }
                }
            }
        }
        HorizontalDivider()
        IntervalSection(advanced, canStart) { actions.startInterval(it); onStarted() }
        if (advanced) {
            HorizontalDivider()
            BracketSection(canStart) { actions.startBracket(it); onStarted() }
            HorizontalDivider()
            LongExposureSection(canStart) { actions.startLongExposure(it); onStarted() }
            HorizontalDivider()
            PresetSection(ui, actions)
        }
        if (ui.level == UiLevel.PRO) ProTools(ui, actions, onStarted)
        HorizontalDivider()
        Section(stringResource(R.string.auto_transfer_phone)) {
            AutoTransferSelector(ui.autoTransfer, actions::setAutoTransfer)
        }
        HorizontalDivider()
        DiagnosticSection(ui.diagnostic, actions)
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
fun AutoTransferSelector(mode: AutoTransfer, onChange: (AutoTransfer) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        AutoTransfer.entries.forEachIndexed { i, m ->
            SegmentedButton(selected = mode == m, onClick = { onChange(m) }, shape = SegmentedButtonDefaults.itemShape(i, AutoTransfer.entries.size)) {
                Text(stringResource(when (m) { AutoTransfer.OFF -> R.string.transfer_off; AutoTransfer.JPEG -> R.string.transfer_jpeg; AutoTransfer.ALL -> R.string.transfer_all }))
            }
        }
    }
}

@Composable
internal fun NumberField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) =
    OutlinedTextField(value, { v -> onChange(v.filter { it.isDigit() || it == '.' || it == ',' }.take(7)) }, modifier, label = { Text(label) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

internal fun String.seconds(): Double? = replace(',', '.').toDoubleOrNull()

/** Durée lisible : « 4 h 00 min », « 12 min 30 s », « 45 s ». */
fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return when {
        s >= 3600 -> String.format(Locale.ROOT, "%d h %02d min", s / 3600, (s % 3600) / 60)
        s >= 60 -> String.format(Locale.ROOT, "%d min %02d s", s / 60, s % 60)
        else -> "$s s"
    }
}

@Composable
private fun IntervalSection(advanced: Boolean, canStart: Boolean, onStart: (IntervalPlan) -> Unit) = Section(stringResource(R.string.timelapse)) {
    var interval by rememberSaveable { mutableStateOf("5") }
    var count by rememberSaveable { mutableStateOf("100") }
    var delay by rememberSaveable { mutableStateOf("0") }
    var bulb by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(stringResource(R.string.interval_s), interval, { interval = it }, Modifier.weight(1f))
        NumberField(stringResource(R.string.shots_inf), count, { count = it }, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(stringResource(R.string.start_in_s), delay, { delay = it }, Modifier.weight(1f))
        if (advanced) NumberField(stringResource(R.string.bulb_optional), bulb, { bulb = it }, Modifier.weight(1f))
    }
    val plan = interval.seconds()?.let { i ->
        IntervalPlan(
            intervalMs = (i * 1000).toLong(),
            count = count.toIntOrNull() ?: -1,
            startDelayMs = ((delay.seconds() ?: 0.0) * 1000).toLong(),
            exposureMs = bulb.seconds()?.takeIf { advanced && it > 0 }?.let { (it * 1000).toLong() },
        )
    }
    val error = plan?.validate() ?: if (plan == null) stringResource(R.string.interval_invalid) else null
    Text(
        error ?: plan?.durationMs?.let { stringResource(R.string.timelapse_duration, formatDuration(it), String.format(Locale.ROOT, "%.1f", plan.count / 25.0)) } ?: stringResource(R.string.timelapse_unlimited),
        style = MaterialTheme.typography.bodySmall,
        color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = { plan?.let(onStart) }, enabled = canStart && error == null) { Text(stringResource(R.string.timelapse_start)) }
}

@Composable
private fun BracketSection(canStart: Boolean, onStart: (BracketPlan) -> Unit) = Section(stringResource(R.string.bracketing)) {
    var frames by rememberSaveable { mutableIntStateOf(3) }
    var step by rememberSaveable { mutableDoubleStateOf(1.0) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.shots), style = MaterialTheme.typography.labelMedium)
        listOf(3, 5, 7, 9).forEach { n -> FilterChip(frames == n, { frames = n }, label = { Text("$n") }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.ev_step), style = MaterialTheme.typography.labelMedium)
        listOf(1.0 / 3, 2.0 / 3, 1.0, 2.0, 3.0).forEach { e ->
            FilterChip(step == e, { step = e }, label = { Text(String.format(Locale.ROOT, "%.1f", e)) })
        }
    }
    Text(stringResource(R.string.bracketing_help),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = { onStart(BracketPlan(frames, step)) }, enabled = canStart) { Text(pluralStringResource(R.plurals.bracketing_start, frames, frames)) }
}

@Composable
private fun LongExposureSection(canStart: Boolean, onStart: (Int) -> Unit) = Section(stringResource(R.string.long_exposure)) {
    var seconds by rememberSaveable { mutableStateOf("60") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        NumberField(stringResource(R.string.duration_s), seconds, { seconds = it }, Modifier.weight(1f))
        Button(onClick = { seconds.seconds()?.toInt()?.let(onStart) }, enabled = canStart && (seconds.seconds() ?: 0.0) >= 1) { Text(stringResource(R.string.expose)) }
    }
    Text(stringResource(R.string.long_exposure_help), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PresetSection(ui: CameraUi, actions: CameraActions) = Section(stringResource(R.string.presets)) {
    var name by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(name, { name = it.take(40) }, Modifier.weight(1f), label = { Text(stringResource(R.string.name)) }, singleLine = true)
        Button(onClick = { actions.savePreset(name); name = "" }, enabled = ui.connected && name.isNotBlank()) { Text(stringResource(R.string.save_settings)) }
    }
    if (ui.presets.isEmpty()) Text(stringResource(R.string.no_presets), style = MaterialTheme.typography.bodySmall)
    ui.presets.forEach { p ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.bodyMedium)
                Text(p.describe(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { actions.applyPreset(p) }, enabled = ui.connected) { Text(stringResource(R.string.apply)) }
            TextButton(onClick = { actions.deletePreset(p.name) }) { Text(stringResource(R.string.delete_short)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = actions::importPresets) { Text(stringResource(R.string.import_action)) }
        OutlinedButton(onClick = actions::exportPresets, enabled = ui.presets.isNotEmpty()) { Text(stringResource(R.string.export)) }
    }
}

/** Diagnostic (tous niveaux) : taux de sessions sans plantage, rapports locaux, avis. */
@Composable
fun DiagnosticSection(d: DiagnosticUi, actions: CameraActions) = Section(stringResource(R.string.diagnostic)) {
    Text(stringResource(R.string.diag_version, d.version), style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.diag_stats, d.sessions, d.crashes, String.format(Locale.ROOT, "%.1f", d.crashFreeRate)), style = MaterialTheme.typography.bodySmall)
    if (d.reports > 0) Text(pluralStringResource(R.plurals.diag_reports, d.reports, d.reports), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = actions::shareDiagnostic) { Text(stringResource(R.string.diag_share)) }
        if (d.reports > 0) TextButton(onClick = actions::clearDiagnostic) { Text(stringResource(R.string.diag_clear)) }
        TextButton(onClick = actions::sendFeedback) { Text(stringResource(R.string.feedback)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = actions::checkUpdate, enabled = !d.checkingUpdate) {
            Text(stringResource(if (d.checkingUpdate) R.string.update_checking else R.string.update_check))
        }
        d.updateUrl?.let { url -> Button(onClick = { actions.openUrl(url) }) { Text(stringResource(R.string.update_download)) } }
    }
    d.update?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    Text(stringResource(R.string.diag_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
