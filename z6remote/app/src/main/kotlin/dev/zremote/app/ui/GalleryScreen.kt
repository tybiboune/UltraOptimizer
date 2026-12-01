package dev.zremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.zremote.camera.TransferItem
import dev.zremote.camera.TransferState
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import java.util.Locale

/** Galerie des cartes du boîtier : vignettes chargées à la demande, transferts et leur progression. */
@Composable
fun GalleryScreen(ui: GalleryUi, actions: GalleryActions, snackbar: SnackbarHostState = remember { SnackbarHostState() }) {
    BackHandler(onBack = actions::back)
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = actions::back) { Text("‹ Visée") }
                Text("Galerie du boîtier", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = actions::refresh) { Text("Actualiser") }
            }
            Column(Modifier.padding(horizontal = 12.dp)) {
                Text("Transfert automatique", style = MaterialTheme.typography.labelMedium)
                AutoTransferSelector(ui.autoTransfer, actions::setAutoTransfer)
            }
            if (ui.transfers.isNotEmpty()) TransferList(ui.transfers, actions::clearFinished)
            when {
                ui.error != null -> Text("Galerie indisponible : ${ui.error}", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                ui.handles == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                ui.handles.isEmpty() -> Text("Aucune photo sur la carte", Modifier.padding(16.dp))
                else -> LazyVerticalGrid(GridCells.Adaptive(108.dp), Modifier.fillMaxSize().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("${ui.handles.size} fichier(s)", Modifier.padding(4.dp), style = MaterialTheme.typography.labelMedium)
                    }
                    items(ui.handles, key = { it }) { h -> Thumb(h, actions) { selected = h } }
                }
            }
        }
    }
    selected?.let { h -> DetailDialog(h, actions, onDismiss = { selected = null }) }
}

@Composable
private fun Thumb(handle: Int, actions: GalleryActions, onClick: () -> Unit) {
    val image by produceState<ImageBitmap?>(null, handle) { value = actions.thumbnail(handle) }
    val info by produceState<ObjectInfo?>(null, handle) { value = actions.info(handle) }
    Box(Modifier.aspectRatio(1.5f).background(Color(0xFF1C1F24)).clickable(onClick = onClick).semantics { contentDescription = "Photo $handle" }) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        info?.let { i ->
            val tag = i.filename.substringAfterLast('.', "").uppercase()
            Text(tag, Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 4.dp),
                color = if (i.format == ObjectFormat.JPEG) Color.White else Amber, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun DetailDialog(handle: Int, actions: GalleryActions, onDismiss: () -> Unit) {
    val image by produceState<ImageBitmap?>(null, handle) { value = actions.thumbnail(handle) }
    val info by produceState<ObjectInfo?>(null, handle) { value = actions.info(handle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(info?.filename ?: "…") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                image?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio(1.5f), contentScale = ContentScale.Fit) }
                info?.let { i ->
                    Text("${i.imageWidth} × ${i.imageHeight} · ${formatSize(i.compressedSize)}", style = MaterialTheme.typography.bodySmall)
                    Text(formatDate(i.captureDate), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { actions.download(handle); onDismiss() }) { Text("Télécharger") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

@Composable
private fun TransferList(items: List<TransferItem>, onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val active = items.count { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING }
            Text("Transferts${if (active > 0) " ($active en cours)" else ""}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = onClear) { Text("Effacer terminés") }
        }
        items.take(4).forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                Text(
                    when (t.state) {
                        TransferState.QUEUED -> "en attente"
                        TransferState.RUNNING -> "${(t.fraction * 100).toInt()} %"
                        TransferState.DONE -> "✓ ${formatSize(t.size)}"
                        TransferState.FAILED -> "échec"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (t.state == TransferState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (t.state == TransferState.RUNNING) LinearProgressIndicator(progress = { t.fraction }, Modifier.fillMaxWidth())
        }
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1 shl 20 -> String.format(Locale.ROOT, "%.1f Mo", bytes / 1048576.0)
    bytes >= 1 shl 10 -> String.format(Locale.ROOT, "%d Ko", bytes / 1024)
    else -> "$bytes o"
}

/** Date PTP « AAAAMMJJThhmmss » → « JJ/MM/AAAA hh:mm:ss ». */
fun formatDate(ptp: String): String =
    if (ptp.length >= 15 && ptp[8] == 'T') "${ptp.substring(6, 8)}/${ptp.substring(4, 6)}/${ptp.substring(0, 4)} ${ptp.substring(9, 11)}:${ptp.substring(11, 13)}:${ptp.substring(13, 15)}" else ptp
