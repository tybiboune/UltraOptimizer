package dev.zremote.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import dev.zremote.app.R
import dev.zremote.camera.PropFormat
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.SettingsJournal
import dev.zremote.ptp.DevicePropDesc

/**
 * Fin de série ou erreur (bloc 0.10) : la fenêtre reste affichée jusqu'à « Fermer » (vibration et son au même moment,
 * voir CameraSession). Résumé complet, réglages rétablis compris ; accès direct à la galerie.
 */
@Composable
fun SeriesEndDialog(seq: SequenceStatus.Finished, onGallery: () -> Unit, onClose: () -> Unit) {
    ZConfirm(seq.title, stringResource(R.string.close), onConfirm = onClose, onDismiss = onGallery, dismiss = stringResource(R.string.gallery),
        onOutside = {}) {
        Text(stringResource(if (seq.ok) R.string.series_end_ok else R.string.series_end_failed), style = MaterialTheme.typography.labelLarge,
            color = if (seq.ok) OkGreen else ErrorRed)
        Text(seq.summary, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.9f))
    }
}

/**
 * Réglages laissés modifiés par une série que l'appli n'a pas vue finir (bloc 0.7) : chaque réglage, sa valeur
 * actuelle et celle d'avant la série. « Rétablir » les remet ; « Garder ainsi » oublie le journal ; hors de la fenêtre :
 * question reposée à la prochaine connexion.
 */
@Composable
fun JournalDialog(entries: List<SettingsJournal.Entry>, props: Map<Int, DevicePropDesc>, onRestore: () -> Unit, onKeep: () -> Unit, onLater: () -> Unit) {
    ZConfirm(stringResource(R.string.series_left_title), stringResource(R.string.series_left_restore), onConfirm = onRestore, onDismiss = onKeep,
        dismiss = stringResource(R.string.series_left_keep), onOutside = onLater) {
        Text(stringResource(R.string.series_left_text), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.9f))
        entries.forEach { e ->
            val now = props[e.code]?.current?.let { PropFormat.format(e.code, it) } ?: "?"
            Text(stringResource(R.string.series_left_line, PropFormat.label(e.code), now, PropFormat.format(e.code, e.original)),
                style = MaterialTheme.typography.bodyMedium, color = Color.White)
        }
    }
}
