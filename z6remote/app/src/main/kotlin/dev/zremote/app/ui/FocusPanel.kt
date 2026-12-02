package dev.zremote.app.ui

import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.AfArea
import dev.zremote.camera.AfServo
import dev.zremote.camera.AfSubject
import dev.zremote.camera.Focus
import dev.zremote.ptp.NikonProp

/** Résumé compact affiché sur la visée : « AF-C · Suivi 3D · Personnes ». Ouvre le panneau de mise au point. */
@Composable
fun FocusChip(ui: CameraUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val snap = Focus.snapshot(ui.properties)
    val desc = stringResource(R.string.focus_chip_desc)
    val text = listOfNotNull(
        snap.servo?.let(Focus::servoLabel) ?: "AF",
        snap.area?.takeIf { snap.servo != AfServo.MANUAL }?.let(Focus::areaLabel),
        snap.subject?.takeIf { it != AfSubject.OFF && snap.servo != AfServo.MANUAL }?.let(Focus::subjectLabel),
    ).joinToString(" · ")
    Surface(
        onClick = onClick, enabled = ui.connected, modifier = modifier.padding(6.dp).semantics { contentDescription = desc },
        shape = CircleShape, color = Graphite.low.copy(alpha = 0.85f), contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, Amber.copy(alpha = 0.7f)),
    ) {
        Row(Modifier.padding(start = 10.dp, end = 12.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ZIcons.Focus, null, Modifier.size(16.dp), tint = Amber)
            Text(text, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Zones proposées d'emblée ; les autres derrière « Tous les modes ». */
private val ESSENTIAL_AREAS = listOf(AfArea.AUTO, AfArea.SINGLE, AfArea.WIDE_L, AfArea.TRACKING_3D, AfArea.SUBJECT_TRACKING)

/**
 * Panneau de mise au point : trois questions simples (le sujet bouge-t-il ? où faire le point ?
 * que reconnaître ?), chacune avec des choix illustrés. Seuls les réglages offerts par le boîtier sont proposés.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FocusSheet(ui: CameraUi, actions: CameraActions, onDismiss: () -> Unit) {
    // Mi-hauteur par défaut et voile léger : la visée reste visible pendant le réglage
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        scrimColor = Color.Black.copy(alpha = 0.15f)) {
        FocusPanel(ui, actions)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FocusPanel(ui: CameraUi, actions: CameraActions) {
    val props = ui.properties
    val snap = Focus.snapshot(props)
    val servoCode = Focus.servoCode(props)
    val servoDesc = servoCode?.let { props[it] }
    val areaDesc = props[NikonProp.AF_AREA_MODE]
    val subjectDesc = props[NikonProp.AF_SUBJECT_DETECTION]
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.focus_title), style = MaterialTheme.typography.titleLarge)
        if (servoDesc == null && areaDesc == null && subjectDesc == null) {
            Text(stringResource(R.string.focus_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }

        // 1. Le sujet bouge-t-il ?
        if (servoDesc != null && servoCode != null) {
            val offered = Focus.servoOptions(servoCode, servoDesc)
            val enabled = ui.connected && servoDesc.writable
            Text(stringResource(R.string.focus_subject_q), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Triple(AfServo.SINGLE, R.string.servo_single_title, R.string.servo_single_desc),
                    Triple(AfServo.CONTINUOUS, R.string.servo_continuous_title, R.string.servo_continuous_desc),
                    Triple(AfServo.MANUAL, R.string.servo_manual_title, R.string.servo_manual_desc),
                ).forEach { (servo, title, desc) ->
                    ChoiceCard(stringResource(title), stringResource(desc), snap.servo == servo, enabled && servo in offered, Modifier.weight(1f),
                        icon = servoIcon(servo), onClick = { actions.setServo(servo) })
                }
            }
            val extra = offered.filter { it == AfServo.FULL_TIME || it == AfServo.AUTO }
            if (extra.isNotEmpty() && ui.level != UiLevel.SIMPLE) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                extra.forEach { s ->
                    FilterChip(selected = snap.servo == s, onClick = { actions.setServo(s) }, enabled = enabled,
                        label = { Text(stringResource(if (s == AfServo.AUTO) R.string.servo_auto else R.string.servo_full_time)) })
                }
            }
            if (!servoDesc.writable) Text(stringResource(R.string.focus_on_camera), style = MaterialTheme.typography.bodySmall, color = Amber)
        }

        // Ce que fait un toucher sur la visée, selon les réglages
        Text(
            stringResource(when {
                snap.servo == AfServo.MANUAL -> R.string.focus_tap_manual
                snap.area == AfArea.AUTO -> R.string.focus_tap_auto
                snap.area?.tracks == true -> R.string.focus_tap_track
                else -> R.string.focus_tap_place
            }),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
        )

        if (snap.servo == AfServo.MANUAL) {
            ManualFocus(ui, actions)
        } else {
            // 2. Où faire le point ?
            if (areaDesc != null) {
                val all = Focus.areaOptions(areaDesc)
                var showAll by rememberSaveable { mutableStateOf(ui.level == UiLevel.PRO) }
                val essentials = all.filter { it in ESSENTIAL_AREAS || it == snap.area }
                val shown = if (showAll || essentials.isEmpty()) all else essentials
                Text(stringResource(R.string.focus_where), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shown.forEach { a -> AreaTile(a, snap.area == a, ui.connected && areaDesc.writable) { actions.setAfArea(a) } }
                }
                snap.area?.let { Text(stringResource(areaHint(it)), style = MaterialTheme.typography.bodySmall) }
                if (all.size > essentials.size && essentials.isNotEmpty()) {
                    TextButton(onClick = { showAll = !showAll }) {
                        Text(if (showAll) stringResource(R.string.focus_fewer_areas) else stringResource(R.string.focus_more_areas, all.size))
                    }
                }
            }
            // 3. Que reconnaître ?
            if (subjectDesc != null) {
                Text(stringResource(R.string.focus_detect), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Focus.subjectOptions(subjectDesc).forEach { s ->
                        FilterChip(selected = snap.subject == s, onClick = { actions.setSubject(s) }, enabled = ui.connected && subjectDesc.writable,
                            label = { Text(Focus.subjectLabel(s)) })
                    }
                }
            }
            Button(onClick = actions::autofocusNow, enabled = ui.connected, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.focus_now)) }
        }
    }
}

@Composable
private fun ManualFocus(ui: CameraUi, actions: CameraActions) {
    Text(stringResource(R.string.focus_manual), style = MaterialTheme.typography.titleSmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.mf_near), style = MaterialTheme.typography.labelSmall)
        listOf("‹‹‹" to -1000, "‹‹" to -200, "‹" to -40, "›" to 40, "››" to 200, "›››" to 1000).forEach { (label, steps) ->
            OutlinedButton(onClick = { actions.manualFocus(steps) }, enabled = ui.connected, modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(label) }
        }
        Text(stringResource(R.string.mf_far), style = MaterialTheme.typography.labelSmall)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.mf_peaking_tip), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Switch(checked = ui.assists.peaking != null, onCheckedChange = { on ->
            actions.setAssists(ui.assists.copy(peaking = if (on) dev.zremote.camera.PeakingLevel.MEDIUM else null))
        })
    }
}

@Composable
private fun ChoiceCard(title: String, desc: String, selected: Boolean, enabled: Boolean, modifier: Modifier, icon: DrawScope.() -> Unit, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled, modifier = modifier, shape = RoundedCornerShape(12.dp),
        color = if (selected) Amber.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) Amber else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(8.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
            Canvas(Modifier.size(40.dp, 28.dp)) { icon() }
            Text(title, style = MaterialTheme.typography.titleSmall, color = tint, textAlign = TextAlign.Center)
            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** Pictogrammes : point fixe, point en mouvement, bague de mise au point. */
private fun servoIcon(s: AfServo): DrawScope.() -> Unit = {
    val c = Amber
    val r = size.height / 4
    when (s) {
        AfServo.MANUAL -> {
            drawCircle(c, size.height / 2.4f, center, style = Stroke(3f))
            for (k in 0 until 8) {
                val a = k * Math.PI / 4
                val o = Offset(center.x + (size.height / 2.4f * kotlin.math.cos(a)).toFloat(), center.y + (size.height / 2.4f * kotlin.math.sin(a)).toFloat())
                drawCircle(c, 2f, o)
            }
        }
        AfServo.SINGLE -> {
            drawCircle(c, r, center)
            drawRect(c, Offset(center.x - r * 1.8f, center.y - r * 1.8f), Size(r * 3.6f, r * 3.6f), style = Stroke(2f))
        }
        else -> {
            val p = Offset(center.x + r * 1.5f, center.y)
            drawCircle(c, r, p)
            for (k in 0..2) {
                val y = center.y - r + k * r
                drawLine(c.copy(alpha = 0.7f - k * 0.15f), Offset(p.x - r * 1.6f, y), Offset(p.x - r * 4.5f, y), 3f)
            }
        }
    }
}

@Composable
private fun AreaTile(area: AfArea, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled, modifier = Modifier.width(96.dp), shape = RoundedCornerShape(10.dp),
        color = if (selected) Amber.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) Amber else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val frame = MaterialTheme.colorScheme.outline
            Canvas(Modifier.width(72.dp).height(48.dp)) { drawArea(area, frame) }
            Text(Focus.areaLabel(area), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
        }
    }
}

/** Schéma de la zone AF dans le cadre de l'image. */
private fun DrawScope.drawArea(area: AfArea, frame: Color) {
    val c = Amber
    drawRect(frame, style = Stroke(2f))
    val cx = size.width / 2; val cy = size.height / 2
    fun box(w: Float, h: Float, x: Float = cx, y: Float = cy) = drawRect(c, Offset(x - w / 2, y - h / 2), Size(w, h), style = Stroke(3f))
    fun dots(n: Int) {
        val step = size.height / 9
        for (i in -(n / 2)..(n / 2)) for (j in -(n / 2)..(n / 2)) if (i != 0 || j != 0) drawCircle(c.copy(alpha = 0.6f), 1.8f, Offset(cx + i * step, cy + j * step))
    }
    fun brackets(x: Float, y: Float, w: Float, h: Float) {
        val l = minOf(w, h) / 3
        listOf(Offset(x, y) to (1 to 1), Offset(x + w, y) to (-1 to 1), Offset(x, y + h) to (1 to -1), Offset(x + w, y + h) to (-1 to -1)).forEach { (o, d) ->
            drawLine(c, o, Offset(o.x + d.first * l, o.y), 3f); drawLine(c, o, Offset(o.x, o.y + d.second * l), 3f)
        }
    }
    val u = size.height
    when (area) {
        AfArea.PINPOINT -> box(u * 0.1f, u * 0.1f)
        AfArea.SINGLE -> box(u * 0.2f, u * 0.2f)
        AfArea.DYNAMIC_S -> { box(u * 0.16f, u * 0.16f); dots(3) }
        AfArea.DYNAMIC_M -> { box(u * 0.16f, u * 0.16f); dots(5) }
        AfArea.DYNAMIC_L -> { box(u * 0.16f, u * 0.16f); dots(7) }
        AfArea.WIDE_S -> box(u * 0.45f, u * 0.3f)
        AfArea.WIDE_L -> box(u * 0.75f, u * 0.5f)
        AfArea.WIDE_C1 -> box(u * 1.1f, u * 0.22f)
        AfArea.WIDE_C2 -> box(u * 0.22f, u * 0.7f)
        AfArea.TRACKING_3D -> {
            box(u * 0.2f, u * 0.2f, cx + u * 0.35f, cy - u * 0.1f)
            drawLine(c.copy(alpha = 0.6f), Offset(cx - u * 0.5f, cy + u * 0.2f), Offset(cx + u * 0.2f, cy - u * 0.05f), 2f)
        }
        AfArea.SUBJECT_TRACKING -> { drawCircle(c.copy(alpha = 0.5f), u * 0.14f, Offset(cx, cy)); brackets(cx - u * 0.22f, cy - u * 0.22f, u * 0.44f, u * 0.44f) }
        AfArea.AUTO -> { brackets(6f, 6f, size.width - 12f, size.height - 12f); drawCircle(c.copy(alpha = 0.5f), u * 0.12f, Offset(cx + u * 0.3f, cy)) }
    }
}

fun areaHint(a: AfArea): Int = when (a) {
    AfArea.PINPOINT -> R.string.area_hint_pinpoint
    AfArea.SINGLE -> R.string.area_hint_single
    AfArea.DYNAMIC_S, AfArea.DYNAMIC_M, AfArea.DYNAMIC_L -> R.string.area_hint_dynamic
    AfArea.WIDE_S, AfArea.WIDE_L -> R.string.area_hint_wide
    AfArea.WIDE_C1, AfArea.WIDE_C2 -> R.string.area_hint_custom
    AfArea.TRACKING_3D -> R.string.area_hint_tracking_3d
    AfArea.SUBJECT_TRACKING -> R.string.area_hint_subject_tracking
    AfArea.AUTO -> R.string.area_hint_auto
}
