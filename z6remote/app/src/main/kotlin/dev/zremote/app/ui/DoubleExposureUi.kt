package dev.zremote.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.BlendMode
import dev.zremote.camera.DexpSuggestion

/**
 * Exposition multiple sur la visée : l'image montrée est déjà le mélange (calculé sur le téléphone à chaque image de
 * visée), le montage déjà fait ou la visée (« Échanger », bloc 6.5) se place au doigt (glisser, pincer, tourner), et un
 * bandeau règle la fusion de la vue à venir : Auto (conseil d'après le montage, avec sa raison), les cinq modes,
 * l'opacité ou le bord de la silhouette, l'inversion. Première vue à prendre : la visée seule, l'utilisateur déclenche.
 */
@Composable
internal fun BoxScope.DoubleExposureLayer(d: DexpUi, actions: CameraActions) {
    d.preview?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
    val move by rememberUpdatedState(actions::dexpMove)
    if (d.ready) Box(Modifier.fillMaxSize().testTag("dexp-gestures").pointerInput(Unit) {
        detectTransformGestures { _, pan, zoom, turn -> move(pan.x / size.width, pan.y / size.height, zoom, turn) }
    })
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp)) {
        Glass(Modifier.fillMaxWidth().testTag("dexp-controls"), shape = RoundedCornerShape(8.dp), veil = 0.55f) {
            if (d.waiting && !d.loading) Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.dexp_waiting, d.total), Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.bodySmall)
                Icon(ZIcons.Close, stringResource(R.string.dexp_cancel), Modifier.size(28.dp).clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = actions::cancelDoubleExposure).padding(4.dp), tint = Color.White)
            } else if (!d.ready) Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Amber)
                Text(stringResource(R.string.dexp_loading), Modifier.padding(start = 10.dp), color = Color.White, style = MaterialTheme.typography.bodySmall)
            } else DexpControls(d, actions)
        }
    }
}

@Composable
private fun DexpControls(d: DexpUi, actions: CameraActions) {
    val s = d.settings
    val auto = d.suggestion?.settings
    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            d.first?.let { Image(it, null, Modifier.size(34.dp, 24.dp).clip(RoundedCornerShape(3.dp)).border(1.dp, Amber, RoundedCornerShape(3.dp)), contentScale = ContentScale.Crop) }
            Text(stringResource(R.string.dexp_count, d.taken + 1, d.total), Modifier.padding(start = 8.dp), color = Amber, style = MaterialTheme.typography.labelMedium)
            val why = d.suggestion?.takeIf { s == auto }?.let { "✦ " + stringResource(reason(it.reason)) }
                ?: stringResource(if (d.moveNew) R.string.dexp_gesture_new else R.string.dexp_gesture)
            Text(why, Modifier.weight(1f).padding(horizontal = 8.dp), color = if (s == auto) Amber else Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val close = stringResource(R.string.dexp_cancel)
            Icon(ZIcons.Close, close, Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = actions::cancelDoubleExposure).padding(4.dp), tint = Color.White)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (auto != null) BlendChip(stringResource(R.string.blend_auto), s == auto) { actions.dexpSettings(auto) }
            BlendMode.entries.forEach { m ->
                BlendChip(stringResource(label(m)), s.mode == m && s != auto) {
                    actions.dexpSettings(if (m == BlendMode.SILHOUETTE) s.copy(mode = m, opacity = 1f, useMask = d.person) else s.copy(mode = m))
                }
            }
            BlendChip(stringResource(R.string.dexp_swap), d.moveNew) { actions.dexpSwap() }
            BlendChip(stringResource(R.string.dexp_reset), false) { actions.dexpReset() }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s.mode == BlendMode.SILHOUETTE) {
                // Personne détourée (bloc 6.2) : silhouette par détourage, ou par le seuil de luminosité
                if (d.person) BlendChip(stringResource(R.string.dexp_ai), s.useMask) { actions.dexpSettings(s.copy(useMask = !s.useMask)) }
                if (s.useMask && d.person) Box(Modifier.weight(1f)) else {
                    Text(stringResource(R.string.dexp_threshold), Modifier.padding(start = 6.dp), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                    ThinSlider(s.threshold.toFloat(), { actions.dexpSettings(s.copy(threshold = it.toInt())) }, Modifier.weight(1f).padding(horizontal = 8.dp).height(30.dp).testTag("dexp-threshold"),
                        valueRange = 10f..245f)
                }
                BlendChip(stringResource(R.string.dexp_invert), s.invert) { actions.dexpSettings(s.copy(invert = !s.invert)) }
            } else {
                Text(stringResource(R.string.dexp_opacity), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                ThinSlider(s.opacity, { actions.dexpSettings(s.copy(opacity = it)) }, Modifier.weight(1f).padding(horizontal = 8.dp).height(30.dp).testTag("dexp-opacity"),
                    valueRange = 0.1f..1f)
            }
        }
    }
}

@Composable
private fun BlendChip(text: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.clip(shape).background(if (on) Amber else Color.White.copy(alpha = 0.1f)).clickable(onClick = onClick)
        .semantics { role = Role.Button; selected = on; contentDescription = text }.padding(horizontal = 10.dp, vertical = 5.dp)) {
        Text(text, color = if (on) Color.Black else Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

private fun label(m: BlendMode) = when (m) {
    BlendMode.SCREEN -> R.string.blend_screen
    BlendMode.LIGHTEN -> R.string.blend_lighten
    BlendMode.AVERAGE -> R.string.blend_average
    BlendMode.MULTIPLY -> R.string.blend_multiply
    BlendMode.SILHOUETTE -> R.string.blend_silhouette
}

private fun reason(r: DexpSuggestion.Reason) = when (r) {
    DexpSuggestion.Reason.PERSON -> R.string.dexp_why_person
    DexpSuggestion.Reason.SILHOUETTE_ON_LIGHT -> R.string.dexp_why_sil_light
    DexpSuggestion.Reason.SILHOUETTE_ON_DARK -> R.string.dexp_why_sil_dark
    DexpSuggestion.Reason.DARK -> R.string.dexp_why_dark
    DexpSuggestion.Reason.BRIGHT -> R.string.dexp_why_bright
    DexpSuggestion.Reason.BALANCED -> R.string.dexp_why_balanced
}
