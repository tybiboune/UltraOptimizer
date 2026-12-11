package dev.zremote.app.ui

import dev.zremote.app.LookGpu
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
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
import androidx.compose.runtime.mutableFloatStateOf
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
import dev.zremote.camera.Loupe
import androidx.compose.ui.draw.clipToBounds
import dev.zremote.camera.PeakingLevel
import dev.zremote.camera.AdviceLever
import dev.zremote.camera.AdviceReason
import dev.zremote.camera.ExposureAdvice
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
        Box(Modifier.fillMaxSize().consumeWindowInsets(pad)) {
            ImmersiveCamera(ui, actions, glass)
            // Pinceau lumineux : plein écran, par-dessus la prise de vue
            ui.lightPaint?.let { LightPaintLayer(it, ui, actions) }
            SleepingView(ui, actions)
            TimerCountdown(ui)
            SeriesVeil(ui)
        }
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
            ZButton(stringResource(R.string.ok), { show = false }, Modifier.padding(6.dp))
        }
    }
}

/**
 * État de la liaison, batterie et sortie : une ligne de texte posée sur la visée, sans pastille.
 * Quitter demande confirmation (un appui malheureux ne coupe pas la séance).
 */
@Composable
internal fun TopBar(ui: CameraUi, actions: CameraActions, extra: (@Composable () -> Unit)? = null) {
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
        Text(text, Modifier.weight(1f, fill = extra == null), maxLines = 1, overflow = TextOverflow.Ellipsis, style = line)   // prend la place libre : batterie et Quitter au bord droit
        if (extra != null) Box(Modifier.weight(1f)) { extra() }   // pastille du look, juste après le nom du boîtier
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
    if (confirm) ZConfirm(stringResource(R.string.disconnect_confirm), stringResource(R.string.disconnect_action), { confirm = false; actions.disconnect() },
        { confirm = false }, stringResource(R.string.cancel_action), danger = true)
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

/**
 * Conseil d'exposition ([ExposureAdvisor]) : un seul à la fois, le levier adapté au mode (correction en P/A/S, ISO,
 * vitesse ou ouverture en M), appliqué d'un geste.
 */
@Composable
internal fun ExposureHint(ui: CameraUi, actions: CameraActions) {
    val advice = ui.advice
    var dismissed by rememberSaveable { mutableStateOf<String?>(null) }
    var shown by remember { mutableStateOf(advice) }
    if (advice != null) shown = advice
    AnimatedVisibility(ui.connected && advice != null && dismissed != advice.key) {
        val a = shown ?: return@AnimatedVisibility
        Glass(Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = CircleShape, contentAlignment = Alignment.CenterStart) {
            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(ZIcons.Spark, null, Modifier.size(18.dp), tint = Amber)
                Text(stringResource(adviceText(a)), Modifier.weight(1f).padding(horizontal = 10.dp),
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Surface(onClick = { actions.set(a.code, a.target) }, shape = CircleShape, color = Amber,
                    contentColor = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.heightIn(min = 40.dp).testTag("advice_apply")) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.hint_apply, PropFormat.compact(a.code, a.target)),
                            Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.labelLarge)
                    }
                }
                IconButton(onClick = { dismissed = a.key }) { Icon(ZIcons.Close, stringResource(R.string.hint_dismiss), Modifier.size(18.dp)) }
            }
        }
    }
}

private fun adviceText(a: ExposureAdvice): Int = when (a.reason) {
    AdviceReason.HIGHLIGHTS -> when (a.lever) {
        AdviceLever.COMPENSATION -> R.string.advice_highlights_comp
        AdviceLever.ISO -> R.string.advice_highlights_iso
        AdviceLever.SHUTTER -> R.string.advice_highlights_shutter
        AdviceLever.APERTURE -> R.string.advice_highlights_aperture
    }
    AdviceReason.SHADOWS -> when (a.lever) {
        AdviceLever.COMPENSATION -> R.string.advice_shadows_comp
        AdviceLever.ISO -> R.string.advice_shadows_iso
        AdviceLever.SHUTTER -> R.string.advice_shadows_shutter
        AdviceLever.APERTURE -> R.string.advice_shadows_aperture
    }
    AdviceReason.SHAKE -> R.string.advice_shake_iso
    AdviceReason.NOISE -> R.string.advice_noise_iso
}

@Composable
internal fun LiveViewPanel(
    ui: CameraUi, onTap: (Float, Float) -> Unit, glass: GlassBackdrop,
    histogramTop: androidx.compose.ui.unit.Dp = 8.dp,
    grid: GridKind = GridKind.THIRDS,
    histogram: Boolean = ui.assists.histogram,
    /** Rideau avant · après (l'original à gauche), quand un look agit. */
    compare: Boolean = false,
    /** Hauteur réservée en haut de l'image (barre d'état posée dessus) : les étiquettes du rideau passent dessous. */
    tagsTop: androidx.compose.ui.unit.Dp = 8.dp,
    /** Actions de la double exposition et du déclencheur auto, quand ils sont en cours ([CameraUi.dexp], [CameraUi.auto]). */
    dexpActions: CameraActions? = null,
    /** Loupe de mise au point : pincement, glisser, bague ; [doubleTap] : deux touchers l'ouvrent à 100 % (sinon le toucher déclenche). */
    loupeActions: CameraActions? = null,
    doubleTap: Boolean = false,
) {
    val frame = ui.frame
    val original = ui.original
    // Visée dessinée directement par le GPU (TextureView) ; sinon images Compose (tests, GPU absent)
    val direct = LookGpu.available
    var holding by remember { mutableStateOf(false) }               // appui long : l'original tant que le doigt reste
    var split by rememberSaveable { mutableFloatStateOf(0.5f) }
    var widthPx by remember { mutableIntStateOf(1) }
    val lvDescription = stringResource(R.string.lv_description)
    val aspect = frame?.let { it.width.toFloat() / it.height } ?: (3f / 2f)
    val latestTap by androidx.compose.runtime.rememberUpdatedState(onTap)   // le geste garde le dernier comportement demandé
    val latestLoupe by androidx.compose.runtime.rememberUpdatedState(loupeActions)
    val latestLoupeUi by androidx.compose.runtime.rememberUpdatedState(ui.loupe)
    val latestDouble by androidx.compose.runtime.rememberUpdatedState(doubleTap)
    Box(
        Modifier.aspectRatio(aspect)
            .onGloballyPositioned { c -> glass.origin?.takeIf { it.isAttached }?.let { o -> glass.imageRect = Rect(o.localPositionOf(c, Offset.Zero), c.size.toSize()) } }
            .background(Graphite.low)   // coins droits : le cadre se lit jusqu'aux angles
            .clipToBounds()             // loupe du téléphone : l'image agrandie reste dans le cadre
            .semantics { contentDescription = lvDescription }
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(original != null) {
                if (original != null) awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = viewConfiguration.touchSlop
                    // Immobile au-delà du délai d'appui long : on montre l'original jusqu'au relâcher
                    val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            if (c == null || !c.pressed || (c.position - down.position).getDistance() > slop) break
                        }
                        true
                    }
                    if (ended == null) {
                        holding = true
                        try { do { val e = awaitPointerEvent() } while (e.changes.any { it.pressed }) } finally { holding = false }
                    }
                }
            }
            .pointerInput(ui.connected, loupeActions != null) {
                if (ui.connected && loupeActions != null) detectLoupeGestures(
                    open = { latestLoupeUi != null }, onZoom = { latestLoupe?.loupeZoom(it) }, onPan = { dx, dy -> latestLoupe?.loupePan(dx, dy) })
            }
            .pointerInput(ui.connected) {
                if (ui.connected) {
                    var last: Pair<Long, Offset>? = null
                    detectStrictTap { o ->
                        var nx = o.x / size.width
                        var ny = o.y / size.height
                        // Loupe du téléphone : le point touché ramené à l'image entière
                        latestLoupeUi?.takeIf { it.phone }?.let { l ->
                            Loupe.toImage(nx, ny, l.cx, l.cy, Loupe.phoneScale(l.level)).let { (x, y) -> nx = x; ny = y }
                        }
                        val now = android.os.SystemClock.uptimeMillis()
                        val prev = last
                        val acts = latestLoupe
                        if (acts != null && latestDouble && prev != null && now - prev.first < viewConfiguration.doubleTapTimeoutMillis
                            && (o - prev.second).getDistance() < 48.dp.toPx()) {
                            last = null
                            acts.loupeToggle(nx, ny)
                        } else {
                            last = now to o
                            latestTap(nx, ny)
                        }
                    }
                }
            },
    ) {
        if (frame != null) {
            Box(Modifier.fillMaxSize().phoneLoupe(ui.loupe)) {
                if (direct) {
                    GlLiveView(Modifier.fillMaxSize())
                    val curtain = when { original == null -> -1f; holding -> 2f; compare -> split; else -> -1f }
                    SideEffect { LookGpu.view(curtain) }
                } else Image(if (holding && original != null) original else frame, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                ui.overlay?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
            }
            if (original != null && (holding || compare)) {
                if (!holding) {
                    // Rideau : l'original à gauche du trait, le look à droite ; le trait se fait glisser (GPU : dans le shader)
                    if (!direct) Image(original, null, Modifier.fillMaxSize().drawWithContent {
                        clipRect(right = size.width * split) { this@drawWithContent.drawContent() }
                    }, contentScale = ContentScale.FillBounds)
                    Box(Modifier.fillMaxHeight().width(44.dp)
                        .offset { IntOffset((split * widthPx - 22.dp.toPx()).roundToInt(), 0) }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { ch, d -> ch.consume(); split = (split + d / widthPx).coerceIn(0.05f, 0.95f) }
                        }.testTag("curtain"), contentAlignment = Alignment.Center) {
                        Box(Modifier.fillMaxHeight().width(1.5.dp).background(Color.White.copy(alpha = 0.85f)))
                        Box(Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).border(1.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                            Text("⇔", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                val tag = MaterialTheme.typography.labelSmall.copy(shadow = Shadow(Color.Black, blurRadius = 4f))
                Text(stringResource(R.string.look_original_tag), Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = tagsTop), color = Color.White, style = tag)
                if (!holding) Text(lookLabel(ui.looks), Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = tagsTop), color = Amber, style = tag)
            }
            if (ui.dexp != null && dexpActions != null) DoubleExposureLayer(ui.dexp, dexpActions)
            if (ui.auto != null && dexpActions != null) AutoTriggerLayer(ui.auto, dexpActions)
            if (ui.stackRange != null && dexpActions != null) StackRangeLayer(ui.stackRange, dexpActions)
            // Réglage prêt en place (bloc 10.6), tant qu'aucun réglage n'a changé
            ui.readyBadge?.let { name ->
                Glass(Modifier.align(Alignment.TopCenter).padding(top = tagsTop), shape = CircleShape, veil = 0.5f) {
                    Text(name, Modifier.padding(horizontal = 10.dp, vertical = 3.dp).testTag("ready-badge"), color = Amber, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
            if (ui.loupe != null && loupeActions != null) LoupeLayer(ui, ui.loupe, loupeActions, tagsTop)
        } else if (ui.status !is ControllerState.Reconnecting) {
            Text(stringResource(if (ui.liveViewOn) R.string.lv_starting else R.string.lv_paused),
                Modifier.align(Alignment.Center), color = Color.Gray)
        }
        val focus = ui.focus
        val servo = Focus.snapshot(ui.properties).servo
        Canvas(Modifier.fillMaxSize()) {
            val line = Color.White.copy(alpha = 0.18f)
            when (grid) {
                GridKind.OFF -> Unit
                GridKind.DIAGONALS -> {
                    drawLine(line, Offset.Zero, Offset(size.width, size.height), 1f)
                    drawLine(line, Offset(size.width, 0f), Offset(0f, size.height), 1f)
                }
                else -> {
                    val n = if (grid == GridKind.FOUR) 4 else 3
                    for (k in 1 until n) {
                        drawLine(line, Offset(size.width * k / n, 0f), Offset(size.width * k / n, size.height), 1f)
                        drawLine(line, Offset(0f, size.height * k / n), Offset(size.width, size.height * k / n), 1f)
                    }
                }
            }
            val markColor = focus?.let { when (it.state) { FocusState.PENDING -> Color.White; FocusState.OK, FocusState.TRACKING -> OkGreen; FocusState.FAILED -> ErrorRed } }
            val af = ui.af
            // Loupe ouverte : l'image elle-même montre la zone vérifiée, pas de cadre AF par-dessus
            if (af != null && servo != AfServo.MANUAL && ui.loupe == null) {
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
            } else if (focus != null && markColor != null && ui.loupe == null) {
                val side = 44.dp.toPx()
                drawRoundRect(markColor, Offset(focus.nx * size.width - side / 2, focus.ny * size.height - side / 2), Size(side, side),
                    androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = Stroke(1.5.dp.toPx()))
            }
            // Sujet suivi par l'appli : coins ambrés autour de lui
            if (focus?.state == FocusState.TRACKING) {
                val half = 30.dp.toPx(); val arm = 10.dp.toPx(); val sw = 2.dp.toPx()
                val cx = focus.nx * size.width; val cy = focus.ny * size.height
                for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) {
                    val c = Offset(cx + sx * half, cy + sy * half)
                    drawLine(Amber, c, Offset(c.x - sx * arm, c.y), sw)
                    drawLine(Amber, c, Offset(c.x, c.y - sy * arm), sw)
                }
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
 * Toucher strict : la mise au point ne part que d'un appui bref et immobile. Tout glissement, même consommé par un
 * autre geste, l'annule, comme un appui servi par un bouton posé sur l'image ; un appui long ne fait rien.
 */
internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectStrictTap(onTap: (Offset) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val slop = viewConfiguration.touchSlop
        val up: androidx.compose.ui.input.pointer.PointerInputChange? = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var result: androidx.compose.ui.input.pointer.PointerInputChange? = null
            while (result == null) {
                val e = awaitPointerEvent()
                val c = e.changes.firstOrNull { it.id == down.id }
                if (c == null || e.changes.size > 1 || (c.position - down.position).getDistance() > slop) return@withTimeoutOrNull null
                if (!c.pressed) {
                    if (c.isConsumed) return@withTimeoutOrNull null   // relâcher déjà servi (bouton posé sur l'image)
                    result = c
                }
            }
            result
        }
        if (up != null) { up.consume(); onTap(down.position) }
    }
}

/** Histogramme de luminance (blanc) et des trois couches, part écrêtée en rouge. */
@Composable
internal fun HistogramView(h: Histogram, modifier: Modifier) {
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

/**
 * Surface de visée où le GPU dessine directement ([LookGpu.attach]) : pas de relecture ni de copie en image Compose,
 * rendu à la taille de l'écran (téléphone ou tablette).
 */
@Composable
private fun GlLiveView(modifier: Modifier) {
    androidx.compose.ui.viewinterop.AndroidView(factory = { ctx ->
        android.view.TextureView(ctx).apply {
            isOpaque = true
            surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) = LookGpu.attach(st, w, h)
                override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) = LookGpu.resize(w, h)
                override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean { LookGpu.detach(st); return true }
                override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
            }
        }
    }, modifier = modifier.testTag("gl-live"))
}
