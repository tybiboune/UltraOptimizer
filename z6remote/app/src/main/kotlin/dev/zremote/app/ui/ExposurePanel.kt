package dev.zremote.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.zremote.app.R
import dev.zremote.camera.PropFormat
import dev.zremote.camera.allowedValues
import dev.zremote.camera.stepped
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Prop

/** Mode Avancé : une puce par réglage, sélecteur de valeurs pour la puce active. */
@Composable
fun ExposurePanel(ui: CameraUi, actions: CameraActions) {
    val codes = listOfNotNull(
        Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, ui.shutterCode, Prop.EXPOSURE_INDEX,
        Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE,
    ).filter { it in ui.properties }
    var selected by rememberSaveable { mutableIntStateOf(Prop.F_NUMBER) }
    if (selected !in codes && codes.isNotEmpty()) selected = codes.first()

    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            codes.forEach { code ->
                val d = ui.properties.getValue(code)
                val active = code == selected
                Surface(
                    onClick = { selected = code },
                    shape = MaterialTheme.shapes.small,
                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)) else null,
                    modifier = Modifier.alpha(if (d.writable) 1f else 0.6f),
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(PropFormat.label(code), style = MaterialTheme.typography.labelSmall,
                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(PropFormat.compact(code, d.current), style = ReadoutStyle,
                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        ui.properties[selected]?.let { ValuePicker(it, ui.connected, actions) }
    }
}

@Composable
private fun ValuePicker(d: DevicePropDesc, connected: Boolean, actions: CameraActions) {
    val values = d.allowedValues()?.takeIf { it.size <= 400 }
    val editable = d.writable && connected
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(onClick = { actions.step(d.code, -1) }, enabled = editable && d.stepped(-1) != null,
            contentPadding = PaddingValues(0.dp)) { Text("−", style = MaterialTheme.typography.titleLarge) }
        if (values != null) {
            val state = rememberLazyListState()
            val index = values.indexOf(d.current)
            LaunchedEffect(d.code, index) { if (index >= 0) state.animateScrollToItem((index - 2).coerceAtLeast(0)) }
            LazyRow(Modifier.weight(1f).padding(horizontal = 6.dp), state = state, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(values) { i, v ->
                    val current = i == index
                    Surface(
                        onClick = { if (!current) actions.set(d.code, v) },
                        enabled = editable,
                        shape = MaterialTheme.shapes.small,
                        color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = if (current) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    ) { Text(PropFormat.compact(d.code, v), Modifier.padding(horizontal = 12.dp, vertical = 10.dp), style = MaterialTheme.typography.titleSmall) }
                }
            }
        } else {
            Text(PropFormat.format(d.code, d.current), Modifier.weight(1f), textAlign = TextAlign.Center)
        }
        FilledTonalButton(onClick = { actions.step(d.code, +1) }, enabled = editable && d.stepped(+1) != null,
            contentPadding = PaddingValues(0.dp)) { Text("+", style = MaterialTheme.typography.titleLarge) }
    }
    if (!d.writable) {
        Text(stringResource(R.string.set_on_camera), Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
