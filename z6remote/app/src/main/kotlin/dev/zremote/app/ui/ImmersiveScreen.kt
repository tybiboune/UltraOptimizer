package dev.zremote.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.zremote.app.R
import dev.zremote.camera.SequenceStatus
import kotlinx.coroutines.delay

/** Portrait : bande basse fixe (dernière photo, DISP, i, déclencheur). */
private val PortraitBar = 84.dp
/** Paysage : rail droit fixe (DISP, i, déclencheur, dernière photo). */
private val LandscapeRail = 76.dp
/** Place libre (sous l'image en portrait, à côté en paysage) à partir de laquelle le menu rapide s'y installe à demeure. */
private val DockMinHeight = 230.dp
private val DockMinWidth = 280.dp
/** Portrait : place sous l'image à partir de laquelle la lecture de l'exposition et sa réglette quittent l'image. */
private val StripMinHeight = 96.dp
/** Largeur visée pour une tuile du menu rapide. */
private val TileWidth = 92.dp

/**
 * Visée plein écran : l'image d'abord, immobile et de taille constante ; un minimum posé dessus.
 *  - Lecture de l'exposition : toucher une valeur ouvre sa réglette (glisser la piste, ou toucher une valeur) ;
 *    posée sur l'image, la réglette se referme seule après 3 s sans toucher ;
 *  - Menu rapide « i » : tuiles illustrées (mise au point, exposition, image, aides). Quand l'image laisse une zone noire
 *    assez grande (téléphone en portrait et image en paysage, ou l'inverse), le menu s'y installe à demeure ;
 *    sinon il se pose en voile au bas de l'image, le temps d'un réglage ;
 *  - DISP : image seule, affichage standard, ou complet (grille des tiers et histogramme) ;
 *  - après 3 s sans toucher, les inscriptions posées sur l'image s'atténuent ; tout toucher les rallume.
 * Commandes fixes au pouce (déclencheur, dernière photo), toujours au même endroit.
 */
@Composable
internal fun ImmersiveCamera(ui: CameraUi, actions: CameraActions, glass: GlassBackdrop) {
    HideSystemBars()
    val density = LocalDensity.current
    var review by rememberSaveable { mutableStateOf(false) }
    var tools by rememberSaveable { mutableStateOf(false) }
    var toolsPage by rememberSaveable { mutableIntStateOf(0) }       // page ouverte avec les outils (2 : essai du boîtier)
    var menu by rememberSaveable { mutableStateOf(false) }
    var looksOpen by rememberSaveable { mutableStateOf(false) }      // panneau des looks
    var recipe by rememberSaveable { mutableStateOf(false) }         // recette du look en cours, à la place du panneau
    var compare by rememberSaveable { mutableStateOf(false) }        // rideau avant · après sur la visée
    var ruler by rememberSaveable { mutableStateOf<Int?>(null) }      // réglage dont la réglette est ouverte
    var disp by rememberSaveable { mutableIntStateOf(1) }             // 0 image seule, 1 standard, 2 complet
    var drive by rememberSaveable { mutableStateOf(Drive.SINGLE) }
    var videoMode by rememberVideoMode()
    val video = ui.level == UiLevel.PRO && (videoMode || ui.recordingSince != null)
    var touches by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(touches) { idle = false; delay(3_000); idle = true }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
        awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); touches++ }
    }) {
        val landscape = maxWidth > maxHeight
        val aspect = ui.frame?.let { it.width.toFloat() / it.height } ?: 1.5f
        val cutTop = with(density) { WindowInsets.displayCutout.getTop(density).toDp() }
        // L'image : la plus grande possible dans la place que laissent la bande (portrait) ou le rail (paysage)
        val areaW = if (landscape) maxWidth - LandscapeRail else maxWidth
        val areaH = if (landscape) maxHeight else maxHeight - cutTop - PortraitBar
        val imgW = minOf(areaW, areaH * aspect)
        val imgH = imgW / aspect
        val side = areaW - imgW
        val below = areaH - imgH
        val bare = disp == 0
        val docked = if (landscape) side >= DockMinWidth else below >= DockMinHeight
        val stripUnder = !landscape && below >= StripMinHeight
        val overlayMenu = menu && !docked && !bare
        val panel = (looksOpen || recipe) && !bare
        val overlayLooks = panel && !docked
        val rulerDesc = ruler?.takeIf { !bare }?.let { ui.properties[it] }
        val handling = ui.handling
        // Posée sur l'image, la réglette s'efface d'elle-même : l'image d'abord
        LaunchedEffect(idle) { if (idle && !stripUnder) ruler = null }
        val quiet by animateFloatAsState(if (idle && !overlayMenu && !overlayLooks && rulerDesc == null) 0.4f else 1f, tween(400), label = "quiet")
        val menuWidth = when { !landscape -> minOf(maxWidth, 560.dp) - 12.dp; docked -> side - 16.dp; else -> minOf(imgW, 560.dp) - 12.dp }
        val columns = (menuWidth / TileWidth).toInt().coerceIn(3, 6)
        val tiles = menuTiles(ui, actions, video, onVideo = { videoMode = it }, drive = drive, onDrive = { drive = it }, onTools = { tools = true }, onStarted = { menu = false })
        BackHandler(enabled = overlayMenu || rulerDesc != null || panel) {
            when { recipe -> recipe = false; looksOpen -> looksOpen = false; overlayMenu -> menu = false; else -> ruler = null }
        }
        val openLooks: () -> Unit = { looksOpen = true; menu = false; ruler = null }
        val looksPanel: @Composable (Boolean) -> Unit = { fixed ->
            if (recipe) LookRecipe(ui, actions, docked = fixed, onClose = { recipe = false })
            else LooksPanel(ui, actions, docked = fixed, compare = compare, onCompare = { compare = !compare }, onRecipe = { recipe = true })
        }

        val strip: @Composable () -> Unit = {
            ExposureReadout(ui, rulerDesc?.code, onItem = { c -> ruler = if (ruler == c) null else c; if (!docked) menu = false },
                modifier = Modifier.fillMaxWidth().alpha(quiet))
        }
        val quickMenu: @Composable (Boolean) -> Unit = { fixed ->
            QuickMenu(tiles, columns, docked = fixed, favorites = handling.favorites, onFavorites = { actions.setHandling(handling.copy(favorites = it)) })
        }
        // Pas d'écoute pendant le pinceau lumineux (le micro et ses bips gêneraient la pose)
        VoiceTrigger(if (ui.lightPaint != null) VoiceMode.OFF else handling.voice, onDenied = { actions.setHandling(handling.copy(voice = VoiceMode.OFF)) }) {
            // Même effet qu'un appui sur le déclencheur, hors vidéo et hors séquence en cours
            if (ui.connected && !ui.capturing && !ui.sequenceRunning && !video) when {
                drive == Drive.BURST -> actions.startBurst()
                drive.timer > 0 -> actions.startSelfTimer(drive.timer)
                else -> actions.capture()
            }
        }
        val rulerRow: @Composable () -> Unit = {
            rulerDesc?.let { Ruler(it, ui.connected, actions, veil = if (stripUnder) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.34f)) }
        }

        CompositionLocalProvider(LocalGlass provides glass) {
            Box(Modifier.fillMaxSize().onGloballyPositioned { glass.origin = it }) {
                AmbientBackdrop(Modifier.fillMaxSize())
                // Image : en haut (portrait) ; centrée, ou rangée à gauche quand le menu occupe la zone libre (paysage)
                Box(Modifier.fillMaxSize().padding(top = if (landscape) 0.dp else cutTop, end = if (landscape) LandscapeRail else 0.dp, bottom = if (landscape) 0.dp else PortraitBar),
                    contentAlignment = when { !landscape -> Alignment.TopCenter; docked -> Alignment.CenterStart; else -> Alignment.Center }) {
                    Box(Modifier.size(imgW, imgH)) {
                        LiveViewPanel(ui, glass = glass, dexpActions = actions, loupeActions = actions,
                            // Deux touchers : loupe à 100 %, sauf si le toucher sert déjà (menus, couleur partielle, déclenchement)
                            doubleTap = !overlayMenu && !overlayLooks && !(ui.looks.active && ui.looks.params.pcA > 0f)
                                && (handling.touch != TouchMode.FOCUS_SHOT || video),
                            onTap = { x, y ->
                                when {
                                    overlayMenu -> menu = false
                                    // Couleur partielle : toucher l'image choisit la couleur gardée (recette ouverte ou non)
                                    ui.looks.active && ui.looks.params.pcA > 0f -> actions.pickLookColor(x, y)
                                    overlayLooks -> { looksOpen = false; recipe = false }
                                    handling.touch == TouchMode.FOCUS -> actions.focusAt(x, y)
                                    handling.touch == TouchMode.FOCUS_SHOT -> if (video) actions.focusAt(x, y) else actions.focusAndCapture(x, y)
                                }
                            },
                            // L'histogramme passe sous la pastille de séquence quand il y en a une
                            histogramTop = (if (bare) 8.dp else 48.dp) + (if (ui.sequence == SequenceStatus.Idle) 0.dp else 48.dp),
                            grid = when { handling.grid != GridKind.OFF -> handling.grid; disp == 2 -> GridKind.THIRDS; else -> GridKind.OFF },
                            histogram = !bare && (ui.assists.histogram || disp == 2),
                            compare = compare && !bare, tagsTop = if (bare) 8.dp else 52.dp)
                        if (!bare) Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().alpha(quiet)
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent))).padding(bottom = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            TopBar(ui, actions, extra = if (ui.looks.current != dev.zremote.camera.Looks.NATURAL || ui.looks.edit != null) {
                                { LookChip(ui.looks, openLooks) }
                            } else null)
                            ui.studio?.let { Box(Modifier.padding(horizontal = 12.dp)) { StudioLine(it) } }
                        }
                        Column(Modifier.align(Alignment.TopCenter).padding(top = if (bare) 8.dp else 48.dp, start = 8.dp, end = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SequencePill(ui.sequence, actions)
                            if (!bare) DemoHint(ui)
                            if (!landscape && !bare) RotateHint()
                        }
                        // Zoom optique motorisé (appareil Sony) : téléobjectif en haut, grand-angle en bas, au bord de l'image
                        if (ui.opticalZoom && !bare) Column(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).alpha(quiet),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            BarButton("T", stringResource(R.string.zoom_tele), false, Modifier.testTag("zoom-tele")) { actions.opticalZoom(true) }
                            BarButton("W", stringResource(R.string.zoom_wide), false, Modifier.testTag("zoom-wide")) { actions.opticalZoom(false) }
                        }
                        // Bas de l'image : menu rapide en voile ; lecture et réglette quand elles n'ont pas de place dessous
                        Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 48.dp, bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (overlayMenu) Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { quickMenu(false) }
                            if (overlayLooks) Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { looksPanel(false) }
                            if (!stripUnder && !bare) {
                                ExposureHint(ui, actions)
                                // Un dégradé sombre garde la lecture lisible sur une image claire
                                Column(Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)))),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)) { rulerRow(); strip() }
                            }
                        }
                    }
                }
                // Portrait : sous l'image, la lecture, sa réglette, puis le menu rapide à demeure s'il a la place
                if (stripUnder && !bare) {
                    Column(Modifier.align(Alignment.TopCenter).widthIn(max = 560.dp).fillMaxSize()
                        .padding(start = 6.dp, end = 6.dp, top = cutTop + imgH + 2.dp, bottom = PortraitBar),
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        strip(); rulerRow(); ExposureHint(ui, actions)
                        if (docked) Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { if (panel) looksPanel(true) else quickMenu(true) }
                    }
                }
                // Paysage : le menu rapide à demeure entre l'image et le rail
                if (landscape && docked && !bare) {
                    Box(Modifier.fillMaxSize().padding(start = imgW + 8.dp, end = LandscapeRail + 8.dp, top = 8.dp, bottom = 8.dp).verticalScroll(rememberScrollState())) {
                        if (panel) looksPanel(true) else quickMenu(true)
                    }
                }
                // Commandes fixes au pouce
                val dispLabel = stringResource(when (disp) { 0 -> R.string.disp_bare; 1 -> R.string.disp_standard; else -> R.string.disp_full })
                val menuLabel = stringResource(R.string.menu_open)
                val onDisp: () -> Unit = { disp = (disp + 1) % 3 }
                val onMenu: () -> Unit = { menu = !menu; if (menu) { ruler = null; looksOpen = false; recipe = false } }
        val looksLabel = stringResource(R.string.looks)
        val lookOn = looksOpen || recipe || ui.looks.current != dev.zremote.camera.Looks.NATURAL
        val onLooks: () -> Unit = { if (looksOpen || recipe) { looksOpen = false; recipe = false } else openLooks() }
                val showMenuButton = !docked && !bare
                if (landscape) {
                    // Déclencheur au centre exact du bord droit ; DISP et i au-dessus, dernière photo en bas
                    Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(LandscapeRail).windowInsetsPadding(WindowInsets.displayCutout)) {
                        BarButton("DISP", dispLabel, disp != 1, Modifier.align(Alignment.Center).offset(y = (-148).dp).alpha(quiet), onDisp)
                        if (showMenuButton) BarButton("i", menuLabel, menu, Modifier.align(Alignment.Center).offset(y = (-96).dp).alpha(quiet), onMenu)
                        ProShutter(ui, actions, video, modifier = Modifier.align(Alignment.Center), drive = drive)
                        if (!bare) BarButton("LOOK", looksLabel, lookOn, Modifier.align(Alignment.Center).offset(y = 88.dp).alpha(quiet), onLooks)
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)) { LastShotButton(ui, onReview = { review = true }, onGallery = actions::openGallery) }
                    }
                } else {
                    Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth().height(PortraitBar).padding(horizontal = 20.dp)) {
                        Box(Modifier.align(Alignment.CenterStart)) { LastShotButton(ui, onReview = { review = true }, onGallery = actions::openGallery) }
                        Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            BarButton("DISP", dispLabel, disp != 1, Modifier.alpha(quiet), onDisp)
                            if (showMenuButton) BarButton("i", menuLabel, menu, Modifier.alpha(quiet), onMenu)
                            if (!bare) BarButton("LOOK", looksLabel, lookOn, Modifier.alpha(quiet), onLooks)
                        }
                        ProShutter(ui, actions, video, modifier = Modifier.align(Alignment.CenterEnd), drive = drive)
                    }
                }
                // Essai du boîtier proposé à la connexion (jamais essayé sur cette liaison, ou nouveau firmware)
                val offer = ui.diagnostic.probe.offer
                if (offer != null && !tools && ui.connected && !ui.sequenceRunning && !ui.diagnostic.probe.running) ProbeOfferCard(offer,
                    onTest = { actions.probeCamera(dev.zremote.camera.ProbeOptions.FULL); toolsPage = 2; tools = true },
                    onLater = actions::probeLater, onNever = actions::probeNever,
                    modifier = Modifier.align(if (landscape) Alignment.BottomStart else Alignment.BottomCenter)
                        .padding(start = 12.dp, end = if (landscape) LandscapeRail + 12.dp else 12.dp, bottom = if (landscape) 12.dp else PortraitBar + 12.dp))
                if (tools) ToolsPage(ui, actions, startPage = toolsPage, onClose = { tools = false; toolsPage = 0 })
                if (review) ShotReview(ui, actions, onClose = { review = false })
            }
        }
    }
}

/**
 * Outils, en page entière par-dessus la visée : prise de vue et réglages prêts. La roue dentée ouvre la page des
 * réglages de l'appli (niveau d'interface, géolocalisation, diagnostic, mise à jour, à propos : bloc 12.5), d'où
 * s'ouvre l'essai du boîtier ; retour : la flèche ou le geste système. Fermeture : la croix.
 */
@Composable
private fun ToolsPage(ui: CameraUi, actions: CameraActions, startPage: Int = 0, onClose: () -> Unit) {
    // 0 : outils, 1 : réglages de l'appli, 2 : essai du boîtier
    var page by rememberSaveable { mutableIntStateOf(startPage) }
    val settings = page > 0
    BackHandler { if (page > 0) page-- else onClose() }
    Surface(Modifier.fillMaxSize().testTag(when (page) { 1 -> "app-settings"; 2 -> "probe-page"; else -> "tools" }), color = Color.Black,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (settings) GlassIcon(ZIcons.Back, stringResource(R.string.back), { page-- })
                    Text(stringResource(when (page) { 1 -> R.string.app_settings; 2 -> R.string.probe_title; else -> R.string.tools }), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium)
                    if (!settings) {
                        GlassIcon(ZIcons.Gallery, stringResource(R.string.gallery), actions::openGallery)
                        GlassIcon(if (ui.liveViewOn) ZIcons.Pause else ZIcons.Play, stringResource(if (ui.liveViewOn) R.string.lv_pause else R.string.lv_resume), actions::toggleLiveView)
                        GlassIcon(ZIcons.Settings, stringResource(R.string.app_settings), { page = 1 })
                    }
                    GlassIcon(ZIcons.Close, stringResource(R.string.close), onClose)
                }
                when (page) {
                    1 -> AppSettingsContent(ui, actions, onProbe = { page = 2 })
                    2 -> ProbeContent(ui.diagnostic, actions, connected = ui.connected && !ui.sequenceRunning && (!ui.capturing || ui.diagnostic.probe.running))
                    else -> ToolsContent(ui, actions, scroll = false, onStarted = onClose)
                }
                Spacer(Modifier.height(32.dp))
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
