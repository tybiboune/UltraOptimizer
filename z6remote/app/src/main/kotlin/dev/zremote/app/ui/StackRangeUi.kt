package dev.zremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.zremote.app.R

/** Déplacements proposés pour aller de A à B (pas moteur ; négatif : vers le proche). */
private val RANGE_MOVES = listOf(-100, -10, 10, 100)

/**
 * Plage d'empilement par points A et B (bloc 9.1), sur la visée : d'abord toucher le point le plus proche (mise au
 * point du boîtier) et poser A ; puis avancer la mise au point par les boutons (pas comptés ; loupe et peaking de la
 * visée pour juger) jusqu'au plus loin, et poser B, qui lance la série.
 */
@Composable
internal fun BoxScope.StackRangeLayer(r: StackRangeUi, actions: CameraActions) {
    BackHandler { actions.closeStackRange() }
    Glass(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp).testTag("stack-range"), shape = RoundedCornerShape(8.dp), veil = 0.6f) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(if (r.atB) R.string.stack_range_b else R.string.stack_range_a), color = Color.White,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("stack-range-hint"))
            if (r.atB) {
                val near = stringResource(R.string.toward_near); val far = stringResource(R.string.toward_infinity)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RANGE_MOVES.forEach { s ->
                        val label = if (s < 0) "− ${-s}" else "+ $s"
                        val desc = "${if (s < 0) near else far} ${kotlin.math.abs(s)}"
                        ZButton(label, { actions.stackRangeMove(s) }, Modifier.weight(1f).semantics { contentDescription = desc })
                    }
                }
                Text(pluralStringResource(R.plurals.stack_range_steps, kotlin.math.abs(r.steps), kotlin.math.abs(r.steps)) +
                    (if (r.limit) " · " + stringResource(R.string.stack_range_limit) else ""),
                    Modifier.testTag("stack-range-steps"), color = if (r.limit) Amber else Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ZButton(stringResource(R.string.cancel_action), { actions.closeStackRange() }, Modifier.weight(1f), quiet = true)
                if (r.atB) ZButton(stringResource(R.string.stack_range_go), { actions.stackRangeGo() }, Modifier.weight(1.4f).testTag("stack-range-go"),
                    enabled = r.steps != 0, primary = true)
                else ZButton(stringResource(R.string.stack_range_set_a), { actions.stackRangeA() }, Modifier.weight(1.4f).testTag("stack-range-a"), primary = true)
            }
        }
    }
}
