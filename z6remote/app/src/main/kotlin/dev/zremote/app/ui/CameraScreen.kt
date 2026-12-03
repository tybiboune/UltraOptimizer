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
 * Visée « instrument expressif » : image en tête sur un fond d'ambiance, commandes en verre dépoli posées
 * dessus (état, mise au point, exposition), molette de réglage et barre d'outils flottante au pouce.
 */
@Composable
fun CameraScreen(
    ui: CameraUi,
    actions: CameraActions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    toolsOpen: Boolean = false,
) {
    var showTools by rememberSaveable { mutableStateOf(toolsOpen) }
    var showFocus by rememberSaveable { mutableStateOf(false) }
    // Réglage confié à la molette (Avancé et Pro)
    var selected by rememberSaveable { mutableIntStateOf(Prop.F_NUMBER) }
    val glass = remember { GlassBackdrop() }
    SideEffect { glass.image = ui.frame }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        // Plein écran : l'image bord à bord, les réglages dans un panneau à tirer vers le haut
        if (ui.immersive) { ImmersiveCamera(ui, actions, glass, selected) { selected = it }; return@Scaffold }
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val wide = maxWidth >= 720.dp && maxWidth > maxHeight
            val viewer: @Composable (Modifier) -> Unit = { m ->
                Viewer(ui, actions, glass, selected, { selected = it }, { showFocus = true }, wide, m)
            }
            val controls: @Composable () -> Unit = {
                SequenceBanner(ui.sequence, actions)
                if (ui.level == UiLevel.SIMPLE) ScenePanel(ui, actions) else ExposurePanel(ui, selected, { selected = it }, actions)
                BottomToolbar(ui, actions, onTools = { showTools = true })
            }
            if (wide) {
                // Tablette ou téléphone à l'horizontale : visée à gauche, commandes à droite
                Row(Modifier.fillMaxSize()) {
                    viewer(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.width(400.dp).fillMaxHeight()) {
                        Spacer(Modifier.weight(1f))
                        controls()
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    viewer(Modifier.weight(1f).fillMaxWidth())
                    controls()
                }
            }
        }
    }
    if (showTools) ToolsSheet(ui, actions, onDismiss = { showTools = false })
    if (showFocus) FocusSheet(ui, actions, onDismiss = { showFocus = false })
}

@Composable
private fun Viewer(
    ui: CameraUi, actions: CameraActions, glass: GlassBackdrop, selected: Int, onSelect: (Int) -> Unit,
    onFocus: () -> Unit, wide: Boolean, modifier: Modifier,
) {
    var demoHint by rememberSaveable { mutableStateOf(true) }
    val shape = if (wide) RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp) else RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
    CompositionLocalProvider(LocalGlass provides glass) {
        Box(modifier.clip(shape).onGloballyPositioned { glass.origin = it }) {
            AmbientBackdrop(ui.frame, Modifier.fillMaxSize())
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TopBar(ui, actions)
                ui.studio?.let { StudioLine(it) }
                ChipsRow(ui, actions, onFocus)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    LiveViewPanel(ui, actions::focusAt, glass, onExpand = { actions.setImmersive(true) })
                    if (ui.demo && demoHint && ui.connected) {
                        Glass(Modifier.align(Alignment.BottomCenter).padding(8.dp), shape = MaterialTheme.shapes.large) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.demo_focus_hint), Modifier.weight(1f).padding(start = 14.dp, top = 10.dp, bottom = 10.dp),
                                    style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { demoHint = false }) { Text(stringResource(R.string.ok), color = Amber) }
                            }
                        }
                    }
                }
                ExposureHint(ui, actions)
                ExposureGroup(ui, if (ui.level.advanced) selected else null, if (ui.level.advanced) onSelect else null)
            }
        }
    }
}

/** État de la liaison, batterie, pause de la visée et sortie, en pastilles de verre. */
@Composable
internal fun TopBar(ui: CameraUi, actions: CameraActions, immersive: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val (dot, text) = when (val s = ui.status) {
            is ControllerState.Connected -> OkGreen to s.info.model
            is ControllerState.Reconnecting -> Amber to
                if (s.standby) stringResource(R.string.status_standby) else stringResource(R.string.status_reconnecting, s.attempt, s.maxAttempts)
            is ControllerState.Connecting -> Amber to stringResource(R.string.status_connecting)
            is ControllerState.Failed -> ErrorRed to stringResource(R.string.status_lost)
            ControllerState.Idle -> Color.Gray to stringResource(R.string.status_disconnected)
        }
        Glass((if (immersive) Modifier else Modifier.weight(1f, fill = false)).heightIn(min = 40.dp), shape = CircleShape, contentAlignment = Alignment.CenterStart) {
            Row(Modifier.padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                // Point d'état : halo discret autour d'un cœur plein
                Box(Modifier.size(14.dp).clip(CircleShape).background(dot.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
                }
                Text(text, Modifier.padding(start = 8.dp, end = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall)
                if (ui.usb) Icon(ZIcons.Usb, stringResource(R.string.link_usb), Modifier.size(16.dp), tint = Amber)
                ui.recordingSince?.let { since ->
                    val elapsed by produceState(0L, since) { while (true) { value = (System.currentTimeMillis() - since) / 1000; delay(500) } }
                    Box(Modifier.padding(start = 8.dp).size(7.dp).clip(CircleShape).background(ErrorRed))
                    Text(String.format(Locale.ROOT, "REC %02d:%02d", elapsed / 60, elapsed % 60), Modifier.padding(start = 5.dp),
                        color = Color(0xFFFFC9C4), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                }
            }
        }
        Spacer(Modifier.weight(if (immersive) 1f else 0.01f))
        ui.properties[Prop.BATTERY_LEVEL]?.let { d ->
            val value = PropFormat.format(Prop.BATTERY_LEVEL, d.current)
            val label = stringResource(R.string.battery, value)
            Glass(Modifier.height(40.dp).semantics(mergeDescendants = true) { contentDescription = label }, shape = CircleShape, contentAlignment = Alignment.Center) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    BatteryGauge((d.current as? dev.zremote.ptp.PtpValue.Num)?.value?.toInt(), MaterialTheme.colorScheme.onSurface)
                    Text(value, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge.copy(fontFamily = ValueFont))
                }
            }
        }
        if (immersive) {
            GlassIcon(ZIcons.Collapse, stringResource(R.string.view_exit_fullscreen)) { actions.setImmersive(false) }
        } else {
            GlassIcon(if (ui.liveViewOn) ZIcons.Pause else ZIcons.Play, stringResource(if (ui.liveViewOn) R.string.lv_pause else R.string.lv_resume), actions::toggleLiveView)
            GlassIcon(ZIcons.Power, stringResource(R.string.quit), actions::disconnect)
        }
    }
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

/** Séquence en cours (progression, arrêt) ou terminée (résumé à fermer). */
@Composable
private fun SequenceBanner(seq: SequenceStatus, actions: CameraActions) {
    when (seq) {
        SequenceStatus.Idle -> Unit
        is SequenceStatus.Running -> Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(seq.title, style = MaterialTheme.typography.titleSmall)
                        Text(seq.detail, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = actions::cancelSequence) { Text(stringResource(R.string.stop)) }
                }
                val f = seq.fraction
                if (f != null) LinearProgressIndicator(progress = { f }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        is SequenceStatus.Finished -> Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sequence_result, seq.title, seq.summary), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = if (seq.ok) MaterialTheme.colorScheme.onSurface else ErrorRed)
                TextButton(onClick = actions::dismissSequence) { Text(stringResource(R.string.ok)) }
            }
        }
    }
}

@Composable
internal fun LiveViewPanel(
    ui: CameraUi, onTap: (Float, Float) -> Unit, glass: GlassBackdrop,
    onExpand: (() -> Unit)? = null, histogramTop: androidx.compose.ui.unit.Dp = 8.dp,
    onLongPress: ((Float, Float) -> Unit)? = null,
) {
    val frame = ui.frame
    val lvDescription = stringResource(R.string.lv_description)
    val aspect = frame?.let { it.width.toFloat() / it.height } ?: (3f / 2f)
    Box(
        Modifier.aspectRatio(aspect)
            .onGloballyPositioned { c -> glass.origin?.takeIf { it.isAttached }?.let { o -> glass.imageRect = Rect(o.localPositionOf(c, Offset.Zero), c.size.toSize()) } }
            .clip(MaterialTheme.shapes.large)
            .background(Graphite.low)
            .semantics { contentDescription = lvDescription }
            .pointerInput(ui.connected, onLongPress != null) {
                if (ui.connected) detectStrictTap(
                    onTap = { o -> onTap(o.x / size.width, o.y / size.height) },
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
            val grid = Color.White.copy(alpha = 0.18f)
            for (k in 1..2) {
                drawLine(grid, Offset(size.width * k / 3, 0f), Offset(size.width * k / 3, size.height), 1f)
                drawLine(grid, Offset(0f, size.height * k / 3), Offset(size.width, size.height * k / 3), 1f)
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
                val r = minOf(w, h) / 4
                drawRoundRect(color, Offset(x, y), Size(w, h), androidx.compose.ui.geometry.CornerRadius(r, r), style = Stroke(2.5.dp.toPx()))
                drawRoundRect(color.copy(alpha = 0.16f), Offset(x - 4.dp.toPx(), y - 4.dp.toPx()), Size(w + 8.dp.toPx(), h + 8.dp.toPx()),
                    androidx.compose.ui.geometry.CornerRadius(r + 4.dp.toPx()), style = Stroke(4.dp.toPx()))
            } else if (focus != null && markColor != null) {
                val side = 64.dp.toPx()
                drawRoundRect(markColor, Offset(focus.nx * size.width - side / 2, focus.ny * size.height - side / 2), Size(side, side),
                    androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()), style = Stroke(2.5.dp.toPx()))
            }
        }
        if (frame != null && ui.liveViewOn && ui.fps > 0) {
            Glass(Modifier.align(Alignment.BottomEnd).padding(8.dp), shape = CircleShape) {
                Text(stringResource(R.string.fps, ui.fps.roundToInt()), Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = ValueFont))
            }
        }
        ui.lastCaptureMs?.takeIf { frame != null && !ui.level.advanced }?.let {
            Glass(Modifier.align(Alignment.BottomStart).padding(8.dp), shape = CircleShape) {
                Text(stringResource(R.string.last_capture, it.toInt()), Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
            }
        }
        ui.histogram?.takeIf { frame != null && ui.assists.histogram }?.let { HistogramView(it, Modifier.align(Alignment.TopEnd).padding(top = histogramTop, end = 8.dp)) }
        if (onExpand != null) {
            Glass(Modifier.align(Alignment.TopStart).padding(8.dp).size(40.dp), shape = CircleShape, onClick = onExpand, contentAlignment = Alignment.Center) {
                Icon(ZIcons.Expand, stringResource(R.string.view_fullscreen), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
        }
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

/** Barre d'outils flottante au pouce : galerie, niveau d'interface, outils ; le déclencheur à côté. */
@Composable
private fun BottomToolbar(ui: CameraUi, actions: CameraActions, onTools: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(Modifier.weight(1f).height(72.dp), shape = CircleShape, color = Graphite.mid) {
            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                val pending = ui.pendingTransfers.takeIf { it > 0 }
                val galleryLabel = stringResource(R.string.gallery)
                Box {
                    Surface(onClick = actions::openGallery, enabled = ui.connected, shape = RoundedCornerShape(18.dp), color = Graphite.highest,
                        modifier = Modifier.size(52.dp).semantics { contentDescription = galleryLabel }) {
                        Box(contentAlignment = Alignment.Center) { Icon(ZIcons.Gallery, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (ui.connected) 1f else 0.4f)) }
                    }
                    if (pending != null) {
                        Surface(color = Amber, contentColor = MaterialTheme.colorScheme.onPrimary, shape = CircleShape,
                            modifier = Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-5).dp)) {
                            Text("$pending", Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelMedium.copy(fontFamily = ValueFont))
                        }
                    }
                }
                LevelButton(ui.level, actions::setLevel)
                IconButton(onClick = onTools, modifier = Modifier.size(48.dp)) {
                    Icon(ZIcons.Tools, stringResource(R.string.tools), Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        Shutter(ui, actions)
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

/** Déclencheur festonné (forme Material 3 Expressive) qui s'arrondit à l'appui ; ambre au repos, blanc pendant la prise. */
@Composable
internal fun Shutter(ui: CameraUi, actions: CameraActions, size: androidx.compose.ui.unit.Dp = 92.dp) {
    val haptic = LocalHapticFeedback.current
    val shutterDescription = stringResource(R.string.shutter)
    val enabled = ui.connected && !ui.capturing && !ui.sequenceRunning
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val depth by animateFloatAsState(if (pressed || ui.capturing) 0f else 0.075f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium), label = "shutterShape")
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, tween(120), label = "shutterScale")
    val color by animateColorAsState(
        when { ui.capturing -> Color.White; ui.recordingSince != null -> ErrorRed; enabled -> Amber; else -> Graphite.highest }, tween(160), label = "shutterColor",
    )
    Surface(
        onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); actions.capture() },
        enabled = enabled,
        shape = ScallopShape(depth = depth),
        color = color,
        interactionSource = interaction,
        modifier = Modifier.size(size).scale(scale).semantics { contentDescription = shutterDescription },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(34.dp).border(2.5.dp, if (enabled || ui.capturing) Color(0xFF1A1406) else Graphite.line, CircleShape))
        }
    }
}

/** Histogramme de luminance (blanc) et des trois couches, part écrêtée en rouge. */
@Composable
private fun HistogramView(h: Histogram, modifier: Modifier) {
    val histDescription = stringResource(R.string.histogram)
    Glass(modifier, shape = MaterialTheme.shapes.small) {
        Column(Modifier.padding(6.dp)) {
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
