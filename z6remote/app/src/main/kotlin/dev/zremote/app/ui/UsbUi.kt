package dev.zremote.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.zremote.app.R

/**
 * Boîtier branché sur le port USB : proposition de tout piloter par le câble.
 * Le Wi-Fi reste possible ; l'accès USB est demandé au système à l'acceptation si besoin.
 */
@Composable
fun UsbOfferDialog(name: String, onAccept: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(ZIcons.Usb, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(R.string.usb_offer_title)) },
        text = {
            Column {
                Text(stringResource(R.string.usb_offer_text, name), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.usb_offer_note), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = onAccept) { Text(stringResource(R.string.usb_offer_accept)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.usb_offer_later)) } },
    )
}
