package dev.zremote.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.zremote.camera.Scenes

/** Mode Simple : scènes prêtes à l'emploi et résumé de l'exposition. */
@Composable
fun ScenePanel(ui: CameraUi, actions: CameraActions) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(exposureSummary(ui), Modifier.fillMaxWidth().padding(horizontal = 12.dp), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium)
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Scenes.all.forEach { scene ->
                ElevatedCard(onClick = { actions.applyScene(scene) }, enabled = ui.connected, modifier = Modifier.width(124.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text(scene.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(scene.hint, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
