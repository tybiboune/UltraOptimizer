package dev.zremote.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import dev.zremote.app.CameraSession
import dev.zremote.app.R

/**
 * Appairage Wi-Fi d'un Z récent, une seule fois par profil réseau : le boîtier et l'appli affichent le même code ;
 * l'utilisateur confirme ici, puis valide sur le boîtier (l'appli détecte la validation ; « C'est fait » en secours).
 */
@Composable
fun PairingDialog(p: CameraSession.PairingPrompt, onCancel: () -> Unit) {
    val confirmed by p.confirmed.collectAsState()
    val code = @Composable {
        Text(p.code.toList().joinToString(" "), Modifier.fillMaxWidth().semantics { contentDescription = p.code },
            textAlign = TextAlign.Center, color = Amber, fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
    if (!confirmed) {
        ZConfirm(stringResource(R.string.pair_title), stringResource(R.string.pair_match), { p.reply(true) }, { p.reply(false) },
            stringResource(R.string.pair_cancel), icon = ZIcons.Wifi) {
            Text(stringResource(R.string.pair_compare), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.9f))
            code()
            ZNote(stringResource(R.string.pair_note))
        }
    } else {
        ZConfirm(stringResource(R.string.pair_title), stringResource(R.string.pair_done), { p.done.complete(Unit) }, onCancel,
            stringResource(R.string.pair_cancel), icon = ZIcons.Wifi) {
            code()
            Text(stringResource(R.string.pair_on_camera), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.9f))
        }
    }
}
