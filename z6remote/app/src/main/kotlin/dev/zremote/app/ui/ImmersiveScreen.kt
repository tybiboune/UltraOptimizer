package dev.zremote.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animate
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.graphics.Brush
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
import dev.zremote.ptp.Prop
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Hauteur de l'en-tête du panneau (poignée et onglets de niveau). */
private val SheetHeader = 76.dp
/** Portrait : bande basse fixe (dernière photo, roue, déclencheur). */
private val PortraitBar = 88.dp
/** Paysage : rail droit fixe (roue, déclencheur, dernière photo). */
private val LandscapeRail = 76.dp

/**
 * Visée plein écran : l'image d'abord ; un minimum posé dessus. Commandes fixes au pouce (dernière photo, roue,
 * déclencheur), toujours au même endroit.
 *  - Roue de réglages (bouton, appui long sur l'image, ou toucher d'une valeur de la lecture) : tous les réglages
 *    courants en couronne, bague rotative pour chaque valeur ; l'image reste visible ;
 *  - Molette fantôme : glisser l'image latéralement règle le dernier réglage choisi ;
 *  - Panneau tiré du bas, par paliers : Essentiel (exposition), Plus (aides, mise au point), Expert (outils, session).
 * En portrait l'image reste en haut, immobile ; en paysage elle se range à gauche du panneau latéral.
 */
@Composable
internal fun ImmersiveCamera(ui: CameraUi, actions: CameraActions, glass: GlassBackdrop, selected: Int, onSelect: (Int) -> Unit) {
    HideSystemBars()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var review by rememberSaveable { mutableStateOf(false) }
    var wheel by remember { mutableStateOf<List<String>?>(null) }      // chemin ouvert dans la roue, null : fermée
    var wheelPath by remember { mutableStateOf(emptyList<String>()) }   // dernier chemin ouvert (gardé pendant la sortie)
    fun openWheel(p: List<String>) { wheelPath = p; wheel = p }
    var videoMode by rememberVideoMode()
    val video = ui.level == UiLevel.PRO && (videoMode || ui.recordingSince != null)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val landscape = maxWidth > maxHeight
        val barPx = with(density) { (if (landscape) 0.dp else PortraitBar).toPx() }
        val avail = constraints.maxHeight.toFloat() - barPx                 // hauteur offerte au panneau
        var sheet by remember { mutableFloatStateOf(0f) }                // hauteur du panneau, en px
        var essentialsH by remember { mutableFloatStateOf(0f) }
        var moreH by remember { mutableFloatStateOf(0f) }
        var hudH by remember { mutableFloatStateOf(0f) }
        val headerH = with(density) { SheetHeader.toPx() }
        // Paliers tirés du contenu : chaque niveau découvre exactement sa section
        val top = avail * 0.94f
        val a1 = (headerH + essentialsH).coerceIn(headerH, avail * (if (landscape) 0.94f else 0.62f))
        val a2 = (headerH + essentialsH + moreH).coerceIn(a1, avail * (if (landscape) 0.94f else 0.84f))
        val anchors = listOf(0f, a1, a2, top)
        val level = if (sheet < 1f) 0 else anchors.indices.drop(1).minBy { abs(anchors[it] - sheet) }
        var job by remember { mutableStateOf<Job?>(null) }
        val scroll = rememberScrollState()
        // Expert : ses outils en tête du panneau ; en dessous, retour au début
        fun settle(target: Float, velocity: Float = 0f) {
            job?.cancel()
            if (target > 0f) wheel = null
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
        val drag = Modifier.draggable(dragState, Orientation.Vertical, onDragStarted = { job?.cancel(); wheel = null }, onDragStopped = { v -> settle(target(v), v) })
        BackHandler(enabled = sheet > 0f) { settle(0f) }
        val sheetDp = with(density) { sheet.coerceAtLeast(0f).toDp() }
        // Paysage : ouverture jusqu'à l'essentiel (0 → 1), l'image se range à gauche du panneau
        val open = (sheet / a1).coerceIn(0f, 1f)
        val sideW = 380.dp
        // Molette fantôme : le réglage choisi (Avancé, Pro) ; en Simple, la correction d'exposition
        val ghostCode = if (ui.level.advanced) selected else Prop.EXPOSURE_BIAS_COMPENSATION
        val ghost = rememberGhostDial(ui, ghostCode.takeIf { sheet < 1f }, actions)
        // Roue de bord : un arc au-dessus de la bande basse (portrait), contre le rail (paysage)
        val wheelFrac by animateFloatAsState(if (wheel != null) 1f else 0f, spring(dampingRatio = 0.85f, stiffness = 500f), label = "wheelInset")
        val aspect = ui.frame?.let { it.width.toFloat() / it.height } ?: 1.5f
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val imageTop = WindowInsets.displayCutout.getTop(density).toFloat()   // l'état se pose sur l'image
        val imageBottom = imageTop + wPx / aspect
        val frame = if (landscape) wheelFrame(true, wPx - with(density) { LandscapeRail.toPx() }, hPx / 2f, hudH, hPx, density)
            else wheelFrame(false, hPx - barPx, wPx / 2f, 0f, wPx, density)
        // Paysage : l'image garde sa place et sa taille, roue ouverte ou non. Si l'écran laisse de la place à côté
        // d'elle, la roue s'y loge ; sinon elle se pose sur son bord, en voile translucide.
        val railPx = with(density) { LandscapeRail.toPx() }
        val freeW = (wPx - railPx - minOf(wPx - railPx, hPx * aspect)).coerceAtLeast(0f)
        val restEnd = LandscapeRail + with(density) { minOf(freeW, wheelDepth(true).toPx()).toDp() }
        // Petit écran portrait : l'arc rejoindrait la lecture, qui s'efface le temps de la roue
        // Paysage : la ligne d'état se cale sur les bords de l'image au repos, pas sur ceux de l'écran
        val sidePx = ((wPx - with(density) { restEnd.toPx() } - hPx * aspect) / 2f).coerceAtLeast(0f)
        val hudSpan = if (landscape) with(density) { Modifier.padding(start = sidePx.toDp(), end = restEnd + sidePx.toDp()) }
            else Modifier.windowInsetsPadding(WindowInsets.displayCutout)
        val readoutClash = !landscape && frame.area.top < imageBottom + with(density) { 56.dp.toPx() }
        val imageArea = if (landscape) Modifier.padding(end = maxOf((sideW + LandscapeRail) * open, restEnd))
            else Modifier.padding(top = with(density) { imageTop.toDp() }, bottom = PortraitBar)

        CompositionLocalProvider(LocalGlass provides glass) {
            Box(Modifier.fillMaxSize().onGloballyPositioned { glass.origin = it }) {
                AmbientBackdrop(Modifier.fillMaxSize())
                // Image : la plus grande possible ; glisser vers le haut ouvre les réglages, de côté règle (molette fantôme)
                Box(Modifier.fillMaxSize().then(drag).then(ghost.modifier).then(imageArea),
                    contentAlignment = if (landscape) Alignment.Center else Alignment.TopCenter) {
                    Box {
                        LiveViewPanel(ui, actions::focusAt, glass, histogramTop = 48.dp,
                            onLongPress = { _, _ -> if (sheet < 1f) openWheel(emptyList()) })
                        Column(Modifier.align(Alignment.TopCenter).padding(top = 48.dp, start = 8.dp, end = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SequencePill(ui.sequence, actions)
                            DemoHint(ui)
                            if (!landscape) RotateHint()
                        }
                        GhostReadout(ghost, Modifier.align(Alignment.Center))
                    }
                }
                Column(Modifier.fillMaxWidth().onSizeChanged { hudH = it.height.toFloat() }   // marges comprises
                    .then(hudSpan)
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent)))
                    .padding(bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TopBar(ui, actions)
                    ui.studio?.let { Box(Modifier.padding(horizontal = 12.dp)) { StudioLine(it) } }
                }
                // Lecture de l'exposition, discrète : sous l'image en portrait, au bas de l'image en paysage
                val readoutAlpha = (1f - sheet / (headerH * 1.5f)).coerceIn(0f, 1f) * (if (readoutClash) 1f - wheelFrac else 1f)
                Column(
                    (if (landscape) Modifier.align(Alignment.BottomCenter).padding(end = restEnd, bottom = 4.dp)
                        else Modifier.align(Alignment.TopCenter).padding(top = with(density) { imageBottom.toDp() } + 2.dp))
                        .widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 12.dp).alpha(readoutAlpha),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (landscape) ExposureHint(ui, actions)
                    if (sheet < headerH) {
                        ExposureReadout(ui, if (ui.level.advanced) selected else Prop.EXPOSURE_BIAS_COMPENSATION,
                            onItem = { c -> openWheel(listOf("p_$c")) }, onOpen = { wheel = null; settle(a1) }, modifier = Modifier.fillMaxWidth().then(drag))
                    }
                    if (!landscape && wheel == null) ExposureHint(ui, actions)
                }
                // Roue : sous les commandes fixes, qui restent utilisables (déclencher sans la refermer)
                AnimatedVisibility(wheel != null, enter = fadeIn(tween(120)), exit = fadeOut(tween(220)), label = "wheel") {
                    val appear by transition.animateFloat(
                        transitionSpec = { if (targetState == EnterExitState.Visible) spring(dampingRatio = 0.72f, stiffness = 300f) else spring(stiffness = 700f) },
                        label = "wheelAppear",
                    ) { if (it == EnterExitState.Visible) 1f else 0f }
                    val root = wheelRoot(ui, actions, video, onVideo = { videoMode = it }, onAll = { wheel = null; settle(a1) })
                    SettingsWheel(root, ui, actions, frame, wheelPath, focus = "p_$ghostCode", appear = { appear }, onDial = onSelect, onClose = { wheel = null })
                }
                // Commandes fixes au pouce : jamais déplacées par le panneau
                val toggleWheel = { if (wheel == null) openWheel(emptyList()) else wheel = null }
                if (landscape) {
                    // Déclencheur au centre exact du bord droit ; roue au-dessus, dernière photo en bas
                    Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(LandscapeRail).windowInsetsPadding(WindowInsets.displayCutout)) {
                        Box(Modifier.align(Alignment.Center).offset(y = (-92).dp)) { WheelButton(wheel != null, toggleWheel) }
                        ProShutter(ui, actions, video, modifier = Modifier.align(Alignment.Center))
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)) { LastShotButton(ui, onReview = { review = true }, onGallery = actions::openGallery) }
                    }
                } else {
                    Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth().height(PortraitBar).padding(horizontal = 20.dp)) {
                        Box(Modifier.align(Alignment.CenterStart)) { LastShotButton(ui, onReview = { review = true }, onGallery = actions::openGallery) }
                        Box(Modifier.align(Alignment.Center)) { WheelButton(wheel != null, toggleWheel) }
                        ProShutter(ui, actions, video, modifier = Modifier.align(Alignment.CenterEnd))
                    }
                }
                // Panneau de réglages en verre dépoli
                // Portrait : au-dessus de la bande basse, pleine largeur ; paysage : à gauche du rail, au pouce droit
                Box((if (landscape) Modifier.align(Alignment.BottomEnd).padding(end = LandscapeRail).width(sideW)
                    else Modifier.align(Alignment.BottomCenter).padding(bottom = PortraitBar).widthIn(max = 560.dp).fillMaxWidth())
                    .height(sheetDp)) {
                    if (sheet > 0.5f) Glass(Modifier.fillMaxSize(), shape = RoundedCornerShape(16.dp), veil = 0.78f) {}
                    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))) {
                        SheetHeader(level, onLevel = { settle(anchors[it]) }, onClose = { settle(0f) }, modifier = drag)
                        Column(Modifier.weight(1f).verticalScroll(scroll, enabled = level >= 2)) {
                            Box(Modifier.onSizeChanged { essentialsH = it.height.toFloat() }) { Essentials(ui, actions, selected, onSelect) }
                            Box(Modifier.onSizeChanged { moreH = it.height.toFloat() }) { More(ui, actions) }
                            Expert(ui, actions, onStarted = { settle(0f) })
                            Spacer(Modifier.height(32.dp))
                        }
                    }
                }
                if (review) ShotReview(ui, actions, onClose = { review = false })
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

/** Rappel déjà montré pendant ce lancement de l'application. */
private var rotateHintShown = false

/** En portrait, rappel bref (une fois par lancement, 3 s) : tourner le téléphone agrandit l'image. */
@Composable
private fun RotateHint() {
    var show by remember { mutableStateOf(!rotateHintShown) }
    LaunchedEffect(Unit) { rotateHintShown = true; delay(3_000); show = false }
    AnimatedVisibility(show, enter = fadeIn(), exit = fadeOut()) {
        Glass(shape = CircleShape) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(ZIcons.Rotate, null, Modifier.size(16.dp), tint = Amber)
                Text(stringResource(R.string.rotate_hint), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** En-tête du panneau : barre de prise (glisser), onglets Essentiel · Plus · Expert, fermeture. */
@Composable
private fun SheetHeader(level: Int, onLevel: (Int) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val close = stringResource(R.string.close)
    Column(Modifier.fillMaxWidth().height(SheetHeader).then(modifier)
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

/** Niveau 3 : session (galerie, pause, sortie), tous les outils, puis le niveau d'interface. */
@Composable
private fun Expert(ui: CameraUi, actions: CameraActions, onStarted: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Color.White.copy(alpha = 0.08f))
        Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassIcon(ZIcons.Gallery, stringResource(R.string.gallery), actions::openGallery)
            Spacer(Modifier.weight(1f))
            GlassIcon(if (ui.liveViewOn) ZIcons.Pause else ZIcons.Play, stringResource(if (ui.liveViewOn) R.string.lv_pause else R.string.lv_resume), actions::toggleLiveView)
        }
        ToolsContent(ui, actions, scroll = false, onStarted = onStarted)
        // Le niveau d'interface filtre le contenu ; la profondeur, ce sont les onglets du panneau
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Color.White.copy(alpha = 0.08f))
        Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ui_level), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            LevelButton(ui.level, actions::setLevel)
        }
    }
}
