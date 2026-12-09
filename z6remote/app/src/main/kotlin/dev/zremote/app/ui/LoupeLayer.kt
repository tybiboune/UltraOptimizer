package dev.zremote.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.CameraSettings
import dev.zremote.camera.Loupe
import dev.zremote.ptp.NikonProp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min

/** Loupe du téléphone : l'image de visée agrandie autour du centre demandé (GPU, calque de rendu). */
internal fun Modifier.phoneLoupe(l: LoupeUi?): Modifier = if (l == null || !l.phone) this else graphicsLayer {
    val s = Loupe.phoneScale(l.level)
    val (ox, oy) = Loupe.window(l.cx, l.cy, s)
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = s; scaleY = s
    translationX = -ox * size.width * s
    translationY = -oy * size.height * s
}

/**
 * Gestes de la loupe sur la visée : écarter / pincer deux doigts change de cran (un cran par 30 % d'écart), glisser
 * un doigt dans la loupe déplace la zone agrandie. Un glissement déjà servi (rideau, calques) est laissé tel quel.
 */
internal suspend fun PointerInputScope.detectLoupeGestures(open: () -> Boolean, onZoom: (Int) -> Unit, onPan: (Float, Float) -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var base = 0f
        var panning = false
        var travel = Offset.Zero
        while (true) {
            val e = awaitPointerEvent()
            val pressed = e.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            if (pressed.size >= 2) {
                val d = (pressed[0].position - pressed[1].position).getDistance()
                when {
                    base == 0f -> base = d
                    d > base * 1.3f -> { onZoom(1); base = d }
                    d < base / 1.3f -> { onZoom(-1); base = d }
                }
                e.changes.forEach { it.consume() }
                panning = false
            } else {
                base = 0f
                val c = pressed.first()
                if (!open() || c.isConsumed) continue
                val delta = c.position - c.previousPosition
                if (!panning) {
                    travel += delta
                    if (travel.getDistance() > viewConfiguration.touchSlop) panning = true
                }
                if (panning) { onPan(delta.x / size.width, delta.y / size.height); c.consume() }
            }
        }
    }
}

/** Repères de la loupe ouverte : cran (toucher : 100 % ⇄ 200 %), mini-carte (toucher : vue entière), bague. */
@Composable
internal fun BoxScope.LoupeLayer(ui: CameraUi, loupe: LoupeUi, actions: CameraActions, top: Dp) {
    val level = CameraSettings.ALL.firstOrNull { it.code == NikonProp.LV_ZOOM_RATIO }?.values?.get(loupe.level)?.label?.toString().orEmpty()
    val phone = stringResource(R.string.loupe_phone)
    val fullView = stringResource(R.string.loupe_full)
    Row(Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = top), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Glass(shape = CircleShape, veil = 0.5f, onClick = { actions.loupeZoom(if (loupe.level >= 7L) -1 else 1) }) {
            Text(if (loupe.phone) "$level · $phone" else level, Modifier.padding(horizontal = 10.dp, vertical = 4.dp).testTag("loupe-level"),
                color = Amber, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        val area = if (loupe.phone) Loupe.phoneArea(loupe.cx, loupe.cy, Loupe.phoneScale(loupe.level)) else ui.space?.let(Loupe::area)
        val aspect = ui.space?.let { it.w.toFloat() / it.h }?.takeIf { it in 0.5f..3f } ?: 1.5f
        val shape = RoundedCornerShape(4.dp)
        Box(Modifier.size(width = 72.dp, height = (72f / aspect).dp).clip(shape).background(Color.Black.copy(alpha = 0.5f))
            .border(1.dp, Color.White.copy(alpha = 0.6f), shape)
            .clickable { actions.closeLoupe() }.semantics { contentDescription = fullView }.testTag("loupe-map")) {
            if (area != null) Canvas(Modifier.fillMaxSize()) {
                val o = Offset(area.x * size.width, area.y * size.height)
                val s = Size(maxOf(area.w * size.width, 3f), maxOf(area.h * size.height, 3f))
                drawRect(Amber.copy(alpha = 0.15f), o, s)
                drawRect(Amber, o, s, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
    FocusRing(actions::loupeFocus, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp))
}

/**
 * Bague de mise au point : se fait glisser comme celle d'un objectif. Lent = pas fins, rapide = grands pas, lancée = elle
 * continue sur son élan ([Loupe.ringRate]). Vers la droite : le lointain.
 */
@Composable
internal fun FocusRing(onSteps: (Int) -> Unit, modifier: Modifier = Modifier) {
    val near = stringResource(R.string.mf_near)
    val far = stringResource(R.string.mf_far)
    val desc = stringResource(R.string.loupe_ring)
    var shift by remember { mutableFloatStateOf(0f) }          // décalage des graduations, en dp
    var fling by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val steps by rememberUpdatedState(onSteps)
    Glass(modifier.height(56.dp).semantics { contentDescription = desc }.testTag("loupe-ring"), shape = RoundedCornerShape(14.dp), veil = 0.6f) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                fling?.cancel()
                down.consume()
                val vt = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                var rest = 0f
                while (true) {
                    val e = awaitPointerEvent()
                    val c = e.changes.firstOrNull { it.id == down.id } ?: break
                    vt.addPosition(c.uptimeMillis, c.position)
                    if (!c.pressed) break
                    val dx = (c.position.x - c.previousPosition.x) / density
                    c.consume()
                    if (dx != 0f) {
                        shift += dx
                        rest += dx * Loupe.ringRate(abs(vt.calculateVelocity().x) / density)
                        val n = rest.toInt()
                        if (n != 0) { steps(n); rest -= n }
                    }
                }
                val v = vt.calculateVelocity().x / density
                if (abs(v) > 600f) fling = scope.launch {
                    var vel = v
                    var r = 0f
                    var t = withFrameNanos { it }
                    while (abs(vel) > 150f) {
                        val now = withFrameNanos { it }
                        val dt = (now - t) / 1e9f
                        t = now
                        val dx = vel * dt
                        shift += dx
                        r += dx * Loupe.ringRate(abs(vel))
                        val n = r.toInt()
                        if (n != 0) { steps(n); r -= n }
                        vel *= exp(-5f * dt)
                    }
                }
            }
        }) {
            Canvas(Modifier.fillMaxSize().padding(top = 6.dp, bottom = 20.dp)) {
                val minor = 10.dp.toPx()
                val sh = shift.dp.toPx()
                val fade = size.width * 0.22f
                for (i in ceil(-sh / minor).toInt()..floor((size.width - sh) / minor).toInt()) {
                    val x = sh + i * minor
                    val a = (min(x, size.width - x) / fade).coerceIn(0f, 1f)
                    val major = Math.floorMod(i, 5) == 0
                    val h = if (major) size.height else size.height * 0.5f
                    drawLine(Color.White.copy(alpha = a * (if (major) 0.65f else 0.32f)), Offset(x, size.height - h), Offset(x, size.height),
                        if (major) 1.5.dp.toPx() else 1.dp.toPx())
                }
                drawLine(Amber, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 2.dp.toPx())
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
                val st = MaterialTheme.typography.labelSmall
                Text("‹ $near", Modifier.weight(1f), color = Color.White.copy(alpha = 0.6f), style = st, maxLines = 1)
                Text("MF", color = Amber, style = st)
                Text("$far ›", Modifier.weight(1f), color = Color.White.copy(alpha = 0.6f), style = st, maxLines = 1, textAlign = TextAlign.End)
            }
        }
    }
}
