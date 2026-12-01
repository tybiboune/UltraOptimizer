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
fun ToolsContent(ui: CameraUi, actions: CameraActions, onStarted: () -> Unit) {
    val advanced = ui.level.advanced
    val canStart = ui.connected && !ui.sequenceRunning
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Section("Retardateur") {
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
        Section("Transfert automatique vers le téléphone") {
            AutoTransferSelector(ui.autoTransfer, actions::setAutoTransfer)
        }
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
                Text(when (m) { AutoTransfer.OFF -> "Non"; AutoTransfer.JPEG -> "JPEG"; AutoTransfer.ALL -> "Tout" })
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
private fun IntervalSection(advanced: Boolean, canStart: Boolean, onStart: (IntervalPlan) -> Unit) = Section("Timelapse (intervalomètre)") {
    var interval by rememberSaveable { mutableStateOf("5") }
    var count by rememberSaveable { mutableStateOf("100") }
    var delay by rememberSaveable { mutableStateOf("0") }
    var bulb by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField("Intervalle (s)", interval, { interval = it }, Modifier.weight(1f))
        NumberField("Vues (0 = ∞)", count, { count = it }, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField("Départ dans (s)", delay, { delay = it }, Modifier.weight(1f))
        if (advanced) NumberField("Pose B (s, option)", bulb, { bulb = it }, Modifier.weight(1f))
    }
    val plan = interval.seconds()?.let { i ->
        IntervalPlan(
            intervalMs = (i * 1000).toLong(),
            count = count.toIntOrNull() ?: -1,
            startDelayMs = ((delay.seconds() ?: 0.0) * 1000).toLong(),
            exposureMs = bulb.seconds()?.takeIf { advanced && it > 0 }?.let { (it * 1000).toLong() },
        )
    }
    val error = plan?.validate() ?: if (plan == null) "Intervalle invalide" else null
    Text(
        error ?: plan?.durationMs?.let { "Durée : ${formatDuration(it)} · vidéo de ${String.format(Locale.ROOT, "%.1f", plan.count / 25.0)} s à 25 i/s" } ?: "Sans limite : arrêt manuel",
        style = MaterialTheme.typography.bodySmall,
        color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = { plan?.let(onStart) }, enabled = canStart && error == null) { Text("Démarrer le timelapse") }
}

@Composable
private fun BracketSection(canStart: Boolean, onStart: (BracketPlan) -> Unit) = Section("Bracketing d'exposition (HDR)") {
    var frames by rememberSaveable { mutableIntStateOf(3) }
    var step by rememberSaveable { mutableDoubleStateOf(1.0) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Vues", style = MaterialTheme.typography.labelMedium)
        listOf(3, 5, 7, 9).forEach { n -> FilterChip(frames == n, { frames = n }, label = { Text("$n") }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Écart", style = MaterialTheme.typography.labelMedium)
        listOf(1.0 / 3, 2.0 / 3, 1.0, 2.0, 3.0).forEach { e ->
            FilterChip(step == e, { step = e }, label = { Text(String.format(Locale.ROOT, "%.1f", e)) })
        }
    }
    Text("Mode M : la vitesse varie ; autres modes : la correction d'exposition. Le réglage d'origine est restauré.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = { onStart(BracketPlan(frames, step)) }, enabled = canStart) { Text("Lancer $frames vues") }
}

@Composable
private fun LongExposureSection(canStart: Boolean, onStart: (Int) -> Unit) = Section("Pose longue (pose B)") {
    var seconds by rememberSaveable { mutableStateOf("60") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        NumberField("Durée (s)", seconds, { seconds = it }, Modifier.weight(1f))
        Button(onClick = { seconds.seconds()?.toInt()?.let(onStart) }, enabled = canStart && (seconds.seconds() ?: 0.0) >= 1) { Text("Exposer") }
    }
    Text("Boîtier en mode M. La vitesse d'origine est restaurée après la pose.", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PresetSection(ui: CameraUi, actions: CameraActions) = Section("Presets") {
    var name by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(name, { name = it.take(40) }, Modifier.weight(1f), label = { Text("Nom") }, singleLine = true)
        Button(onClick = { actions.savePreset(name); name = "" }, enabled = ui.connected && name.isNotBlank()) { Text("Mémoriser") }
    }
    if (ui.presets.isEmpty()) Text("Aucun preset enregistré", style = MaterialTheme.typography.bodySmall)
    ui.presets.forEach { p ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.bodyMedium)
                Text(p.describe(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { actions.applyPreset(p) }, enabled = ui.connected) { Text("Appliquer") }
            TextButton(onClick = { actions.deletePreset(p.name) }) { Text("Suppr.") }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = actions::importPresets) { Text("Importer") }
        OutlinedButton(onClick = actions::exportPresets, enabled = ui.presets.isNotEmpty()) { Text("Exporter") }
    }
}
