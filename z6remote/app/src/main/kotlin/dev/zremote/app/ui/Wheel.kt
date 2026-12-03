package dev.zremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zremote.app.R
import dev.zremote.camera.Focus
import dev.zremote.camera.PeakingLevel
import dev.zremote.camera.PropFormat
import dev.zremote.camera.Scenes
import dev.zremote.camera.allowedValues
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/** Rayon extérieur de la roue. */
internal val WheelRadius = 156.dp
private val WheelInner = 82.dp
/** Écart angulaire entre deux valeurs voisines sur la bague, et rotation du doigt pour un cran. */
private const val STEP_DEG = 30f

/** Élément de la roue : groupe (ouvre une couronne), molette d'un réglage, ou action. */
internal sealed class WheelNode(val key: String, val label: String, val value: String?, val icon: ImageVector?)

internal class WheelGroup(key: String, label: String, value: String?, icon: ImageVector?, val children: List<WheelNode>) : WheelNode(key, label, value, icon)

internal class WheelDial(key: String, label: String, value: String?, val code: Int) : WheelNode(key, label, value, null)

/** [keepOpen] : bascule (aides, Photo · Vidéo) ; sinon la roue se referme après l'action. */
internal class WheelAction(
    key: String, label: String, value: String?, icon: ImageVector? = null,
    val selected: Boolean = false, val keepOpen: Boolean = false, val run: () -> Unit,
) : WheelNode(key, label, value, icon)

/**
 * Contenu de la roue, filtré par le niveau d'interface :
 *  Simple — scènes, luminosité (correction), AF, déclenchement ;
 *  Avancé — + ouverture, vitesse, ISO, balance des blancs, mode (s'il se règle à distance), aides ;
 *  Pro — + fausses couleurs et LUT, Photo · Vidéo.
 * « Plus » ouvre le panneau complet.
 */
@Composable
internal fun wheelRoot(ui: CameraUi, actions: CameraActions, video: Boolean, onVideo: (Boolean) -> Unit, onAll: () -> Unit): WheelGroup {
    val props = ui.properties
    val advanced = ui.level.advanced
    val pro = ui.level == UiLevel.PRO
    val items = mutableListOf<WheelNode>()
    items += WheelGroup("scenes", stringResource(R.string.wheel_scenes), null, ZIcons.SceneAuto,
        Scenes.all.map { s -> WheelAction("scene_${s.id}", s.name, null, ZIcons.scene(s.id)) { actions.applyScene(s) } })
    fun dial(code: Int?, label: String) {
        val d = code?.let { props[it] }?.takeIf { it.writable && !it.allowedValues().isNullOrEmpty() } ?: return
        items += WheelDial("p_$code", label, PropFormat.compact(d.code, d.current), d.code)
    }
    if (advanced) {
        dial(Prop.EXPOSURE_PROGRAM_MODE, stringResource(R.string.wheel_mode))
        dial(Prop.F_NUMBER, stringResource(R.string.wheel_aperture))
        dial(ui.shutterCode, stringResource(R.string.wheel_shutter))
        dial(Prop.EXPOSURE_INDEX, "ISO")
    }
    dial(Prop.EXPOSURE_BIAS_COMPENSATION, stringResource(R.string.chip_ev))
    if (advanced) dial(Prop.WHITE_BALANCE, stringResource(R.string.chip_wb))
    // Mise au point : mode, zone, sujet, AF immédiat
    val snap = Focus.snapshot(props)
    val af = mutableListOf<WheelNode>()
    Focus.servoCode(props)?.let { sc ->
        val d = props.getValue(sc)
        if (d.writable) Focus.servoOptions(sc, d).forEach { s ->
            af += WheelAction("servo_$s", Focus.servoLabel(s), null, selected = s == snap.servo, keepOpen = true) { actions.setServo(s) }
        }
    }
    if (advanced) {
        props[NikonProp.AF_AREA_MODE]?.takeIf { it.writable }?.let { d ->
            af += WheelGroup("area", stringResource(R.string.wheel_area), snap.area?.let(Focus::areaLabel), null,
                Focus.areaOptions(d).map { a -> WheelAction("area_$a", Focus.areaLabel(a), null, selected = a == snap.area, keepOpen = true) { actions.setAfArea(a) } })
        }
        props[NikonProp.AF_SUBJECT_DETECTION]?.takeIf { it.writable }?.let { d ->
            af += WheelGroup("subject", stringResource(R.string.wheel_subject), snap.subject?.let(Focus::subjectLabel), null,
                Focus.subjectOptions(d).map { s -> WheelAction("subject_$s", Focus.subjectLabel(s), null, selected = s == snap.subject, keepOpen = true) { actions.setSubject(s) } })
        }
    }
    af += WheelAction("af_on", "AF-ON", null, ZIcons.Focus) { actions.autofocusNow() }
    items += WheelGroup("af", "AF", snap.servo?.let(Focus::servoLabel), null, af)
    if (advanced) {
        val a = ui.assists
        val aids = mutableListOf<WheelNode>(
            WheelAction("histo", stringResource(R.string.assist_histogram), null, selected = a.histogram, keepOpen = true) { actions.setAssists(a.copy(histogram = !a.histogram)) },
            WheelAction("peaking", stringResource(R.string.assist_peaking), a.peaking?.let { when (it) { PeakingLevel.LOW -> "−"; PeakingLevel.MEDIUM -> "="; PeakingLevel.HIGH -> "+" } },
                selected = a.peaking != null, keepOpen = true) {
                actions.setAssists(a.copy(peaking = when (a.peaking) { null -> PeakingLevel.LOW; PeakingLevel.LOW -> PeakingLevel.MEDIUM; PeakingLevel.MEDIUM -> PeakingLevel.HIGH; PeakingLevel.HIGH -> null }))
            },
            WheelAction("zebra", stringResource(R.string.assist_zebra), null, selected = a.zebra, keepOpen = true) { actions.setAssists(a.copy(zebra = !a.zebra)) },
        )
        if (pro) {
            aids += WheelAction("false_color", stringResource(R.string.assist_false_color), null, selected = a.falseColor, keepOpen = true) { actions.setAssists(a.copy(falseColor = !a.falseColor, lut = false)) }
            aids += WheelAction("lut", ui.lutName ?: "LUT", null, selected = a.lut, keepOpen = true) { actions.setAssists(a.copy(lut = !a.lut, falseColor = false)) }
        }
        items += WheelGroup("aids", stringResource(R.string.wheel_assists), a.takeIf { it.any }?.let { "●" }, null, aids)
    }
    // Déclenchement : retardateur, rafale, Photo · Vidéo (Pro)
    val timer = stringResource(R.string.self_timer)
    val drive = mutableListOf<WheelNode>()
    listOf(2, 5, 10).forEach { s -> drive += WheelAction("timer_$s", timer, "$s s") { actions.startSelfTimer(s) } }
    drive += WheelAction("burst", stringResource(R.string.seq_burst), null) { actions.startBurst() }
    if (pro) {
        drive += WheelAction("photo", stringResource(R.string.mode_photo), null, selected = !video, keepOpen = true) { onVideo(false) }
        drive += WheelAction("video", stringResource(R.string.mode_video), null, selected = video, keepOpen = true) { onVideo(true) }
    }
    items += WheelGroup("drive", stringResource(R.string.wheel_drive), if (pro) stringResource(if (video) R.string.mode_video else R.string.mode_photo) else null, null, drive)
    items += WheelAction("all", stringResource(R.string.wheel_more), null, ZIcons.Tools) { onAll() }
    return WheelGroup("root", stringResource(R.string.wheel_open), null, ZIcons.Wheel, items)
}

/**
 * Roue de réglages, posée sur la visée sans la masquer (centre transparent, voile léger) :
 *  - la couronne présente les réglages ; un appui ouvre un groupe (nouvelle couronne) ou la bague d'un réglage ;
 *  - bague : tourner le doigt le long de la roue fait défiler les valeurs, cran par cran (vibration), envoi au lâcher ;
 *    toucher une valeur la choisit ;
 *  - centre : retour (ou fermeture à la racine) ; toucher hors de la roue la referme.
 * [center] : centre de la roue, en px, dans le repère de l'écran plein écran.
 */
@Composable
internal fun SettingsWheel(
    root: WheelGroup, ui: CameraUi, actions: CameraActions, center: Offset, initial: List<String>,
    onDial: (Int) -> Unit, onClose: () -> Unit,
) {
    var path by remember { mutableStateOf(initial) }
    val nodes = remember(root, path) { resolve(root, path) }
    val node = nodes.last()
    val back: () -> Unit = { if (nodes.size > 1) path = path.take(nodes.size - 2) else onClose() }
    BackHandler(onBack = back)
    LaunchedEffect(node.key) { (node as? WheelDial)?.let { onDial(it.code) } }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 600f)) }
    val haptic = LocalHapticFeedback.current
    val closeLabel = stringResource(R.string.close)
    Box(
        Modifier.fillMaxSize().testTag("wheel").background(Color.Black.copy(alpha = 0.28f * appear.value))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = closeLabel, onClick = onClose),
    ) {
        val r = WheelRadius
        Box(
            Modifier.offset { IntOffset((center.x - r.toPx()).roundToInt(), (center.y - r.toPx()).roundToInt()) }
                .size(r * 2)
                .graphicsLayer { val s = 0.82f + 0.18f * appear.value; scaleX = s; scaleY = s; alpha = appear.value }
                // Un appui sur la bande, hors élément, ne referme pas la roue
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do { val e = awaitPointerEvent(); if (e.changes.none { it.pressed }) e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
                    }
                },
        ) {
            // Chaque page rend son propre chemin : pendant le fondu, l'ancienne page reste celle d'où l'on vient
            Crossfade(path, animationSpec = tween(140), label = "wheelPage") { p ->
                val pageNodes = resolve(root, p)
                val page = pageNodes.last()
                val pageBack: () -> Unit = { if (pageNodes.size > 1) path = p.take(pageNodes.size - 2) else onClose() }
                Box(Modifier.fillMaxSize()) {
                    when (page) {
                        is WheelDial -> DialRing(page, ui, actions, pageBack, haptic)
                        is WheelGroup -> GroupRing(page, pageNodes.size > 1, pageBack) { child ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            when (child) {
                                is WheelGroup, is WheelDial -> path = p.take(pageNodes.size - 1) + child.key
                                is WheelAction -> { child.run(); if (!child.keepOpen) onClose() }
                            }
                        }
                        is WheelAction -> Unit
                    }
                }
            }
        }
    }
}

/** Chemin de clés résolu dans l'arbre courant (les valeurs changent, les clés restent) ; tronqué à la première clé absente. */
private fun resolve(root: WheelGroup, path: List<String>): List<WheelNode> {
    val out = mutableListOf<WheelNode>(root)
    for (k in path) { val g = out.last() as? WheelGroup ?: break; out += g.children.firstOrNull { it.key == k } ?: break }
    return out
}

/** Couronne de la roue (bande sombre, séparations) et repère ambre en haut si [marker]. */
@Composable
private fun RingBackground(sectors: Int, marker: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val outer = size.minDimension / 2
        val inner = WheelInner.toPx()
        val band = outer - inner
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(Color(0xE0121418), radius = inner + band / 2, center = c, style = Stroke(band))
        drawCircle(Color.White.copy(alpha = 0.10f), radius = outer - 0.5.dp.toPx(), center = c, style = Stroke(1.dp.toPx()))
        if (sectors > 1) for (i in 0 until sectors) {
            val a = (-90f + (i + 0.5f) * 360f / sectors) * PI.toFloat() / 180f
            drawLine(Color.White.copy(alpha = 0.07f), c + Offset(cos(a), sin(a)) * (inner + 6.dp.toPx()), c + Offset(cos(a), sin(a)) * (outer - 6.dp.toPx()), 1.dp.toPx())
        }
        if (marker) {
            drawLine(Amber, Offset(c.x, c.y - outer + 3.dp.toPx()), Offset(c.x, c.y - outer + 13.dp.toPx()), 4.dp.toPx(), cap = StrokeCap.Round)
        }
        drawCircle(Color(0xF00E1013), radius = inner - 6.dp.toPx(), center = c)
    }
}

/** Position d'un élément sur la bande, à l'angle [deg] (0 = haut, sens horaire). */
private fun Modifier.polar(scope: BoxScope, deg: Float, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp): Modifier {
    val mid = (WheelRadius + WheelInner) / 2
    val a = (deg - 90f) * PI.toFloat() / 180f
    return with(scope) { this@polar.align(Alignment.Center) }.offset(mid * cos(a), mid * sin(a)).size(w, h)
}

@Composable
private fun BoxScope.WheelCenter(title: String, value: String?, back: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (back) R.string.wheel_back else R.string.close)
    Column(
        Modifier.align(Alignment.Center).size(WheelInner * 2 - 16.dp).clip(CircleShape).clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "$label · $title" }.then(modifier),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        Text(title.uppercase(), Modifier.padding(horizontal = 10.dp), style = CapsLabel, color = Amber, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
        if (value != null) Text(value, style = ReadoutStyle.copy(fontSize = 30.sp, lineHeight = 32.sp, fontWeight = FontWeight.ExtraBold), maxLines = 1)
        Icon(if (back) ZIcons.ChevronLeft else ZIcons.Close, null, Modifier.padding(top = 2.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Couronne d'un groupe : ses éléments répartis sur le cercle, à partir du haut. */
@Composable
private fun BoxScope.GroupRing(group: WheelGroup, nested: Boolean, back: () -> Unit, onPick: (WheelNode) -> Unit) {
    val n = group.children.size.coerceAtLeast(1)
    RingBackground(n, marker = false)
    group.children.forEachIndexed { i, child ->
        val on = (child as? WheelAction)?.selected == true
        val desc = listOfNotNull(child.label, child.value).joinToString(" : ")
        Column(
            Modifier.polar(this, i * 360f / n, 74.dp, 62.dp).clip(RoundedCornerShape(18.dp))
                .background(if (on) Amber else Color.Transparent)
                .clickable(onClick = { onPick(child) })
                .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = desc; selected = on },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            val fg = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            child.icon?.let { Icon(it, null, Modifier.size(20.dp), tint = if (on) fg else Amber) }
            Text(child.label.uppercase(), style = CapsLabel.copy(fontSize = 9.sp, lineHeight = 11.sp), color = if (on) fg else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (child.value != null) 1 else 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
            child.value?.let { Text(it, style = ReadoutStyle.copy(fontSize = 16.sp, lineHeight = 18.sp), color = fg, maxLines = 1, softWrap = false) }
        }
    }
    WheelCenter(group.label, null, nested, back)
}

/**
 * Bague d'un réglage : les valeurs autour de la roue, la valeur courante en haut sous le repère ambre.
 * Tourner le doigt le long de la roue fait défiler (sens horaire : valeur suivante) ; envoi au lâcher.
 */
@Composable
private fun BoxScope.DialRing(dial: WheelDial, ui: CameraUi, actions: CameraActions, back: () -> Unit, haptic: androidx.compose.ui.hapticfeedback.HapticFeedback) {
    val d = ui.properties[dial.code] ?: return
    val values = d.allowedValues().orEmpty()
    val index = values.indexOf(d.current)
    var preview by remember(dial.code, index) { mutableIntStateOf(-1) }
    val shown = if (preview >= 0) preview else index.coerceAtLeast(0)
    val turn by animateFloatAsState(shown.toFloat(), spring(dampingRatio = 0.8f, stiffness = 700f), label = "dialTurn")
    val latestValues by rememberUpdatedState(values)
    val latestIndex by rememberUpdatedState(index)
    val next = stringResource(R.string.ghost_next, dial.label)
    val prev = stringResource(R.string.ghost_prev, dial.label)
    // Rotation : suivi de l'angle du doigt autour du centre de la roue (les valeurs, posées dessus, restent touchables)
    Box(Modifier.fillMaxSize().pointerInput(dial.code) {
        val step = STEP_DEG * PI.toFloat() / 180f
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val c = Offset(size.width / 2f, size.height / 2f)
            fun angle(p: Offset) = atan2(p.y - c.y, p.x - c.x)
            var last = angle(down.position)
            var acc = 0f
            var turning = false
            while (true) {
                val e = awaitPointerEvent()
                val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                if (!turning && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) turning = true
                if (turning) {
                    val a = angle(ch.position)
                    var da = a - last
                    if (da > PI) da -= (2 * PI).toFloat() else if (da < -PI) da += (2 * PI).toFloat()
                    last = a
                    acc += da
                    val vs = latestValues
                    fun move(delta: Int) {
                        val from = if (preview >= 0) preview else latestIndex
                        if (from < 0 || vs.isEmpty()) return
                        val to = (from + delta).coerceIn(0, vs.lastIndex)
                        if (to != from) { preview = to; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    }
                    while (acc >= step) { acc -= step; move(+1) }
                    while (acc <= -step) { acc += step; move(-1) }
                    ch.consume()
                }
                if (!ch.pressed) { ch.consume(); break }
            }
            if (turning) {
                val vs = latestValues
                if (preview in vs.indices && preview != latestIndex) actions.set(dial.code, vs[preview])
            }
        }
    }) {
    RingBackground(0, marker = true)
    if (values.isNotEmpty()) {
        val lo = floor(turn).toInt() - 5
        for (i in lo..lo + 11) {
            if (i !in values.indices) continue
            val off = i - turn
            if (abs(off) > 5.4f) continue
            val current = i == shown
            Box(
                Modifier.polar(this, off * STEP_DEG, 64.dp, 40.dp).alpha((1f - abs(off) / 6.5f).coerceIn(0.15f, 1f))
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = d.writable && ui.connected) { preview = i; if (i != index) actions.set(dial.code, values[i]) }
                    .semantics { contentDescription = PropFormat.format(dial.code, values[i]) },
                contentAlignment = Alignment.Center,
            ) {
                Text(PropFormat.compact(dial.code, values[i]), maxLines = 1, softWrap = false,
                    style = ReadoutStyle.copy(fontSize = if (current) 18.sp else 15.sp, lineHeight = 20.sp, fontWeight = if (current) FontWeight.ExtraBold else FontWeight.Medium),
                    color = if (current) Amber else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    WheelCenter(dial.label, PropFormat.compact(dial.code, values.getOrNull(shown) ?: d.current), back = true, onClick = back,
        modifier = Modifier.semantics {
            customActions = listOf(
                CustomAccessibilityAction(next) { actions.step(dial.code, +1); true },
                CustomAccessibilityAction(prev) { actions.step(dial.code, -1); true },
            )
        })
    }
}
