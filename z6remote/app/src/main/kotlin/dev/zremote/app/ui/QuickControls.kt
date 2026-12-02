package dev.zremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zremote.app.R
import dev.zremote.camera.PropFormat
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.allowedValues
import dev.zremote.ptp.Prop
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Molette fantôme : modificateur à poser sur l'image, et lecture à afficher pendant le geste. */
internal class GhostDial(val modifier: Modifier, val label: String, val value: String?)

/**
 * Glisser l'image latéralement règle le paramètre [code], cran par cran (vibration à chaque cran), sans ouvrir
 * de panneau ; la valeur est envoyée au lâcher. Vers la gauche avance, comme la molette du panneau.
 * Lecteurs d'écran : actions « cran suivant » et « cran précédent ».
 */
@Composable
internal fun rememberGhostDial(ui: CameraUi, code: Int?, actions: CameraActions): GhostDial {
    val d = code?.let { ui.properties[it] }
    val values = d?.allowedValues()?.takeIf { it.size <= 400 }
    val editable = d != null && d.writable && ui.connected && !values.isNullOrEmpty()
    val index = values?.indexOf(d.current) ?: -1
    val haptic = LocalHapticFeedback.current
    var preview by remember(code, index) { mutableIntStateOf(-1) }
    var dragging by remember { mutableStateOf(false) }
    var lingering by remember { mutableIntStateOf(0) }
    LaunchedEffect(lingering) { if (lingering > 0) { delay(900); lingering = 0 } }
    val latestValues by rememberUpdatedState(values)
    val latestIndex by rememberUpdatedState(index)
    val latestActions by rememberUpdatedState(actions)
    val label = code?.let { PropFormat.label(it) }.orEmpty()
    val shown = if (preview >= 0) preview else index
    val text = d?.let { PropFormat.format(it.code, values?.getOrNull(shown) ?: it.current) }
    val next = stringResource(R.string.ghost_next, label)
    val prev = stringResource(R.string.ghost_prev, label)
    if (code == null || d == null || !editable) return GhostDial(Modifier, label, null)
    val modifier = Modifier
        .semantics {
            customActions = listOf(
                CustomAccessibilityAction(next) { latestActions.step(code, +1); true },
                CustomAccessibilityAction(prev) { latestActions.step(code, -1); true },
            )
        }
        .pointerInput(code) {
            val stepPx = 28.dp.toPx()
            var acc = 0f
            fun move(delta: Int) {
                val vs = latestValues ?: return
                val from = if (preview >= 0) preview else latestIndex
                if (from < 0) return
                val to = (from + delta).coerceIn(0, vs.lastIndex)
                if (to != from) { preview = to; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            }
            detectHorizontalDragGestures(
                onDragStart = { acc = 0f; dragging = true },
                onDragEnd = {
                    dragging = false
                    lingering++
                    val vs = latestValues
                    if (vs != null && preview in vs.indices && preview != latestIndex) latestActions.set(code, vs[preview])
                },
                onDragCancel = { dragging = false; preview = -1 },
            ) { change, dx ->
                change.consume()
                acc += dx
                while (acc <= -stepPx) { acc += stepPx; move(+1) }
                while (acc >= stepPx) { acc -= stepPx; move(-1) }
            }
        }
    return GhostDial(modifier, label, text.takeIf { dragging || lingering > 0 })
}

/** Lecture centrale de la molette fantôme : nom du réglage et valeur en grand. */
@Composable
internal fun GhostReadout(dial: GhostDial, modifier: Modifier = Modifier) {
    AnimatedVisibility(dial.value != null, modifier, enter = fadeIn(tween(90)), exit = fadeOut(tween(220))) {
        Glass(shape = RoundedCornerShape(28.dp)) {
            Column(Modifier.padding(horizontal = 26.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(dial.label.uppercase(), style = CapsLabel, color = Amber, maxLines = 1)
                Text(dial.value.orEmpty(), style = ReadoutStyle.copy(fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.ExtraBold), maxLines = 1)
            }
        }
    }
}

/**
 * Pastille d'exposition du plein écran, une case par réglage (mode, ouverture, vitesse, ISO, correction).
 * Toucher une case la confie à la molette fantôme et ouvre la réglette juste au-dessus ; la poignée (chevron)
 * ou un glissement vers le haut ouvre le panneau. En Simple : lecture seule, un appui ouvre le panneau.
 */
@Composable
internal fun ExposureBar(ui: CameraUi, selected: Int?, stripOpen: Boolean, drag: Modifier, onSegment: (Int) -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val handle = stringResource(R.string.sheet_handle)
    val summary = exposureSummary(ui)
    val codes = barCodes(ui)
    Glass(modifier.then(drag), shape = RoundedCornerShape(26.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.fillMaxWidth().height(22.dp).clickable(onClick = onOpen)
                    .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "$handle · $summary" },
                contentAlignment = Alignment.BottomCenter,
            ) { Icon(ZIcons.ChevronUp, null, Modifier.size(18.dp), tint = Amber) }
            Row(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                if (codes.isEmpty() || !ui.level.advanced) {
                    Text(summary.ifEmpty { handle }, Modifier.clickable(onClick = onOpen).padding(horizontal = 12.dp, vertical = 6.dp),
                        style = ReadoutStyle.copy(fontSize = 18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    return@Row
                }
                codes.forEach { code ->
                    val d = ui.properties.getValue(code)
                    val active = code == selected
                    val open = active && stripOpen
                    val value = PropFormat.compact(code, d.current).let { if (code == Prop.EXPOSURE_INDEX) "ISO $it" else it }
                    val description = "${PropFormat.label(code)} : ${PropFormat.format(code, d.current)}"
                    Box(
                        Modifier.weight(if (code == Prop.EXPOSURE_PROGRAM_MODE) 0.6f else 1f).heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp))
                            .background(if (open) Amber else Color.Transparent)
                            .clickable(enabled = ui.connected) { onSegment(code) }
                            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = description; this.selected = active },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(value, Modifier.padding(horizontal = 4.dp), maxLines = 1, softWrap = false,
                                style = ReadoutStyle.copy(fontSize = 17.sp, lineHeight = 20.sp, fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold),
                                color = when { open -> MaterialTheme.colorScheme.onPrimary; active || code == Prop.EXPOSURE_PROGRAM_MODE -> Amber; else -> MaterialTheme.colorScheme.onSurface })
                            // Repère du réglage confié à la molette fantôme
                            Box(Modifier.padding(top = 2.dp).width(14.dp).height(3.dp).clip(CircleShape)
                                .background(if (active && !open) Amber else Color.Transparent))
                        }
                    }
                }
            }
        }
    }
}

/** Réglette compacte (72 dp) du réglage choisi dans la pastille ; se referme seule après 3 s sans geste. */
@Composable
internal fun QuickStrip(ui: CameraUi, code: Int, actions: CameraActions, onIdle: () -> Unit, modifier: Modifier = Modifier) {
    val d = ui.properties[code] ?: return
    var touches by remember { mutableIntStateOf(0) }
    LaunchedEffect(code, touches, d.current) { delay(3_000); onIdle() }
    Box(modifier.pointerInput(Unit) {
        awaitPointerEventScope { while (true) { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); touches++ } }
    }) {
        ValueDial(d, ui.connected, actions, compact = true)
    }
}

private enum class ShutterGesture { TAP, RELEASE_AF, BURST, TIMER }

/**
 * Déclencheur expert du plein écran :
 *  - appui bref : mise au point et déclenchement ;
 *  - appui maintenu : mi-course (mise au point), déclenchement au relâcher ;
 *  - glisser vers le haut : rafale (jusqu'à l'arrêt) ; vers la gauche : retardateur 10 s ;
 *  - pendant une séquence : arrêt ; en vidéo : marche/arrêt de l'enregistrement.
 * Les gestes s'affichent autour du bouton pendant l'appui ; lecteurs d'écran : actions dédiées.
 */
@Composable
internal fun ProShutter(ui: CameraUi, actions: CameraActions, video: Boolean, size: Dp = 80.dp, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    val running = ui.sequence is SequenceStatus.Running
    val recording = ui.recordingSince != null
    val enabled = ui.connected && !ui.capturing
    val gestures = enabled && !running && !video
    var held by remember { mutableStateOf(false) }
    var focusing by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(actions)
    val depth by animateFloatAsState(if (held || ui.capturing) 0f else 0.075f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium), label = "shutterShape")
    val scale by animateFloatAsState(if (held) 0.92f else 1f, tween(120), label = "shutterScale")
    val color by animateColorAsState(
        when {
            ui.capturing -> Color.White
            running || recording || video -> ErrorRed
            focusing -> OkGreen
            enabled -> Amber
            else -> Graphite.highest
        }, tween(160), label = "shutterColor",
    )
    val tap: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        when { running -> latest.cancelSequence(); video -> latest.toggleRecording(); else -> latest.capture() }
    }
    val shutterLabel = stringResource(if (running) R.string.shutter_stop else R.string.shutter)
    val afLabel = stringResource(R.string.shutter_af)
    val burstLabel = stringResource(R.string.seq_burst)
    val timerLabel = stringResource(R.string.shutter_hint_timer)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        // Gestes disponibles, révélés pendant l'appui
        AnimatedVisibility(held && gestures && !focusing, Modifier.align(Alignment.TopCenter).offset(y = -(size * 0.62f)).wrapContentSize(unbounded = true),
            enter = fadeIn(), exit = fadeOut()) { GestureHint("↑ $burstLabel") }
        AnimatedVisibility(held && gestures && !focusing, Modifier.align(Alignment.CenterStart).offset(x = -(size * 1.55f)).wrapContentSize(unbounded = true),
            enter = fadeIn(), exit = fadeOut()) { GestureHint("← $timerLabel") }
        AnimatedVisibility(focusing, Modifier.align(Alignment.TopCenter).offset(y = -(size * 0.62f)).wrapContentSize(unbounded = true),
            enter = fadeIn(), exit = fadeOut()) { GestureHint(stringResource(R.string.shutter_hint_release)) }
        Surface(
            Modifier.size(size).scale(scale)
                .semantics {
                    role = Role.Button
                    contentDescription = shutterLabel
                    onClick { if (enabled) tap(); enabled }
                    if (gestures) customActions = listOf(
                        CustomAccessibilityAction(afLabel) { latest.autofocusNow(); true },
                        CustomAccessibilityAction(burstLabel) { latest.startBurst(); true },
                        CustomAccessibilityAction(timerLabel) { latest.startSelfTimer(10); true },
                    )
                }
                .pointerInput(enabled, gestures) {
                    if (!enabled) return@pointerInput
                    val threshold = 44.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        held = true
                        var result: ShutterGesture? = null
                        try {
                            while (true) {
                                val elapsed = currentEvent.changes.firstOrNull()?.uptimeMillis?.minus(down.uptimeMillis) ?: 0L
                                val event = if (gestures && !focusing) withTimeoutOrNull((HOLD_MS - elapsed).coerceAtLeast(1L)) { awaitPointerEvent() }
                                    else awaitPointerEvent()
                                if (event == null) {
                                    // Mi-course : mise au point, déclenchement au relâcher
                                    focusing = true
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    latest.autofocusNow()
                                    continue
                                }
                                val c = event.changes.firstOrNull { it.id == down.id } ?: break
                                val dlt = c.position - down.position
                                if (gestures && -dlt.y > threshold && -dlt.y > abs(dlt.x)) { result = ShutterGesture.BURST; break }
                                if (gestures && -dlt.x > threshold && -dlt.x > abs(dlt.y)) { result = ShutterGesture.TIMER; break }
                                if (!c.pressed) { result = if (focusing) ShutterGesture.RELEASE_AF else ShutterGesture.TAP; c.consume(); break }
                                c.consume()
                            }
                        } finally {
                            held = false
                            focusing = false
                        }
                        when (result) {
                            ShutterGesture.TAP -> tap()
                            ShutterGesture.RELEASE_AF -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); latest.capture(autofocus = false) }
                            ShutterGesture.BURST -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); latest.startBurst() }
                            ShutterGesture.TIMER -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); latest.startSelfTimer(10) }
                            null -> Unit
                        }
                    }
                },
            shape = ScallopShape(depth = depth),
            color = color,
        ) {
            Box(contentAlignment = Alignment.Center) {
                val ink = if (enabled || ui.capturing) Color(0xFF1A1406) else Graphite.line
                when {
                    running || recording -> Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(ink))
                    video -> Box(Modifier.size(26.dp).clip(CircleShape).background(ink))
                    else -> Box(Modifier.size(32.dp).border(2.5.dp, ink, CircleShape))
                }
            }
        }
    }
}

/** Délai d'appui avant la mi-course (mise au point). */
private const val HOLD_MS = 350L

@Composable
private fun GestureHint(text: String) {
    Glass(shape = CircleShape) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge, color = Amber, maxLines = 1, softWrap = false)
    }
}

/** Bascule Photo · Vidéo (Pro) : en vidéo, le déclencheur lance et arrête l'enregistrement. */
@Composable
internal fun CaptureModeSwitch(video: Boolean, vertical: Boolean = false, onChange: (Boolean) -> Unit) {
    val items: @Composable () -> Unit = {
            listOf(false to R.string.mode_photo, true to R.string.mode_video).forEach { (v, res) ->
                val on = v == video
                Surface(onClick = { onChange(v) }, shape = CircleShape, color = if (on) Color.White.copy(alpha = 0.16f) else Color.Transparent,
                    modifier = Modifier.heightIn(min = 36.dp).semantics { selected = on }) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(stringResource(res), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelLarge,
                            color = if (on) (if (v) ErrorRed else Amber) else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
    }
    Glass(shape = if (vertical) RoundedCornerShape(22.dp) else CircleShape) {
        if (vertical) Column(Modifier.padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) { items() } else Row(Modifier.padding(3.dp)) { items() }
    }
}

/** Vignette de la dernière prise : un appui la relit en grand ; sans prise, ouvre la galerie. */
@Composable
internal fun LastShotButton(ui: CameraUi, onReview: () -> Unit, onGallery: () -> Unit, size: Dp = 56.dp) {
    val shot = ui.lastShot
    val label = stringResource(if (shot != null) R.string.last_shot else R.string.gallery)
    Glass(Modifier.size(size).semantics { contentDescription = label }, shape = RoundedCornerShape(16.dp),
        onClick = if (shot != null) onReview else onGallery, enabled = ui.connected || shot != null, contentAlignment = Alignment.Center) {
        if (shot != null) {
            Image(shot, null, Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
        } else {
            Icon(ZIcons.Gallery, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/**
 * Relecture de la dernière prise, plein écran : aperçu grand format du boîtier (la vignette en attendant),
 * pincer pour agrandir (jusqu'à ×4), double appui ×1 ↔ ×2,5, glisser vers le bas (non agrandi) pour revenir.
 */
@Composable
internal fun ShotReview(ui: CameraUi, actions: CameraActions, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { image = actions.lastShotPreview(); failed = image == null }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var pull by remember { mutableFloatStateOf(0f) }
    val shown = image ?: ui.lastShot
    // Fond réactif aux touchers : la visée dessous (élément recouvert) ne les reçoit pas
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.97f)).pointerInput(Unit) {
        awaitEachGesture { awaitFirstDown(requireUnconsumed = false) }
    }) {
        if (shown != null) {
            Image(shown, stringResource(R.string.last_shot), Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { o ->
                        if (zoom > 1f) { zoom = 1f; pan = Offset.Zero } else { zoom = 2.5f; pan = (Offset(size.width / 2f, size.height / 2f) - o) * 1.5f }
                    })
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, p, z, _ ->
                        val nz = (zoom * z).coerceIn(1f, 4f)
                        if (nz <= 1f && zoom <= 1f) {
                            pull = (pull + p.y).coerceAtLeast(0f)
                            if (pull > 160.dp.toPx()) { pull = 0f; onClose() }
                        } else {
                            zoom = nz
                            val maxX = size.width * (zoom - 1f) / 2f; val maxY = size.height * (zoom - 1f) / 2f
                            pan = Offset((pan.x + p.x).coerceIn(-maxX, maxX), (pan.y + p.y).coerceIn(-maxY, maxY))
                        }
                    }
                }
                .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y + pull },
                contentScale = ContentScale.Fit)
        }
        if (image == null) {
            Glass(Modifier.align(Alignment.BottomCenter).padding(24.dp), shape = CircleShape) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!failed) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Amber)
                    Text(stringResource(if (failed) R.string.review_failed else R.string.review_loading), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            GlassIcon(ZIcons.Close, stringResource(R.string.close), onClose)
            GlassIcon(ZIcons.Gallery, stringResource(R.string.gallery)) { onClose(); actions.openGallery() }
        }
    }
}

/** Séquence en cours (rafale, retardateur…) ou résumé, en pastille de verre sous la barre d'état. */
@Composable
internal fun SequencePill(seq: SequenceStatus, actions: CameraActions) {
    when (seq) {
        SequenceStatus.Idle -> Unit
        is SequenceStatus.Running -> Glass(shape = CircleShape) {
            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(ErrorRed))
                Text("${seq.title} · ${seq.detail}", Modifier.padding(start = 8.dp).weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = actions::cancelSequence) { Text(stringResource(R.string.stop), color = Amber) }
            }
        }
        is SequenceStatus.Finished -> Glass(shape = CircleShape) {
            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sequence_result, seq.title, seq.summary), Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelLarge, color = if (seq.ok) MaterialTheme.colorScheme.onSurface else ErrorRed,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = actions::dismissSequence) { Text(stringResource(R.string.ok), color = Amber) }
            }
        }
    }
}

/** Mode de prise (Photo · Vidéo) mémorisé le temps de l'écran ; forcé en vidéo pendant un enregistrement. */
@Composable
internal fun rememberVideoMode(): androidx.compose.runtime.MutableState<Boolean> = rememberSaveable { mutableStateOf(false) }
