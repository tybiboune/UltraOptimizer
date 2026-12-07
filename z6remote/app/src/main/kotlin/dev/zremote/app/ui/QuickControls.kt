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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.graphics.asImageBitmap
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
import dev.zremote.camera.CameraSettings
import dev.zremote.camera.PropFormat
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.allowedValues
import dev.zremote.camera.stepped
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Prop
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset

/** Réglages lus dans la bande d'exposition : mode, ouverture, vitesse, sensibilité, correction. */
internal fun barCodes(ui: CameraUi) =
    listOfNotNull(Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, ui.shutterCode, Prop.EXPOSURE_INDEX, Prop.EXPOSURE_BIAS_COMPENSATION)
        .distinct().filter { it in ui.properties }

/**
 * Lecture de l'exposition, discrète : du texte sur fond d'image, sans pastille. Chaque valeur se touche pour ouvrir
 * sa réglette (un second toucher la referme) ; la valeur en cours de réglage est soulignée d'ambre.
 * En bout de bande, l'échelle du posemètre (±3 IL).
 */
@Composable
internal fun ExposureReadout(ui: CameraUi, selected: Int?, onItem: (Int) -> Unit, modifier: Modifier = Modifier) {
    val shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.85f), blurRadius = 8f)
    Row(modifier.height(StripHeight), verticalAlignment = Alignment.CenterVertically) {
        barCodes(ui).forEach { code ->
            val d = ui.properties.getValue(code)
            val active = code == selected
            val value = PropFormat.compact(code, d.current).let { if (code == Prop.EXPOSURE_INDEX && it.length <= 4) "ISO $it" else it }
            val description = "${PropFormat.label(code)} : ${PropFormat.format(code, d.current)}"
            Column(
                Modifier.weight(if (code == Prop.EXPOSURE_PROGRAM_MODE) 0.6f else 1f).height(StripHeight).clip(RoundedCornerShape(5.dp))
                    .clickable(enabled = ui.connected) { onItem(code) }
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
        CameraSettings.meterEv(ui.properties)?.let { ExposureMeter(it, Modifier.weight(0.7f).height(StripHeight)) }
    }
}

/** Hauteur de la bande d'exposition. */
private val StripHeight = 38.dp

/** Échelle du posemètre : sept graduations de −3 à +3 IL, repère ambre ; rouge quand l'écart sort de l'échelle. */
@Composable
private fun ExposureMeter(ev: Double, modifier: Modifier) {
    val description = stringResource(R.string.meter_reading, String.format(androidx.compose.ui.platform.LocalConfiguration.current.locales[0], "%+.1f", ev))
    val out = abs(ev) > 3.0
    val x by animateFloatAsState(ev.coerceIn(-3.0, 3.0).toFloat(), spring(dampingRatio = 0.8f, stiffness = 300f), label = "meter")
    Canvas(modifier.semantics { contentDescription = description }) {
        val w = minOf(size.width - 8.dp.toPx(), 60.dp.toPx())
        val left = (size.width - w) / 2f
        val base = size.height / 2f + 6.dp.toPx()
        val tick = Color.White.copy(alpha = 0.75f)
        for (k in 0..6) {
            val tx = left + w * k / 6f
            drawLine(tick, Offset(tx, base - (if (k == 3) 9 else 5).dp.toPx()), Offset(tx, base), 1.dp.toPx())
        }
        val mx = left + w * (x + 3f) / 6f
        val tip = base - 11.dp.toPx()
        val half = 3.5.dp.toPx()
        drawPath(Path().apply { moveTo(mx, tip); lineTo(mx - half, tip - 6.dp.toPx()); lineTo(mx + half, tip - 6.dp.toPx()); close() }, if (out) ErrorRed else Amber)
    }
}

/** Écart entre deux valeurs de la réglette. */
private val RulerPitch = 52.dp

/**
 * Réglette : toutes les valeurs du réglage sur une piste continue qui glisse sous un repère central ambre ;
 * le nom du réglage en haut à gauche, un trait au-dessus de chaque valeur. Glisser fait défiler la piste
 * (vibration à chaque cran) et règle au lâcher ; toucher une valeur l'amène au centre et la règle.
 */
@Composable
internal fun Ruler(d: DevicePropDesc, connected: Boolean, actions: CameraActions, veil: Color, modifier: Modifier = Modifier) {
    val values = d.allowedValues()?.takeIf { it.size <= 400 }.orEmpty()
    val index = values.indexOf(d.current)
    val editable = d.writable && connected && index >= 0
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(actions)
    val latestIndex by rememberUpdatedState(index)
    val pos = remember(d.code) { Animatable(index.coerceAtLeast(0).toFloat()) }   // position de la piste, en crans
    var dragging by remember(d.code) { mutableStateOf(false) }
    var request by remember(d.code) { mutableIntStateOf(0) }
    val settle = spring<Float>(dampingRatio = 0.8f, stiffness = 400f)
    LaunchedEffect(d.code, index) { if (!dragging && index >= 0) pos.animateTo(index.toFloat(), settle) }
    val shown = pos.value.roundToInt().coerceIn(0, (values.size - 1).coerceAtLeast(0))
    val label = PropFormat.label(d.code)
    val valueText = PropFormat.format(d.code, values.getOrNull(shown) ?: d.current)
    val next = stringResource(R.string.dial_next)
    val previous = stringResource(R.string.dial_prev)
    val shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.85f), blurRadius = 8f)
    val pitch = with(LocalDensity.current) { RulerPitch.toPx() }

    fun choose(target: Int) {
        if (latestIndex < 0) return
        val t = target.coerceIn(0, values.lastIndex)
        if (t != latestIndex) latest.set(d.code, values[t])
        val mine = ++request
        scope.launch {
            pos.animateTo(t.toFloat(), settle)
            // Le boîtier n'a pas suivi (refus, liaison coupée) : la piste revient à la valeur réelle
            delay(2_000)
            if (mine == request && !dragging && latestIndex >= 0 && latestIndex != t) pos.animateTo(latestIndex.toFloat(), settle)
        }
    }

    Box(
        modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(5.dp)).background(veil).testTag("ruler")
            .semantics {
                contentDescription = "$label : $valueText"
                if (editable) customActions = listOf(
                    CustomAccessibilityAction(next) { latest.step(d.code, +1); true },
                    CustomAccessibilityAction(previous) { latest.step(d.code, -1); true },
                )
            }
            .pointerInput(d.code, editable, values.size) {
                if (editable) detectTapGestures { o -> choose((pos.value + (o.x - size.width / 2f) / pitch).roundToInt()) }
            }
            .pointerInput(d.code, editable, values.size) {
                if (!editable) return@pointerInput
                var at = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true; at = pos.value },
                    onDragEnd = { dragging = false; choose(at.roundToInt()) },
                    onDragCancel = { dragging = false; choose(latestIndex) },
                ) { change, dx ->
                    change.consume()
                    val before = at.roundToInt()
                    // La piste suit le doigt : glisser vers la gauche amène les valeurs suivantes
                    at = (at - dx / pitch).coerceIn(0f, values.lastIndex.toFloat())
                    if (at.roundToInt() != before) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val to = at
                    scope.launch { pos.snapTo(to) }
                }
            },
    ) {
        if (index < 0 || !d.writable) {
            Text(if (d.writable) valueText else "$valueText · ${stringResource(R.string.set_on_camera)}",
                Modifier.align(Alignment.Center).padding(top = 8.dp).clearAndSetSemantics {}, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = CapsLabel.copy(fontSize = 12.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium, shadow = shadow), color = Color.White.copy(alpha = 0.8f))
        } else {
            for (i in (shown - 6).coerceAtLeast(0)..(shown + 6).coerceAtMost(values.lastIndex)) key(i) {
                val current = i == shown
                Column(Modifier.align(Alignment.Center).width(RulerPitch).fillMaxHeight().offset { IntOffset(((i - pos.value) * pitch).roundToInt(), 0) },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.width(1.dp).height(7.dp).background(Color.White.copy(alpha = 0.5f)))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(PropFormat.compact(d.code, values[i]), maxLines = 1, softWrap = false,
                            style = ReadoutStyle.copy(fontSize = if (current) 17.sp else 13.sp, lineHeight = 20.sp, shadow = shadow,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Medium),
                            color = if (current) Color.White else Color.White.copy(alpha = 0.6f))
                    }
                }
            }
        }
        // Repère : la valeur réglée est celle du centre
        Box(Modifier.align(Alignment.TopCenter).width(2.dp).height(10.dp).background(Amber))
        Text(label.uppercase(), Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 2.dp).clearAndSetSemantics {}, maxLines = 1,
            style = CapsLabel.copy(fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 0.6.sp, shadow = shadow), color = Amber)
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
    // Série en cours : le déclencheur demande avant d'arrêter (un appui de trop ne perd plus la série) ; la rafale
    // et le déclenchement auto s'arrêtent d'un appui, c'est leur geste
    var askStop by remember { mutableStateOf(false) }
    val seq = ui.sequence as? SequenceStatus.Running
    val burstTitle = stringResource(R.string.seq_burst)
    val autoTitle = stringResource(R.string.seq_auto)
    val quickStop = seq != null && (seq.title == burstTitle || seq.title == autoTitle)
    LaunchedEffect(seq == null) { if (seq == null) askStop = false }   // série finie : plus rien à demander
    if (askStop && seq != null) {
        ZConfirm(stringResource(R.string.seq_busy_title), stringResource(R.string.stop), onConfirm = { askStop = false; latest.cancelSequence() },
            onDismiss = { askStop = false }, dismiss = stringResource(R.string.seq_continue), danger = true) {
            Text(stringResource(R.string.seq_busy_text, seq.title, seq.done), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
        }
    }
    val tap: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        when {
            running && quickStop -> latest.cancelSequence()
            running -> askStop = true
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
        // Fusion (ou autre calcul) en cours sur le téléphone : anneau animé ; sinon version au look en cours de calcul
        val p = ui.processing
        if (p != null) {
            val busy = processingLabel(p)
            ProcessingRing(size - 10.dp, Modifier.semantics { contentDescription = busy }.testTag("processing"))
        } else if (ui.lookBusy > 0) {
            val busy = stringResource(R.string.look_saving)
            CircularProgressIndicator(Modifier.size(size - 10.dp).semantics { contentDescription = busy }, strokeWidth = 2.dp, color = Amber)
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
    // Changer de look après coup : le look choisi est rendu sur l'aperçu ; l'enregistrement repart de l'original
    var picked by remember { mutableStateOf(ui.looks.current) }
    val edits = remember { LookEdits() }
    val base = image ?: ui.lastShot
    val st = ui.looks
    val p = edits.params(st, picked); val k = edits.k(st, picked)
    val looked by androidx.compose.runtime.produceState<ImageBitmap?>(null, base, picked, p, k) {
        val b = base ?: return@produceState
        kotlinx.coroutines.delay(60) // curseur en mouvement : seul le dernier réglage est rendu
        value = if (p.neutral || k <= 0) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { dev.zremote.app.LookImaging.render(b.asAndroidBitmap(), p, k / 100f).asImageBitmap() }.getOrNull()
        }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var pull by remember { mutableFloatStateOf(0f) }
    val shown = looked ?: base
    // Look à couleur partielle : un toucher sur la photo prend la couleur à garder
    var pickNote by remember { mutableStateOf<Int?>(null) }
    val onTapAt by rememberUpdatedState { o: Offset, box: Size ->
        val b = base
        if (p.pcA > 0f && b != null) {
            val a = b.width.toFloat() / b.height
            val fit = if (box.width / box.height > a) Size(box.height * a, box.height) else Size(box.width, box.width / a)
            val hue = screenToImage(o, box, fit, zoom, pan + Offset(0f, pull), 0)?.let { dev.zremote.app.LookImaging.hueAt(b.asAndroidBitmap(), it.x, it.y) }
            if (hue != null) edits.params = edits.params + (picked to p.copy(pcH = hue))
            pickNote = if (hue != null) R.string.look_pick_done else R.string.look_pick_neutral
        }
    }
    // Fond réactif aux touchers : la visée dessous (élément recouvert) ne les reçoit pas
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.97f)).pointerInput(Unit) {
        awaitEachGesture { awaitFirstDown(requireUnconsumed = false) }
    }) {
        if (shown != null) {
            Image(shown, stringResource(R.string.last_shot), Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onTapAt(it, Size(size.width.toFloat(), size.height.toFloat())) }, onDoubleTap = { o ->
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
        if (shown != null) ReviewLooks(ui.looks, base, picked, onPick = { picked = it },
            onSave = { if (edits.edited(picked)) actions.saveShotWithLookAs(picked, p, k / 100f) else actions.saveShotWithLook(picked) },
            Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).padding(8.dp), edits = edits, onSaveNew = actions::saveLookAs)
        PickNote(pickNote, { pickNote = null }, Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 76.dp))
        if (image == null) {
            Glass(Modifier.align(Alignment.Center).padding(24.dp), shape = CircleShape) {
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
                ZButton(stringResource(R.string.stop), actions::cancelSequence, Modifier.padding(4.dp), quiet = true)
            }
        }
        is SequenceStatus.Finished -> Glass(shape = CircleShape) {
            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sequence_result, seq.title, seq.summary), Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelLarge, color = if (seq.ok) MaterialTheme.colorScheme.onSurface else ErrorRed,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                ZButton(stringResource(R.string.ok), actions::dismissSequence, Modifier.padding(4.dp), quiet = true)
            }
        }
    }
}

/** Mode de prise (Photo · Vidéo) mémorisé le temps de l'écran ; forcé en vidéo pendant un enregistrement. */
@Composable
internal fun rememberVideoMode(): androidx.compose.runtime.MutableState<Boolean> = rememberSaveable { mutableStateOf(false) }
