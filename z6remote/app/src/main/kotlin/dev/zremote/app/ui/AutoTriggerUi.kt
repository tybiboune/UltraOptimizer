package dev.zremote.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.TriggerZone
import kotlin.math.roundToInt

/**
 * Déclencheur automatique sur la visée (bloc 7) : zone de détection dessinée au doigt (mouvement, éclair ; double appui :
 * cadre entier), jauge du niveau mesuré avec sa ligne de seuil déplaçable (mouvement, éclair, son), et en essai, chaque
 * détection montrée par un flash à l'écran et un bip, avec « Lancer » pour surveiller pour de vrai.
 */
@Composable
internal fun BoxScope.AutoTriggerLayer(a: AutoUi, actions: CameraActions) {
    val latest by rememberUpdatedState(actions)
    // Zone : celle du déclencheur, ou celle qui se dessine sous le doigt
    var drawing by remember { mutableStateOf<TriggerZone?>(null) }
    if (a.kind.zoned) {
        val shown = drawing ?: a.zone
        Canvas(Modifier.fillMaxSize().testTag("auto-zone")
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { latest.autoZone(TriggerZone.FULL) })
            }
            .pointerInput(Unit) {
                var from = Offset.Zero
                detectDragGestures(
                    onDragStart = { o -> from = Offset(o.x / size.width, o.y / size.height); drawing = TriggerZone(from.x, from.y, from.x, from.y) },
                    onDragEnd = { drawing?.let { latest.autoZone(it) }; drawing = null },
                    onDragCancel = { drawing = null },
                ) { ch, _ ->
                    ch.consume()
                    val p = ch.position
                    drawing = TriggerZone(from.x, from.y, (p.x / size.width).coerceIn(0f, 1f), (p.y / size.height).coerceIn(0f, 1f))
                }
            }) {
            if (!shown.full || drawing != null) {
                val z = shown.normalized()
                val l = z.left * size.width; val t = z.top * size.height; val r = z.right * size.width; val b = z.bottom * size.height
                // Hors zone : voilé
                val veil = Color.Black.copy(alpha = 0.35f)
                drawRect(veil, Offset.Zero, Size(size.width, t))
                drawRect(veil, Offset(0f, b), Size(size.width, size.height - b))
                drawRect(veil, Offset(0f, t), Size(l, b - t))
                drawRect(veil, Offset(r, t), Size(size.width - r, b - t))
                drawRect(Amber, Offset(l, t), Size(r - l, b - t),
                    style = Stroke(2.dp.toPx(), pathEffect = if (drawing != null) PathEffect.dashPathEffect(floatArrayOf(12f, 8f)) else null))
            }
        }
    }
    // Essai : flash à l'écran et bip à chaque détection
    val flash = remember { Animatable(0f) }
    val tone = remember { runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 80) }.getOrNull() }
    DisposableEffect(tone) { onDispose { tone?.release() } }
    LaunchedEffect(a.hits) {
        if (a.hits > 0) {
            runCatching { tone?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 150) }
            flash.snapTo(0.7f)
            flash.animateTo(0f, tween(450))
        }
    }
    if (flash.value > 0f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = flash.value)))

    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (a.test) Glass(Modifier.fillMaxWidth().testTag("auto-test"), shape = RoundedCornerShape(8.dp), veil = 0.55f) {
            Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.auto_test_banner), Modifier.weight(1f), color = Amber, style = MaterialTheme.typography.labelMedium)
                ZButton(stringResource(R.string.auto_go_live), { latest.autoGoLive() }, Modifier.padding(4.dp).testTag("auto-go-live"))
            }
        }
        if (a.kind.gauge) Glass(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), veil = 0.55f) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.auto_threshold), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                    AutoGauge(a.level, a.threshold, { latest.autoThreshold(it) }, Modifier.weight(1f).padding(start = 10.dp).height(30.dp))
                }
                if (a.kind.zoned) Text(stringResource(R.string.auto_zone_hint), color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Jauge : niveau mesuré (ambre quand il atteint le seuil) et ligne de seuil déplaçable au doigt. */
@Composable
private fun AutoGauge(level: Int, threshold: Int, onThreshold: (Int) -> Unit, modifier: Modifier = Modifier) {
    val set by rememberUpdatedState(onThreshold)
    val desc = stringResource(R.string.auto_gauge_desc, level, threshold)
    var dragged by remember { mutableStateOf<Float?>(null) }
    val shownThreshold = dragged ?: (threshold / 100f)
    Canvas(modifier.testTag("auto-gauge")
        .semantics {
            contentDescription = desc
            progressBarRangeInfo = ProgressBarRangeInfo(threshold.toFloat(), 1f..100f, 99)
            setProgress { v -> set(v.roundToInt().coerceIn(1, 100)); true }
        }
        .pointerInput(Unit) {
            detectTapGestures { o -> set((o.x / size.width * 100).roundToInt().coerceIn(1, 100)) }
        }
        .pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { o -> dragged = (o.x / size.width).coerceIn(0.01f, 1f) },
                onDragEnd = { dragged?.let { set((it * 100).roundToInt().coerceIn(1, 100)) }; dragged = null },
                onDragCancel = { dragged = null },
            ) { ch, _ ->
                ch.consume()
                dragged = (ch.position.x / size.width).coerceIn(0.01f, 1f)
                dragged?.let { set((it * 100).roundToInt().coerceIn(1, 100)) }
            }
        }) {
        val h = size.height; val barH = h * 0.4f; val top = (h - barH) / 2
        val radius = CornerRadius(barH / 2)
        drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(0f, top), Size(size.width, barH), radius)
        val hit = level >= threshold
        val w = size.width * level.coerceIn(0, 100) / 100f
        if (w > 0f) drawRoundRect(if (hit) Amber else Color.White.copy(alpha = 0.7f), Offset(0f, top), Size(w, barH), radius)
        val x = size.width * shownThreshold
        drawLine(Color.White, Offset(x, 0f), Offset(x, h), 3.dp.toPx())
        drawCircle(Color.White, 5.dp.toPx(), Offset(x, h / 2))
    }
}
