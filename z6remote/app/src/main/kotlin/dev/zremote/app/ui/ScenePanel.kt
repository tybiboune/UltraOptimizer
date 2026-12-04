package dev.zremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.zremote.camera.Scenes

/** Scènes prêtes à l'emploi : panneau principal en Simple, outils en Avancé et Pro. */
@Composable
fun ScenePanel(ui: CameraUi, actions: CameraActions, inset: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = if (inset) 16.dp else 0.dp, vertical = if (inset) 12.dp else 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Scenes.all.forEach { scene ->
            Surface(
                onClick = { actions.applyScene(scene) }, enabled = ui.connected,
                shape = MaterialTheme.shapes.large, color = Graphite.mid,
                modifier = Modifier.width(136.dp),
            ) {
                Column(Modifier.padding(14.dp).alpha(if (ui.connected) 1f else 0.5f)) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Graphite.highest), contentAlignment = Alignment.Center) {
                        Icon(ZIcons.scene(scene.id), null, Modifier.size(22.dp), tint = Amber)
                    }
                    Text(scene.name, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall)
                    Text(scene.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
