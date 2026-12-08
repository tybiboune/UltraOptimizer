package dev.zremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.ProbeGroup
import dev.zremote.camera.ProbeItem
import dev.zremote.camera.ProbeOptions
import dev.zremote.camera.ProbePhase
import dev.zremote.camera.ProbeReport
import dev.zremote.camera.Verdict

/**
 * Essai du boîtier (docs/maquettes/sonde-boitier.html), page ouverte depuis Réglages de l'appli › Diagnostic : choix
 * des essais, avancement (phases, journal, réglages touchés et rétablis, arrêt), puis résultats rangés par décision.
 */
@Composable
fun ProbeContent(d: DiagnosticUi, actions: CameraActions, connected: Boolean) {
    val p = d.probe
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val report = p.report
        when {
            p.running -> ProbeRunning(p, actions)
            report != null -> ProbeResults(d, report, actions)
            else -> ProbeChoices(actions, connected)
        }
    }
}

/** Choix des essais : lecture toujours faite ; essais avec photos décochés d'office et confirmés avant de partir. */
@Composable
private fun ProbeChoices(actions: CameraActions, connected: Boolean) {
    var writes by rememberSaveable { mutableStateOf(true) }
    var priority by rememberSaveable { mutableStateOf(true) }
    var photos by rememberSaveable { mutableStateOf(false) }
    var ask by rememberSaveable { mutableStateOf(false) }
    val options = ProbeOptions(silent = writes, writes = writes, priority = priority, photos = photos)
    ZNote(stringResource(R.string.probe_intro))
    ZSection(stringResource(R.string.probe_tests)) {
        ProbeCheck(R.string.probe_opt_read, R.string.probe_opt_read_text, checked = true, locked = true) {}
        ProbeCheck(R.string.probe_opt_writes, R.string.probe_opt_writes_text, writes) { writes = it }
        ProbeCheck(R.string.probe_opt_priority, R.string.probe_opt_priority_text, priority) { priority = it }
        ProbeCheck(R.string.probe_opt_photos, R.string.probe_opt_photos_text, photos, Modifier.testTag("probe-photos")) { photos = it }
        if (photos) ZNote(stringResource(R.string.probe_photos_hint), warn = true)
    }
    ZButton(stringResource(R.string.probe_start), { if (photos) ask = true else actions.probeCamera(options) }, Modifier.fillMaxWidth().testTag("probe-start"),
        enabled = connected, primary = true)
    if (!connected) ZNote(stringResource(R.string.probe_offline))
    if (ask) ZConfirm(stringResource(R.string.probe_opt_photos), stringResource(R.string.probe_photos_go),
        onConfirm = { ask = false; actions.probeCamera(options) }, onDismiss = { ask = false }, dismiss = stringResource(R.string.cancel_action)) {
        Text(stringResource(R.string.probe_photos_confirm), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
    }
}

/** Case à cocher du choix des essais : intitulé et ce que l'essai fait ; [locked] : toujours fait. */
@Composable
private fun ProbeCheck(title: Int, text: Int, checked: Boolean, modifier: Modifier = Modifier, locked: Boolean = false, onChange: (Boolean) -> Unit) {
    val box = RoundedCornerShape(4.dp)
    Row(modifier.fillMaxWidth().clip(ZShape).background(ZVeil).toggleable(checked, enabled = !locked, role = Role.Checkbox, onValueChange = onChange)
        .padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.padding(top = 2.dp).size(20.dp).clip(box).background(if (checked) Amber.copy(alpha = if (locked) 0.5f else 1f) else Color.Transparent)
            .border(1.5.dp, if (checked) Color.Transparent else Color.White.copy(alpha = 0.4f), box), contentAlignment = Alignment.Center) {
            if (checked) Text("✓", color = Color.Black, style = MaterialTheme.typography.labelMedium)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
        }
    }
}

private fun phaseLabel(p: ProbePhase) = when (p) {
    ProbePhase.READ -> R.string.probe_opt_read
    ProbePhase.WRITES -> R.string.probe_opt_writes
    ProbePhase.PRIORITY -> R.string.probe_opt_priority
    ProbePhase.PHOTOS -> R.string.probe_opt_photos
}

/** Essai en cours : phases (faite, en cours avec sa barre, à venir), dernières lignes du journal, réglages touchés, arrêt. */
@Composable
private fun ProbeRunning(p: ProbeUi, actions: CameraActions) {
    val cur = p.progress
    val at = cur?.let { p.phases.indexOf(it.phase) }?.coerceAtLeast(0) ?: 0
    ZCard(Modifier.testTag("probe-running")) {
        p.phases.forEachIndexed { i, ph ->
            val (mark, color) = when {
                i < at -> "✓" to OkGreen
                i == at -> "●" to Amber
                else -> "○" to Color.White.copy(alpha = 0.4f)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(mark, Modifier.widthIn(min = 16.dp), color = color, style = MaterialTheme.typography.bodyMedium)
                val step = if (i == at && cur != null && cur.total > 0) " · ${cur.done} / ${cur.total}" else ""
                Text(stringResource(phaseLabel(ph)) + step, style = MaterialTheme.typography.bodyMedium,
                    color = if (i <= at) Color.White else Color.White.copy(alpha = 0.5f))
            }
            if (i == at && cur != null && cur.total > 0) LinearProgressIndicator(progress = { cur.done.toFloat() / cur.total },
                Modifier.fillMaxWidth().padding(start = 26.dp), color = Amber, trackColor = ZVeil)
        }
    }
    if (p.log.isNotEmpty()) ZCard {
        p.log.takeLast(8).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f)) }
    }
    cur?.takeIf { it.touched > 0 }?.let { ZNote(stringResource(R.string.probe_touched, it.touched, it.restored)) }
    ZButton(stringResource(if (p.stopping) R.string.probe_stopping else R.string.probe_stop), actions::stopProbe,
        Modifier.fillMaxWidth().testTag("probe-stop"), enabled = !p.stopping, danger = true, busy = p.stopping)
}

private fun groupLabel(g: ProbeGroup) = when (g) {
    ProbeGroup.PILOT -> R.string.probe_group_pilot
    ProbeGroup.RELEASE -> R.string.probe_group_release
    ProbeGroup.SERIES -> R.string.probe_group_series
    ProbeGroup.IMAGE -> R.string.probe_group_image
    ProbeGroup.CARD -> R.string.probe_group_card
}

/**
 * Résultats : boîtier et date, décompte possibles / impossibles / à voir, réglages rétablis, vues de test effacées
 * (celles restées sur la carte nommées), puis les capacités par groupe avec ce que l'appli en fait et les blocs tranchés.
 */
@Composable
private fun ProbeResults(d: DiagnosticUi, r: ProbeReport, actions: CameraActions) {
    val p = d.probe
    val items = r.items + listOfNotNull(d.cycle, d.timer)
    listOf(p.camera, p.at).filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { ZNote(it.joinToString(" · ")) }
    Row(Modifier.fillMaxWidth().testTag("probe-summary"), horizontalArrangement = ZGap) {
        SummaryCell(items.count { it.verdict == Verdict.YES }, R.string.probe_sum_yes, OkGreen, Modifier.weight(1f))
        SummaryCell(items.count { it.verdict == Verdict.NO }, R.string.probe_sum_no, ErrorRed, Modifier.weight(1f))
        SummaryCell(items.count { it.verdict == Verdict.UNKNOWN }, R.string.probe_sum_unknown, Color.White.copy(alpha = 0.6f), Modifier.weight(1f))
    }
    if (r.stopped) ZNote(stringResource(R.string.probe_stopped), warn = true)
    val total = r.restored.size + r.unrestored.size
    if (total > 0) ZNote(stringResource(R.string.probe_restored, r.restored.size, total), Modifier.testTag("probe-restored"))
    if (r.unrestored.isNotEmpty()) ZNote(stringResource(R.string.probe_unrestored, r.unrestored.joinToString()), error = true)
    if (r.leftOnCard.isNotEmpty()) ZNote(stringResource(R.string.probe_left_names, r.leftOnCard.joinToString()), error = true)
    else if (r.shots > 0) ZNote(stringResource(R.string.probe_shots_deleted, r.shots))
    ProbeGroup.entries.forEach { g ->
        val list = items.filter { it.group == g }
        if (list.isNotEmpty()) ZSection(stringResource(groupLabel(g))) { list.forEach { ProbeRow(it) } }
    }
    ZButtons {
        ZButton(stringResource(R.string.probe_again), actions::clearProbe, Modifier.weight(1f))
        ZButton(stringResource(R.string.probe_share), actions::shareDiagnostic, Modifier.weight(1f), primary = true)
    }
    ZNote(stringResource(R.string.probe_share_note, r.found.size))
}

@Composable
private fun SummaryCell(n: Int, label: Int, color: Color, modifier: Modifier = Modifier) =
    Column(modifier.clip(ZShape).background(ZVeil).padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$n", style = MaterialTheme.typography.titleLarge, color = color)
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f), maxLines = 2)
    }

/** Une capacité : ✓ ✗ ? (ou le nombre de vues d'une rafale), libellé, valeurs relevées, ce que l'appli en fait, blocs tranchés. */
@Composable
private fun ProbeRow(item: ProbeItem) {
    val (mark, color) = when {
        item.count != null -> "${item.count}" to (if (item.verdict == Verdict.YES) OkGreen else Color.White.copy(alpha = 0.8f))
        item.verdict == Verdict.YES -> "✓" to OkGreen
        item.verdict == Verdict.NO -> "✗" to ErrorRed
        else -> "?" to Color.White.copy(alpha = 0.5f)
    }
    Row(Modifier.fillMaxWidth().clip(ZShape).background(ZVeil).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(mark, Modifier.widthIn(min = 18.dp), color = color, style = MaterialTheme.typography.titleSmall)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.label, style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text(item.detail, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f), maxLines = 4)
            item.then?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Amber.copy(alpha = 0.9f)) }
        }
        if (item.decisions.isNotEmpty()) Text(item.decisions, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.45f))
    }
}
