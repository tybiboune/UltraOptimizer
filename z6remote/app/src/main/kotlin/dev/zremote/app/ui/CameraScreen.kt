package dev.zremote.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.Path
import dev.zremote.camera.AfServo
import dev.zremote.camera.Focus
import dev.zremote.camera.Histogram
import dev.zremote.camera.PeakingLevel
import dev.zremote.camera.SequenceStatus
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import dev.zremote.app.R
import kotlin.math.roundToInt
import dev.zremote.camera.ControllerState
import dev.zremote.camera.PropFormat
import dev.zremote.ptp.Prop
import java.util.Locale

@Composable
fun CameraScreen(
    ui: CameraUi,
    actions: CameraActions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    toolsOpen: Boolean = false,
) {
    var showTools by rememberSaveable { mutableStateOf(toolsOpen) }
    var showFocus by rememberSaveable { mutableStateOf(false) }
    var demoHint by rememberSaveable { mutableStateOf(true) }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, containerColor = Color.Black) { pad ->
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val viewer: @Composable (Modifier) -> Unit = { m ->
                Box(m, contentAlignment = Alignment.Center) {
                    LiveViewPanel(ui, actions::focusAt)
                    if (ui.level.advanced) AssistChips(ui.assists, ui.level == UiLevel.PRO, ui.lutName, actions::setAssists, Modifier.align(Alignment.TopStart))
                    if (ui.connected) FocusChip(ui, { showFocus = true }, Modifier.align(Alignment.BottomEnd))
                    if (ui.demo && demoHint && ui.connected) {
                        Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 52.dp, start = 12.dp, end = 12.dp), color = Color.Black.copy(alpha = 0.75f),
                            contentColor = Color.White, shape = RoundedCornerShape(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.demo_focus_hint), Modifier.weight(1f).padding(start = 10.dp, top = 6.dp, bottom = 6.dp), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { demoHint = false }) { Text(stringResource(R.string.ok), color = Amber) }
                            }
                        }
                    }
                }
            }
            val controls: @Composable () -> Unit = {
                SequenceBanner(ui.sequence, actions)
                if (ui.level == UiLevel.SIMPLE) ScenePanel(ui, actions) else ExposurePanel(ui, actions)
                ShutterRow(ui, actions, onTools = { showTools = true })
            }
            // Tablette ou téléphone à l'horizontale : visée à gauche, commandes à droite
            if (maxWidth >= 720.dp && maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize()) {
                    viewer(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.width(400.dp).fillMaxHeight()) {
                        StatusBar(ui, actions)
                        Spacer(Modifier.weight(1f))
                        controls()
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    StatusBar(ui, actions)
                    viewer(Modifier.weight(1f).fillMaxWidth())
                    controls()
                }
            }
        }
    }
    if (showTools) ToolsSheet(ui, actions, onDismiss = { showTools = false })
    if (showFocus) FocusSheet(ui, actions, onDismiss = { showFocus = false })
}

/** Raccourcis des aides visuelles (Avancé ; fausses couleurs et LUT en Pro). */
@Composable
private fun AssistChips(a: Assists, pro: Boolean, lutName: String?, onChange: (Assists) -> Unit, modifier: Modifier) {
    FlowRow(modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SmallToggle(stringResource(R.string.assist_histogram), a.histogram) { onChange(a.copy(histogram = !a.histogram)) }
        SmallToggle(
            stringResource(when (a.peaking) { null -> R.string.assist_peaking; PeakingLevel.LOW -> R.string.assist_peaking_low; PeakingLevel.MEDIUM -> R.string.assist_peaking_mid; PeakingLevel.HIGH -> R.string.assist_peaking_high }),
            a.peaking != null,
        ) {
            // Cycle : arrêt → faible → moyen → fort → arrêt
            onChange(a.copy(peaking = when (a.peaking) { null -> PeakingLevel.LOW; PeakingLevel.LOW -> PeakingLevel.MEDIUM; PeakingLevel.MEDIUM -> PeakingLevel.HIGH; PeakingLevel.HIGH -> null }))
        }
        SmallToggle(stringResource(R.string.assist_zebra), a.zebra) { onChange(a.copy(zebra = !a.zebra)) }
        if (pro) {
            SmallToggle(stringResource(R.string.assist_false_color), a.falseColor) { onChange(a.copy(falseColor = !a.falseColor, lut = false)) }
            SmallToggle(lutName?.let { stringResource(R.string.assist_lut_named, it) } ?: stringResource(R.string.assist_lut_load), a.lut) { onChange(a.copy(lut = !a.lut, falseColor = false)) }
        }
    }
}

@Composable
private fun SmallToggle(label: String, on: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(6.dp),
        color = if (on) Amber.copy(alpha = 0.9f) else Color.Black.copy(alpha = 0.55f),
        contentColor = if (on) Color.Black else Color.White,
    ) { Text(label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall) }
}

/** Séquence en cours (progression, arrêt) ou terminée (résumé à fermer). */
@Composable
private fun SequenceBanner(seq: SequenceStatus, actions: CameraActions) {
    when (seq) {
        SequenceStatus.Idle -> Unit
        is SequenceStatus.Running -> Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(10.dp)) {
            Column(Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(seq.title, style = MaterialTheme.typography.titleSmall)
                        Text(seq.detail, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = actions::cancelSequence) { Text(stringResource(R.string.stop)) }
                }
                val f = seq.fraction
                if (f != null) LinearProgressIndicator(progress = { f }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        is SequenceStatus.Finished -> Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp)) {
            Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sequence_result, seq.title, seq.summary), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = if (seq.ok) MaterialTheme.colorScheme.onSurface else ErrorRed)
                TextButton(onClick = actions::dismissSequence) { Text(stringResource(R.string.ok)) }
            }
        }
    }
}

@Composable
private fun StatusBar(ui: CameraUi, actions: CameraActions) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (dot, text) = when (val s = ui.status) {
                is ControllerState.Connected -> OkGreen to s.info.model
                is ControllerState.Reconnecting -> Amber to stringResource(R.string.status_reconnecting, s.attempt, s.maxAttempts)
                is ControllerState.Connecting -> Amber to stringResource(R.string.status_connecting)
                is ControllerState.Failed -> ErrorRed to stringResource(R.string.status_lost)
                ControllerState.Idle -> Color.Gray to stringResource(R.string.status_disconnected)
            }
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Text(text, Modifier.padding(start = 8.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            ui.recordingSince?.let { since ->
                val elapsed by produceState(0L, since) { while (true) { value = (System.currentTimeMillis() - since) / 1000; delay(500) } }
                Text(String.format(Locale.ROOT, "● REC %02d:%02d ", elapsed / 60, elapsed % 60), color = ErrorRed, style = MaterialTheme.typography.labelMedium)
            }
            ui.properties[Prop.BATTERY_LEVEL]?.let {
                Text(stringResource(R.string.battery, PropFormat.format(Prop.BATTERY_LEVEL, it.current)), style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = actions::disconnect) { Text(stringResource(R.string.quit)) }
        }
        ui.studio?.let { st ->
            Text(
                pluralStringResource(R.plurals.studio_status, st.files, st.session, st.files) +
                    (st.uploadTarget?.let { stringResource(R.string.studio_status_upload, st.uploadsDone, st.uploadsDone + st.uploadsPending + st.uploadsFailed) } ?: "") +
                    (if (st.uploadsFailed > 0) stringResource(R.string.studio_status_failed, st.uploadsFailed) else ""),
                style = MaterialTheme.typography.labelSmall, color = Amber, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            UiLevel.entries.forEachIndexed { i, level ->
                SegmentedButton(
                    selected = ui.level == level,
                    onClick = { actions.setLevel(level) },
                    shape = SegmentedButtonDefaults.itemShape(i, UiLevel.entries.size),
                ) { Text(stringResource(level.label)) }
            }
        }
    }
}

@Composable
private fun LiveViewPanel(ui: CameraUi, onTap: (Float, Float) -> Unit) {
    val frame = ui.frame
    val lvDescription = stringResource(R.string.lv_description)
    val aspect = frame?.let { it.width.toFloat() / it.height } ?: (3f / 2f)
    Box(
        Modifier.fillMaxWidth().aspectRatio(aspect)
            .background(Color(0xFF15171A))
            .semantics { contentDescription = lvDescription }
            .pointerInput(ui.connected) {
                if (ui.connected) detectTapGestures { o -> onTap(o.x / size.width, o.y / size.height) }
            },
    ) {
        if (frame != null) {
            Image(frame, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            ui.overlay?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        } else if (ui.status !is ControllerState.Reconnecting) {
            Text(stringResource(if (ui.liveViewOn) R.string.lv_starting else R.string.lv_paused),
                Modifier.align(Alignment.Center), color = Color.Gray)
        }
        val focus = ui.focus
        val servo = Focus.snapshot(ui.properties).servo
        Canvas(Modifier.fillMaxSize()) {
            val grid = Color.White.copy(alpha = 0.25f)
            for (k in 1..2) {
                drawLine(grid, Offset(size.width * k / 3, 0f), Offset(size.width * k / 3, size.height), 1f)
                drawLine(grid, Offset(0f, size.height * k / 3), Offset(size.width, size.height * k / 3), 1f)
            }
            val markColor = focus?.let { when (it.state) { FocusState.PENDING -> Color.White; FocusState.OK -> OkGreen; FocusState.FAILED -> ErrorRed } }
            val af = ui.af
            if (af != null && servo != AfServo.MANUAL) {
                // Zone AF du boîtier : orange pendant la recherche, verte quand le suivi tient (AF-C), sinon blanche
                val color = when {
                    af.driving -> Amber
                    markColor != null -> markColor
                    servo == AfServo.CONTINUOUS || servo == AfServo.FULL_TIME -> OkGreen
                    else -> Color.White
                }
                val w = maxOf(af.w * size.width, 28.dp.toPx()); val h = maxOf(af.h * size.height, 28.dp.toPx())
                val x = af.cx * size.width - w / 2; val y = af.cy * size.height - h / 2
                val l = minOf(w, h) / 4; val sw = 2.5.dp.toPx()
                listOf(Offset(x, y) to (1f to 1f), Offset(x + w, y) to (-1f to 1f), Offset(x, y + h) to (1f to -1f), Offset(x + w, y + h) to (-1f to -1f)).forEach { (o, d) ->
                    drawLine(color, o, Offset(o.x + d.first * l, o.y), sw); drawLine(color, o, Offset(o.x, o.y + d.second * l), sw)
                }
            } else if (focus != null && markColor != null) {
                val side = 64.dp.toPx()
                drawRect(markColor, Offset(focus.nx * size.width - side / 2, focus.ny * size.height - side / 2), Size(side, side), style = Stroke(2.dp.toPx()))
            }
        }
        if (frame != null && ui.liveViewOn && ui.fps > 0) {
            Text(stringResource(R.string.fps, ui.fps.roundToInt()), Modifier.align(Alignment.TopEnd).padding(6.dp),
                color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
        }
        ui.histogram?.takeIf { frame != null }?.let { HistogramView(it, Modifier.align(Alignment.BottomStart).padding(6.dp)) }
        if (ui.status is ControllerState.Reconnecting) {
            Surface(Modifier.align(Alignment.Center), color = Color.Black.copy(alpha = 0.7f), shape = RoundedCornerShape(8.dp)) {
                Text(stringResource(R.string.lv_reconnecting), Modifier.padding(12.dp), color = Amber)
            }
        }
    }
}

@Composable
private fun ShutterRow(ui: CameraUi, actions: CameraActions, onTools: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val shutterDescription = stringResource(R.string.shutter)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.width(96.dp)) {
            OutlinedButton(onClick = actions::openGallery, enabled = ui.connected, modifier = Modifier.fillMaxWidth()) {
                Text(if (ui.pendingTransfers > 0) stringResource(R.string.gallery_pending, ui.pendingTransfers) else stringResource(R.string.gallery), maxLines = 1)
            }
            if (ui.level == UiLevel.PRO) {
                TextButton(onClick = actions::toggleRecording, enabled = ui.connected, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (ui.recordingSince != null) R.string.rec_stop else R.string.rec_start), color = ErrorRed)
                }
            } else {
                Text(ui.lastCaptureMs?.let { stringResource(R.string.last_capture, it.toInt()) } ?: "", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val enabled = ui.connected && !ui.capturing && !ui.sequenceRunning
        Surface(
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); actions.capture() },
            enabled = enabled,
            shape = CircleShape,
            color = Color.Transparent,
            border = BorderStroke(4.dp, if (enabled) Color.White else Color.Gray),
            modifier = Modifier.size(78.dp).semantics { contentDescription = shutterDescription },
        ) {
            Box(Modifier.padding(8.dp).fillMaxSize().clip(CircleShape).background(if (ui.capturing) Amber else if (enabled) Color.White else Color.DarkGray))
        }
        Column(Modifier.width(96.dp)) {
            OutlinedButton(onClick = onTools, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.tools)) }
            TextButton(onClick = actions::toggleLiveView, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (ui.liveViewOn) R.string.lv_pause else R.string.lv_resume), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    Spacer(Modifier.size(4.dp))
}

/** Histogramme de luminance (blanc) et des trois couches, part écrêtée en rouge. */
@Composable
private fun HistogramView(h: Histogram, modifier: Modifier) {
    val histDescription = stringResource(R.string.histogram)
    Column(modifier.background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(4.dp)) {
        Canvas(Modifier.size(128.dp, 56.dp).semantics { contentDescription = histDescription }) {
            val peak = (1..254).maxOf { maxOf(h.luma[it], h.r[it], h.g[it], h.b[it]) }.coerceAtLeast(1)
            fun curve(bins: IntArray, color: Color) {
                val path = Path().apply {
                    moveTo(0f, size.height)
                    // Échelle racine carrée : une teinte unie très présente n'écrase pas le reste
                    for (i in 0..255) lineTo(i * size.width / 255, size.height - kotlin.math.sqrt((bins[i].toFloat() / peak).coerceAtMost(1f)) * size.height)
                    lineTo(size.width, size.height); close()
                }
                drawPath(path, color)
            }
            curve(h.r, Color.Red.copy(alpha = 0.35f)); curve(h.g, Color.Green.copy(alpha = 0.35f)); curve(h.b, Color.Blue.copy(alpha = 0.45f))
            curve(h.luma, Color.White.copy(alpha = 0.5f))
        }
        if (h.clippedHigh > 0.01f) Text(stringResource(R.string.clipped, (h.clippedHigh * 100).toInt()), color = ErrorRed, style = MaterialTheme.typography.labelSmall)
    }
}

/** Résumé d'exposition affiché en mode Simple : « A · f/4 · 1/125 · ISO 100 · ±0 ». */
fun exposureSummary(ui: CameraUi): String =
    listOfNotNull(Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, ui.shutterCode, Prop.EXPOSURE_INDEX, Prop.EXPOSURE_BIAS_COMPENSATION)
        .mapNotNull { code -> ui.properties[code]?.let { PropFormat.format(code, it.current) } }
        .joinToString(" · ")
