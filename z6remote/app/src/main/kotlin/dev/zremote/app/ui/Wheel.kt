package dev.zremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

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

/** Rayon extérieur de la roue de bord : seul un arc dépasse, le reste est hors écran. */
private val EdgeRadius = 300.dp
/** Largeur de la bague où défilent les éléments. */
private val EdgeBand = 56.dp
/** Marge entre le sommet de l'arc et le bord de sa zone (repère). */
private val EdgeMargin = 8.dp
/** Écart angulaire entre deux éléments voisins : un cran. */
private const val STEP_DEG = 17f
/** Demi-ouverture de l'arc dessiné. */
private const val SPAN_DEG = 64f
/** Vitesse (crans par seconde) au-delà de laquelle le lâcher lance la roue sur son élan. */
private const val FLING_MIN = 3f
/** Rotation d'entrée : la roue arrive en tournant de ce nombre de crans. */
private const val SWEEP = 2.5f
private val WheelInk = Color(0x8A000000)

/** Profondeur de la roue depuis son bord : repère, bague, puis logement du moyeu. */
internal fun wheelDepth(landscape: Boolean): Dp = EdgeMargin + EdgeBand + if (landscape) 84.dp else 64.dp

/**
 * Roue de bord : [center] hors écran (px, repère plein écran), repère tourné vers [facing]
 * (degrés, sens horaire depuis l'axe x : 270 = haut, 180 = gauche) ; [area] : zone visible et tactile.
 */
internal class WheelFrame(val center: Offset, val facing: Float, val area: Rect, val landscape: Boolean)

/**
 * Portrait : la roue dépasse du haut de la bande basse ([edge] = son bord, centrée sur [across]) ;
 * paysage : du bord gauche du rail ([edge]), à la hauteur [across] du déclencheur. [from]..[to] : étendue le long du bord.
 */
internal fun wheelFrame(landscape: Boolean, edge: Float, across: Float, from: Float, to: Float, density: Density): WheelFrame = with(density) {
    val r = EdgeRadius.toPx()
    val depth = wheelDepth(landscape).toPx()
    val apex = edge - depth + EdgeMargin.toPx()
    if (landscape) WheelFrame(Offset(apex + r, across), 180f, Rect(edge - depth, from, edge, to), true)
    else WheelFrame(Offset(across, apex + r), 270f, Rect(from, edge - depth, to, edge), false)
}

/**
 * Roue de réglages de bord : seul un arc dépasse, au-dessus des commandes (portrait) ou contre le rail (paysage) ;
 * ni voile ni masque, la visée reste entière et utilisable.
 *  - tourner la bague au doigt (le long de l'arc) fait défiler les éléments sous le repère ambre, cran par cran
 *    (vibration), avec élan et retour magnétique ;
 *  - le moyeu, sous le repère, nomme l'élément choisi ; le toucher l'ouvre (groupe, réglage) ou l'exécute ;
 *    toucher un élément de la bague y amène la roue puis l'ouvre ;
 *  - bague d'un réglage : la valeur sous le repère est envoyée quand la roue s'arrête ;
 *  - retour : bouton du moyeu (ou geste retour) ; fermeture : bouton Roue.
 * [focus] : clé de l'élément placé sous le repère à l'ouverture ; [appear] : 0 → 1, entrée (glisse et rotation).
 */
@Composable
internal fun SettingsWheel(
    root: WheelGroup, ui: CameraUi, actions: CameraActions, frame: WheelFrame, initial: List<String>, focus: String?,
    appear: () -> Float, onDial: (Int) -> Unit, onClose: () -> Unit,
) {
    // Mémoire de chaque couronne : l'élément sous le repère (au retour, on retrouve sa place)
    val memory = remember { HashMap<String, Int>() }
    var path by remember(initial) {
        resolve(root, initial).zipWithNext { parent, child -> memory[parent.key] = (parent as WheelGroup).children.indexOf(child) }
        if (initial.isEmpty() && focus != null) root.children.indexOfFirst { it.key == focus }.takeIf { it >= 0 }?.let { memory[root.key] = it }
        mutableStateOf(initial)
    }
    val nodes = remember(root, path) { resolve(root, path) }
    val node = nodes.last()
    BackHandler { if (nodes.size > 1) path = path.take(nodes.size - 2) else onClose() }
    LaunchedEffect(node.key) { (node as? WheelDial)?.let { onDial(it.code) } }
    val density = LocalDensity.current
    val area = frame.area
    val depth = with(density) { wheelDepth(frame.landscape).toPx() }
    val dir = polar(frame.facing, 1f)
    Box(
        Modifier.offset { IntOffset(area.left.roundToInt(), area.top.roundToInt()) }
            .size(with(density) { area.width.toDp() }, with(density) { area.height.toDp() })
            .clipToBounds()
            .graphicsLayer {
                // Entrée : la roue sort de son bord
                val k = 1f - appear()
                translationX = -dir.x * k * depth
                translationY = -dir.y * k * depth
                alpha = appear().coerceIn(0f, 1f)
            }
            .testTag("wheel"),
    ) {
        val origin = TransformOrigin((frame.center.x - area.left) / area.width, (frame.center.y - area.top) / area.height)
        AnimatedContent(
            path,
            transitionSpec = {
                // Plus profond : la nouvelle couronne grandit depuis le centre de la roue ; retour : l'inverse
                val deeper = targetState.size > initialState.size
                (fadeIn(tween(200, delayMillis = 60)) + scaleIn(tween(260), initialScale = if (deeper) 0.88f else 1.1f, transformOrigin = origin)) togetherWith
                    (fadeOut(tween(120)) + scaleOut(tween(200), targetScale = if (deeper) 1.1f else 0.88f, transformOrigin = origin))
            },
            label = "wheelPage",
        ) { p ->
            val pageNodes = resolve(root, p)
            val page = pageNodes.last()
            WheelPage(
                page, nested = pageNodes.size > 1, frame, ui, actions, memory, appear,
                back = { if (pageNodes.size > 1) path = p.take(pageNodes.size - 2) else onClose() },
                open = { child ->
                    when (child) {
                        is WheelGroup, is WheelDial -> path = p.take(pageNodes.size - 1) + child.key
                        is WheelAction -> { child.run(); if (!child.keepOpen) onClose() }
                    }
                },
            )
        }
    }
}

/** Chemin de clés résolu dans l'arbre courant (les valeurs changent, les clés restent) ; tronqué à la première clé absente. */
private fun resolve(root: WheelGroup, path: List<String>): List<WheelNode> {
    val out = mutableListOf<WheelNode>(root)
    for (k in path) { val g = out.last() as? WheelGroup ?: break; out += g.children.firstOrNull { it.key == k } ?: break }
    return out
}

/** Point à l'angle [deg] (sens horaire depuis x) et au rayon [r], autour de l'origine. */
private fun polar(deg: Float, r: Float): Offset {
    val a = deg * PI.toFloat() / 180f
    return Offset(cos(a) * r, sin(a) * r)
}

/** Place l'élément centré sur [at] (px, repère du parent), lu à la mise en page : la rotation ne recompose pas. */
private fun Modifier.centerAt(at: Density.() -> Offset): Modifier = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
    layout(p.width, p.height) { val o = at(); p.place((o.x - p.width / 2f).roundToInt(), (o.y - p.height / 2f).roundToInt()) }
}

/**
 * Fondu de la bague là où elle rencontre un bord : la bande basse (portrait), le rail et le haut (paysage).
 * Le moyeu reste hors du fondu.
 */
private fun Modifier.edgeFade(landscape: Boolean): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val f = 24.dp.toPx()
        if (landscape) {
            drawRect(Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = size.width - f, endX = size.width), blendMode = BlendMode.DstIn)
            drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = f), blendMode = BlendMode.DstIn)
        } else {
            drawRect(Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = size.height - f, endY = size.height), blendMode = BlendMode.DstIn)
        }
    }

/** Élément de la bague : groupe ou action (libellé, valeur, icône), ou valeur d'un réglage. */
private class Slot(val label: String?, val value: String?, val icon: ImageVector?, val selected: Boolean, val description: String)

/** Une couronne : bague tournante, repère, moyeu. */
@Composable
private fun WheelPage(
    page: WheelNode, nested: Boolean, frame: WheelFrame, ui: CameraUi, actions: CameraActions,
    memory: MutableMap<String, Int>, appear: () -> Float, back: () -> Unit, open: (WheelNode) -> Unit,
) {
    val dial = page as? WheelDial
    val prop = dial?.let { ui.properties[it.code] }
    val values = prop?.allowedValues().orEmpty()
    val current = prop?.let { values.indexOf(it.current) } ?: -1
    val children = (page as? WheelGroup)?.children.orEmpty()
    val slots = if (dial != null) values.map { v -> Slot(null, PropFormat.compact(dial.code, v), null, v == prop?.current, PropFormat.format(dial.code, v)) }
        else children.map { c -> Slot(c.label, c.value, c.icon, (c as? WheelAction)?.selected == true, listOfNotNull(c.label, c.value).joinToString(" : ")) }
    val last = (slots.size - 1).coerceAtLeast(0)
    val lastNow by rememberUpdatedState(last)
    val start = if (dial != null) current.coerceAtLeast(0) else (memory[page.key] ?: 0).coerceIn(0, last)
    val rot = remember { Animatable(start + SWEEP) }
    var moving by remember { mutableStateOf(false) }               // geste ou élan de l'utilisateur
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val focus by remember { derivedStateOf { rot.value.roundToInt().coerceIn(0, lastNow) } }
    val shown = { rot.value + (1f - appear()) * SWEEP }            // rotation affichée (entrée comprise)
    val reach = SPAN_DEG / STEP_DEG + 1f
    val window by remember { derivedStateOf { ceil(rot.value - reach).toInt().coerceAtLeast(0)..floor(rot.value + reach).toInt().coerceAtMost(lastNow) } }

    // Réglage : envoi de la valeur sous le repère ; groupe : ouverture ou action
    val commit by rememberUpdatedState { i: Int ->
        if (dial != null && prop != null && i in values.indices && i != current && prop.writable && ui.connected) actions.set(dial.code, values[i])
    }
    val activate by rememberUpdatedState { i: Int -> if (dial != null) commit(i) else children.getOrNull(i)?.let(open) }
    fun settle(target: Int, velocity: Float = 0f) {
        moving = true
        scope.launch {
            try { rot.animateTo(target.toFloat(), spring(dampingRatio = 0.78f, stiffness = 300f), initialVelocity = velocity) } finally { moving = false }
            commit(target)
        }
    }
    val tap: (Int) -> Unit = { i ->
        scope.launch {
            if (i != focus) { moving = true; try { rot.animateTo(i.toFloat(), spring(dampingRatio = 0.85f, stiffness = 420f)) } finally { moving = false } }
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            activate(i)
        }
    }
    // Entrée en rotation, puis suivi des changements venus du boîtier (hors geste)
    LaunchedEffect(current) { if (!moving) rot.animateTo((if (dial != null) current.coerceAtLeast(0) else start).toFloat(), spring(dampingRatio = 0.72f, stiffness = 240f)) }
    LaunchedEffect(Unit) {
        snapshotFlow { focus }.distinctUntilChanged().drop(1).collect { i ->
            if (moving) haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            if (dial == null) memory[page.key] = i
        }
    }

    val density = LocalDensity.current
    val c = frame.center - frame.area.topLeft
    val r = with(density) { EdgeRadius.toPx() }
    val band = with(density) { EdgeBand.toPx() }
    val mid = r - band / 2f
    Box(
        Modifier.fillMaxSize().pointerInput(c) {
            // Rotation : suivi de l'angle du doigt autour du centre de la roue ; butées élastiques ; élan au lâcher
            val step = STEP_DEG * PI.toFloat() / 180f
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                fun angle(p: Offset) = atan2(p.y - c.y, p.x - c.x)
                var lastA = 0f
                var raw = 0f
                var turning = false
                val tracker = VelocityTracker1D(isDataDifferential = false)
                while (true) {
                    val e = awaitPointerEvent()
                    val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) { if (turning) ch.consume(); break }
                    if (!turning && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        turning = true; moving = true; raw = rot.value; lastA = angle(ch.position)
                    }
                    if (turning) {
                        val a = angle(ch.position)
                        var da = a - lastA
                        if (da > PI) da -= (2 * PI).toFloat() else if (da < -PI) da += (2 * PI).toFloat()
                        lastA = a
                        raw -= da / step
                        tracker.addDataPoint(ch.uptimeMillis, raw)
                        val end = lastNow.toFloat()
                        val v = when { raw < 0f -> raw * 0.3f; raw > end -> end + (raw - end) * 0.3f; else -> raw }
                        scope.launch { rot.snapTo(v) }
                        ch.consume()
                    }
                }
                if (turning) {
                    val v = tracker.calculateVelocity().takeIf { it.isFinite() } ?: 0f
                    val projected = if (abs(v) > FLING_MIN) raw + v * 0.22f else raw
                    settle(projected.roundToInt().coerceIn(0, lastNow), v)
                }
            }
        },
    ) {
      Box(Modifier.fillMaxSize().edgeFade(frame.landscape)) {
        // Bague, crans tournants, fenêtre du repère
        Canvas(Modifier.fillMaxSize()) {
            val from = frame.facing - SPAN_DEG
            val to = frame.facing + SPAN_DEG
            val fade = 10f
            val ink = Brush.sweepGradient(
                0f to Color.Transparent, from / 360f to Color.Transparent, (from + fade) / 360f to WheelInk,
                (to - fade) / 360f to WheelInk, to / 360f to Color.Transparent, 1f to Color.Transparent, center = c,
            )
            val line = Brush.sweepGradient(
                0f to Color.Transparent, from / 360f to Color.Transparent, (from + 2 * fade) / 360f to Color.White.copy(alpha = 0.16f),
                (to - 2 * fade) / 360f to Color.White.copy(alpha = 0.16f), to / 360f to Color.Transparent, 1f to Color.Transparent, center = c,
            )
            fun arc(brush: Brush, radius: Float, width: Float, start: Float = from, sweep: Float = 2 * SPAN_DEG) =
                drawArc(brush, start, sweep, false, topLeft = c - Offset(radius, radius), size = Size(2 * radius, 2 * radius), style = Stroke(width, cap = StrokeCap.Butt))
            arc(ink, mid, band)
            arc(line, r - 0.5.dp.toPx(), 1.dp.toPx())
            arc(line, r - band + 0.5.dp.toPx(), 1.dp.toPx())
            // Fenêtre du repère : l'emplacement choisi, éclairé
            arc(Brush.linearGradient(listOf(Amber.copy(alpha = 0.16f), Amber.copy(alpha = 0.16f))), mid, band - 12.dp.toPx(), frame.facing - STEP_DEG / 2f + 1f, STEP_DEG - 2f)
            // Crans : un trait par élément, un demi-trait entre deux
            val rs = shown()
            val tickOut = r - 3.dp.toPx()
            for (h in ceil((rs - reach) * 2).toInt()..floor((rs + reach) * 2).toInt()) {
                val at = h / 2f
                if (at < 0f || at > last) continue
                val off = (at - rs) * STEP_DEG
                if (abs(off) > SPAN_DEG - 6f) continue
                val major = h % 2 == 0
                val k = 1f - (abs(off) / SPAN_DEG).let { it * it }
                val ang = frame.facing + off
                drawLine(Color.White.copy(alpha = (if (major) 0.5f else 0.22f) * k), c + polar(ang, tickOut), c + polar(ang, tickOut - (if (major) 7 else 3).dp.toPx()),
                    1.5.dp.toPx(), cap = StrokeCap.Round)
            }
            // Repère ambre, au sommet de l'arc
            val tip = Path().apply {
                val o1 = c + polar(frame.facing - 1.6f, r + 4.dp.toPx())   // repère court : ne mord pas le libellé
                val o2 = c + polar(frame.facing + 1.6f, r + 4.dp.toPx())
                val t = c + polar(frame.facing, r - 3.dp.toPx())
                moveTo(o1.x, o1.y); lineTo(o2.x, o2.y); lineTo(t.x, t.y); close()
            }
            drawPath(tip, Amber)
        }
        // Éléments de la bague : seuls ceux de l'arc visible sont composés
        for (i in window) key(i) {
            val s = slots[i]
            val on = i == focus
            Box(
                Modifier.centerAt { c + polar(frame.facing + (i - shown()) * STEP_DEG, mid) }
                    .size(76.dp, 50.dp)
                    .graphicsLayer {
                        val off = i - shown()
                        val d = abs(off)
                        val k = (d * STEP_DEG / SPAN_DEG).coerceIn(0f, 1f)
                        alpha = 1f - k * k
                        val sc = 1.08f - 0.1f * d.coerceAtMost(2f)
                        scaleX = sc; scaleY = sc   // libellés droits : lisibles sans pencher la tête
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = dial == null || (prop?.writable == true && ui.connected)) { tap(i) }
                    .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = s.description; selected = s.selected },
                contentAlignment = Alignment.Center,
            ) { SlotContent(s, on) }
        }
      }
        // Moyeu, dans le logement sous le repère
        val pocket = with(density) { (wheelDepth(frame.landscape) - EdgeMargin - EdgeBand).toPx() }
        Box(Modifier.centerAt { c + polar(frame.facing, r - band - pocket / 2f) }) {
            Hub(page, nested, frame.landscape, dial, slots, focus, back,
                onActivate = { if (dial != null) back() else tap(focus) },
                onStep = { delta ->
                    val to = (focus + delta).coerceIn(0, last)
                    if (dial != null) settle(to) else scope.launch { rot.animateTo(to.toFloat(), spring(dampingRatio = 0.85f, stiffness = 420f)) }
                })
        }
    }
}

@Composable
private fun SlotContent(s: Slot, on: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        s.icon?.let { Icon(it, null, Modifier.size(18.dp), tint = if (on) Amber else MaterialTheme.colorScheme.onSurfaceVariant) }
        s.label?.let {
            Text(it, style = CapsLabel.copy(fontSize = 11.sp, lineHeight = 13.sp, letterSpacing = 0.2.sp), color = if (on && s.value == null) Amber else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (s.value != null || s.icon != null) 1 else 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
        }
        s.value?.let {
            Text(it, maxLines = 1, softWrap = false, color = if (on) Amber else MaterialTheme.colorScheme.onSurface,
                style = ReadoutStyle.copy(fontSize = if (s.label == null) 17.sp else 15.sp, lineHeight = 19.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.Medium))
        }
        if (s.selected) Box(Modifier.padding(top = 3.dp).size(5.dp).clip(CircleShape).background(Amber))
    }
}

/**
 * Moyeu : retour (couronne imbriquée) et élément sous le repère, qui défile avec la roue.
 * Lecteurs d'écran : actions élément suivant / précédent (ou cran suivant / précédent sur une bague).
 */
@Composable
private fun Hub(
    page: WheelNode, nested: Boolean, vertical: Boolean, dial: WheelDial?, slots: List<Slot>, focus: Int,
    back: () -> Unit, onActivate: () -> Unit, onStep: (Int) -> Unit,
) {
    val s = slots.getOrNull(focus)
    val title = if (dial != null) dial.label else s?.label ?: page.label
    val value = if (dial != null) s?.value ?: dial.value else s?.value
    val selection = stringResource(R.string.wheel_focus)
    val backLabel = stringResource(R.string.wheel_back)
    val next = if (dial != null) stringResource(R.string.ghost_next, dial.label) else stringResource(R.string.wheel_next)
    val prev = if (dial != null) stringResource(R.string.ghost_prev, dial.label) else stringResource(R.string.wheel_prev)
    val content: @Composable () -> Unit = {
        if (nested) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(WheelInk).border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable(onClick = back).semantics { role = Role.Button; contentDescription = "$backLabel · ${page.label}" },
                contentAlignment = Alignment.Center,
            ) { Icon(ZIcons.ChevronLeft, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface) }
        }
        Box(
            Modifier.widthIn(min = 72.dp, max = if (vertical) 88.dp else 200.dp).clip(RoundedCornerShape(8.dp)).background(WheelInk)
                .clickable(enabled = s != null, onClick = onActivate)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = "$selection · " + (s?.description?.let { if (dial != null) "${dial.label} : $it" else it } ?: title)
                    customActions = listOf(
                        CustomAccessibilityAction(next) { onStep(+1); true },
                        CustomAccessibilityAction(prev) { onStep(-1); true },
                    )
                }
                .padding(horizontal = 5.dp, vertical = 6.dp),   // logement étroit : le titre entier doit tenir
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                focus,
                transitionSpec = {
                    val d = if (targetState > initialState) 1 else -1
                    val t = if (vertical) (slideInVertically { -d * it / 2 } + fadeIn(tween(160))) togetherWith (slideOutVertically { d * it / 2 } + fadeOut(tween(100)))
                        else (slideInHorizontally { d * it / 2 } + fadeIn(tween(160))) togetherWith (slideOutHorizontally { -d * it / 2 } + fadeOut(tween(100)))
                    t using SizeTransform(clip = false)
                },
                contentAlignment = Alignment.Center,
                label = "hub",
            ) { i ->
                val si = slots.getOrNull(i)
                val t = if (dial != null) dial.label else si?.label ?: page.label
                val v = if (dial != null) si?.value ?: value else si?.value
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t.uppercase(), style = CapsLabel.copy(letterSpacing = 0.sp), color = Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (v != null) Text(v, maxLines = 1, softWrap = false, style = ReadoutStyle.copy(fontSize = 20.sp, lineHeight = 22.sp, fontWeight = FontWeight.ExtraBold))
                }
            }
        }
    }
    if (vertical) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}
