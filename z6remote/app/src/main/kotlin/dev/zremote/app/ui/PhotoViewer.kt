package dev.zremote.app.ui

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
 */
@Composable
internal fun PhotoViewer(
    handles: List<Int>, start: Int, actions: GalleryActions,
    info: Int, onInfo: (Int) -> Unit, showAf: Boolean, onAf: (Boolean) -> Unit,
    onDelete: (Int) -> Unit, onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val pager = rememberPagerState(initialPage = handles.indexOf(start).coerceAtLeast(0)) { handles.size }
    var zoomed by remember { mutableStateOf(false) }
    var chrome by rememberSaveable { mutableStateOf(true) }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("viewer")) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, beyondViewportPageCount = 1, key = { handles[it] }) { page ->
            ViewerPage(handles[page], actions, active = page == pager.currentPage, info = info, showAf = showAf, chrome = chrome,
                onZoomed = { zoomed = it }, onTap = { chrome = !chrome })
        }
        val handle = handles.getOrNull(pager.currentPage) ?: return@Box
        val obj by produceState<ObjectInfo?>(null, handle) { value = actions.info(handle) }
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
                    Text(stringResource(R.string.viewer_photo, pager.currentPage + 1, handles.size), color = Color.White.copy(alpha = 0.6f),
                        style = CapsLabel.copy(fontSize = 10.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium))
                }
                BarButton("AF", stringResource(if (showAf) R.string.viewer_af_shown else R.string.viewer_af_hidden), showAf) { onAf(!showAf) }
                BarButton("DISP", stringResource(when (info) { 0 -> R.string.viewer_info_bare; 1 -> R.string.viewer_info_standard; else -> R.string.viewer_info_full }),
                    info != 1) { onInfo((info + 1) % 3) }
                ViewerIcon(ZIcons.Download, stringResource(R.string.download)) { actions.download(handle) }
                ViewerIcon(ZIcons.Delete, stringResource(R.string.gallery_delete), tint = ErrorRed) { onDelete(handle) }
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
) {
    val thumb by produceState<ImageBitmap?>(null, handle) { value = actions.thumbnail(handle) }
    val full by produceState<ImageBitmap?>(null, handle) { value = actions.preview(handle) }
    val meta by produceState<ShotMeta?>(null, handle) { value = actions.shot(handle) }
    val obj by produceState<ObjectInfo?>(null, handle) { value = actions.info(handle) }
    val image = full ?: thumb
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
        Box(
            Modifier.fillMaxSize()
                .pointerInput(handle) {
                    detectTapGestures(onTap = { tap() }, onDoubleTap = { o ->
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
                    if (showAf) meta?.af?.let { AfMark(it, zoom, Modifier.fillMaxSize()) }
                }
            }
        }
        if (image == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.dp, color = Amber)
        if (showAf && chrome && meta != null && meta?.af == null) {
            Text(stringResource(R.string.viewer_af_none), Modifier.align(Alignment.TopCenter).padding(top = 76.dp).windowInsetsPadding(WindowInsets.safeDrawing)
                .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 5.dp),
                color = Color.White.copy(alpha = 0.85f), style = CapsLabel.copy(fontSize = 11.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium))
        }
        if (info > 0) ShotInfo(meta, obj, full = info == 2, image = image,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing))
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
