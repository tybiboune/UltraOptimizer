package dev.zremote.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.zremote.app.R

/**
 * Calcul en cours : un arc ambré qui tourne, et deux points de lumière qui se rejoignent au centre (deux images qui se
 * fondent). Discret : peint par-dessus une vignette ou à côté d'un titre.
 */
@Composable
internal fun ProcessingRing(size: Dp, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "processing")
    val turn by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1_100, easing = LinearEasing)), label = "turn")
    val merge by t.animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "merge")
    Canvas(modifier.size(size)) {
        val w = this.size.minDimension
        val stroke = (w * 0.09f).coerceAtLeast(2f)
        val inset = stroke / 2
        drawArc(Amber.copy(alpha = 0.22f), 0f, 360f, false, Offset(inset, inset), Size(w - stroke, w - stroke), style = Stroke(stroke))
        drawArc(Amber, turn, 110f, false, Offset(inset, inset), Size(w - stroke, w - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
        val c = center; val d = w * 0.16f * (1 - merge)
        drawCircle(Color.White.copy(alpha = 0.85f), w * 0.07f, Offset(c.x - d, c.y))
        drawCircle(Amber.copy(alpha = 0.95f), w * 0.07f, Offset(c.x + d, c.y))
    }
}

/** Libellé d'un calcul en cours : « Fusion en cours », avec l'avancement s'il est connu. */
@Composable
internal fun processingLabel(p: ProcessingUi): String =
    if (p.total != null && p.total > 0) stringResource(R.string.processing_step, p.name, (p.done + 1).coerceAtMost(p.total), p.total)
    else stringResource(R.string.processing_running, p.name)

/** Pastille « calcul en cours » : l'anneau animé et son libellé. */
@Composable
internal fun ProcessingChip(p: ProcessingUi, modifier: Modifier = Modifier) {
    val label = processingLabel(p)
    Row(modifier.clip(RoundedCornerShape(50)).background(Amber.copy(alpha = 0.12f)).padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
        .semantics { contentDescription = label }.testTag("processing"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ProcessingRing(16.dp)
        Text(label, style = MaterialTheme.typography.labelMedium, color = Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Fin d'un calcul : l'image obtenue et où elle est, « Voir » (la galerie, l'image ouverte) ou « OK » ; en cas d'échec,
 * la raison.
 */
@Composable
internal fun ProcessDoneDialog(d: ProcessDoneUi, image: suspend (LookVersion) -> ImageBitmap?, onView: () -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(if (d.ok) R.string.process_done_title else R.string.process_failed_title, d.name)
    val img by produceState<ImageBitmap?>(null, d.creation?.version?.id) { value = d.creation?.version?.let { image(it) } }
    if (d.ok && d.creation != null) ZConfirm(title, stringResource(R.string.process_view), onView, onDismiss, stringResource(R.string.ok)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF222222)).testTag("process-done")) {
            img?.let { Image(it, d.name, Modifier.fillMaxWidth(), contentScale = ContentScale.Crop) }
        }
        Text(d.detail, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
        ZNote(stringResource(R.string.process_done_where))
    } else androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF141414)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (d.ok) Color.White else ErrorRed)
            Text(d.detail, Modifier.testTag("process-done"), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
            ZButton(stringResource(R.string.ok), onDismiss, Modifier.fillMaxWidth(), primary = true)
        }
    }
}
