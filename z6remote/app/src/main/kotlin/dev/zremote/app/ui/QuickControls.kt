package dev.zremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zremote.app.R
import dev.zremote.camera.PropFormat
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.allowedValues
import dev.zremote.camera.stepped
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Prop
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Lecture de l'exposition, discrète : du texte sur fond d'image, sans pastille. Chaque valeur se touche pour ouvrir
 * sa réglette (un second toucher la referme) ; la valeur en cours de réglage est soulignée d'ambre.
 * [editable] : les réglages que le niveau d'interface laisse toucher.
 */
@Composable
internal fun ExposureReadout(ui: CameraUi, selected: Int?, onItem: (Int) -> Unit, modifier: Modifier = Modifier, editable: (Int) -> Boolean = { true }) {
    val shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.85f), blurRadius = 8f)
    Row(modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        barCodes(ui).forEach { code ->
            val d = ui.properties.getValue(code)
            val active = code == selected
            val value = PropFormat.compact(code, d.current).let { if (code == Prop.EXPOSURE_INDEX) "ISO $it" else it }
            val description = "${PropFormat.label(code)} : ${PropFormat.format(code, d.current)}"
            Column(
                Modifier.weight(if (code == Prop.EXPOSURE_PROGRAM_MODE) 0.6f else 1f).heightIn(min = 44.dp).clip(RoundedCornerShape(5.dp))
                    .clickable(enabled = ui.connected && editable(code)) { onItem(code) }
                    .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = description; this.selected = active },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                // Valeur nouvelle : elle glisse en place
                androidx.compose.animation.AnimatedContent(value, transitionSpec = {
                    (androidx.compose.animation.slideInVertically { -it / 2 } + androidx.compose.animation.fadeIn(tween(160))) togetherWith
                        (androidx.compose.animation.slideOutVertically { it / 2 } + androidx.compose.animation.fadeOut(tween(100)))
                }, label = "readout") { v ->
                    Text(v, maxLines = 1, softWrap = false,
                        style = ReadoutStyle.copy(fontSize = 15.sp, lineHeight = 18.sp, shadow = shadow, fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold),
                        color = if (active) Amber else Color.White)
                }
                val mark by animateFloatAsState(if (active) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = 500f), label = "readoutMark")
                Box(Modifier.padding(top = 2.dp).width(14.dp * mark).height(2.dp).clip(CircleShape).background(Amber.copy(alpha = mark.coerceIn(0f, 1f))))
            }
        }
    }
}

/**
 * Réglette : la valeur choisie au centre, ses voisines de part et d'autre, sur un voile translucide. Glisser fait
 * défiler cran par cran (vibration à chaque cran) et règle au lâcher ; toucher une voisine la choisit.
 */
@Composable
internal fun Ruler(d: DevicePropDesc, connected: Boolean, actions: CameraActions, veil: Color, modifier: Modifier = Modifier) {
    val values = d.allowedValues()?.takeIf { it.size <= 400 }
    val editable = d.writable && connected && !values.isNullOrEmpty()
    val haptic = LocalHapticFeedback.current
    val index = values?.indexOf(d.current) ?: -1
    var preview by remember(d.code, index) { mutableIntStateOf(-1) }
    val shown = if (preview >= 0) preview else index
    val label = PropFormat.label(d.code)
    val valueText = PropFormat.format(d.code, values?.getOrNull(shown) ?: d.current)
    val latest by rememberUpdatedState(actions)
    val shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.85f), blurRadius = 8f)
    Row(modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(5.dp)).background(veil), verticalAlignment = Alignment.CenterVertically) {
        RulerStep(ZIcons.ChevronLeft, stringResource(R.string.dial_prev), editable && d.stepped(-1) != null) { latest.step(d.code, -1) }
        Box(
            Modifier.weight(1f).height(44.dp)
                .semantics { contentDescription = "$label : $valueText" }
                .pointerInput(d.code, index, editable) {
                    if (!editable || values == null || index < 0) return@pointerInput
                    val stepPx = 30.dp.toPx()
                    var acc = 0f
                    fun move(delta: Int) {
                        val from = if (preview >= 0) preview else index
                        val to = (from + delta).coerceIn(0, values.lastIndex)
                        if (to != from) { preview = to; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { acc = 0f },
                        onDragEnd = { if (preview >= 0 && preview != index) latest.set(d.code, values[preview]) },
                        onDragCancel = { preview = -1 },
                    ) { change, dx ->
                        change.consume()
                        acc += dx
                        // Glisser vers la gauche avance, comme une molette qu'on tourne
                        while (acc <= -stepPx) { acc += stepPx; move(+1) }
                        while (acc >= stepPx) { acc -= stepPx; move(-1) }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            when {
                !d.writable -> Text("$valueText · ${stringResource(R.string.set_on_camera)}", Modifier.clearAndSetSemantics {}, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = CapsLabel.copy(fontSize = 12.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium, shadow = shadow), color = Color.White.copy(alpha = 0.8f))
                values != null && shown >= 0 -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    for (k in -3..3) {
                        val i = shown + k
                        val w = if (k == 0) 1.5f else 1f
                        if (i !in values.indices) { Spacer(Modifier.weight(w)); continue }
                        val far = abs(k)
                        Text(PropFormat.compact(d.code, values[i]),
                            Modifier.weight(w).then(if (k != 0 && editable) Modifier.clickable { latest.set(d.code, values[i]) } else Modifier.clearAndSetSemantics {}),
                            style = ReadoutStyle.copy(fontSize = if (k == 0) 17.sp else 13.sp, lineHeight = 20.sp, shadow = shadow,
                                fontWeight = if (k == 0) FontWeight.ExtraBold else FontWeight.Medium),
                            color = if (k == 0) Amber else Color.White.copy(alpha = 0.95f - far * 0.2f), textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
                    }
                }
                else -> Text(valueText, Modifier.clearAndSetSemantics {}, style = ReadoutStyle.copy(fontSize = 17.sp, lineHeight = 20.sp, shadow = shadow), color = Amber, maxLines = 1)
            }
            // Repère : la valeur réglée est celle du centre
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).width(14.dp).height(2.dp).clip(CircleShape).background(Amber))
        }
        RulerStep(ZIcons.ChevronRight, stringResource(R.string.dial_next), editable && d.stepped(+1) != null) { latest.step(d.code, +1) }
    }
}

@Composable
private fun RulerStep(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick).semantics { role = Role.Button; contentDescription = label },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(18.dp), tint = Color.White.copy(alpha = if (enabled) 0.9f else 0.3f))
    }
}

/** Petit bouton rond de la bande de commandes (DISP, i) : un voile, un libellé court ; ambre quand actif. */
@Composable
internal fun BarButton(text: String, description: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).border(1.dp, (if (active) Amber else Color.White).copy(alpha = 0.45f), CircleShape)
        .clickable(onClick = onClick).semantics(mergeDescendants = true) { role = Role.Button; contentDescription = description; selected = active },
        contentAlignment = Alignment.Center) {
        Text(text, Modifier.clearAndSetSemantics {}, maxLines = 1, softWrap = false, color = if (active) Amber else Color.White,
            style = CapsLabel.copy(fontSize = if (text.length > 1) 10.sp else 17.sp, letterSpacing = 0.sp))
    }
}

private enum class ShutterGesture { TAP, RELEASE_AF }

/**
 * Déclencheur expert du plein écran :
 *  - appui bref : mise au point et déclenchement, selon [drive] (une vue, rafale jusqu'à l'arrêt, retardateur) ;
 *  - appui maintenu : mi-course (mise au point), déclenchement au relâcher ;
 *  - pendant une séquence : arrêt ; en vidéo : marche/arrêt de l'enregistrement.
 * Aucun glissement : rafale et retardateur se choisissent dans le menu rapide, et se lisent sur le bouton.
 */
@Composable
internal fun ProShutter(ui: CameraUi, actions: CameraActions, video: Boolean, modifier: Modifier = Modifier, size: Dp = 66.dp, drive: Drive = Drive.SINGLE) {
    val haptic = LocalHapticFeedback.current
    val running = ui.sequence is SequenceStatus.Running
    val recording = ui.recordingSince != null
    val enabled = ui.connected && !ui.capturing
    val gestures = enabled && !running && !video
    var held by remember { mutableStateOf(false) }
    var focusing by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(actions)
    val latestDrive by rememberUpdatedState(drive)
    val scale by animateFloatAsState(if (held) 0.92f else 1f, tween(120), label = "shutterScale")
    // Neutre, pour ne pas fausser la lecture de l'image : anneau et disque blancs ; vert pendant la mise au point,
    // rouge en vidéo ou pour arrêter une séquence
    val ring by animateColorAsState(
        when { focusing -> OkGreen; enabled || ui.capturing -> Color.White.copy(alpha = 0.9f); else -> Color.White.copy(alpha = 0.3f) },
        tween(160), label = "shutterRing",
    )
    val fill by animateColorAsState(
        when {
            ui.capturing -> Color.White.copy(alpha = 0.45f)
            running || recording || video -> ErrorRed
            enabled -> Color.White.copy(alpha = 0.92f)
            else -> Color.White.copy(alpha = 0.25f)
        }, tween(160), label = "shutterFill",
    )
    val tap: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        when {
            running -> latest.cancelSequence()
            video -> latest.toggleRecording()
            latestDrive == Drive.BURST -> latest.startBurst()
            latestDrive.timer > 0 -> latest.startSelfTimer(latestDrive.timer)
            else -> latest.capture()
        }
    }
    val shutterLabel = stringResource(if (running) R.string.shutter_stop else R.string.shutter)
    val afLabel = stringResource(R.string.shutter_af)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        AnimatedVisibility(focusing, Modifier.align(Alignment.TopCenter).offset(y = -(size * 0.62f)).wrapContentSize(unbounded = true),
            enter = fadeIn(), exit = fadeOut()) { GestureHint(stringResource(R.string.shutter_hint_release)) }
        Surface(
            Modifier.size(size).scale(scale)
                .semantics {
                    role = Role.Button
                    contentDescription = shutterLabel
                    onClick { if (enabled) tap(); enabled }
                    if (gestures) customActions = listOf(CustomAccessibilityAction(afLabel) { latest.autofocusNow(); true })
                }
                .pointerInput(enabled, gestures) {
                    if (!enabled) return@pointerInput
                    val leave = 48.dp.toPx()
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
                                if ((c.position - down.position).getDistance() > leave) break   // le doigt quitte le bouton : rien ne part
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
                            null -> Unit
                        }
                    }
                },
            shape = CircleShape,
            color = Color.Transparent,
        ) {
            Box(Modifier.fillMaxSize().border(2.5.dp, ring, CircleShape), contentAlignment = Alignment.Center) {
                when {
                    running || recording -> Box(Modifier.size(24.dp).clip(RoundedCornerShape(5.dp)).background(fill))
                    video -> Box(Modifier.size(size - 30.dp).clip(CircleShape).background(fill))
                    else -> Box(Modifier.size(size - 14.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
                        // Rafale ou retardateur armé : écrit sur le bouton
                        if (drive != Drive.SINGLE) Text(if (drive.timer > 0) "${drive.timer} s" else "≡", Modifier.clearAndSetSemantics {}, color = Color.Black.copy(alpha = 0.8f),
                            style = ReadoutStyle.copy(fontSize = if (drive.timer > 0) 15.sp else 22.sp, lineHeight = 22.sp, fontWeight = FontWeight.ExtraBold))
                    }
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

/** Vignette de la dernière prise : un appui la relit en grand ; sans prise, ouvre la galerie. */
@Composable
internal fun LastShotButton(ui: CameraUi, onReview: () -> Unit, onGallery: () -> Unit, size: Dp = 44.dp) {
    val shot = ui.lastShot
    val label = stringResource(if (shot != null) R.string.last_shot else R.string.gallery)
    Glass(Modifier.size(size).border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(6.dp)).semantics { contentDescription = label }, shape = RoundedCornerShape(6.dp),
        onClick = if (shot != null) onReview else onGallery, enabled = ui.connected || shot != null, contentAlignment = Alignment.Center) {
        if (shot != null) {
            Image(shot, null, Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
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
