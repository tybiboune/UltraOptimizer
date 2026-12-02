package dev.zremote.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import dev.zremote.camera.PropFormat
import dev.zremote.ptp.Prop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.zremote.camera.Scenes

/** Mode Simple : lecture de l'exposition et scènes prêtes à l'emploi. */
@Composable
fun ScenePanel(ui: CameraUi, actions: CameraActions) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        ExposureReadout(ui, Modifier.padding(horizontal = 12.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Scenes.all.forEach { scene ->
                Surface(
                    onClick = { actions.applyScene(scene) }, enabled = ui.connected,
                    shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.width(132.dp),
                ) {
                    Column(Modifier.padding(12.dp).alpha(if (ui.connected) 1f else 0.5f)) {
                        Icon(ZIcons.scene(scene.id), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(scene.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                        Text(scene.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/**
 * Lecture de l'exposition, à la manière de l'écran de contrôle du boîtier : une colonne par réglage,
 * valeur en grand (chiffres à chasse fixe), nom du réglage dessous. Lue d'un bloc par les lecteurs d'écran.
 */
@Composable
fun ExposureReadout(ui: CameraUi, modifier: Modifier = Modifier) {
    val cells = listOfNotNull(Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, ui.shutterCode, Prop.EXPOSURE_INDEX, Prop.EXPOSURE_BIAS_COMPENSATION)
        .mapNotNull { code -> ui.properties[code]?.let { code to it } }
    if (cells.isEmpty()) return
    val summary = exposureSummary(ui)
    Surface(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = summary },
        color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.height(IntrinsicSize.Min).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            cells.forEachIndexed { i, (code, d) ->
                if (i > 0) VerticalDivider(Modifier.fillMaxHeight().padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.weight(1f).clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(PropFormat.compact(code, d.current), style = ReadoutStyle, maxLines = 1,
                        color = if (code == Prop.EXPOSURE_PROGRAM_MODE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    Text(PropFormat.label(code), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
