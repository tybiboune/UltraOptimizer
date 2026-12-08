package dev.zremote.app.ui

import dev.zremote.app.MERGED
import dev.zremote.app.DEXP
import dev.zremote.app.HDR
import dev.zremote.app.ND
import dev.zremote.app.MEDIAN
import dev.zremote.app.TRAILS
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.offset
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.asImageBitmap
import dev.zremote.app.LookImaging
import dev.zremote.camera.Looks
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zremote.app.R
import dev.zremote.camera.AfBox
import dev.zremote.camera.Histogram
import dev.zremote.camera.ImageAnalysis
import dev.zremote.camera.ShotMeta
import dev.zremote.ptp.ObjectInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Grossissement maximal de la visionneuse. */
private const val MAX_ZOOM = 8f

/**
 * Visionneuse plein écran de la galerie : glisser d'une photo à l'autre ; pincer pour agrandir (jusqu'à ×8) et
 * déplacer, double appui ×1 ↔ ×2,5 à l'endroit touché ; un appui masque ou montre les commandes.
 * Comme en visée : DISP fait passer les informations de prise de image seule → essentielles (vitesse, ouverture,
 * ISO, correction) → complètes (focale, objectif, mesure, fichier, histogramme) ; AF superpose la zone de mise au point
 * enregistrée par le boîtier. [info] et [showAf] sont gardés d'une photo à l'autre et d'une ouverture à l'autre.
 *
 * Versions : sous la photo, l'original et ses versions au look (gardées sur le téléphone) ; un toucher passe de l'une
 * à l'autre, et le choix suit d'une photo à l'autre ([preferred] : le look montré quand la photo l'a, sinon
 * l'original). Maintenir le doigt sur une version montre l'original. « Ajouter un look » rend la photo, en pleine
 * définition, dans le look choisi parmi les vignettes (aperçu aussitôt sur la photo).
 */
@Composable
internal fun PhotoViewer(
    handles: List<Int>, start: Int, actions: GalleryActions,
    info: Int, onInfo: (Int) -> Unit, showAf: Boolean, onAf: (Boolean) -> Unit,
    onDelete: (Int) -> Unit, onClose: () -> Unit,
    versions: Map<String, List<LookVersion>> = emptyMap(), looks: LookState = LookState(), rendering: Int = 0,
    preferred: String? = null, onPreferred: (String?) -> Unit = {}, onDeleteVersion: (LookVersion) -> Unit = {},
    stacks: Map<Int, List<Int>> = emptyMap(),
    stackKinds: Map<Int, String> = emptyMap(),
    /** Série à « meilleure photo » : la vue montrée devient la préférée. */
    onFavorite: (lead: Int, handle: Int) -> Unit = { _, _ -> },
) {
    var picking by remember { mutableStateOf(false) }
    BackHandler { if (picking) picking = false else onClose() }
    val pager = rememberPagerState(initialPage = handles.indexOf(start).coerceAtLeast(0)) { handles.size }
    var zoomed by remember { mutableStateOf(false) }
    var chrome by rememberSaveable { mutableStateOf(true) }
    // Empilement : -1 = la fusion (ou la version choisie), k = sa vue k ; revient à la fusion d'une photo à l'autre
    var sub by remember { mutableIntStateOf(-1) }
    LaunchedEffect(pager.currentPage) { sub = -1 }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("viewer")) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed && !picking, beyondViewportPageCount = 1, key = { handles[it] }) { page ->
            val h = handles[page]
            ViewerPage(h, actions, active = page == pager.currentPage, info = info, showAf = showAf, chrome = chrome,
                onZoomed = { zoomed = it }, onTap = { chrome = !chrome },
                versions = versions, preferred = preferred, onPreferred = onPreferred, looks = looks, rendering = rendering > 0,
                members = stacks[h].orEmpty(), sub = if (page == pager.currentPage) sub else -1, onSub = { sub = it },
                picking = picking && page == pager.currentPage, onPicking = { picking = it },
                onAdd = { look, params, k -> if (params == null) actions.addLook(h, look) else actions.addLookWith(h, look, params, k); onPreferred(look); picking = false })
        }
        val lead = handles.getOrNull(pager.currentPage) ?: return@Box
        val members = stacks[lead].orEmpty()
        val handle = members.getOrNull(sub) ?: lead // fichier montré : une vue de l'empilement, ou la photo
        val leadObj by produceState<ObjectInfo?>(null, lead) { value = actions.info(lead) }
        val obj by produceState<ObjectInfo?>(null, handle) { value = actions.info(handle) }
        val shown = if (sub >= 0) null else leadObj?.let { o -> shownVersion(versions[versionKey(o.filename)].orEmpty(), preferred, members.isNotEmpty()) }
        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ViewerIcon(ZIcons.Close, stringResource(R.string.close), onClick = onClose)
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(obj?.filename ?: "…", maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White,
                        style = CapsLabel.copy(fontSize = 13.sp, letterSpacing = 0.sp))
                    Text(when {
                        members.isNotEmpty() && sub >= 0 -> stringResource(R.string.viewer_stack_shot, sub + 1, members.size, mergeKindLabel(stackKinds[lead]))
                        members.isNotEmpty() && stackKinds[lead] == dev.zremote.app.BEST -> stringResource(R.string.viewer_best, members.size)
                        members.isNotEmpty() && shown?.look in MERGED -> stringResource(R.string.viewer_stack_merged, members.size, mergeKindLabel(stackKinds[lead]))
                        shown != null -> stringResource(R.string.viewer_photo_version, pager.currentPage + 1, handles.size, shown.name)
                        else -> stringResource(R.string.viewer_photo, pager.currentPage + 1, handles.size)
                    }, color = if (shown != null || members.isNotEmpty()) Amber else Color.White.copy(alpha = 0.6f),
                        style = CapsLabel.copy(fontSize = 10.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium))
                }
                BarButton("AF", stringResource(if (showAf) R.string.viewer_af_shown else R.string.viewer_af_hidden), showAf) { onAf(!showAf) }
                BarButton("DISP", stringResource(when (info) { 0 -> R.string.viewer_info_bare; 1 -> R.string.viewer_info_standard; else -> R.string.viewer_info_full }),
                    info != 1) { onInfo((info + 1) % 3) }
                // Une version est déjà sur le téléphone : seul l'original se rapatrie ; la corbeille vise ce qui est montré
                if (shown == null) ViewerIcon(ZIcons.Download, stringResource(R.string.download)) { actions.download(handle) }
                // Série à « meilleure photo » : une autre vue peut devenir la préférée
                if (stackKinds[lead] == dev.zremote.app.BEST && sub >= 0 && handle != lead)
                    ViewerIcon(ZIcons.Check, stringResource(R.string.viewer_favorite), tint = Amber) { onFavorite(lead, handle) }
                if (actions.doubleExposureReady) ViewerIcon(ZIcons.Dexp, stringResource(R.string.viewer_dexp)) { actions.doubleExposure(handle) }
                ViewerIcon(ZIcons.Delete, stringResource(R.string.gallery_delete), tint = ErrorRed) { if (shown != null) onDeleteVersion(shown) else onDelete(handle) }
            }
        }
    }
}

@Composable
private fun ViewerIcon(icon: ImageVector, label: String, tint: Color = Color.White, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape)
        .clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
    }
}

/** Une photo : aperçu grand format (la vignette en attendant), zoom et déplacement, zone AF, informations. */
@Composable
private fun ViewerPage(
    handle: Int, actions: GalleryActions, active: Boolean, info: Int, showAf: Boolean, chrome: Boolean,
    onZoomed: (Boolean) -> Unit, onTap: () -> Unit,
    versions: Map<String, List<LookVersion>>, preferred: String?, onPreferred: (String?) -> Unit, looks: LookState, rendering: Boolean,
    picking: Boolean, onPicking: (Boolean) -> Unit, onAdd: (String, dev.zremote.camera.LookParams?, Float) -> Unit,
    members: List<Int> = emptyList(), sub: Int = -1, onSub: (Int) -> Unit = {},
) {
    // Empilement : la vue [sub] remplace la photo (aperçu, zone AF, pleine définition) ; les versions restent celles de la photo
    val src = members.getOrNull(sub) ?: handle
    val thumb by produceState<ImageBitmap?>(null, src) { value = actions.thumbnail(src) }
    val full by produceState<ImageBitmap?>(null, src) { value = actions.preview(src) }
    val meta by produceState<ShotMeta?>(null, src) { value = actions.shot(src) }
    val obj by produceState<ObjectInfo?>(null, handle) { value = actions.info(handle) }
    val original = full ?: thumb
    // Versions de cette photo ; celle du look préféré est montrée si elle existe (un empilement : sa fusion, sinon)
    val mine = obj?.let { versions[versionKey(it.filename)] }.orEmpty()
    val shown = if (sub >= 0) null else shownVersion(mine, preferred, members.isNotEmpty())
    val versionImage by produceState<ImageBitmap?>(null, shown?.id) { value = shown?.let { actions.versionImage(it, VERSION_PX) } }
    // Choix d'un look : rendu aussitôt sur l'aperçu (l'enregistrement repart de l'original en pleine définition)
    var pick by remember(picking) {
        mutableStateOf(looks.current.takeIf { it != Looks.NATURAL && looks.all.any { l -> l.id == it } } ?: looks.all.first { it.id != Looks.NATURAL }.id)
    }
    // Retouches de la recette et de l'intensité, propres à cette photo
    val edits = remember(picking) { LookEdits() }
    var pickNote by remember { mutableStateOf<Int?>(null) }
    val pickP = edits.params(looks, pick); val pickK = edits.k(looks, pick)
    val picked by produceState<ImageBitmap?>(null, picking, pick, original, pickP, pickK) {
        val b = original?.takeIf { picking } ?: run { value = null; return@produceState }
        delay(60) // curseur en mouvement : seul le dernier réglage est rendu
        value = if (pickP.neutral || pickK <= 0) null else withContext(Dispatchers.Default) {
            runCatching { LookImaging.render(b.asAndroidBitmap(), pickP, pickK / 100f).asImageBitmap() }.getOrNull()
        }
    }
    var holding by remember { mutableStateOf(false) }
    val image = when { holding -> original; picking -> picked ?: original; shown != null -> versionImage ?: original; else -> original }
    // Fichier en pleine définition de l'image montrée, décodé par zones une fois agrandie
    val hdSrc: HdSource? = when {
        picking -> null
        holding || shown == null -> HdSource.Card(src)
        versionImage != null -> HdSource.Version(shown.id)
        else -> null
    }
    var hdTile by remember(hdSrc) { mutableStateOf<HdTile?>(null) }
    var hdLoading by remember { mutableStateOf(false) }
    val canHold by rememberUpdatedState(shown != null || picking)
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val tap by rememberUpdatedState(onTap)
    // Quitter une photo la remet à ×1 ; seule la photo affichée commande le glissement entre photos
    LaunchedEffect(active) { if (!active) { zoom = 1f; pan = Offset.Zero } }
    LaunchedEffect(active, zoom > 1f) { if (active) onZoomed(zoom > 1f) }
    val density = LocalDensity.current
    val description = stringResource(R.string.viewer_image)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rotation = meta?.rotation ?: 0
        val upright = rotation % 180 == 0
        val iw = (image?.width ?: 3).toFloat(); val ih = (image?.height ?: 2).toFloat()
        val aspect = if (upright) iw / ih else ih / iw
        val fitW = minOf(maxWidth, maxHeight * aspect)
        val fitH = fitW / aspect
        val fitPx = with(density) { Size(fitW.toPx(), fitH.toPx()) }
        fun clamp(p: Offset, z: Float, box: Size): Offset {
            val mx = ((fitPx.width * z - box.width) / 2f).coerceAtLeast(0f)
            val my = ((fitPx.height * z - box.height) / 2f).coerceAtLeast(0f)
            return Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
        }
        val screen = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        // En choisissant un look à couleur partielle, un toucher sur la photo prend la couleur à garder
        val onTapAt by rememberUpdatedState { o: Offset ->
            val src = original
            if (picking && pickP.pcA > 0f && src != null) {
                val hue = screenToImage(o, screen, fitPx, zoom, pan, rotation)?.let { LookImaging.hueAt(src.asAndroidBitmap(), it.x, it.y) }
                if (hue != null) edits.params = edits.params + (pick to pickP.copy(pcH = hue))
                pickNote = if (hue != null) R.string.look_pick_done else R.string.look_pick_neutral
            } else tap()
        }
        val wantHd = active && hdSrc != null && zoom > HD_ZOOM
        LaunchedEffect(hdSrc, wantHd, rotation, fitPx, iw) {
            if (!wantHd || hdSrc == null) { hdTile = null; hdLoading = false; return@LaunchedEffect }
            hdLoading = true
            val full = actions.hdSize(hdSrc)
            hdLoading = false
            if (full == null) return@LaunchedEffect
            // Après chaque geste (180 ms de calme), la zone visible est décodée à la définition de l'écran
            snapshotFlow { zoom to pan }.collectLatest { (z, p) ->
                delay(180)
                val region = hdRegion(screen, fitPx, z, p, rotation) ?: return@collectLatest
                // L'aperçu suffit tant qu'il a au moins un pixel par pixel d'écran
                if (iw / ((if (upright) fitPx.width else fitPx.height) * z) >= 1f) { hdTile = null; return@collectLatest }
                val r = android.graphics.Rect((region.left * full.width).toInt(), (region.top * full.height).toInt(),
                    (region.right * full.width).toInt().coerceAtMost(full.width), (region.bottom * full.height).toInt().coerceAtMost(full.height))
                if (r.width() < 2 || r.height() < 2) return@collectLatest
                val shownPx = (region.width * (if (upright) fitPx.width else fitPx.height) * z).coerceAtLeast(1f)
                var sample = 1
                while (r.width() / (sample * 2f) >= shownPx) sample *= 2
                hdLoading = true
                val bmp = try { actions.hdRegion(hdSrc, r, sample) } finally { hdLoading = false }
                if (bmp != null) hdTile = HdTile(bmp, region)
            }
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(handle) {
                    // Maintenir le doigt sur une version (ou un look en aperçu) : l'original, jusqu'au relâcher
                    detectTapGestures(onPress = {
                        if (canHold) coroutineScope {
                            val hold = launch { delay(viewConfiguration.longPressTimeoutMillis); holding = true }
                            tryAwaitRelease(); hold.cancel(); holding = false
                        }
                    }, onLongPress = {}, onTap = { onTapAt(it) }, onDoubleTap = { o ->
                        if (zoom > 1f) { zoom = 1f; pan = Offset.Zero }
                        else {
                            val c = o - Offset(size.width / 2f, size.height / 2f)
                            zoom = 2.5f; pan = clamp(-c * 1.5f, 2.5f, Size(size.width.toFloat(), size.height.toFloat()))
                        }
                    })
                }
                .pointerInput(handle) {
                    // À ×1, un doigt seul glisse vers la photo voisine ; deux doigts, ou une photo agrandie, sont pour nous
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val ev = awaitPointerEvent()
                            if (ev.changes.count { it.pressed } >= 2 || zoom > 1f) {
                                val box = Size(size.width.toFloat(), size.height.toFloat())
                                val c = ev.calculateCentroid(useCurrent = true).let { if (it == Offset.Unspecified) Offset.Zero else it - box.center() }
                                val nz = (zoom * ev.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                                pan = if (nz <= 1.001f) Offset.Zero else clamp(c - (c - pan) * (nz / zoom) + ev.calculatePan(), nz, box)
                                zoom = if (nz <= 1.001f) 1f else nz
                                ev.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (ev.changes.any { it.pressed })
                    }
                }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(fitW, fitH).graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y }) {
                // L'image telle que le capteur l'a vue, tournée pour être droite ; la zone AF tourne avec elle
                Box(Modifier.align(Alignment.Center).requiredSize(if (upright) fitW else fitH, if (upright) fitH else fitW).graphicsLayer { rotationZ = rotation.toFloat() }) {
                    image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                    hdTile?.let { t ->
                        val bw = if (upright) fitW else fitH; val bh = if (upright) fitH else fitW
                        Image(t.bitmap, null, Modifier.offset(bw * t.area.left, bh * t.area.top).size(bw * t.area.width, bh * t.area.height),
                            contentScale = ContentScale.FillBounds)
                    }
                    if (showAf) meta?.af?.let { AfMark(it, zoom, Modifier.fillMaxSize()) }
                }
            }
        }
        if (image == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.dp, color = Amber)
        // Pleine définition en cours (premier rapatriement du fichier, ou nouvelle zone)
        if (hdLoading && zoom > HD_ZOOM) Row(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 76.dp, end = 12.dp)
            .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = Amber)
            Text("HD", Modifier.padding(start = 6.dp), color = Color.White.copy(alpha = 0.85f), style = CapsLabel.copy(fontSize = 11.sp, letterSpacing = 0.sp))
        }
        if (showAf && chrome && meta != null && meta?.af == null) {
            Text(stringResource(R.string.viewer_af_none), Modifier.align(Alignment.TopCenter).padding(top = 76.dp).windowInsetsPadding(WindowInsets.safeDrawing)
                .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 5.dp),
                color = Color.White.copy(alpha = 0.85f), style = CapsLabel.copy(fontSize = 11.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium))
        }
        PickNote(pickNote, { pickNote = null }, Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 76.dp))
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            if (picking) LookPicker(looks, thumb ?: original, pick, edits, onPick = { pick = it }, onCancel = { onPicking(false) },
                onSave = { onAdd(pick, if (edits.edited(pick)) pickP else null, pickK / 100f) }, onSaveNew = actions::saveLookAs)
            else {
                if (info > 0) ShotInfo(meta, obj, full = info == 2, image = image, modifier = Modifier.fillMaxWidth())
                if (chrome && active && obj != null && members.isNotEmpty()) StackStrip(members, sub, mine.firstOrNull { it.look in MERGED }?.takeIf { shown?.id == it.id },
                    mine.firstOrNull { it.look in MERGED }, actions, onSub = onSub, onResult = { onSub(-1); mine.firstOrNull { it.look in MERGED }?.let { onPreferred(it.look) } })
                if (chrome && active && obj != null) VersionStrip(if (members.isEmpty()) mine else mine.filter { it.look !in MERGED }, shown, thumb, actions, rendering,
                    onShow = { onSub(-1); onPreferred(it) }, onAdd = { onPicking(true) }, showOriginal = members.isEmpty())
            }
            Spacer(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = if (picking || chrome && active && obj != null) 0.7f else 0f))
                .windowInsetsBottomHeight(WindowInsets.safeDrawing))
        }
    }
}

/** Définition des versions dans la visionneuse (grand côté, en pixels). */
private const val VERSION_PX = 2048

/** Au-delà de ce zoom, la zone visible est décodée depuis le fichier en pleine définition. */
private const val HD_ZOOM = 1.3f

/** Zone de l'image en pleine définition ([area] : fractions de l'image non tournée). */
private class HdTile(val bitmap: ImageBitmap, val area: androidx.compose.ui.geometry.Rect)

/**
 * Zone visible, en fractions de l'image non tournée : l'écran [screen] ramené dans la boîte ajustée [fit] (agrandie de
 * [zoom] autour de son centre, décalée de [pan]), puis la rotation d'affichage ([rotation], sens horaire) défaite.
 */
/** Point touché à l'écran → fractions de l'image d'origine (zoom, décalage et rotation défaits) ; null hors de l'image. */
internal fun screenToImage(s: Offset, screen: Size, fit: Size, zoom: Float, pan: Offset, rotation: Int): Offset? {
    val lx = fit.width / 2 + (s.x - screen.width / 2 - pan.x) / zoom
    val ly = fit.height / 2 + (s.y - screen.height / 2 - pan.y) / zoom
    if (fit.width <= 0f || fit.height <= 0f || lx !in 0f..fit.width || ly !in 0f..fit.height) return null
    return unrotate(lx / fit.width, ly / fit.height, rotation)
}

/** Fractions (u, v) de l'image affichée, tournée de [rotation] (sens horaire), vers celles de l'image d'origine. */
private fun unrotate(u: Float, v: Float, rotation: Int): Offset = when ((rotation % 360 + 360) % 360) {
    90 -> Offset(v, 1 - u)
    180 -> Offset(1 - u, 1 - v)
    270 -> Offset(1 - v, u)
    else -> Offset(u, v)
}

internal fun hdRegion(screen: Size, fit: Size, zoom: Float, pan: Offset, rotation: Int): androidx.compose.ui.geometry.Rect? {
    fun lx(sx: Float) = (fit.width / 2 + (sx - screen.width / 2 - pan.x) / zoom).coerceIn(0f, fit.width) / fit.width
    fun ly(sy: Float) = (fit.height / 2 + (sy - screen.height / 2 - pan.y) / zoom).coerceIn(0f, fit.height) / fit.height
    val u0 = lx(0f); val u1 = lx(screen.width); val v0 = ly(0f); val v1 = ly(screen.height)
    if (u1 - u0 <= 0f || v1 - v0 <= 0f) return null
    val a = unrotate(u0, v0, rotation); val b = unrotate(u1, v1, rotation)
    return androidx.compose.ui.geometry.Rect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
}

/** L'original, puis les versions au look de la photo ; enfin, l'ajout d'un look. */
@Composable
private fun VersionStrip(
    versions: List<LookVersion>, shown: LookVersion?, original: ImageBitmap?, actions: GalleryActions, rendering: Boolean,
    onShow: (String?) -> Unit, onAdd: () -> Unit, showOriginal: Boolean = true,
) {
    val title = stringResource(R.string.viewer_versions)
    LazyRow(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.7f)).testTag("versions").semantics { contentDescription = title },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showOriginal && versions.isNotEmpty()) item(key = "original") { LookCard(stringResource(R.string.viewer_original), original, shown == null) { onShow(null) } }
        items(versions, key = { it.id }) { v ->
            val img by produceState<ImageBitmap?>(null, v.id) { value = actions.versionImage(v, 240) }
            LookCard(v.name, img, shown?.id == v.id) { onShow(v.look) }
        }
        item(key = "add") { AddLookCell(rendering, onAdd) }
    }
}

/** Version montrée : celle du look [preferred] ; pour un groupe de vues, son image calculée à défaut. */
internal fun shownVersion(mine: List<LookVersion>, preferred: String?, stack: Boolean): LookVersion? =
    mine.firstOrNull { it.look == preferred } ?: if (stack) mine.firstOrNull { it.look in MERGED } else null

/** Nature d'un groupe de vues (empilement, HDR…). */
@Composable
internal fun mergeKindLabel(kind: String?): String = stringResource(when (kind) {
    HDR -> R.string.merge_kind_hdr
    ND -> R.string.merge_kind_nd
    MEDIAN -> R.string.merge_kind_median
    TRAILS -> R.string.merge_kind_trails
    DEXP -> R.string.merge_kind_dexp
    dev.zremote.app.BEST -> R.string.merge_kind_best
    else -> R.string.merge_kind_fusion
})

/** Empilement : la fusion, puis chacune de ses vues (numérotées dans l'ordre de prise). */
@Composable
private fun StackStrip(members: List<Int>, sub: Int, shownFusion: LookVersion?, fusion: LookVersion?, actions: GalleryActions,
                       onSub: (Int) -> Unit, onResult: () -> Unit) {
    val title = stringResource(R.string.viewer_stack_shots)
    LazyRow(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.7f)).testTag("stack-shots").semantics { contentDescription = title },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (fusion != null) item(key = "fusion") {
            val img by produceState<ImageBitmap?>(null, fusion.id) { value = actions.versionImage(fusion, 240) }
            LookCard(stringResource(R.string.viewer_stack_result), img, sub < 0 && shownFusion != null, onResult)
        }
        itemsIndexed(members, key = { _, h -> h }) { i, h ->
            val img by produceState<ImageBitmap?>(null, h) { value = actions.thumbnail(h) }
            LookCard("${i + 1}", img, sub == i) { onSub(i) }
        }
    }
}

/** « Ajouter un look » ; pendant un rendu, l'indicateur d'attente. */
@Composable
private fun AddLookCell(rendering: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.viewer_add_look)
    Column(Modifier.width(76.dp).clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick)
        .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(4.dp)).border(1.dp, Amber.copy(alpha = 0.6f), RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center) {
            if (rendering) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Amber)
            else Icon(ZIcons.Look, null, Modifier.size(18.dp), tint = Amber)
        }
        Text(stringResource(R.string.viewer_add_look_short), Modifier.padding(top = 3.dp), color = Amber, style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Choix du look d'une nouvelle version : vignettes rendues sur la photo, puis annuler ou enregistrer. */
@Composable
private fun LookPicker(looks: LookState, source: ImageBitmap?, picked: String, edits: LookEdits, onPick: (String) -> Unit, onCancel: () -> Unit,
                       onSave: () -> Unit, onSaveNew: (dev.zremote.camera.LookParams) -> Unit) {
    val choices = remember(looks) { looks.all.filter { it.id != Looks.NATURAL } }
    val thumbs = rememberLookThumbs(source, choices.map { Triple(it.id, edits.params(looks, it.id), 1f) })
    var adjust by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 10.dp, vertical = 8.dp).testTag("look_picker"),
        verticalArrangement = ZGap) {
        ZNote(stringResource(R.string.viewer_hold_original))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(choices, key = { it.id }) { l -> LookCard(l.name.toString(), thumbs[l.id], l.id == picked) { onPick(l.id) } }
        }
        if (adjust) LookAdjust(looks, picked, edits, source, onSaveNew)
        ZButtons {
            ZButton(stringResource(R.string.cancel_action), onCancel, Modifier.weight(1f))
            ZButton(stringResource(if (adjust) R.string.look_adjust_hide else R.string.look_adjust), { adjust = !adjust }, Modifier.weight(1f))
            ZButton(stringResource(R.string.look_review_save), onSave, Modifier.weight(1f), primary = true)
        }
    }
}

private fun Size.center() = Offset(width / 2f, height / 2f)

/** Zone AF : coins ambrés, d'épaisseur constante quel que soit l'agrandissement. */
@Composable
private fun AfMark(af: AfBox, zoom: Float, modifier: Modifier) {
    Canvas(modifier.clearAndSetSemantics {}) {
        val w = af.w * size.width; val h = af.h * size.height
        val l = af.x * size.width - w / 2f; val t = af.y * size.height - h / 2f
        val stroke = 2.dp.toPx() / zoom
        val arm = minOf(w, h) * 0.3f
        val c = Amber
        listOf(Offset(l, t) to Offset(1f, 1f), Offset(l + w, t) to Offset(-1f, 1f), Offset(l, t + h) to Offset(1f, -1f), Offset(l + w, t + h) to Offset(-1f, -1f))
            .forEach { (p, d) ->
                drawLine(c, p, p + Offset(arm * d.x, 0f), stroke, StrokeCap.Square)
                drawLine(c, p, p + Offset(0f, arm * d.y), stroke, StrokeCap.Square)
            }
        drawCircle(c, 1.5.dp.toPx() / zoom, Offset(l + w / 2f, t + h / 2f))
    }
}

/**
 * Informations de prise, en bas de l'image comme la lecture de la visée : vitesse, ouverture, ISO, correction (en
 * grand) ; en mode complet, focale, objectif, mesure, flash, fichier, et l'histogramme de la photo.
 */
@Composable
private fun ShotInfo(meta: ShotMeta?, obj: ObjectInfo?, full: Boolean, image: ImageBitmap?, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val histogram by produceState<Histogram?>(null, image, full) {
        val img = image?.takeIf { full } ?: return@produceState
        value = withContext(Dispatchers.Default) {
            runCatching {
                val b = img.asAndroidBitmap()
                val w = minOf(b.width, 240); val h = (b.height * w / b.width.toFloat()).toInt().coerceAtLeast(1)
                val small = android.graphics.Bitmap.createScaledBitmap(b.copy(android.graphics.Bitmap.Config.ARGB_8888, false), w, h, true)
                IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }.let(ImageAnalysis::histogram)
            }.getOrNull()
        }
    }
    val metering = when (meta?.metering) {
        5 -> stringResource(R.string.meter_matrix); 2 -> stringResource(R.string.meter_center); 3 -> stringResource(R.string.meter_spot)
        6 -> stringResource(R.string.meter_highlight); else -> null
    }
    val flash = if (meta?.flashFired == true) stringResource(R.string.flash_fired) else null
    Column(
        modifier.background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))).padding(start = 14.dp, end = 14.dp, top = 28.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (full) histogram?.let { HistogramView(it, Modifier.align(Alignment.End).padding(bottom = 4.dp)) }
        val readout = listOfNotNull(meta?.mode, meta?.shutter, meta?.aperture, meta?.isoText, meta?.bias)
        if (readout.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
            readout.forEachIndexed { i, v ->
                Text(v, color = if (i == 0 && meta?.mode != null) Amber else Color.White, maxLines = 1,
                    style = ReadoutStyle.copy(fontSize = 20.sp, lineHeight = 22.sp))
            }
        }
        if (full) {
            val focal = meta?.focal?.let { f -> meta.focal35?.takeIf { "$it mm" != f }?.let { stringResource(R.string.viewer_focal35, f, it) } ?: f }
            InfoLine(listOfNotNull(focal, meta?.lens))
            InfoLine(listOfNotNull(metering, flash, meta?.model))
            obj?.let { o ->
                InfoLine(listOfNotNull(o.filename, "${o.imageWidth} × ${o.imageHeight}", sizeText(o.compressedSize), formatDate(o.captureDate, locale)))
            }
        } else if (readout.isEmpty() && obj != null) {
            InfoLine(listOf(obj.filename, formatDate(obj.captureDate, locale)))
        }
    }
}

@Composable
private fun InfoLine(parts: List<String>) {
    if (parts.isEmpty()) return
    Text(parts.joinToString("  ·  "), maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = 0.8f),
        style = CapsLabel.copy(fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium))
}
