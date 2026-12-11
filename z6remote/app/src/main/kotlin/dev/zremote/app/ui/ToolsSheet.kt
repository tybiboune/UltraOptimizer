package dev.zremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.Scenes
import java.util.Locale

/**
 * Outils, présentés comme le menu rapide : les séquences sont les tuiles du menu dépliées (choix, crans, départ),
 * puis préréglages et outils Pro avec les mêmes cellules (réglages de l'appli : page à part, bloc 12.5). Retardateur et timelapse pour tous ; bracketing,
 * pose longue et préréglages en mode Avancé ; le reste en Pro.
 */
@Composable
fun ToolsContent(ui: CameraUi, actions: CameraActions, scroll: Boolean = true, onStarted: () -> Unit) {
    val advanced = ui.level.advanced
    val tiles = toolTiles(ui, actions, onStarted)
    Column(Modifier.fillMaxWidth().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ReadySection(ui, actions)
        ZSection(stringResource(R.string.tool_sequences)) {
            tiles.forEach { TileDetail(it, columns = 4, veil = ZVeil, modifier = Modifier.padding(bottom = 6.dp)) }
        }
        if (ui.level == UiLevel.PRO) ProTools(ui, actions)
        ZSection(stringResource(R.string.shutter_type)) {
            ZChoices(listOf(
                MenuOption(stringResource(R.string.shutter_elec), ui.electronicShutter) { actions.setElectronicShutter(true) },
                MenuOption(stringResource(R.string.shutter_mech), !ui.electronicShutter) { actions.setElectronicShutter(false) },
            ))
            ZNote(stringResource(R.string.shutter_elec_help))
        }
    }
}

/** Séance Studio ouverte : elle reçoit les vues à la place du transfert automatique (bloc 11.2). */
@Composable
internal fun StudioTakesOver(session: String) = ZNote(stringResource(R.string.studio_takes_over, session), Modifier.testTag("studio-takes-over"), warn = true)

@Composable
fun AutoTransferSelector(mode: AutoTransfer, onChange: (AutoTransfer) -> Unit) = ZChoices(AutoTransfer.entries.map { m ->
    MenuOption(stringResource(when (m) { AutoTransfer.OFF -> R.string.transfer_off; AutoTransfer.JPEG_SMALL -> R.string.transfer_jpeg_small; AutoTransfer.JPEG -> R.string.transfer_jpeg; AutoTransfer.ALL -> R.string.transfer_all }), m == mode) { onChange(m) }
}, columns = 3)

@Composable
internal fun NumberField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) =
    ZField(label, value, { v -> onChange(v.filter { it.isDigit() || it == '.' || it == ',' }.take(7)) }, modifier, KeyboardType.Decimal)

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

/**
 * « Réglages prêts » (bloc 10.5), à tous les niveaux : les scènes intégrées, puis les préréglages enregistrés, et
 * « Enregistrer l'état actuel ».
 */
@Composable
private fun ReadySection(ui: CameraUi, actions: CameraActions) = ZSection(stringResource(R.string.ready_settings)) {
    ZChoices(Scenes.all.map { sc -> MenuOption(sc.name, enabled = ui.connected, vector = ZIcons.scene(sc.id)) { actions.applyScene(sc) } }, columns = 3)
    ui.presets.forEach { p ->
        ZCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = ZGap) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.bodyMedium)
                    Text(p.describe(), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
                }
                ZButton(stringResource(R.string.apply), { actions.applyPreset(p) }, enabled = ui.connected)
                ZButton(stringResource(R.string.delete_short), { actions.deletePreset(p.name) }, danger = true)
            }
        }
    }
    var name by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = ZGap, verticalAlignment = Alignment.CenterVertically) {
        ZField(stringResource(R.string.name), name, { name = it.take(40) }, Modifier.weight(1f))
        ZButton(stringResource(R.string.ready_save), { actions.savePreset(name); name = "" }, enabled = ui.connected && name.isNotBlank(), primary = true)
    }
    ZButtons {
        ZButton(stringResource(R.string.import_action), actions::importPresets, Modifier.weight(1f))
        ZButton(stringResource(R.string.export), actions::exportPresets, Modifier.weight(1f), enabled = ui.presets.isNotEmpty())
    }
}

/**
 * Réglages de l'appli (bloc 12.5), page à part des Outils : niveau d'interface, géolocalisation, diagnostic (avec le
 * Bluetooth en Pro), mise à jour, à propos.
 */
@Composable
fun AppSettingsContent(ui: CameraUi, actions: CameraActions, onProbe: () -> Unit = {}) = Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)) {
    ZSection(stringResource(R.string.ui_level)) {
        ZChoices(UiLevel.entries.map { l -> MenuOption(stringResource(l.label), l == ui.level) { if (l != ui.level) actions.setLevel(l) } }, columns = 3)
    }
    ZSection(stringResource(R.string.geotag)) {
        ZChoices(listOf(
            MenuOption(stringResource(R.string.geotag_off), !ui.geotag) { actions.setGeotag(false) },
            MenuOption(stringResource(R.string.geotag_on), ui.geotag) { actions.setGeotag(true) },
        ))
        ZNote(stringResource(R.string.geotag_help))
    }
    DiagnosticSection(ui.diagnostic, actions, connected = ui.connected && !ui.sequenceRunning && !ui.capturing, ble = ui.ble.takeIf { ui.level == UiLevel.PRO },
        onProbe = onProbe)
    val d = ui.diagnostic
    FirmwareSection(d, actions)
    GuideSection(actions)
    ZSection(stringResource(R.string.update)) {
        ZButtons {
            ZButton(stringResource(if (d.checkingUpdate) R.string.update_checking else R.string.update_check), actions::checkUpdate, Modifier.weight(1f), enabled = !d.checkingUpdate)
            d.updateUrl?.let { url -> ZButton(stringResource(R.string.update_download), { actions.openUrl(url) }, Modifier.weight(1f), primary = true) }
        }
        d.update?.let { ZNote(it) }
    }
    ZSection(stringResource(R.string.about)) { ZNote(stringResource(R.string.about_text, d.version), Modifier.testTag("about")) }
}

/** Diagnostic (tous niveaux) : taux de sessions sans plantage, rapports locaux, avis ; en Pro, l'outil Bluetooth (bloc 11.5). */
@Composable
fun DiagnosticSection(d: DiagnosticUi, actions: CameraActions, connected: Boolean = false, ble: BleUi? = null, onProbe: () -> Unit = {}) = ZSection(stringResource(R.string.diagnostic)) {
    ZNote(stringResource(R.string.diag_stats, d.sessions, d.crashes, String.format(Locale.ROOT, "%.1f", d.crashFreeRate)))
    if (d.reports > 0) ZNote(pluralStringResource(R.plurals.diag_reports, d.reports, d.reports), error = true)
    ZButtons {
        ZButton(stringResource(R.string.diag_share), actions::shareDiagnostic, Modifier.weight(1f))
        if (d.reports > 0) ZButton(stringResource(R.string.diag_clear), actions::clearDiagnostic, Modifier.weight(1f))
        ZButton(stringResource(R.string.feedback), actions::sendFeedback, Modifier.weight(1f))
    }
    ProbeBlock(d, actions, connected, onProbe)
    if (ble != null) {
        var showBle by rememberSaveable { mutableStateOf(false) }
        ZButton(stringResource(R.string.ble_title), { showBle = !showBle }, Modifier.fillMaxWidth().testTag("diag-ble"), quiet = !showBle)
        if (showBle) BleBlock(ble, actions)
    }
    ZNote(stringResource(R.string.diag_privacy))
}

/**
 * Essai du boîtier : bouton vers sa page ([onProbe] : choix des essais, avancement, résultats), puis, sur demande, la
 * mesure de l'enchaînement (vues prises puis effacées : confirmation d'abord). Les résultats partent aussi avec le
 * diagnostic partagé.
 */
@Composable
private fun ProbeBlock(d: DiagnosticUi, actions: CameraActions, connected: Boolean, onProbe: () -> Unit) {
    var askCycle by rememberSaveable { mutableStateOf(false) }
    ZButtons {
        ZButton(if (d.probe.running) stringResource(R.string.probe_running, (d.probe.fraction * 100).toInt()) else stringResource(R.string.probe_run),
            onProbe, Modifier.weight(1f).testTag("diag-probe"))
        ZButton(stringResource(if (d.measuring) R.string.probe_cycle_running else R.string.probe_cycle), { askCycle = true }, Modifier.weight(1f),
            enabled = connected && !d.measuring && !d.probe.running)
    }
    if (!d.probe.running && d.probe.results.isEmpty()) ZNote(stringResource(R.string.probe_help))
    listOfNotNull(d.cycle, d.timer).forEach { item ->
        val (mark, color) = when (item.verdict) {
            dev.zremote.camera.Verdict.YES -> "✓" to OkGreen
            dev.zremote.camera.Verdict.NO -> "✗" to ErrorRed
            dev.zremote.camera.Verdict.UNKNOWN -> "?" to Color.White.copy(alpha = 0.5f)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(mark, color = color, style = MaterialTheme.typography.bodyMedium)
            Column {
                Text(item.label, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                Text(item.detail, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f), maxLines = 3)
            }
        }
    }
    if (askCycle) ZConfirm(stringResource(R.string.probe_cycle), stringResource(R.string.probe_cycle_go),
        onConfirm = { askCycle = false; actions.measureCycle() }, onDismiss = { askCycle = false }, dismiss = stringResource(R.string.cancel_action)) {
        Text(stringResource(R.string.probe_cycle_text), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
    }
}

/** Découverte Bluetooth LE des boîtiers Nikon et exploration GATT (outil de recherche, dans le Diagnostic). */
@Composable
private fun BleBlock(ble: BleUi, actions: CameraActions) {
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

/** Firmware du boîtier : compare la version installée à la dernière connue et ouvre la page de téléchargement Nikon. */
@Composable
private fun FirmwareSection(d: DiagnosticUi, actions: CameraActions) = ZSection(stringResource(R.string.fw_title)) {
    val release = dev.zremote.camera.NikonFirmware.latest(d.camModel)
    val status = if (d.camModel.isBlank()) null else dev.zremote.camera.NikonFirmware.status(d.camModel, d.camFirmware)
    ZButton(stringResource(R.string.fw_button), { release?.let { actions.openUrl(it.page) } }, Modifier.fillMaxWidth().testTag("firmware-update"),
        enabled = release != null, primary = status == dev.zremote.camera.FirmwareStatus.AVAILABLE)
    ZNote(when (status) {
        null -> stringResource(R.string.fw_offline)
        dev.zremote.camera.FirmwareStatus.UNKNOWN_MODEL -> stringResource(R.string.fw_unknown_model, d.camModel)
        dev.zremote.camera.FirmwareStatus.UNKNOWN_VERSION -> stringResource(R.string.fw_unknown_version, release?.version.orEmpty())
        dev.zremote.camera.FirmwareStatus.UP_TO_DATE -> stringResource(R.string.fw_up_to_date, d.camFirmware)
        dev.zremote.camera.FirmwareStatus.AVAILABLE -> stringResource(R.string.fw_available, d.camFirmware, release?.version.orEmpty(), release?.date.orEmpty())
    }, Modifier.testTag("firmware-status"))
    if (status == dev.zremote.camera.FirmwareStatus.AVAILABLE) ZNote(stringResource(R.string.fw_steps))
}

/** Guide des menus du Z6 III : page embarquée (hors ligne, même sur le Wi-Fi du boîtier) et sa version en ligne. */
@Composable
private fun GuideSection(actions: CameraActions) = ZSection(stringResource(R.string.guide_title)) {
    ZButtons {
        ZButton(stringResource(R.string.guide_open), { actions.openUrl(dev.zremote.app.GuideActivity.LOCAL_URL) }, Modifier.weight(1f).testTag("guide-open"), primary = true)
        ZButton(stringResource(R.string.guide_online), { actions.openUrl(dev.zremote.app.GuideActivity.ONLINE_URL) }, Modifier.weight(1f).testTag("guide-online"))
    }
    ZNote(stringResource(R.string.guide_help))
}
