package dev.zremote.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zremote.app.R
import dev.zremote.camera.PropFormat
import dev.zremote.camera.allowedValues
import dev.zremote.camera.stepped
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.Prop

/** Réglages principaux, dans le groupe de verre posé sur la visée. */
private fun mainCodes(ui: CameraUi) = listOfNotNull(Prop.EXPOSURE_PROGRAM_MODE, Prop.F_NUMBER, ui.shutterCode, Prop.EXPOSURE_INDEX)
    .filter { it in ui.properties }

/** Lecture de la pastille du plein écran : mode, exposition et correction. */
internal fun barCodes(ui: CameraUi) = (mainCodes(ui) + Prop.EXPOSURE_BIAS_COMPENSATION).distinct().filter { it in ui.properties }

/** Réglages secondaires, en pastilles au-dessus de la molette. */
private fun extraCodes(ui: CameraUi) = listOf(Prop.EXPOSURE_BIAS_COMPENSATION, Prop.WHITE_BALANCE, Prop.FOCUS_MODE).filter { it in ui.properties }

/**
 * Lecture de l'exposition en groupe de boutons connectés (Material 3 Expressive), en verre sur la visée.
 * Avec [onSelect] (Avancé, Pro) : toucher une case la confie à la molette ; la case active devient une pilule ambre.
 * Sans (Simple) : lecture seule, lue d'un bloc par les lecteurs d'écran.
 */
@Composable
fun ExposureGroup(ui: CameraUi, selected: Int?, onSelect: ((Int) -> Unit)?) {
    val cells = mainCodes(ui)
    if (cells.isEmpty()) return
    val summary = exposureSummary(ui)
    val readOnly = onSelect == null
    Glass(
        Modifier.fillMaxWidth().height(80.dp).then(if (readOnly) Modifier.semantics(mergeDescendants = true) { contentDescription = summary } else Modifier),
        shape = RoundedCornerShape(28.dp),
    ) {
        Row(Modifier.padding(6.dp).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            cells.forEachIndexed { i, code ->
                val d = ui.properties.getValue(code)
                val active = code == selected
                val mode = code == Prop.EXPOSURE_PROGRAM_MODE
                val outer by animateDpAsState(if (active) 26.dp else 22.dp, spring(0.6f, Spring.StiffnessMediumLow), label = "outer")
                val inner by animateDpAsState(if (active) 26.dp else 8.dp, spring(0.6f, Spring.StiffnessMediumLow), label = "inner")
                val shape = RoundedCornerShape(
                    topStart = if (i == 0) outer else inner, bottomStart = if (i == 0) outer else inner,
                    topEnd = if (i == cells.lastIndex) outer else inner, bottomEnd = if (i == cells.lastIndex) outer else inner,
                )
                val fg = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                Box(
                    (if (mode) Modifier.width(52.dp) else Modifier.weight(1f)).fillMaxHeight().clip(shape)
                        .background(if (active) Amber else Color.White.copy(alpha = 0.07f))
                        .then(if (onSelect != null) Modifier.clickable(enabled = ui.connected) { onSelect(code) } else Modifier.clearAndSetSemantics {})
                        .alpha(if (d.writable || active) 1f else 0.7f),
                    contentAlignment = Alignment.Center,
                ) {
                    if (mode) {
                        Text(PropFormat.compact(code, d.current), style = ReadoutStyle.copy(fontWeight = FontWeight.ExtraBold), maxLines = 1,
                            color = if (active) fg else Amber)
                    } else {
                        Column(Modifier.padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(PropFormat.label(code).uppercase(), style = CapsLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (active) fg else MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(PropFormat.compact(code, d.current), style = ReadoutStyle, maxLines = 1, color = fg)
                        }
                    }
                }
            }
        }
    }
}

/** Préfixe court d'une pastille secondaire (« IL ±0 », « BdB Auto ») ; le mode AF se lit seul. */
@Composable
private fun chipPrefix(code: Int): String? = when (code) {
    Prop.EXPOSURE_BIAS_COMPENSATION -> stringResource(R.string.chip_ev)
    Prop.WHITE_BALANCE -> stringResource(R.string.chip_wb)
    else -> null
}

/** Mode Avancé : réglages secondaires en pastilles, molette pour le réglage actif. */
@Composable
fun ExposurePanel(ui: CameraUi, selected: Int, onSelect: (Int) -> Unit, actions: CameraActions) {
    val all = mainCodes(ui) + extraCodes(ui)
    val code = selected.takeIf { it in all } ?: Prop.F_NUMBER.takeIf { it in all } ?: all.firstOrNull() ?: return
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(PropFormat.label(code), Modifier.padding(end = 10.dp), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                extraCodes(ui).forEach { c ->
                    val d = ui.properties.getValue(c)
                    val active = c == code
                    Surface(onClick = { onSelect(c) }, shape = CircleShape, color = if (active) Amber else Graphite.high,
                        contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.heightIn(min = 36.dp).alpha(if (d.writable) 1f else 0.6f)) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(listOfNotNull(chipPrefix(c), PropFormat.compact(c, d.current)).joinToString(" "), Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = ValueFont, fontSize = 15.sp), maxLines = 1)
                        }
                    }
                }
            }
        }
        ui.properties[code]?.let { ValueDial(it, ui.connected, actions, Modifier.padding(top = 8.dp)) }
    }
}

/**
 * Molette de réglage : la valeur courante en grand au centre, ses voisines de part et d'autre.
 * Glisser fait défiler cran par cran (vibration à chaque cran) et règle au lâcher ; toucher une voisine la choisit.
 */
@Composable
internal fun ValueDial(d: DevicePropDesc, connected: Boolean, actions: CameraActions, modifier: Modifier = Modifier, compact: Boolean = false) {
    val values = d.allowedValues()?.takeIf { it.size <= 400 }
    val editable = d.writable && connected
    val haptic = LocalHapticFeedback.current
    val index = values?.indexOf(d.current) ?: -1
    var preview by remember(d.code, index) { mutableIntStateOf(-1) }
    var acc by remember { mutableFloatStateOf(0f) }
    val shown = if (preview >= 0) preview else index
    val label = PropFormat.label(d.code)
    val valueText = PropFormat.format(d.code, values?.getOrNull(shown) ?: d.current)
    Column(modifier) {
        Surface(Modifier.fillMaxWidth().height(if (compact) 72.dp else 92.dp), shape = RoundedCornerShape(if (compact) 24.dp else 26.dp), color = Graphite.mid) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { actions.step(d.code, -1) }, enabled = editable && d.stepped(-1) != null) {
                    Icon(ZIcons.ChevronLeft, stringResource(R.string.dial_prev), Modifier.size(22.dp))
                }
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .semantics { contentDescription = "$label : $valueText" }
                        .pointerInput(d.code, index, editable) {
                            if (!editable || values == null || index < 0) return@pointerInput
                            val stepPx = 30.dp.toPx()
                            fun move(delta: Int) {
                                val from = if (preview >= 0) preview else index
                                val to = (from + delta).coerceIn(0, values.lastIndex)
                                if (to != from) { preview = to; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                            }
                            fun commit() {
                                if (preview >= 0 && preview != index) actions.set(d.code, values[preview])
                                acc = 0f
                            }
                            detectHorizontalDragGestures(onDragStart = { acc = 0f }, onDragEnd = ::commit, onDragCancel = { preview = -1; acc = 0f }) { change, dx ->
                                change.consume()
                                acc += dx
                                // Glisser vers la gauche avance, comme une molette qu'on tourne
                                while (acc <= -stepPx) { acc += stepPx; move(+1) }
                                while (acc >= stepPx) { acc -= stepPx; move(-1) }
                            }
                        },
                ) {
                    if (values != null && shown >= 0) {
                        Row(Modifier.fillMaxWidth().padding(top = if (compact) 6.dp else 10.dp).height(if (compact) 36.dp else 46.dp), verticalAlignment = Alignment.Bottom) {
                            for (k in -2..2) {
                                val i = shown + k
                                val w = if (k == 0) 1.7f else 1f
                                if (i !in values.indices) { Spacer(Modifier.weight(w)); continue }
                                val text = PropFormat.compact(d.code, values[i])
                                val style = when (kotlin.math.abs(k)) {
                                    0 -> ReadoutStyle.copy(fontSize = if (compact) 30.sp else 38.sp, lineHeight = if (compact) 32.sp else 40.sp, fontWeight = FontWeight.ExtraBold)
                                    1 -> ReadoutStyle.copy(fontSize = 19.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                                    else -> ReadoutStyle.copy(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                                }
                                val color = when (kotlin.math.abs(k)) { 0 -> MaterialTheme.colorScheme.onSurface; 1 -> MaterialTheme.colorScheme.onSurfaceVariant; else -> Color(0xFF5E6570) }
                                Text(text, Modifier.weight(w).then(if (k != 0 && editable) Modifier.clickable { actions.set(d.code, values[i]) } else Modifier.clearAndSetSemantics {}),
                                    style = style, color = color, textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
                            }
                        }
                    } else {
                        Text(PropFormat.format(d.code, d.current), Modifier.align(Alignment.Center).clearAndSetSemantics {},
                            style = ReadoutStyle.copy(fontSize = 30.sp), maxLines = 1)
                    }
                    DialTrack(editable, Modifier.align(Alignment.BottomCenter).padding(bottom = if (compact) 8.dp else 10.dp).fillMaxWidth().height(if (compact) 14.dp else 18.dp))
                }
                IconButton(onClick = { actions.step(d.code, +1) }, enabled = editable && d.stepped(+1) != null) {
                    Icon(ZIcons.ChevronRight, stringResource(R.string.dial_next), Modifier.size(22.dp))
                }
            }
        }
        if (!d.writable) {
            Text(stringResource(R.string.set_on_camera), Modifier.padding(start = 8.dp, top = 6.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Piste ondulée de la molette (indicateur ondulé de Material 3 Expressive) et repère ambre au centre. */
@Composable
private fun DialTrack(active: Boolean, modifier: Modifier) {
    val accent = if (active) Amber else Graphite.line
    Canvas(modifier) {
        val mid = size.height / 2
        val gap = 22.dp.toPx()
        val wave = 8.dp.toPx(); val amp = 2.5.dp.toPx()
        val stroke = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
        fun wavy(from: Float, to: Float) {
            val p = Path().apply {
                moveTo(from, mid)
                var x = from; var up = true
                while (x + wave <= to) { quadraticTo(x + wave / 2, if (up) mid - amp * 2 else mid + amp * 2, x + wave, mid); x += wave; up = !up }
            }
            drawPath(p, Color(0xFF3A414B), style = stroke)
        }
        wavy(4.dp.toPx(), size.width / 2 - gap)
        wavy(size.width / 2 + gap, size.width - 4.dp.toPx())
        val pw = 22.dp.toPx(); val ph = size.height
        drawRoundRect(accent, Offset(size.width / 2 - pw / 2, 0f), Size(pw, ph), CornerRadius(ph / 2))
    }
}
