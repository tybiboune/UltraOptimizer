package dev.zremote.app.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import dev.zremote.camera.LpFollow
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import dev.zremote.camera.PropFormat
import dev.zremote.camera.allowedValues
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zremote.app.R
import dev.zremote.camera.LightDrawing
import dev.zremote.camera.LightPlan
import dev.zremote.camera.LpCursor
import dev.zremote.camera.LpPace
import dev.zremote.camera.LpPoint
import dev.zremote.camera.LpPreset
import kotlin.math.min
import kotlin.math.sin

/** Couleur du trait de lumière (guide et dessin). */
private val LightInk = Color(0xFF7FE3FF)
private val MoveInk = Color(0xFFFF9F43)
private val LP_DURATIONS = listOf(0, 5, 10, 15, 20, 30, 45, 60, 90, 120)
private val LP_PRESETS = listOf(
    LpPreset.HEART to R.string.lp_heart, LpPreset.STAR to R.string.lp_star, LpPreset.INFINITY to R.string.lp_infinity,
    LpPreset.CIRCLE to R.string.lp_circle, LpPreset.SPIRAL to R.string.lp_spiral, LpPreset.FLOWER to R.string.lp_flower,
    LpPreset.WAVE to R.string.lp_wave, LpPreset.BOLT to R.string.lp_bolt, LpPreset.SMILEY to R.string.lp_smiley,
)
private val LP_ISOS = listOf(100, 200, 400, 800)
private val LP_APERTURES = listOf(5.6, 8.0, 11.0, 16.0, null)
/** Durée de chaque vue des poses enchaînées (s). */
private val LP_FRAMES = listOf(0.25f, 0.5f, 1f)

/**
 * Vitesse fixe que prendra la pose (s) : la plus courte, jusqu'à 30 s, qui couvre le tracé, parmi celles du boîtier
 * (ou la gamme usuelle s'il ne les donne pas hors M) ; null : pose B.
 */
private fun lpShutterSeconds(camera: CameraUi, totalMs: Long): Double? {
    val secs = totalMs / 1000.0
    val code = camera.shutterCode
    val known = code?.let { c -> camera.properties[c]?.allowedValues().orEmpty().mapNotNull { PropFormat.physical(c, it) } }.orEmpty().filter { it >= 1.0 }
    val stops = known.ifEmpty { listOf(1.0, 1.3, 1.6, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0, 13.0, 15.0, 20.0, 25.0, 30.0) }
    return stops.filter { it >= secs - 1e-6 && it <= 30.0 + 1e-6 }.minOrNull()
}

/** Pas des boutons de taille : ×1,25 / ÷1,25. */
private const val LP_STEP = 1.25f

/** Le modèle lui-même en pictogramme : ses traits, ramenés dans le carré de l'icône (proportions gardées). */
private fun presetGlyph(p: LpPreset): Glyph {
    val d = LightDrawing.preset(p, 1f)
    val b = d.bounds()!!
    val span = maxOf(b[2] - b[0], b[3] - b[1]).coerceAtLeast(1e-3f)
    return { c ->
        val side = size.minDimension * 0.86f
        val ox = (size.width - side) / 2 + (side - (b[2] - b[0]) / span * side) / 2
        val oy = (size.height - side) / 2 + (side - (b[3] - b[1]) / span * side) / 2
        d.strokes.forEach { s ->
            val path = Path()
            s.forEachIndexed { i, pt ->
                val x = ox + (pt.x - b[0]) / span * side; val y = oy + (pt.y - b[1]) / span * side
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, c, style = Stroke(size.minDimension * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Centre de la figure (fractions du cadre). */
private fun LightDrawing.center(): Pair<Float, Float> = bounds()?.let { (it[0] + it[2]) / 2 to (it[1] + it[3]) / 2 } ?: (.5f to .5f)

/** Pinceau lumineux, plein écran sur la prise de vue : le dessin, puis le guide pendant la pose. */
@Composable
internal fun LightPaintLayer(lp: LightPaintUi, camera: CameraUi, actions: CameraActions) {
    val run = lp.run
    when {
        lp.testing -> LpTestView(lp, actions)
        run == null && lp.placing -> LpPlacingView(lp, camera.frame, actions)
        run == null -> LightPaintEditor(lp, camera, actions)
        run.brush -> BrushGuide(lp, run, actions)
        else -> LightPaintGuide(lp, run, camera.frame, actions)
    }
}

/**
 * Dessin : la figure se trace du doigt sur la visée figée (assombrie, pour voir la lumière comme elle sortira) ;
 * réglages et lancement à côté (paysage) ou dessous (portrait).
 */
@Composable
private fun LightPaintEditor(lp: LightPaintUi, camera: CameraUi, actions: CameraActions) {
    BackHandler { actions.closeLightPainting() }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val landscape = maxWidth > maxHeight
        if (landscape) Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { DrawingArea(lp, actions) }
            LpPanel(lp, camera, actions, Modifier.width(290.dp).fillMaxHeight())
        } else Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { DrawingArea(lp, actions) }
            LpPanel(lp, camera, actions, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
private fun DrawingArea(lp: LightPaintUi, actions: CameraActions) {
    val d = lp.drawing
    val current = remember { mutableStateListOf<LpPoint>() }
    // Deux doigts : la figure s'agrandit, se réduit et se déplace (aperçu en direct, enregistrée au lâcher)
    var pinched by remember { mutableStateOf<LightDrawing?>(null) }
    val shown = pinched ?: d
    val description = stringResource(R.string.lp_description)
    Box(Modifier.aspectRatio(d.aspect).semantics { contentDescription = description }.testTag("lp-draw")) {
        lp.frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, alpha = 0.5f) }
        Canvas(Modifier.fillMaxSize().pointerInput(d) {
            awaitEachGesture {
                val down = awaitFirstDown()
                // Instants du trait à la suite du dessin (le rythme « du dessin » ne regarde que l'intérieur des traits)
                val offset = (d.strokes.lastOrNull()?.last()?.t ?: -1_000L) + 1_000L
                fun point(o: Offset, t: Long) = LpPoint((o.x / size.width).coerceIn(0f, 1f), (o.y / size.height).coerceIn(0f, 1f), offset + t - down.uptimeMillis)
                current.clear(); current += point(down.position, down.uptimeMillis)
                var zoom = 1f; var pan = Offset.Zero; var pinch = false
                while (true) {
                    val e = awaitPointerEvent()
                    val pressed = e.changes.count { it.pressed }
                    if (pressed == 0) break
                    if (pressed >= 2 && !d.isEmpty) {
                        // Second doigt posé : plus de trait, la figure suit le pincement
                        pinch = true; current.clear()
                        zoom *= e.calculateZoom(); pan += e.calculatePan()
                        pinched = d.transformed(zoom, pan.x / size.width, pan.y / size.height)
                        e.changes.forEach { it.consume() }
                        continue
                    }
                    if (pinch) { e.changes.forEach { it.consume() }; continue }      // un doigt reste après le pincement : rien
                    val c = e.changes.firstOrNull { it.id == down.id } ?: continue
                    c.consume()
                    current += point(c.position, c.uptimeMillis)
                }
                if (pinch) pinched?.let { actions.lpDraw(it) }
                else if (current.size > 1) actions.lpDraw(LightDrawing(d.strokes + listOf(current.toList()), d.aspect))
                current.clear(); pinched = null
            }
        }) {
            shown.strokes.forEach { s -> lightStroke(s, glow = true); drawCircle(Color.White, 4.dp.toPx(), at(s[0])) }
            if (current.size > 1) lightStroke(current, glow = true)
            // Dernière répétition au pinceau-téléphone : le geste relevé, plein où l'écran éclairait
            lp.brushResult?.takeIf { lp.brush.on && pinched == null }?.trace?.let { tr ->
                for (i in 1 until tr.size) {
                    val (ax, ay, al) = tr[i - 1]; val (bx, by, bl) = tr[i]
                    drawLine(if (al && bl) BrushTraceInk else BrushTraceInk.copy(alpha = 0.25f), Offset(ax * size.width, ay * size.height),
                        Offset(bx * size.width, by * size.height), (if (al && bl) 2.5f else 1.2f) * density)
                }
            }
        }
        if (d.isEmpty && current.isEmpty()) Text(stringResource(R.string.lp_draw_hint), Modifier.align(Alignment.Center), color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LpPanel(lp: LightPaintUi, camera: CameraUi, actions: CameraActions, modifier: Modifier) {
    val d = lp.drawing
    val plan = remember(d, lp.pace, lp.durationS) { d.plan(lp.pace, lp.durationS * 1_000L) }
    val locale = LocalConfiguration.current.locales[0]
    val smaller = stringResource(R.string.lp_smaller); val bigger = stringResource(R.string.lp_bigger)
    Column(modifier.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = ZGap) {
        Text(stringResource(R.string.lp_title), style = MaterialTheme.typography.titleSmall, color = Color.White)
        ZNote(if (plan == null) stringResource(R.string.lp_draw_hint)
            else stringResource(R.string.lp_info, String.format(locale, "%.1f", plan.totalMs / 1000.0), d.strokes.size))
        val b = lp.brush
        // Lumière : le téléphone lui-même (en main), ou une autre lampe guidée par l'écran
        ZSection(stringResource(R.string.lp_light)) {
            ZChoices(listOf(
                MenuOption(stringResource(R.string.lp_light_phone), b.on) { actions.lpBrush(b.copy(on = true)) },
                MenuOption(stringResource(R.string.lp_light_other), !b.on) { actions.lpBrush(b.copy(on = false)) },
            ), columns = 1)
        }
        LpPlaceSection(lp, actions)
        lp.brushResult?.takeIf { b.on }?.let { r ->
            ZNote(stringResource(R.string.lp_brush_result, "${(r.score.coverage * 100).roundToInt()} %", "${(r.score.meanCross * 100).roundToInt()} %") +
                (r.score.meanLateMs?.let { " · " + stringResource(R.string.lp_brush_result_late, String.format(locale, "%.1f", it / 1000.0)) } ?: ""),
                Modifier.testTag("lp-brush-result"))
        }
        ZButtons {
            ZButton(stringResource(R.string.lp_undo), { actions.lpDraw(LightDrawing(d.strokes.dropLast(1), d.aspect)) }, Modifier.weight(1f), enabled = !d.isEmpty)
            ZButton(stringResource(R.string.lp_clear), { actions.lpDraw(LightDrawing(emptyList(), d.aspect)) }, Modifier.weight(1f), enabled = !d.isEmpty)
        }
        ZSection(stringResource(R.string.lp_presets)) {
            ZChoices(LP_PRESETS.map { (p, r) -> MenuOption(stringResource(r), glyph = presetGlyph(p)) { actions.lpDraw(LightDrawing.preset(p, d.aspect)) } }, columns = 3)
        }
        // Taille : boutons pas à pas, plein cadre ; ou deux doigts sur le dessin
        ZSection(stringResource(R.string.lp_size)) {
            val pct = (d.extent * 100).roundToInt()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ZButton("−", { actions.lpDraw(d.transformed(1 / LP_STEP)) }, Modifier.weight(1f).semantics { contentDescription = smaller },
                    enabled = !d.isEmpty && d.extent > LightDrawing.MIN_EXTENT + .005f)
                Text(if (d.isEmpty) "–" else "$pct %", Modifier.weight(1f).testTag("lp-size"), color = Color.White, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium)
                ZButton("+", { actions.lpDraw(d.transformed(LP_STEP)) }, Modifier.weight(1f).semantics { contentDescription = bigger },
                    enabled = !d.isEmpty && d.transformed(LP_STEP).extent > d.extent + .005f)
                ZButton(stringResource(R.string.lp_fit), { actions.lpDraw(d.transformed(100f, .5f - d.center().first, .5f - d.center().second)) }, Modifier.weight(1.6f),
                    enabled = !d.isEmpty)
            }
            ZNote(stringResource(R.string.lp_pinch_hint))
        }
        if (b.on) BrushSection(b, actions)
        // Prise de vue : une pose B (aucune image du boîtier pendant la pose) ou des vues courtes enchaînées
        if (!b.on) ZSection(stringResource(R.string.lp_mode)) {
            ZChoices(listOf(
                MenuOption(stringResource(R.string.lp_chain), lp.chain) { actions.lpChain(true, lp.frameS) },
                MenuOption(stringResource(R.string.lp_single), !lp.chain) { actions.lpChain(false, lp.frameS) },
            ), columns = 1)
            if (lp.chain) {
                ZChoices(LP_FRAMES.map { f -> MenuOption(if (f < 1f) "1/${(1 / f).toInt()} s" else "${f.toInt()} s", f == lp.frameS) { actions.lpChain(true, f) } })
                plan?.let { pl ->
                    ZNote(stringResource(R.string.lp_chain_note, ((pl.totalMs / 1000f) / lp.frameS).toInt().coerceAtLeast(1) + 1,
                        String.format(locale, "%.2f", lp.frameS).trimEnd('0').trimEnd(',', '.')))
                }
            }
        }
        // Réglages de la pose : l'appli règle le boîtier (M, ISO, ouverture, sans AF, vitesse ou pose B), puis rétablit
        ZSection(stringResource(R.string.lp_exposure)) {
            ZNote(stringResource(R.string.lp_iso))
            ZChoices(LP_ISOS.map { v -> MenuOption("$v", v == lp.iso) { actions.lpExposure(v, lp.fNumber) } })
            ZNote(stringResource(R.string.lp_aperture))
            val keep = stringResource(R.string.lp_keep)
            ZChoices(LP_APERTURES.map { f -> MenuOption(if (f == null) keep else "f/" + (if (f % 1.0 == 0.0) "${f.toInt()}" else "$f"), f == lp.fNumber) { actions.lpExposure(lp.iso, f) } })
            if (b.on) ZNote(stringResource(if (b.timed) R.string.lp_brush_exposure_timed else R.string.lp_brush_exposure))
            else if (lp.chain) ZNote(stringResource(R.string.lp_chain_exposure, String.format(locale, "%.2f", lp.frameS).trimEnd('0').trimEnd(',', '.')))
            else plan?.let { pl ->
                val drawn = String.format(locale, "%.1f", pl.totalMs / 1000.0)
                val shutter = lpShutterSeconds(camera, pl.totalMs)
                ZNote(if (shutter != null) stringResource(R.string.lp_exposure_timed, String.format(locale, "%.0f", shutter), drawn)
                    else stringResource(R.string.lp_exposure_bulb, drawn))
            }
            ZNote(stringResource(R.string.lp_exposure_tips))
            LpAmbient(lp, plan, actions)
            LpTestSection(lp, camera, actions)
        }
        if (!b.on || b.timed) ZSection(stringResource(R.string.lp_pace)) {
            ZChoices(listOf(
                MenuOption(stringResource(R.string.lp_pace_drawn), lp.pace == LpPace.DRAWN) { actions.lpSettings(LpPace.DRAWN, lp.durationS, lp.mirror) },
                MenuOption(stringResource(R.string.lp_pace_even), lp.pace == LpPace.EVEN) { actions.lpSettings(LpPace.EVEN, lp.durationS, lp.mirror) },
            ))
        }
        if (!b.on || b.timed) ZSection(stringResource(R.string.lp_duration)) {
            val auto = stringResource(R.string.lp_auto)
            ZChoices(LP_DURATIONS.map { s -> MenuOption(if (s == 0) auto else "$s s", s == lp.durationS) { actions.lpSettings(lp.pace, s, lp.mirror) } }, columns = 5)
        }
        if (!b.on) {
            ZChoices(listOf(MenuOption(stringResource(R.string.lp_mirror), lp.mirror) { actions.lpSettings(lp.pace, lp.durationS, !lp.mirror) }), columns = 1)
            LpTrackSection(lp, actions)
        }
        val start = rememberLpStart(lp, actions)
        ZButtons {
            ZButton(stringResource(R.string.lp_rehearse), { start(true) }, Modifier.weight(1f), enabled = plan != null)
            ZButton(stringResource(R.string.lp_shoot), { start(false) }, Modifier.weight(1.4f), enabled = plan != null && camera.connected, primary = true)
        }
        ZButton(stringResource(R.string.lp_close), { actions.closeLightPainting() }, Modifier.fillMaxWidth(), quiet = true)
    }
}

/**
 * Placement (bloc 8.1) : distance conseillée d'après la focale et la taille de la figure — celle du geste pour le
 * pinceau-téléphone, choisie pour une autre lampe.
 */
@Composable
private fun LpPlaceSection(lp: LightPaintUi, actions: CameraActions) {
    val locale = LocalConfiguration.current.locales[0]
    fun num(v: Double) = String.format(locale, if (v < 10) "%.1f" else "%.0f", v).removeSuffix(",0").removeSuffix(".0")
    val sceneM = if (lp.brush.on) dev.zremote.camera.LpSetup.brushSceneM(lp.brush.spanDeg) else lp.sceneM
    ZSection(stringResource(R.string.lp_place)) {
        if (!lp.brush.on) {
            ZNote(stringResource(R.string.lp_scene))
            ZChoices(dev.zremote.camera.LpSetup.SCENE_SIZES.map { m -> MenuOption("${num(m)} m", m == lp.sceneM) { actions.lpScene(m) } }, columns = 4)
        }
        val dist = dev.zremote.camera.LpSetup.distanceM(lp.drawing, sceneM, lp.focal35)
        ZNote(when {
            lp.drawing.isEmpty -> stringResource(R.string.lp_draw_hint)
            dist == null || lp.focal35 == null -> stringResource(R.string.lp_place_no_focal)
            else -> stringResource(R.string.lp_place_at, num(dist), num(lp.focal35), num(sceneM))
        }, Modifier.testTag("lp-place"))
        if (!lp.drawing.isEmpty) ZButton(stringResource(R.string.lp_place_calibrate), { actions.lpPlacing(true) }, Modifier.fillMaxWidth().testTag("lp-calibrate"))
    }
}

/**
 * Calage par la visée (bloc 8.1) : la visée du boîtier en direct, la figure en fantôme, son départ cerclé d'orange et
 * la torche repérée ; l'écran, tourné vers le peintre, lui dit de quel côté aller (miroir comme le guide).
 */
@Composable
private fun LpPlacingView(lp: LightPaintUi, liveFrame: ImageBitmap?, actions: CameraActions) {
    BackHandler { actions.lpPlacing(false) }
    KeepBright(true)
    val d = lp.drawing
    val start = d.strokes.firstOrNull()?.firstOrNull()
    val spot = lp.spot
    val there = spot != null && start != null && kotlin.math.hypot(spot.first - start.x, spot.second - start.y) < PLACE_NEAR
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("lp-placing")) {
        Canvas(Modifier.fillMaxSize()) {
            (liveFrame ?: lp.frame)?.let { drawBackdrop(it, d.aspect, lp.mirror, if (liveFrame != null) 0.85f else 0.35f) }
            val fit = Fit(size, d.aspect, lp.mirror)
            val round = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            d.strokes.forEach { s ->
                drawPath(Path().apply { s.forEachIndexed { i, p -> val o = fit.at(p.x, p.y); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } },
                    LightInk.copy(alpha = 0.45f), style = round)
            }
            val target = start?.let { fit.at(it.x, it.y) }
            target?.let { drawCircle(MoveInk, 22.dp.toPx(), it, style = Stroke(3.dp.toPx())) }
            spot?.let { (x, y) ->
                val o = fit.at(x, y)
                if (target != null && !there) drawLine(Color.White.copy(alpha = 0.6f), o, target, 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 8.dp.toPx())))
                drawCircle(if (there) LightInk else Color.White, 12.dp.toPx(), o, style = Stroke(3.dp.toPx()))
            }
        }
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.lp_placing_title), color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(stringResource(when { spot == null -> R.string.lp_placing_unseen; there -> R.string.lp_placing_there; else -> R.string.lp_placing_move }),
                Modifier.padding(top = 6.dp).testTag("lp-placing-note"), color = if (there) LightInk else if (spot == null) Color.Gray else MoveInk,
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            if (liveFrame == null) Text(stringResource(R.string.lp_placing_no_live), Modifier.padding(top = 6.dp), color = Color.Gray,
                style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
        ZButton(stringResource(R.string.lp_placing_done), { actions.lpPlacing(false) },
            Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).testTag("lp-placing-done"), primary = true)
    }
}

/** Écart (fraction du cadre) sous lequel la torche est « au départ ». */
private const val PLACE_NEAR = 0.06f

/**
 * Vue test (bloc 8.2) : expliquée avant d'être lancée ; son bilan (réglage changé ou non) reste affiché ensuite.
 */
@Composable
private fun LpTestSection(lp: LightPaintUi, camera: CameraUi, actions: CameraActions) {
    var asking by remember { mutableStateOf(false) }
    ZButton(stringResource(R.string.lp_test), { asking = true }, Modifier.fillMaxWidth().testTag("lp-test"), enabled = camera.connected)
    lp.testNote?.let { ZNote(it, Modifier.testTag("lp-test-note")) }
    if (asking) ZConfirm(stringResource(R.string.lp_test_title), stringResource(R.string.lp_test_go), { asking = false; actions.lpTestShot() },
        { asking = false }, stringResource(R.string.cancel_action)) {
        Text(stringResource(R.string.lp_test_explain, dev.zremote.camera.LightTrace.TEST_S) +
            (if (lp.brush.on) "\n\n" + stringResource(R.string.lp_test_wave_phone) else ""), Modifier.testTag("lp-test-explain"))
    }
}

/**
 * Pendant la vue test : pinceau-téléphone, l'écran éclaire (couleur du pinceau) ; autre lampe, noir. Un bouton arrête.
 */
@Composable
private fun LpTestView(lp: LightPaintUi, actions: CameraActions) {
    BackHandler { actions.cancelSequence() }
    val light = lp.brush.on
    KeepBright(light)
    Box(Modifier.fillMaxSize().background(if (light) Color(0xFF000000.toInt() or lp.brush.color) else Color.Black).testTag("lp-testing")) {
        Text(stringResource(if (light) R.string.lp_test_wave_phone else R.string.lp_test_running), Modifier.align(Alignment.Center).padding(24.dp),
            color = if (light) Color.Black.copy(alpha = 0.5f) else Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        ZButton(stringResource(R.string.cancel_action), { actions.cancelSequence() }, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp), quiet = true)
    }
}

/**
 * Ambiance (bloc 8.3) : le fond prévu pendant la pose, d'après la visée mesurée à l'ouverture ; trop clair, en orange,
 * avec le réglage plus sombre proposé (fermer, baisser l'ISO).
 */
@Composable
private fun LpAmbient(lp: LightPaintUi, plan: LightPlan?, actions: CameraActions) {
    val v = lp.lv ?: return
    val poseS = if (lp.chain && !lp.brush.on) lp.frameS.toDouble() else plan?.let { it.totalMs / 1000.0 } ?: return
    val f = lp.fNumber ?: v.f0
    val level = dev.zremote.camera.LpSetup.background(v.mean, v.s0, v.iso0, v.f0, poseS, lp.iso.toDouble(), f)
    val over = dev.zremote.camera.LpSetup.overEv(level)
    val locale = LocalConfiguration.current.locales[0]
    if (over < 0.3) { ZNote(stringResource(R.string.lp_ambient_ok), Modifier.testTag("lp-ambient")); return }
    ZNote(stringResource(R.string.lp_ambient_bright, String.format(locale, "%.1f", poseS).removeSuffix(",0").removeSuffix(".0"),
        String.format(locale, "%.1f", over)), Modifier.testTag("lp-ambient"), warn = true)
    val (iso, fNumber) = dev.zremote.camera.LpSetup.darker(lp.iso, f, over, LP_ISOS, LP_APERTURES.filterNotNull())
    if (iso != lp.iso || fNumber != f) ZButton(stringResource(R.string.lp_ambient_fix, iso, if (fNumber % 1.0 == 0.0) "${fNumber.toInt()}" else "$fNumber"),
        { actions.lpExposure(iso, fNumber) }, Modifier.fillMaxWidth())
}

/**
 * Pinceau-téléphone : rythme (libre ou minuté), taille du geste, couleur et forme de la lumière, guidage par le son et
 * les vibrations, précision (écart toléré avant que l'écran s'éteigne) ; et comment lire le son.
 */
@Composable
private fun BrushSection(b: LpBrush, actions: CameraActions) {
    ZSection(stringResource(R.string.lp_brush)) {
        ZNote(stringResource(R.string.lp_brush_note))
        ZChoices(listOf(
            MenuOption(stringResource(R.string.lp_brush_free), !b.timed) { actions.lpBrush(b.copy(timed = false)) },
            MenuOption(stringResource(R.string.lp_brush_timed), b.timed) { actions.lpBrush(b.copy(timed = true)) },
        ))
    }
    ZSection(stringResource(R.string.lp_brush_gesture)) {
        ZChoices(listOf(45 to R.string.lp_brush_small, 70 to R.string.lp_brush_medium, 100 to R.string.lp_brush_large).map { (deg, r) ->
            MenuOption(stringResource(r), b.spanDeg == deg) { actions.lpBrush(b.copy(spanDeg = deg)) }
        })
        ZNote(stringResource(R.string.lp_brush_gesture_note))
    }
    ZSection(stringResource(R.string.lp_brush_color)) {
        ZChoices(BRUSH_COLORS.map { (c, r) -> MenuOption(stringResource(r), !b.rainbow && b.color == c) { actions.lpBrush(b.copy(color = c, rainbow = false)) } } +
            MenuOption(stringResource(R.string.lp_brush_rainbow), b.rainbow) { actions.lpBrush(b.copy(rainbow = true)) }, columns = 3)
        ZChoices(listOf(R.string.lp_brush_full, R.string.lp_brush_mid, R.string.lp_brush_fine).mapIndexed { i, r ->
            MenuOption(stringResource(r), b.size == i) { actions.lpBrush(b.copy(size = i)) }
        })
    }
    ZSection(stringResource(R.string.lp_brush_guide)) {
        ZChoices(listOf(
            MenuOption(stringResource(R.string.lp_brush_sound), b.sound) { actions.lpBrush(b.copy(sound = !b.sound)) },
            MenuOption(stringResource(R.string.lp_brush_vibrate), b.vibrate) { actions.lpBrush(b.copy(vibrate = !b.vibrate)) },
        ))
        ZChoices(listOf(R.string.lp_track_soft, R.string.lp_track_normal, R.string.lp_track_strict).mapIndexed { i, r ->
            MenuOption(stringResource(r), b.level == i) { actions.lpBrush(b.copy(level = i)) }
        })
        ZNote(stringResource(if (b.timed) R.string.lp_brush_sound_help_timed else R.string.lp_brush_sound_help))
    }
}

/** Trace d'une répétition au pinceau-téléphone. */
private val BrushTraceInk = Color(0xFF7FE0FF)

/** Couleurs de la lumière du pinceau-téléphone. */
private val BRUSH_COLORS = listOf(0xFFFFFF to R.string.lp_brush_white, 0xFFB040 to R.string.lp_brush_amber, 0xFF3030 to R.string.lp_brush_red,
    0x30FF60 to R.string.lp_brush_green, 0x3080FF to R.string.lp_brush_blue)

/** Caméra frontale : pose en direct et suivi de la lumière (autorisation demandée au besoin), tolérance. */
@Composable
private fun LpTrackSection(lp: LightPaintUi, actions: CameraActions) {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) pending?.invoke() else actions.lpFollowUnavailable()
        pending = null
    }
    fun withCamera(then: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) then()
        else { pending = then; ask.launch(Manifest.permission.CAMERA) }
    }
    if (lp.chain) {
        // Poses enchaînées : le suivi se fait sur les vues du boîtier, sans la caméra frontale
        ZSection(stringResource(R.string.lp_track)) {
            ZChoices(listOf(MenuOption(stringResource(R.string.lp_track_on), lp.follow) { actions.lpFollow(!lp.follow, lp.followLevel) }), columns = 1)
            if (lp.follow) ZChoices(listOf(R.string.lp_track_soft, R.string.lp_track_normal, R.string.lp_track_strict).mapIndexed { i, r ->
                MenuOption(stringResource(r), i == lp.followLevel) { actions.lpFollow(true, i) }
            })
            ZNote(stringResource(R.string.lp_chain_track_note))
        }
        return
    }
    ZSection(stringResource(R.string.lp_track)) {
        val usable = !lp.followUnavailable
        val live = lp.liveBack && usable
        val follow = lp.follow && usable
        ZChoices(listOf(
            MenuOption(stringResource(R.string.lp_live_back), live) { if (live) actions.lpLiveBack(false) else withCamera { actions.lpLiveBack(true) } },
            MenuOption(stringResource(R.string.lp_track_on), follow) { if (follow) actions.lpFollow(false, lp.followLevel) else withCamera { actions.lpFollow(true, lp.followLevel) } },
        ), columns = 1)
        if (live || follow) ZChoices(listOf(R.string.lp_track_soft, R.string.lp_track_normal, R.string.lp_track_strict).mapIndexed { i, r ->
            MenuOption(stringResource(r), i == lp.followLevel) { actions.lpFollow(lp.follow, i) }
        })
        if ((lp.follow || lp.liveBack) && lp.followUnavailable) ZNote(stringResource(R.string.lp_track_unavailable), error = true)
        else ZNote(stringResource(R.string.lp_track_note))
    }
}

/**
 * Lancement du guide : la caméra frontale (pose en direct, suivi) demande son autorisation d'abord, si besoin ; refusée,
 * le guide part sans elle.
 */
@Composable
private fun rememberLpStart(lp: LightPaintUi, actions: CameraActions): (Boolean) -> Unit {
    val context = LocalContext.current
    var rehearsal by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) actions.lpFollowUnavailable()
        actions.startLightPainting(rehearsal)
    }
    return { r ->
        val wants = !lp.brush.on && !lp.chain && (lp.liveBack || lp.follow) && !lp.followUnavailable
        if (wants && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            rehearsal = r; ask.launch(Manifest.permission.CAMERA)
        } else actions.startLightPainting(r)
    }
}

/**
 * Guide, écran tourné vers le modèle : noir (peu de lumière parasite), le dessin en fantôme, la part déjà tracée
 * lumineuse, ce qui vient en pointillés, le point à suivre ; en haut, allumer ou éteindre, avec un bip à chaque
 * changement. [LightPaintUi.mirror] : retourné, pour que le modèle bouge comme dans un miroir.
 */
@Composable
private fun LightPaintGuide(lp: LightPaintUi, run: LpRun, liveFrame: ImageBitmap?, actions: CameraActions) {
    BackHandler { actions.stopLightPainting() }
    val t by produceState(run.frozenAtMs ?: (System.nanoTime() / 1_000_000 - run.startAtMs), run) {
        run.frozenAtMs?.let { value = it; return@produceState }
        while (true) withInfiniteAnimationFrameNanos { value = it / 1_000_000 - run.startAtMs }
    }
    val plan = run.plan
    val waiting = !run.open && t >= 0                     // compte à rebours fini, obturateur pas encore ouvert
    val c: LpCursor = if (waiting) plan.at(-1) else plan.at(t)
    val live = run.frozenAtMs == null
    val locale = LocalConfiguration.current.locales[0]
    KeepBright(live)
    // Bips : secondes du compte à rebours, allumer, éteindre, fin
    val cue = when { t < 0 -> "n${(-t + 999) / 1000}"; waiting -> "wait"; c.end -> "end"; c.on -> "on${c.stroke}"; else -> "off${c.stroke}" }
    Beeper(cue, live)

    // Caméra frontale : elle tourne pendant tout le guide (prête à l'ouverture) ; relevés et cumul dès l'ouverture
    // Poses enchaînées : retour du boîtier (vues cumulées par le modèle de vue), pas de caméra frontale
    val chained = run.frames != null
    val tracking = !chained && (lp.follow || lp.liveBack) && !lp.followUnavailable
    val composite = remember { LightComposite() }
    LaunchedEffect(run.attempt) { composite.reset() }
    SideEffect { composite.recording = lp.liveBack && run.open && !waiting && t >= 0 && !c.end }
    LightTrackerEffect(tracking && live, actions::lpSeen, actions::lpFollowUnavailable, composite)
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("lp-guide")) {
        // Répétition : la visée du boîtier en direct, pour se placer et voir le geste comme l'appareil le verra ;
        // compte à rebours d'une pose : la visée figée, atténuée ; obturateur ouvert : noir (pas de lumière parasite)
        val backdrop = when { run.rehearsal -> liveFrame ?: lp.frame; !run.open -> lp.frame; else -> null }
        val dim = if (run.rehearsal) 0.75f else 0.3f
        val shown = run.liveImage ?: composite.image?.takeIf { lp.liveBack && tracking }
        Canvas(Modifier.fillMaxSize()) {
            backdrop?.let { img -> drawBackdrop(img, plan.drawing.aspect, lp.mirror, dim) }
            // Pose en direct : la lumière cumulée vue par le téléphone, recalée dans le cadre, sous le dessin
            shown?.let { img -> drawComposite(img, run.warp, plan.drawing.aspect, lp.mirror) }
            drawGuide(plan, t, c, lp.mirror, waiting)
            // Lumière vue par le téléphone, recalée dans le cadre : anneau orange (rouge hors du motif)
            run.seen?.let { (x, y) ->
                val off = run.follow == LpFollow.OFF_TRACK
                drawCircle(if (off) Color(0xFFFF4D4D) else MoveInk, 15.dp.toPx(), Fit(size, plan.drawing.aspect, lp.mirror).at(x, y), style = Stroke(3.dp.toPx()))
            }
        }
        // Essai précédent annulé : le dire pendant le compte à rebours
        run.restarted?.takeIf { t < 0 }?.let { why ->
            Text(stringResource(if (why == LpFollow.LOST) R.string.lp_restart_lost else R.string.lp_restart_off) + " · " +
                stringResource(R.string.lp_attempts, run.attempt), Modifier.align(Alignment.Center).padding(24.dp).testTag("lp-restarted"),
                color = Color(0xFFFF6B6B), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
        if ((tracking || chained && lp.follow) && run.open && t >= 0) {
            val (label, ink) = when (run.follow) {
                LpFollow.ON_TRACK -> stringResource(R.string.lp_track_seen) to LightInk
                LpFollow.OFF_TRACK -> stringResource(R.string.lp_off_track) to Color(0xFFFF6B6B)
                LpFollow.LOST, null -> stringResource(R.string.lp_track_none) to Color.Gray
                LpFollow.WARMING -> stringResource(if (run.seen == null && run.follow == null) R.string.lp_track_none else R.string.lp_track_warming) to Color.Gray
            }
            Text(label, Modifier.align(Alignment.BottomStart).padding(start = 18.dp, bottom = 22.dp).testTag("lp-track"), color = ink,
                style = MaterialTheme.typography.bodyMedium)
        }
        if (chained && run.open && t >= 0) Text(stringResource(R.string.lp_chain_live, run.frames ?: 0),
            Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp).testTag("lp-live"),
            color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
        else if (shown != null && run.open && t >= 0) Text(stringResource(if (run.warp != null) R.string.lp_live_note else R.string.lp_live_aligning),
            Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp).testTag("lp-live"),
            color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
        else if (run.rehearsal && liveFrame != null) Text(stringResource(R.string.lp_rehearsal_live), Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
            color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
        val state = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val (word, ink, note) = when {
                t < 0 -> Triple("${(-t + 999) / 1000}", Color.Gray, stringResource(R.string.lp_get_ready))
                waiting -> Triple("…", Color.Gray, stringResource(R.string.lp_opening))
                c.end -> Triple(stringResource(R.string.lp_done), Color.Gray, "")
                c.on -> Triple(stringResource(R.string.lp_on), LightInk, stringResource(R.string.lp_follow))
                else -> Triple(stringResource(R.string.lp_off), Color.Gray,
                    stringResource(R.string.lp_move, String.format(locale, "%.1f", c.moveLeftMs / 1000.0)))
            }
            Text(word, style = state, color = ink)
            Text(note, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFAAAAAA))
            val clock = String.format(locale, "%.1f / %.1f s", (if (run.open) t else 0L).coerceAtLeast(0) / 1000.0, plan.totalMs / 1000.0)
            Text(stringResource(if (run.rehearsal) R.string.lp_rehearsal else if (chained) R.string.lp_chain_running else R.string.lp_bulb) + " · " + clock,
                style = MaterialTheme.typography.bodyMedium, color = Color(0xFFAAAAAA))
        }
        val progress = if (run.open) (t.toFloat() / plan.totalMs).coerceIn(0f, 1f) else 0f
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0xFF1B1B1B)))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(4.dp).background(LightInk))
        ZButton(stringResource(R.string.lp_stop), { actions.stopLightPainting() }, Modifier.align(Alignment.BottomEnd).padding(14.dp), quiet = true)
    }
}

/** Repère du dessin dans l'écran : cadre aux proportions du dessin, centré, retourné si [mirror]. */
private class Fit(size: Size, aspect: Float, private val mirror: Boolean) {
    val w = min(size.width, size.height * aspect)
    val h = w / aspect
    val left = (size.width - w) / 2
    val top = (size.height - h) / 2
    fun at(x: Float, y: Float) = Offset(left + (if (mirror) 1 - x else x) * w, top + y * h)
}

/**
 * Pose en direct (image du téléphone, cumulée) dans le cadre du guide : recalée par [warp] (coordonnées 0..1 du
 * téléphone vers celles du boîtier), à défaut étirée au cadre ; miroir compris ; « éclaircir » sur ce qui est dessous.
 */
private fun DrawScope.drawComposite(img: ImageBitmap, warp: List<Float>?, aspect: Float, mirror: Boolean) {
    val f = Fit(size, aspect, mirror)
    val m = android.graphics.Matrix().apply { setScale(1f / img.width, 1f / img.height) }
    warp?.let { w -> m.postConcat(android.graphics.Matrix().apply { setValues(floatArrayOf(w[0], w[1], w[2], w[3], w[4], w[5], 0f, 0f, 1f)) }) }
    m.postConcat(android.graphics.Matrix().apply {
        setValues(floatArrayOf(if (mirror) -f.w else f.w, 0f, if (mirror) f.left + f.w else f.left, 0f, f.h, f.top, 0f, 0f, 1f))
    })
    val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.LIGHTEN)
    }
    clipRect(f.left, f.top, f.left + f.w, f.top + f.h) {
        drawIntoCanvas { it.nativeCanvas.drawBitmap(img.asAndroidBitmap(), m, paint) }
    }
}

/** L'image de visée dans le cadre du guide (mêmes proportions, miroir compris), atténuée par [alpha]. */
private fun DrawScope.drawBackdrop(img: ImageBitmap, aspect: Float, mirror: Boolean, alpha: Float) {
    val f = Fit(size, aspect, false)
    val dst = IntOffset(f.left.toInt(), f.top.toInt()) to IntSize(f.w.toInt(), f.h.toInt())
    scale(if (mirror) -1f else 1f, 1f, pivot = Offset(size.width / 2, size.height / 2)) {
        drawImage(img, dstOffset = dst.first, dstSize = dst.second, alpha = alpha)
    }
}

private fun DrawScope.drawGuide(plan: LightPlan, t: Long, c: LpCursor, mirror: Boolean, waiting: Boolean) {
    val fit = Fit(size, plan.drawing.aspect, mirror)
    fun path(points: List<LpPoint>, upTo: Int = points.lastIndex, tail: Offset? = null) = Path().apply {
        points.take(upTo + 1).forEachIndexed { i, p -> val o = fit.at(p.x, p.y); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }
        tail?.let { lineTo(it.x, it.y) }
    }
    val round = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    // Le dessin entier, en fantôme
    plan.drawing.strokes.forEach { drawPath(path(it), LightInk.copy(alpha = 0.16f), style = round) }
    // Ce qui est déjà tracé : lumineux
    val here = fit.at(c.x, c.y)
    if (!waiting && t >= 0) for (g in plan.segments) {
        if (!g.on || t < g.t0) continue
        val p = if (t >= g.t0 + g.d) path(g.points) else path(g.points, c.index, here)
        drawPath(p, LightInk.copy(alpha = 0.3f), style = Stroke(12.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(p, LightInk, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    // Ce qui vient (1,5 s) : pointillés
    if (!waiting && t >= 0 && !c.end) {
        val ahead = Path().apply {
            moveTo(here.x, here.y)
            for (k in 1..15) { val q = plan.at(t + k * 100L); if (q.end) break; fit.at(q.x, q.y).let { lineTo(it.x, it.y) } }
        }
        drawPath(ahead, Color.White.copy(alpha = 0.55f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 8.dp.toPx()))))
    }
    // Le point à suivre : plein et cerné de lumière quand il faut éclairer, cercle orange quand il faut éteindre
    val pulse = 1f + 0.15f * sin(t / 120.0).toFloat()
    if (c.on) {
        drawCircle(LightInk.copy(alpha = 0.25f), 26.dp.toPx() * pulse, here)
        drawCircle(Color.White, 12.dp.toPx() * pulse, here)
        drawCircle(LightInk, 12.dp.toPx() * pulse, here, style = Stroke(3.dp.toPx()))
    } else drawCircle(MoveInk, 16.dp.toPx() * pulse, here, style = Stroke(3.dp.toPx()))
}

private fun DrawScope.at(p: LpPoint) = Offset(p.x * size.width, p.y * size.height)

/** Trait du dessin, avec un halo comme la lumière sur la photo. */
private fun DrawScope.lightStroke(s: List<LpPoint>, glow: Boolean) {
    val path = Path().apply { s.forEachIndexed { i, p -> val o = at(p); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
    if (glow) drawPath(path, LightInk.copy(alpha = 0.3f), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, LightInk, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Luminosité de l'écran au plus haut pendant le guide (le modèle le voit de loin). */
@Composable
internal fun KeepBright(on: Boolean) {
    val activity = LocalContext.current.activity()
    DisposableEffect(on, activity) {
        val w = activity?.window
        val before = w?.attributes?.screenBrightness
        if (on && w != null) w.attributes = w.attributes.apply { screenBrightness = 1f }
        onDispose { if (on && w != null && before != null) w.attributes = w.attributes.apply { screenBrightness = before } }
    }
}

/** Bip à chaque changement de [cue] (compte à rebours, allumer, éteindre, fin). */
@Composable
private fun Beeper(cue: String, on: Boolean) {
    val tone = remember(on) { if (on) runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull() else null }
    DisposableEffect(tone) { onDispose { tone?.release() } }
    LaunchedEffect(cue, tone) {
        val t = tone ?: return@LaunchedEffect
        runCatching {
            when {
                cue.startsWith("n") -> t.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
                cue.startsWith("on") -> t.startTone(ToneGenerator.TONE_PROP_ACK, 120)
                cue.startsWith("off") -> t.startTone(ToneGenerator.TONE_PROP_NACK, 160)
                cue == "end" -> t.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
            }
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
