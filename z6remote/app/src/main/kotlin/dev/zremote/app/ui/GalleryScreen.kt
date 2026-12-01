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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import dev.zremote.app.R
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
                TextButton(onClick = actions::back) { Text(stringResource(R.string.gallery_back)) }
                Text(stringResource(R.string.gallery_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = actions::refresh) { Text(stringResource(R.string.refresh)) }
            }
            Column(Modifier.padding(horizontal = 12.dp)) {
                Text(stringResource(R.string.auto_transfer), style = MaterialTheme.typography.labelMedium)
                AutoTransferSelector(ui.autoTransfer, actions::setAutoTransfer)
            }
            if (ui.transfers.isNotEmpty()) TransferList(ui.transfers, actions::clearFinished)
            when {
                ui.error != null -> Text(stringResource(R.string.gallery_unavailable, ui.error), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                ui.handles == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                ui.handles.isEmpty() -> Text(stringResource(R.string.gallery_empty), Modifier.padding(16.dp))
                else -> LazyVerticalGrid(GridCells.Adaptive(108.dp), Modifier.fillMaxSize().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(pluralStringResource(R.plurals.gallery_count, ui.handles.size, ui.handles.size), Modifier.padding(4.dp), style = MaterialTheme.typography.labelMedium)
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
    val photoDescription = stringResource(R.string.photo_description, handle)
    val image by produceState<ImageBitmap?>(null, handle) { value = actions.thumbnail(handle) }
    val info by produceState<ObjectInfo?>(null, handle) { value = actions.info(handle) }
    Box(Modifier.aspectRatio(1.5f).background(Color(0xFF1C1F24)).clickable(onClick = onClick).semantics { contentDescription = photoDescription }) {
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
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val image by produceState<ImageBitmap?>(null, handle) { value = actions.thumbnail(handle) }
    val info by produceState<ObjectInfo?>(null, handle) { value = actions.info(handle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(info?.filename ?: "…") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                image?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio(1.5f), contentScale = ContentScale.Fit) }
                info?.let { i ->
                    Text("${i.imageWidth} × ${i.imageHeight} · ${sizeText(i.compressedSize)}", style = MaterialTheme.typography.bodySmall)
                    Text(formatDate(i.captureDate, locale), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { actions.download(handle); onDismiss() }) { Text(stringResource(R.string.download)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun TransferList(items: List<TransferItem>, onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val active = items.count { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING }
            Text(if (active > 0) stringResource(R.string.transfers_active, active) else stringResource(R.string.transfers), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = onClear) { Text(stringResource(R.string.clear_finished)) }
        }
        items.take(4).forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                Text(
                    when (t.state) {
                        TransferState.QUEUED -> stringResource(R.string.transfer_queued)
                        TransferState.RUNNING -> "${(t.fraction * 100).toInt()} %"
                        TransferState.DONE -> "✓ ${sizeText(t.size)}"
                        TransferState.FAILED -> stringResource(R.string.transfer_failed)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (t.state == TransferState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (t.state == TransferState.RUNNING) LinearProgressIndicator(progress = { t.fraction }, Modifier.fillMaxWidth())
        }
    }
}

/** Taille lisible dans la langue de l'interface (Mo/Ko/o ou MB/KB/B). */
@Composable
fun sizeText(bytes: Long): String = when {
    bytes >= 1 shl 20 -> stringResource(R.string.size_mb, String.format(Locale.ROOT, "%.1f", bytes / 1048576.0))
    bytes >= 1 shl 10 -> stringResource(R.string.size_kb, (bytes / 1024).toInt())
    else -> stringResource(R.string.size_b, bytes.toInt())
}

/** Date PTP « AAAAMMJJThhmmss » au format court de la langue (01/12/2026 10:15:30, 12/1/26 10:15:30 AM…). */
fun formatDate(ptp: String, locale: Locale): String {
    val d = runCatching { java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT).parse(ptp.take(15)) }.getOrNull() ?: return ptp
    return java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.MEDIUM, locale).format(d)
}
