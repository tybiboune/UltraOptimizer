package dev.zremote.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.remember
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
import dev.zremote.camera.ControllerState
import dev.zremote.camera.PropFormat
import dev.zremote.ptp.Prop
import java.util.Locale

@Composable
fun CameraScreen(ui: CameraUi, actions: CameraActions, snackbar: SnackbarHostState = remember { SnackbarHostState() }) {
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, containerColor = Color.Black) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            StatusBar(ui, actions)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                LiveViewPanel(ui, actions::focusAt)
            }
            when (ui.level) {
                UiLevel.SIMPLE -> ScenePanel(ui, actions)
                UiLevel.ADVANCED -> ExposurePanel(ui, actions)
            }
            ShutterRow(ui, actions)
        }
    }
}

@Composable
private fun StatusBar(ui: CameraUi, actions: CameraActions) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (dot, text) = when (val s = ui.status) {
                is ControllerState.Connected -> OkGreen to s.info.model
                is ControllerState.Reconnecting -> Amber to "Reconnexion ${s.attempt}/${s.maxAttempts}…"
                is ControllerState.Connecting -> Amber to "Connexion…"
                is ControllerState.Failed -> ErrorRed to "Liaison perdue"
                ControllerState.Idle -> Color.Gray to "Déconnecté"
            }
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Text(text, Modifier.padding(start = 8.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            ui.properties[Prop.BATTERY_LEVEL]?.let {
                Text("Batterie " + PropFormat.format(Prop.BATTERY_LEVEL, it.current), style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = actions::disconnect) { Text("Quitter") }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            UiLevel.entries.forEachIndexed { i, level ->
                SegmentedButton(
                    selected = ui.level == level,
                    onClick = { actions.setLevel(level) },
                    shape = SegmentedButtonDefaults.itemShape(i, UiLevel.entries.size),
                ) { Text(if (level == UiLevel.SIMPLE) "Simple" else "Avancé") }
            }
        }
    }
}

@Composable
private fun LiveViewPanel(ui: CameraUi, onTap: (Float, Float) -> Unit) {
    val frame = ui.frame
    val aspect = frame?.let { it.width.toFloat() / it.height } ?: (3f / 2f)
    Box(
        Modifier.fillMaxWidth().aspectRatio(aspect)
            .background(Color(0xFF15171A))
            .semantics { contentDescription = "Visée : toucher pour faire la mise au point" }
            .pointerInput(ui.connected) {
                if (ui.connected) detectTapGestures { o -> onTap(o.x / size.width, o.y / size.height) }
            },
    ) {
        if (frame != null) {
            Image(frame, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        } else if (ui.status !is ControllerState.Reconnecting) {
            Text(if (ui.liveViewOn) "Démarrage de la visée…" else "Visée en pause",
                Modifier.align(Alignment.Center), color = Color.Gray)
        }
        val focus = ui.focus
        Canvas(Modifier.fillMaxSize()) {
            val grid = Color.White.copy(alpha = 0.25f)
            for (k in 1..2) {
                drawLine(grid, Offset(size.width * k / 3, 0f), Offset(size.width * k / 3, size.height), 1f)
                drawLine(grid, Offset(0f, size.height * k / 3), Offset(size.width, size.height * k / 3), 1f)
            }
            if (focus != null) {
                val side = 64.dp.toPx()
                val color = when (focus.state) { FocusState.PENDING -> Color.White; FocusState.OK -> OkGreen; FocusState.FAILED -> ErrorRed }
                drawRect(color, Offset(focus.nx * size.width - side / 2, focus.ny * size.height - side / 2), Size(side, side), style = Stroke(2.dp.toPx()))
            }
        }
        if (frame != null && ui.liveViewOn && ui.fps > 0) {
            Text(String.format(Locale.ROOT, "%.0f i/s", ui.fps), Modifier.align(Alignment.TopEnd).padding(6.dp),
                color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
        }
        if (ui.status is ControllerState.Reconnecting) {
            Surface(Modifier.align(Alignment.Center), color = Color.Black.copy(alpha = 0.7f), shape = RoundedCornerShape(8.dp)) {
                Text("Liaison perdue, reconnexion en cours…", Modifier.padding(12.dp), color = Amber)
            }
        }
    }
}

@Composable
private fun ShutterRow(ui: CameraUi, actions: CameraActions) {
    val haptic = LocalHapticFeedback.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(ui.lastCaptureMs?.let { "Déclenché en\n$it ms" } ?: "", Modifier.width(96.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val enabled = ui.connected && !ui.capturing
        Surface(
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); actions.capture() },
            enabled = enabled,
            shape = CircleShape,
            color = Color.Transparent,
            border = BorderStroke(4.dp, if (enabled) Color.White else Color.Gray),
            modifier = Modifier.size(78.dp).semantics { contentDescription = "Déclencher" },
        ) {
            Box(Modifier.padding(8.dp).fillMaxSize().clip(CircleShape).background(if (ui.capturing) Amber else if (enabled) Color.White else Color.DarkGray))
        }
        OutlinedButton(onClick = actions::toggleLiveView, modifier = Modifier.width(96.dp)) {
            Text(if (ui.liveViewOn) "Pause" else "Visée")
        }
    }
    Spacer(Modifier.size(4.dp))
}

/** Résumé d'exposition affiché en mode Simple : « A · f/4 · 1/125 · ISO 100 · ±0 ». */
fun exposureSummary(ui: CameraUi): String =
    listOfNotNull(Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, ui.shutterCode, Prop.EXPOSURE_INDEX, Prop.EXPOSURE_BIAS_COMPENSATION)
        .mapNotNull { code -> ui.properties[code]?.let { PropFormat.format(code, it.current) } }
        .joinToString(" · ")
