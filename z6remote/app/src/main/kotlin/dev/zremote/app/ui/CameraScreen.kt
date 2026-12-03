package dev.zremote.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import dev.zremote.app.R
import dev.zremote.camera.AfServo
import dev.zremote.camera.ControllerState
import dev.zremote.camera.Focus
import dev.zremote.camera.Histogram
import dev.zremote.camera.PeakingLevel
import dev.zremote.camera.PropFormat
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.stepped
import dev.zremote.ptp.Prop
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Écran de prise de vue, unique : la visée d'abord, sur fond noir neutre ; les commandes sont posées dessus,
 * en texte et en voiles translucides (voir [ImmersiveCamera]).
 */
@Composable
fun CameraScreen(
    ui: CameraUi,
    actions: CameraActions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    val glass = remember { GlassBackdrop() }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, containerColor = Color.Black) { pad ->
        Box(Modifier.fillMaxSize().consumeWindowInsets(pad)) { ImmersiveCamera(ui, actions, glass) }
    }
}

/** Mode démo : consigne d'essai, refermée d'un appui. */
@Composable
internal fun DemoHint(ui: CameraUi) {
    var show by rememberSaveable { mutableStateOf(true) }
    if (!ui.demo || !ui.connected || !show) return
    Glass(shape = MaterialTheme.shapes.small, veil = 0.6f) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.demo_focus_hint), Modifier.weight(1f).padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { show = false }) { Text(stringResource(R.string.ok), color = Amber) }
        }
    }
}

/**
 * État de la liaison, batterie et sortie : une ligne de texte posée sur la visée, sans pastille.
 * Quitter demande confirmation (un appui malheureux ne coupe pas la séance).
 */
@Composable
internal fun TopBar(ui: CameraUi, actions: CameraActions) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val line = MaterialTheme.typography.labelMedium.copy(color = Color.White, shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 6f))
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val (dot, text) = when (val s = ui.status) {
            is ControllerState.Connected -> OkGreen to s.info.model
            is ControllerState.Reconnecting -> Amber to
                if (s.standby) stringResource(R.string.status_standby) else stringResource(R.string.status_reconnecting, s.attempt, s.maxAttempts)
            is ControllerState.Connecting -> Amber to stringResource(R.string.status_connecting)
            is ControllerState.Failed -> ErrorRed to stringResource(R.string.status_lost)
            ControllerState.Idle -> Color.Gray to stringResource(R.string.status_disconnected)
        }
        Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
        Text(text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = line)   // prend la place libre : batterie et Quitter au bord droit
        if (ui.usb) Icon(ZIcons.Usb, stringResource(R.string.link_usb), Modifier.size(14.dp), tint = Color.White)
        ui.recordingSince?.let { since ->
            val elapsed by produceState(0L, since) { while (true) { value = (System.currentTimeMillis() - since) / 1000; delay(500) } }
            Box(Modifier.size(6.dp).clip(CircleShape).background(ErrorRed))
            Text(String.format(Locale.ROOT, "REC %02d:%02d", elapsed / 60, elapsed % 60), style = line.copy(color = Color(0xFFFFC9C4)), maxLines = 1, softWrap = false)
        }
        ui.properties[Prop.BATTERY_LEVEL]?.let { d ->
            val value = PropFormat.format(Prop.BATTERY_LEVEL, d.current)
            val label = stringResource(R.string.battery, value)
            Row(Modifier.semantics(mergeDescendants = true) { contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
                BatteryGauge((d.current as? dev.zremote.ptp.PtpValue.Num)?.value?.toInt(), Color.White)
                Text(value, Modifier.padding(start = 5.dp), style = line.copy(fontFamily = ValueFont))
            }
        }
        val quit = stringResource(R.string.quit)
        Box(Modifier.size(44.dp).clip(CircleShape).clickable { confirm = true }.semantics { role = Role.Button; contentDescription = quit },
            contentAlignment = Alignment.Center) {
            Icon(ZIcons.Power, null, Modifier.size(16.dp), tint = Color.White)
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        text = { Text(stringResource(R.string.disconnect_confirm)) },
        confirmButton = { TextButton(onClick = { confirm = false; actions.disconnect() }) { Text(stringResource(R.string.disconnect_action), color = ErrorRed) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel_action)) } },
        containerColor = Graphite.high,
        shape = RoundedCornerShape(10.dp),
    )
}

@Composable
internal fun GlassIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Glass(Modifier.size(44.dp), shape = CircleShape, onClick = onClick, contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun StudioLine(st: StudioUi) {
    Glass(shape = CircleShape) {
        Text(
            pluralStringResource(R.plurals.studio_status, st.files, st.session, st.files) +
                (st.uploadTarget?.let { stringResource(R.string.studio_status_upload, st.uploadsDone, st.uploadsDone + st.uploadsPending + st.uploadsFailed) } ?: "") +
                (if (st.uploadsFailed > 0) stringResource(R.string.studio_status_failed, st.uploadsFailed) else ""),
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall, color = Amber, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Mise au point, enregistrement vidéo (Pro) et aides visuelles (Avancé ; fausses couleurs et LUT en Pro). */
@Composable
internal fun ChipsRow(ui: CameraUi, actions: CameraActions, onFocus: (() -> Unit)?) {
    if (!ui.connected) return
    val a = ui.assists
    val onChange = actions::setAssists
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (onFocus != null) FocusChip(ui, onFocus)
        if (ui.level == UiLevel.PRO) {
            val rec = ui.recordingSince != null
            GlassToggle(stringResource(if (rec) R.string.rec_stop else R.string.rec_start), rec, on = ErrorRed, dot = true, onClick = actions::toggleRecording)
        }
        if (!ui.level.advanced) return@FlowRow
        GlassToggle(stringResource(R.string.assist_histogram), a.histogram) { onChange(a.copy(histogram = !a.histogram)) }
        GlassToggle(
            stringResource(when (a.peaking) { null -> R.string.assist_peaking; PeakingLevel.LOW -> R.string.assist_peaking_low; PeakingLevel.MEDIUM -> R.string.assist_peaking_mid; PeakingLevel.HIGH -> R.string.assist_peaking_high }),
            a.peaking != null,
        ) {
            // Cycle : arrêt → faible → moyen → fort → arrêt
            onChange(a.copy(peaking = when (a.peaking) { null -> PeakingLevel.LOW; PeakingLevel.LOW -> PeakingLevel.MEDIUM; PeakingLevel.MEDIUM -> PeakingLevel.HIGH; PeakingLevel.HIGH -> null }))
        }
        GlassToggle(stringResource(R.string.assist_zebra), a.zebra) { onChange(a.copy(zebra = !a.zebra)) }
        if (ui.level == UiLevel.PRO) {
            GlassToggle(stringResource(R.string.assist_false_color), a.falseColor) { onChange(a.copy(falseColor = !a.falseColor, lut = false)) }
            GlassToggle(ui.lutName?.let { stringResource(R.string.assist_lut_named, it) } ?: stringResource(R.string.assist_lut_load), a.lut) { onChange(a.copy(lut = !a.lut, falseColor = false)) }
        }
    }
}

/** Pastille de verre bascule : pleine (ambre, ou [on]) quand active. */
@Composable
private fun GlassToggle(label: String, active: Boolean, on: Color = Amber, dot: Boolean = false, onClick: () -> Unit) {
    Glass(Modifier.heightIn(min = 36.dp), shape = CircleShape, onClick = onClick, contentAlignment = Alignment.Center) {
        if (active) Box(Modifier.matchParentSize().background(on))
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (dot) Box(Modifier.padding(end = 6.dp).size(8.dp).clip(if (active) RoundedCornerShape(2.dp) else CircleShape).background(if (active) Color.White else ErrorRed))
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) (if (on == Amber) MaterialTheme.colorScheme.onPrimary else Color.White) else MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Suggestion d'exposition tirée de l'histogramme : une seule à la fois, appliquée d'un geste. */
@Composable
internal fun ExposureHint(ui: CameraUi, actions: CameraActions) {
    val hint = ui.exposureHint
    var dismissed by rememberSaveable { mutableStateOf<Int?>(null) }
    val ev = ui.properties[Prop.EXPOSURE_BIAS_COMPENSATION]
    val target = hint?.let { ev?.takeIf { d -> d.writable }?.stepped(it) }
    AnimatedVisibility(ui.connected && hint != null && target != null && dismissed != hint) {
        Glass(Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = CircleShape, contentAlignment = Alignment.CenterStart) {
            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(ZIcons.Spark, null, Modifier.size(18.dp), tint = Amber)
                Text(stringResource(if ((hint ?: 0) < 0) R.string.hint_over else R.string.hint_under), Modifier.weight(1f).padding(horizontal = 10.dp),
                    style = MaterialTheme.typography.bodySmall, maxLines = 2)
                if (target != null) {
                    Surface(onClick = { actions.step(Prop.EXPOSURE_BIAS_COMPENSATION, hint!!) }, shape = CircleShape, color = Amber,
                        contentColor = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.heightIn(min = 40.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.hint_apply, PropFormat.compact(Prop.EXPOSURE_BIAS_COMPENSATION, target)),
                                Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                IconButton(onClick = { dismissed = hint }) { Icon(ZIcons.Close, stringResource(R.string.hint_dismiss), Modifier.size(18.dp)) }
            }
        }
    }
}

@Composable
internal fun LiveViewPanel(
    ui: CameraUi, onTap: (Float, Float) -> Unit, glass: GlassBackdrop,
    histogramTop: androidx.compose.ui.unit.Dp = 8.dp,
    onLongPress: ((Float, Float) -> Unit)? = null,
    grid: Boolean = true,
    histogram: Boolean = ui.assists.histogram,
) {
    val frame = ui.frame
    val lvDescription = stringResource(R.string.lv_description)
    val aspect = frame?.let { it.width.toFloat() / it.height } ?: (3f / 2f)
    val latestTap by androidx.compose.runtime.rememberUpdatedState(onTap)   // le geste garde le dernier comportement demandé
    Box(
        Modifier.aspectRatio(aspect)
            .onGloballyPositioned { c -> glass.origin?.takeIf { it.isAttached }?.let { o -> glass.imageRect = Rect(o.localPositionOf(c, Offset.Zero), c.size.toSize()) } }
            .background(Graphite.low)   // coins droits : le cadre se lit jusqu'aux angles
            .semantics { contentDescription = lvDescription }
            .pointerInput(ui.connected, onLongPress != null) {
                if (ui.connected) detectStrictTap(
                    onTap = { o -> latestTap(o.x / size.width, o.y / size.height) },
                    onLongPress = onLongPress?.let { lp -> { o -> lp(o.x / size.width, o.y / size.height) } },
                )
            },
    ) {
        if (frame != null) {
            Image(frame, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            ui.overlay?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        } else if (ui.status !is ControllerState.Reconnecting) {
            Text(stringResource(if (ui.liveViewOn) R.string.lv_starting else R.string.lv_paused),
                Modifier.align(Alignment.Center), color = Color.Gray)
        }
        val focus = ui.focus
        val servo = Focus.snapshot(ui.properties).servo
        Canvas(Modifier.fillMaxSize()) {
            val line = Color.White.copy(alpha = 0.18f)
            if (grid) for (k in 1..2) {
                drawLine(line, Offset(size.width * k / 3, 0f), Offset(size.width * k / 3, size.height), 1f)
                drawLine(line, Offset(0f, size.height * k / 3), Offset(size.width, size.height * k / 3), 1f)
            }
            val markColor = focus?.let { when (it.state) { FocusState.PENDING -> Color.White; FocusState.OK -> OkGreen; FocusState.FAILED -> ErrorRed } }
            val af = ui.af
            if (af != null && servo != AfServo.MANUAL) {
                // Zone AF du boîtier : ambre pendant la recherche, verte quand le suivi tient (AF-C), sinon blanche
                val color = when {
                    af.driving -> Amber
                    markColor != null -> markColor
                    servo == AfServo.CONTINUOUS || servo == AfServo.FULL_TIME -> OkGreen
                    else -> Color.White
                }
                val w = maxOf(af.w * size.width, 28.dp.toPx()); val h = maxOf(af.h * size.height, 28.dp.toPx())
                val x = af.cx * size.width - w / 2; val y = af.cy * size.height - h / 2
                val r = 3.dp.toPx()
                drawRoundRect(color, Offset(x, y), Size(w, h), androidx.compose.ui.geometry.CornerRadius(r, r), style = Stroke(1.5.dp.toPx()))
            } else if (focus != null && markColor != null) {
                val side = 44.dp.toPx()
                drawRoundRect(markColor, Offset(focus.nx * size.width - side / 2, focus.ny * size.height - side / 2), Size(side, side),
                    androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = Stroke(1.5.dp.toPx()))
            }
        }
        ui.histogram?.takeIf { frame != null && histogram }?.let { HistogramView(it, Modifier.align(Alignment.TopEnd).padding(top = histogramTop, end = 8.dp)) }
        (ui.status as? ControllerState.Reconnecting)?.let { st ->
            Glass(Modifier.align(Alignment.Center).padding(horizontal = 24.dp), shape = MaterialTheme.shapes.large) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Amber)
                    if (st.standby) {
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(stringResource(R.string.lv_standby), style = MaterialTheme.typography.bodyMedium)
                            Text(stringResource(R.string.lv_standby_tip), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Text(stringResource(R.string.lv_reconnecting), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

/**
 * Toucher strict : la mise au point ne part que d'un appui bref et immobile. Tout glissement (molette fantôme,
 * panneau), même consommé par un autre geste, l'annule, comme un appui servi par un bouton posé sur l'image ;
 * un appui long immobile appelle [onLongPress].
 */
internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectStrictTap(onTap: (Offset) -> Unit, onLongPress: ((Offset) -> Unit)?) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val slop = viewConfiguration.touchSlop
        var moved = false
        val up: androidx.compose.ui.input.pointer.PointerInputChange? = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var result: androidx.compose.ui.input.pointer.PointerInputChange? = null
            while (result == null) {
                val e = awaitPointerEvent()
                val c = e.changes.firstOrNull { it.id == down.id }
                if (c == null || e.changes.size > 1 || (c.position - down.position).getDistance() > slop) { moved = true; return@withTimeoutOrNull null }
                if (!c.pressed) {
                    if (c.isConsumed) { moved = true; return@withTimeoutOrNull null }   // relâcher déjà servi (bouton posé sur l'image)
                    result = c
                }
            }
            result
        }
        when {
            up != null -> { up.consume(); onTap(down.position) }
            !moved && onLongPress != null -> {
                onLongPress(down.position)
                // L'appui long est servi : le reste du geste est absorbé
                do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
            }
        }
    }
}

/** Bouton partagé du niveau d'interface (Simple, Avancé, Pro) : libellé et menu. */
@Composable
internal fun LevelButton(level: UiLevel, onPick: (UiLevel) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Surface(onClick = { open = true }, shape = CircleShape, color = Graphite.highest, modifier = Modifier.height(48.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(level.label), style = MaterialTheme.typography.labelLarge)
                Icon(ZIcons.ChevronDown, null, Modifier.padding(start = 4.dp).size(20.dp))
            }
        }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large, containerColor = Graphite.high) {
            UiLevel.entries.forEach { l ->
                DropdownMenuItem(
                    text = { Text(stringResource(l.label), style = MaterialTheme.typography.titleSmall, color = if (l == level) Amber else MaterialTheme.colorScheme.onSurface) },
                    onClick = { open = false; if (l != level) onPick(l) },
                    leadingIcon = { if (l == level) Icon(ZIcons.Check, null, tint = Amber) else Spacer(Modifier.size(24.dp)) },
                )
            }
        }
    }
}

/** Histogramme de luminance (blanc) et des trois couches, part écrêtée en rouge. */
@Composable
private fun HistogramView(h: Histogram, modifier: Modifier) {
    val histDescription = stringResource(R.string.histogram)
    Glass(modifier, shape = RoundedCornerShape(2.dp), veil = 0.3f) {
        Column(Modifier.padding(2.dp)) {
            Canvas(Modifier.size(112.dp, 48.dp).semantics { contentDescription = histDescription }) {
                val peak = (1..254).maxOf { maxOf(h.luma[it], h.r[it], h.g[it], h.b[it]) }.coerceAtLeast(1)
                fun curve(bins: IntArray, color: Color) {
                    val path = Path().apply {
                        moveTo(0f, size.height)
                        // Échelle racine carrée : une teinte unie très présente n'écrase pas le reste
                        for (i in 0..255) lineTo(i * size.width / 255, size.height - kotlin.math.sqrt((bins[i].toFloat() / peak).coerceAtMost(1f)) * size.height)
                        lineTo(size.width, size.height); close()
                    }
                    drawPath(path, color)
                }
                curve(h.r, Color.Red.copy(alpha = 0.35f)); curve(h.g, Color.Green.copy(alpha = 0.35f)); curve(h.b, Color.Blue.copy(alpha = 0.45f))
                curve(h.luma, Color.White.copy(alpha = 0.6f))
            }
            if (h.clippedHigh > 0.01f) Text(stringResource(R.string.clipped, (h.clippedHigh * 100).toInt()), color = ErrorRed, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Résumé d'exposition : « A · f/4 · 1/125 · ISO 100 · ±0 ». */
fun exposureSummary(ui: CameraUi): String =
    listOfNotNull(Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, ui.shutterCode, Prop.EXPOSURE_INDEX, Prop.EXPOSURE_BIAS_COMPENSATION)
        .mapNotNull { code -> ui.properties[code]?.let { PropFormat.format(code, it.current) } }
        .joinToString(" · ")

/**
 * Suggestion d'exposition d'après l'histogramme : −1 hautes lumières brûlées (baisser), +1 ombres bouchées
 * sans hautes lumières écrêtées (monter), null sinon.
 */
fun exposureHint(h: Histogram?): Int? = when {
    h == null -> null
    h.clippedHigh > 0.04f -> -1
    h.clippedLow > 0.15f && h.clippedHigh < 0.005f -> +1
    else -> null
}
