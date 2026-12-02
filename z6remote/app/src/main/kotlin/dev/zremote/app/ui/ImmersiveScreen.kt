package dev.zremote.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.zremote.app.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Hauteur de l'en-tête du panneau (poignée et onglets de niveau). */
private val SheetHeader = 76.dp

/**
 * Visée plein écran : l'image d'abord, bord à bord ; un minimum posé dessus (état, sortie, lecture de
 * l'exposition, déclencheur). Les réglages se tirent du bas, par paliers de finesse croissante :
 *  1. Essentiel — exposition (groupe et molette, ou scènes en Simple) ; l'image reste visible ;
 *  2. Plus — mise au point, aides visuelles ;
 *  3. Expert — outils (retardateur, timelapse, bracketing, presets, outils Pro), session.
 * Un glissement vers le haut n'importe où sur l'image ouvre le panneau ; un appui y fait la mise au point.
 */
@Composable
internal fun ImmersiveCamera(ui: CameraUi, actions: CameraActions, glass: GlassBackdrop, selected: Int, onSelect: (Int) -> Unit) {
    HideSystemBars()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val fullH = constraints.maxHeight.toFloat()
        val landscape = maxWidth > maxHeight
        var sheet by remember { mutableFloatStateOf(0f) }                // hauteur du panneau, en px
        var essentialsH by remember { mutableFloatStateOf(0f) }
        var moreH by remember { mutableFloatStateOf(0f) }
        val headerH = with(density) { SheetHeader.toPx() }
        // Paliers tirés du contenu : chaque niveau découvre exactement sa section
        val top = fullH * 0.94f
        val a1 = (headerH + essentialsH).coerceIn(headerH, fullH * (if (landscape) 0.94f else 0.6f))
        val a2 = (headerH + essentialsH + moreH).coerceIn(a1, fullH * (if (landscape) 0.94f else 0.82f))
        val anchors = listOf(0f, a1, a2, top)
        val level = if (sheet < 1f) 0 else anchors.indices.drop(1).minBy { abs(anchors[it] - sheet) }
        var job by remember { mutableStateOf<Job?>(null) }
        val scroll = rememberScrollState()
        // Expert : ses outils en tête du panneau ; en dessous, retour au début
        fun settle(target: Float, velocity: Float = 0f) {
            job?.cancel()
            job = scope.launch {
                launch { scroll.animateScrollTo(if (target >= top - 1f) (essentialsH + moreH).roundToInt() else 0) }
                animate(sheet, target, -velocity, spring(dampingRatio = 0.85f, stiffness = 500f)) { v, _ ->
                    sheet = v.coerceIn(0f, top)                          // le ressort dépasse : jamais de hauteur négative
                }
            }
        }
        fun target(velocity: Float): Float {
            val up = -velocity
            return when {
                up > 900f -> anchors.firstOrNull { it > sheet + 1f } ?: top
                up < -900f -> anchors.lastOrNull { it < sheet - 1f } ?: 0f
                else -> anchors.minBy { abs(it - sheet) }
            }
        }
        val dragState = rememberDraggableState { d -> sheet = (sheet - d).coerceIn(0f, top) }
        val drag = Modifier.draggable(dragState, Orientation.Vertical, onDragStarted = { job?.cancel() }, onDragStopped = { v -> settle(target(v), v) })
        BackHandler(enabled = sheet > 0f) { settle(0f) }
        BackHandler(enabled = sheet == 0f) { actions.setImmersive(false) }
        val sheetDp = with(density) { sheet.coerceAtLeast(0f).toDp() }
        // Ouverture jusqu'à l'essentiel (0 → 1) : l'image se range à côté du panneau au lieu d'être recouverte
        val open = (sheet / a1).coerceIn(0f, 1f)
        val sideW = 380.dp                                               // panneau latéral en paysage
        val imageInset = if (landscape) Modifier.padding(end = (sideW + 96.dp) * open)
            else Modifier.padding(bottom = with(density) { sheet.coerceIn(0f, a1).toDp() })

        CompositionLocalProvider(LocalGlass provides glass) {
            Box(Modifier.fillMaxSize().onGloballyPositioned { glass.origin = it }) {
                AmbientBackdrop(ui.frame, Modifier.fillMaxSize())
                // Image : la plus grande possible ; glisser vers le haut ouvre les réglages
                Box(Modifier.fillMaxSize().then(imageInset).then(drag), contentAlignment = Alignment.Center) {
                    LiveViewPanel(ui, actions::focusAt, glass, histogramTop = if (landscape) 68.dp else 8.dp)
                }
                Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TopBar(ui, actions, immersive = true)
                    ui.studio?.let { StudioLine(it) }
                    if (!landscape) RotateHint()
                }
                // Bas : suggestion, lecture de l'exposition et poignée (masquées quand le panneau monte)
                Column(
                    Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth()
                        .padding(start = 12.dp, end = if (landscape) 12.dp else 104.dp, bottom = 14.dp)
                        .alpha((1f - sheet / (headerH * 1.5f)).coerceIn(0f, 1f)),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ExposureHint(ui, actions)
                    if (sheet < headerH) SettingsHandle(ui, drag) { settle(a1) }
                }
                // Déclencheur au pouce : monte avec le panneau (téléphone en portrait), s'efface au-delà de l'essentiel
                val shutterAlpha = if (landscape) 1f else (1f - (sheet - a1) / (headerH)).coerceIn(0f, 1f)
                if (shutterAlpha > 0f) {
                    Box(
                        Modifier.align(if (landscape) Alignment.CenterEnd else Alignment.BottomEnd)
                            .windowInsetsPadding(WindowInsets.displayCutout)
                            .padding(end = 16.dp, bottom = if (landscape) 0.dp else 12.dp)
                            .offset { if (landscape) IntOffset(-(sideW.toPx() * open).roundToInt(), 0) else IntOffset(0, -sheet.roundToInt()) }
                            .alpha(shutterAlpha),
                    ) { Shutter(ui, actions, size = 80.dp) }
                }
                // Panneau de réglages en verre dépoli
                // Portrait : en bas, pleine largeur ; paysage : sur le côté, au pouce droit
                Box((if (landscape) Modifier.align(Alignment.BottomEnd).width(sideW) else Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth())
                    .height(sheetDp)) {
                    if (sheet > 0.5f) Glass(Modifier.fillMaxSize(), shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)) {}
                    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp))) {
                        SheetHeader(level, drag, onLevel = { settle(anchors[it]) }, onClose = { settle(0f) })
                        Column(Modifier.weight(1f).verticalScroll(scroll, enabled = level >= 2)) {
                            Box(Modifier.onSizeChanged { essentialsH = it.height.toFloat() }) { Essentials(ui, actions, selected, onSelect) }
                            Box(Modifier.onSizeChanged { moreH = it.height.toFloat() }) { More(ui, actions) }
                            Expert(ui, actions, onStarted = { settle(0f) })
                            Spacer(Modifier.height(32.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Masque les barres système le temps du plein écran (elles réapparaissent d'un glissement depuis le bord). */
@Composable
private fun HideSystemBars() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** En portrait, rappel bref : tourner le téléphone agrandit l'image. */
@Composable
private fun RotateHint() {
    var show by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(5_000); show = false }
    AnimatedVisibility(show, enter = fadeIn(), exit = fadeOut()) {
        Glass(shape = CircleShape) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(ZIcons.Rotate, null, Modifier.size(16.dp), tint = Amber)
                Text(stringResource(R.string.rotate_hint), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * Poignée au repos : lecture de l'exposition sous une barre de prise ; un appui ou un glissement vers le haut
 * ouvre l'essentiel. Lecteur d'écran : bouton « Réglages », actions pour chaque niveau.
 */
@Composable
private fun SettingsHandle(ui: CameraUi, drag: Modifier, onOpen: () -> Unit) {
    val label = stringResource(R.string.sheet_handle)
    val summary = exposureSummary(ui)
    Glass(
        Modifier.heightIn(min = 52.dp).then(drag)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "$label · $summary" },
        shape = RoundedCornerShape(26.dp), onClick = onOpen, contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(ZIcons.ChevronUp, null, Modifier.size(18.dp), tint = Amber)
            Text(summary.ifEmpty { label }, style = ReadoutStyle.copy(fontSize = MaterialTheme.typography.titleMedium.fontSize),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** En-tête du panneau : barre de prise (glisser), onglets Essentiel · Plus · Expert, fermeture. */
@Composable
private fun SheetHeader(level: Int, drag: Modifier, onLevel: (Int) -> Unit, onClose: () -> Unit) {
    val close = stringResource(R.string.close)
    Column(Modifier.fillMaxWidth().height(SheetHeader).then(drag)
        .semantics { customActions = listOf(CustomAccessibilityAction(close) { onClose(); true }) },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.padding(top = 10.dp).width(40.dp).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.45f))
            .clickable(onClickLabel = close, onClick = onClose))
        Row(Modifier.padding(top = 10.dp, start = 12.dp, end = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(R.string.sheet_basic, R.string.sheet_more, R.string.sheet_expert).forEachIndexed { i, res ->
                val on = level == i + 1
                Surface(onClick = { onLevel(i + 1) }, shape = CircleShape, color = if (on) Amber else Color.White.copy(alpha = 0.08f),
                    contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).height(36.dp).semantics { selected = on }) {
                    Box(contentAlignment = Alignment.Center) { Text(stringResource(res), style = MaterialTheme.typography.labelLarge, maxLines = 1) }
                }
            }
        }
    }
}

/** Niveau 1 : exposition (groupe et molette) ; en Simple, lecture et scènes. */
@Composable
private fun Essentials(ui: CameraUi, actions: CameraActions, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) {
        Box(Modifier.padding(horizontal = 16.dp)) {
            ExposureGroup(ui, if (ui.level.advanced) selected else null, if (ui.level.advanced) onSelect else null)
        }
        if (ui.level.advanced) ExposurePanel(ui, selected, onSelect, actions) else ScenePanel(ui, actions)
    }
}

/** Niveau 2 : aides visuelles (et vidéo en Pro), mise au point. */
@Composable
private fun More(ui: CameraUi, actions: CameraActions) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Color.White.copy(alpha = 0.08f))
        // Aides d'abord (une rangée), puis la mise au point détaillée
        if (ui.level.advanced) {
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.sheet_assists), style = MaterialTheme.typography.titleMedium)
                ChipsRow(ui, actions, onFocus = null)
            }
        }
        Box(Modifier.padding(top = 12.dp)) { FocusPanel(ui, actions, scroll = false) }
    }
}

/** Niveau 3 : session (galerie, niveau d'interface, pause, sortie) puis tous les outils. */
@Composable
private fun Expert(ui: CameraUi, actions: CameraActions, onStarted: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Color.White.copy(alpha = 0.08f))
        Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassIcon(ZIcons.Gallery, stringResource(R.string.gallery), actions::openGallery)
            LevelButton(ui.level, actions::setLevel)
            Spacer(Modifier.weight(1f))
            GlassIcon(if (ui.liveViewOn) ZIcons.Pause else ZIcons.Play, stringResource(if (ui.liveViewOn) R.string.lv_pause else R.string.lv_resume), actions::toggleLiveView)
            GlassIcon(ZIcons.Power, stringResource(R.string.quit), actions::disconnect)
        }
        ToolsContent(ui, actions, scroll = false, onStarted = onStarted)
    }
}
