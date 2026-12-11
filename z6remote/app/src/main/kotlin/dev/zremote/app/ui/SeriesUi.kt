package dev.zremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
fun SeriesEndDialog(seq: SequenceStatus.Finished, onGallery: () -> Unit, onClose: () -> Unit, onVideo: (() -> Unit)? = null,
                    onRetake: (() -> Unit)? = null) {
    ZConfirm(seq.title, stringResource(R.string.close), onConfirm = onClose, onDismiss = onGallery, dismiss = stringResource(R.string.gallery),
        onOutside = {}) {
        Text(stringResource(if (seq.ok) R.string.series_end_ok else R.string.series_end_failed), style = MaterialTheme.typography.labelLarge,
            color = if (seq.ok) OkGreen else ErrorRed)
        Text(seq.summary, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.9f))
        // Timelapse (bloc 2.10) : aperçu vidéo calculé en fond sur le téléphone
        onVideo?.let { ZButton(stringResource(R.string.tl_video_make), it, androidx.compose.ui.Modifier.fillMaxWidth(), primary = true) }
        // Exposition multiple (bloc 6.7) : refaire la dernière vue sans perdre les autres
        onRetake?.let { ZButton(stringResource(R.string.dexp_retake), it, androidx.compose.ui.Modifier.fillMaxWidth(), primary = true) }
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

/**
 * Contrôle avant départ (bloc 0.1) : une ligne par point (vert bon, orange corrigé par l'appli, rouge à faire sur le
 * boîtier), les réglages changés le temps de la série, puis Retour · Lancer (grisé tant qu'une ligne est rouge).
 */
@Composable
fun PreflightSheet(pf: dev.zremote.camera.Preflight, onLaunch: () -> Unit, onBack: () -> Unit, onOverride: (String) -> Unit, onFix: (String) -> Unit = {}) =
    androidx.compose.ui.window.Dialog(onDismissRequest = onBack) {
        androidx.compose.foundation.layout.Column(
            androidx.compose.ui.Modifier.fillMaxWidth().clip(ZShape).background(Color(0xFF141414))
                .border(1.dp, Color.White.copy(alpha = 0.1f), ZShape).padding(16.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.pf_title), style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text(pf.title + (pf.plan.shots?.let { " · " + stringResource(R.string.pf_shots, it) } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
            pf.checks.forEach { c ->
                val dot = when (c.level) { dev.zremote.camera.CheckLevel.OK -> OkGreen; dev.zremote.camera.CheckLevel.ADJUSTED -> Amber; dev.zremote.camera.CheckLevel.BLOCKING -> ErrorRed }
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(top = 5.dp).size(9.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dot))
                    androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                        Text(c.title, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        if (c.detail.isNotEmpty()) Text(c.detail, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f))
                        c.fix?.let { f -> ZButton(f, { onFix(c.key) }, primary = true) }
                        c.override?.let { o -> ZButton(o, { onOverride(c.key) }, quiet = true) }
                    }
                }
            }
            if (pf.adjusted.isNotEmpty()) Text(stringResource(R.string.pf_adjusted, pf.adjusted.joinToString(" · ")),
                style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
            ZButtons {
                ZButton(stringResource(R.string.pf_back), onBack, androidx.compose.ui.Modifier.weight(1f))
                ZButton(stringResource(R.string.pf_launch), onLaunch, androidx.compose.ui.Modifier.weight(1f), enabled = !pf.blocked, primary = true)
            }
        }
    }

/**
 * Visée coupée pendant un timelapse (bloc 2.7, 2.9) : la dernière vue (sinon un fond noir) avec son heure, et
 * « Rallumer la visée » le temps de cadrer ; la visée se recoupe d'elle-même au départ de la série suivante.
 */
@Composable
fun SleepingView(ui: CameraUi, actions: CameraActions) {
    if (!ui.viewAsleep) return
    // Pas de fond : les commandes (pastille, déclencheur) restent visibles et utilisables autour
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
            (ui.stackPreview ?: ui.lastShot)?.let { androidx.compose.foundation.Image(it, null, androidx.compose.ui.Modifier.fillMaxWidth(0.7f).clip(ZShape), alpha = 0.8f) }
            val time = ui.lastCaptureMs?.let { java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it)) }
            Text(time?.let { stringResource(R.string.view_last_shot, it) } ?: stringResource(R.string.view_asleep),
                style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
            ZButton(stringResource(R.string.view_wake), { actions.wakeView(true) })
        }
    }
}

/** Décompte du retardateur en miroir (bloc 1.1) : en grand au centre, la visée reste visible derrière. */
@Composable
fun TimerCountdown(ui: CameraUi) {
    val left = ui.timerLeft ?: return
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
        Text("$left", color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.displayLarge.copy(fontSize = 160.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
    }
}

/**
 * Voile noir des outils qui lisent la visée (bloc 0.8 : déclencheur auto, double exposition) : l'écran reste allumé
 * (visée lue en continu), puis devient noir après 30 s pour la batterie ; un toucher le rallume pour 30 s. Pas de voile
 * pendant le pinceau lumineux : l'écran du téléphone peut servir de pinceau.
 */
@Composable
fun SeriesVeil(ui: CameraUi) {
    val seq = ui.sequence as? SequenceStatus.Running
    val autoTitle = stringResource(R.string.seq_auto)
    val dexpTitle = stringResource(R.string.dexp_title)
    val readsView = seq != null && ui.lightPaint == null && (seq.title == autoTitle || seq.title == dexpTitle)
    // Essai du déclencheur auto : l'écran reste allumé, on regarde les détections
    if (!readsView || ui.auto?.test == true) return
    var dark by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var wake by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(wake) { dark = false; kotlinx.coroutines.delay(30_000); dark = true }
    if (dark) androidx.compose.foundation.layout.Box(
        androidx.compose.ui.Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(Unit) { detectTapGestures { wake++ } }.padding(bottom = 48.dp),
        contentAlignment = androidx.compose.ui.Alignment.BottomCenter,
    ) {
        Text(stringResource(R.string.veil_hint), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.3f))
    }
}
