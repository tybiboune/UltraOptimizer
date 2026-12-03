package dev.zremote.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zremote.app.R
import dev.zremote.camera.AfArea
import dev.zremote.camera.AfServo
import dev.zremote.camera.AfSubject
import dev.zremote.camera.Focus
import dev.zremote.camera.PeakingLevel
import dev.zremote.camera.PropFormat
import dev.zremote.camera.Scenes
import dev.zremote.camera.allowedValues
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop

/** Pictogramme dessiné : montre ce que fait le réglage, à la couleur demandée. */
internal typealias Glyph = DrawScope.(Color) -> Unit

/** Ce que fait le déclencheur : une vue, une rafale, ou un départ différé. */
internal enum class Drive(val timer: Int = 0) { SINGLE, BURST, TIMER_2(2), TIMER_5(5), TIMER_10(10) }

/** Valeur proposée par une tuile du menu rapide. */
internal class MenuOption(
    val label: String, val selected: Boolean = false, val enabled: Boolean = true, val hint: String? = null,
    val glyph: Glyph? = null, val vector: ImageVector? = null, val run: () -> Unit,
)

/**
 * Tuile du menu rapide : un réglage, sa valeur, son pictogramme. Avec [action], un toucher agit aussitôt (bascule,
 * AF immédiat) ; sinon le premier toucher déplie les [options], le second passe à la valeur suivante ([cycle]).
 */
internal class MenuTile(
    val key: String, val page: String, val label: String, val value: String?,
    val glyph: Glyph? = null, val vector: ImageVector? = null,
    val active: Boolean = false, val enabled: Boolean = true, val hint: String? = null,
    val options: List<MenuOption> = emptyList(), val cycle: Boolean = true, val action: (() -> Unit)? = null,
)

private val DEFAULT_FAVS = listOf("servo", "area", "subject", "af_on", "wb", "drive", "scenes", "histo", "tools")
private val PAGES = listOf("fav" to R.string.menu_fav, "af" to R.string.menu_focus, "shot" to R.string.menu_shot, "aid" to R.string.menu_aids)

/**
 * Contenu du menu rapide, filtré par le niveau d'interface :
 *  Simple — mode AF, AF immédiat, scènes, déclenchement, outils ;
 *  Avancé — + zone AF, détection, mise au point manuelle, balance des blancs, aides ;
 *  Pro — + fausses couleurs, LUT, Photo · Vidéo.
 */
@Composable
internal fun menuTiles(
    ui: CameraUi, actions: CameraActions, video: Boolean, onVideo: (Boolean) -> Unit,
    drive: Drive, onDrive: (Drive) -> Unit, onTools: () -> Unit,
): List<MenuTile> {
    val props = ui.properties
    val advanced = ui.level.advanced
    val pro = ui.level == UiLevel.PRO
    val on = ui.connected
    val snap = Focus.snapshot(props)
    val off = stringResource(R.string.menu_off)
    val onLabel = stringResource(R.string.menu_on)
    val tiles = mutableListOf<MenuTile>()

    // Mise au point
    val servoCode = Focus.servoCode(props)
    val servoDesc = servoCode?.let { props[it] }
    if (servoCode != null && servoDesc != null) {
        val hints = mapOf(
            AfServo.SINGLE to stringResource(R.string.servo_single_desc),
            AfServo.CONTINUOUS to stringResource(R.string.servo_continuous_desc),
            AfServo.MANUAL to stringResource(R.string.servo_manual_desc),
        )
        tiles += MenuTile("servo", "af", stringResource(R.string.menu_af_mode), snap.servo?.let(Focus::servoLabel), glyph = servoGlyph(snap.servo),
            enabled = on && servoDesc.writable,
            options = Focus.servoOptions(servoCode, servoDesc).map { s ->
                MenuOption(Focus.servoLabel(s), s == snap.servo, hint = hints[s], glyph = servoGlyph(s)) { actions.setServo(s) }
            })
    }
    val areaDesc = props[NikonProp.AF_AREA_MODE]
    if (advanced && areaDesc != null) {
        val hints = AfArea.entries.associateWith { stringResource(areaHint(it)) }
        tiles += MenuTile("area", "af", stringResource(R.string.menu_af_area), snap.area?.let(Focus::areaLabel), glyph = areaGlyph(snap.area ?: AfArea.SINGLE),
            enabled = on && areaDesc.writable,
            options = Focus.areaOptions(areaDesc).map { a ->
                MenuOption(Focus.areaLabel(a), a == snap.area, hint = hints[a], glyph = areaGlyph(a)) { actions.setAfArea(a) }
            })
    }
    val subjectDesc = props[NikonProp.AF_SUBJECT_DETECTION]
    if (advanced && subjectDesc != null) {
        tiles += MenuTile("subject", "af", stringResource(R.string.menu_detect), snap.subject?.let(Focus::subjectLabel), glyph = subjectGlyph(snap.subject),
            enabled = on && subjectDesc.writable,
            options = Focus.subjectOptions(subjectDesc).map { s ->
                MenuOption(Focus.subjectLabel(s), s == snap.subject, glyph = subjectGlyph(s)) { actions.setSubject(s) }
            })
    }
    tiles += MenuTile("af_on", "af", "AF-ON", null, vector = ZIcons.Focus, enabled = on, hint = stringResource(R.string.focus_now)) { actions.autofocusNow() }
    if (advanced) {
        val near = stringResource(R.string.mf_near)
        val far = stringResource(R.string.mf_far)
        tiles += MenuTile("mf", "af", stringResource(R.string.menu_mf), "‹ ›", glyph = MfGlyph, enabled = on, cycle = false,
            hint = "‹ $near · $far ›",
            options = listOf("‹‹‹" to -1000, "‹‹" to -200, "‹" to -40, "›" to 40, "››" to 200, "›››" to 1000).map { (label, steps) ->
                MenuOption(label) { actions.manualFocus(steps) }
            })
    }

    // Prise de vue
    tiles += MenuTile("scenes", "shot", stringResource(R.string.wheel_scenes), null, vector = ZIcons.SceneAuto, enabled = on, cycle = false,
        options = Scenes.all.map { s -> MenuOption(s.name, vector = ZIcons.scene(s.id)) { actions.applyScene(s) } })
    val wb = props[Prop.WHITE_BALANCE]
    val wbValues = wb?.allowedValues()
    if (advanced && wb != null && !wbValues.isNullOrEmpty()) {
        tiles += MenuTile("wb", "shot", stringResource(R.string.menu_wb), PropFormat.compact(wb.code, wb.current), glyph = SunGlyph,
            enabled = on && wb.writable,
            options = wbValues.map { v -> MenuOption(PropFormat.format(wb.code, v), v == wb.current) { actions.set(wb.code, v) } })
    }
    val timer = stringResource(R.string.self_timer)
    val driveLabels = mapOf(
        Drive.SINGLE to stringResource(R.string.menu_drive_single), Drive.BURST to stringResource(R.string.seq_burst),
        Drive.TIMER_2 to "$timer 2 s", Drive.TIMER_5 to "$timer 5 s", Drive.TIMER_10 to "$timer 10 s",
    )
    tiles += MenuTile("drive", "shot", stringResource(R.string.menu_drive), driveLabels[drive], glyph = driveGlyph(drive), active = drive != Drive.SINGLE,
        hint = stringResource(R.string.menu_drive_hint),
        options = Drive.entries.map { d -> MenuOption(driveLabels.getValue(d), d == drive, glyph = driveGlyph(d)) { onDrive(d) } })
    if (pro) {
        val photo = stringResource(R.string.mode_photo)
        val film = stringResource(R.string.mode_video)
        tiles += MenuTile("mode", "shot", "$photo · $film", if (video) film else photo, glyph = modeGlyph(video), active = video,
            options = listOf(
                MenuOption(photo, !video, glyph = modeGlyph(false)) { onVideo(false) },
                MenuOption(film, video, glyph = modeGlyph(true)) { onVideo(true) },
            ))
    }
    tiles += MenuTile("tools", "shot", stringResource(R.string.tools), null, vector = ZIcons.Tools, hint = stringResource(R.string.menu_tools_hint), action = onTools)

    // Aides visuelles
    if (advanced) {
        val a = ui.assists
        fun state(b: Boolean) = if (b) onLabel else off
        tiles += MenuTile("histo", "aid", stringResource(R.string.menu_histogram), state(a.histogram), glyph = HistoGlyph, active = a.histogram) {
            actions.setAssists(a.copy(histogram = !a.histogram))
        }
        val levels = listOf(null to off, PeakingLevel.LOW to stringResource(R.string.menu_low),
            PeakingLevel.MEDIUM to stringResource(R.string.menu_mid), PeakingLevel.HIGH to stringResource(R.string.menu_high))
        tiles += MenuTile("peaking", "aid", stringResource(R.string.assist_peaking), levels.first { it.first == a.peaking }.second, glyph = PeakGlyph,
            active = a.peaking != null,
            options = levels.map { (level, label) -> MenuOption(label, level == a.peaking) { actions.setAssists(a.copy(peaking = level)) } })
        tiles += MenuTile("zebra", "aid", stringResource(R.string.assist_zebra), state(a.zebra), glyph = ZebraGlyph, active = a.zebra) {
            actions.setAssists(a.copy(zebra = !a.zebra))
        }
        if (pro) {
            tiles += MenuTile("false_color", "aid", stringResource(R.string.assist_false_color), state(a.falseColor), glyph = FalseColorGlyph, active = a.falseColor) {
                actions.setAssists(a.copy(falseColor = !a.falseColor, lut = false))
            }
            tiles += MenuTile("lut", "aid", ui.lutName ?: "LUT", state(a.lut), glyph = LutGlyph, active = a.lut) {
                actions.setAssists(a.copy(lut = !a.lut, falseColor = false))
            }
        }
    }
    return tiles
}

/**
 * Menu rapide : pages (favoris, mise au point, prise de vue, aides), grille de tuiles, puis les choix illustrés de la
 * tuile touchée et une ligne d'explication. Appui long sur une tuile : l'épingle dans les favoris ou l'en retire.
 * [docked] : installé à demeure dans la zone libre (fond noir), il montre tout ; sinon posé sur l'image, en voile,
 * ancré en bas : les tuiles restent sous le pouce, les choix se déplient au-dessus.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun QuickMenu(tiles: List<MenuTile>, columns: Int, docked: Boolean, modifier: Modifier = Modifier) {
    var page by rememberSaveable { mutableStateOf("fav") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var favs by rememberSaveable { mutableStateOf(DEFAULT_FAVS) }
    val haptic = LocalHapticFeedback.current
    val byKey = tiles.associateBy { it.key }
    val pinned = favs.mapNotNull { byKey[it] }
    val pages = PAGES.filter { (id, _) -> id == "fav" || tiles.any { it.page == id } }
    val shown = when (page) {
        "fav" -> if (docked) pinned + tiles.filter { it.key !in favs } else pinned
        else -> tiles.filter { it.page == page }
    }
    val current = shown.firstOrNull { it.key == selected }
    val veil = if (docked) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.5f)
    val shape = RoundedCornerShape(5.dp)
    val gap = Arrangement.spacedBy(5.dp)

    fun tap(t: MenuTile) {
        val act = t.action
        if (act != null) { selected = t.key; act(); return }
        if (selected != t.key) { selected = t.key; return }
        if (!t.cycle || t.options.isEmpty()) return
        val from = t.options.indexOfFirst { it.selected }
        for (k in 1..t.options.size) {
            val o = t.options[(from + k).mod(t.options.size)]
            if (o.enabled) { if (!o.selected) o.run(); break }
        }
    }

    val tabs: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            pages.forEach { (id, res) ->
                val active = id == page
                val name = stringResource(res)
                Box(
                    Modifier.weight(if (id == "fav") 0.5f else 1f).height(30.dp).clip(shape).background(veil)
                        .clickable { page = id; selected = null }
                        .semantics(mergeDescendants = true) { role = Role.Tab; contentDescription = name; this.selected = active },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (id == "fav") "★" else name, Modifier.clearAndSetSemantics {}, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = CapsLabel.copy(fontSize = 12.sp, letterSpacing = 0.sp), color = if (active) Amber else Color.White.copy(alpha = 0.75f))
                }
            }
        }
    }
    val grid: @Composable () -> Unit = {
        Column(verticalArrangement = gap) {
            shown.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                    row.forEach { t ->
                        val isSelected = t.key == selected
                        val description = listOfNotNull(t.label, t.value).joinToString(" : ")
                        val tint = if (isSelected || t.active) Amber else Color.White
                        Box(
                            Modifier.weight(1f).height(56.dp).clip(shape).background(veil)
                                .then(if (isSelected) Modifier.border(1.5.dp, Amber, shape) else Modifier)
                                .combinedClickable(
                                    enabled = t.enabled,
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        favs = if (t.key in favs) favs - t.key else favs + t.key
                                    },
                                    onClick = { tap(t) },
                                )
                                .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = description; this.selected = isSelected }
                                .alpha(if (t.enabled) 1f else 0.4f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(Modifier.padding(horizontal = 3.dp).clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
                                GlyphIcon(t.glyph, t.vector, tint, 22.dp)
                                if (t.value != null) Text(t.value, maxLines = 1, overflow = TextOverflow.Ellipsis, color = tint,
                                    style = ReadoutStyle.copy(fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold))
                                Text(t.label, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = 0.65f),
                                    style = CapsLabel.copy(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp))
                            }
                            if (page != "fav" && t.key in favs) Text("★", Modifier.align(Alignment.TopEnd).padding(end = 4.dp, top = 1.dp).clearAndSetSemantics {},
                                color = Amber, fontSize = 8.sp)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    val detail: @Composable () -> Unit = {
        if (current != null) Column(verticalArrangement = gap) {
            val hint = current.options.firstOrNull { it.selected }?.hint ?: current.hint
            Text(
                buildString { append(current.label); current.value?.let { append(" · $it") }; hint?.let { append(" — $it") } },
                Modifier.fillMaxWidth().clip(shape).background(if (docked) veil else Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 5.dp),
                style = CapsLabel.copy(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp), color = Color.White.copy(alpha = 0.9f),
            )
            current.options.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                    row.forEach { o -> OptionCell(o, current.enabled, if (docked) veil else Color.Black.copy(alpha = 0.6f), shape) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    Column(modifier.testTag("menu"), verticalArrangement = gap) {
        if (docked) { tabs(); grid(); detail() } else { detail(); grid(); tabs() }
    }
}

@Composable
private fun RowScope.OptionCell(o: MenuOption, tileEnabled: Boolean, veil: Color, shape: RoundedCornerShape) {
    val usable = o.enabled && tileEnabled
    val tint = if (o.selected) Amber else Color.White.copy(alpha = 0.88f)
    val plain = o.glyph == null && o.vector == null
    Box(
        Modifier.weight(1f).height(44.dp).clip(shape).background(veil)
            .then(if (o.selected) Modifier.border(1.5.dp, Amber, shape) else Modifier)
            .clickable(enabled = usable, onClick = o.run)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = o.label; selected = o.selected }
            .alpha(if (usable) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.padding(horizontal = 2.dp).clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
            GlyphIcon(o.glyph, o.vector, tint, 18.dp)
            Text(o.label, maxLines = if (plain) 2 else 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = tint,
                style = CapsLabel.copy(fontSize = if (plain) 12.sp else 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp))
        }
    }
}

@Composable
private fun GlyphIcon(glyph: Glyph?, vector: ImageVector?, tint: Color, size: Dp) {
    when {
        vector != null -> Icon(vector, null, Modifier.size(size), tint = tint)
        glyph != null -> Canvas(Modifier.size(size)) { glyph(tint) }
    }
}

// ---- Pictogrammes, sur une grille de 24 unités ----

private fun DrawScope.sw() = size.minDimension * 0.075f
private fun DrawScope.at(x: Float, y: Float) = Offset(size.width * x / 24f, size.height * y / 24f)
private fun DrawScope.seg(c: Color, x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(c, at(x1, y1), at(x2, y2), sw(), cap = StrokeCap.Round)
private fun DrawScope.ring(c: Color, x: Float, y: Float, r: Float) = drawCircle(c, size.minDimension * r / 24f, at(x, y), style = Stroke(sw()))
private fun DrawScope.dot(c: Color, x: Float, y: Float, r: Float) = drawCircle(c, size.minDimension * r / 24f, at(x, y))
private fun DrawScope.frame(c: Color, x: Float, y: Float, w: Float, h: Float, fill: Boolean = false) =
    drawRect(c, at(x, y), Size(size.width * w / 24f, size.height * h / 24f), style = if (fill) Fill else Stroke(sw()))
private fun DrawScope.brackets(c: Color) {
    seg(c, 4f, 9f, 4f, 5f); seg(c, 4f, 5f, 8f, 5f); seg(c, 20f, 9f, 20f, 5f); seg(c, 20f, 5f, 16f, 5f)
    seg(c, 4f, 15f, 4f, 19f); seg(c, 4f, 19f, 8f, 19f); seg(c, 20f, 15f, 20f, 19f); seg(c, 20f, 19f, 16f, 19f)
}

/** Point fixe (AF-S), point en mouvement (AF-C, AF-F), bague (MF). */
private fun servoGlyph(s: AfServo?): Glyph = { c ->
    when (s) {
        AfServo.MANUAL -> { ring(c, 12f, 12f, 8.5f); ring(c, 12f, 12f, 4f) }
        AfServo.SINGLE -> { brackets(c); dot(c, 12f, 12f, 2.4f) }
        null -> brackets(c)
        else -> { brackets(c); dot(c, 14.5f, 12f, 2.4f); seg(c, 6f, 10f, 10f, 10f); seg(c, 5f, 12f, 10f, 12f); seg(c, 6f, 14f, 10f, 14f) }
    }
}

/** La zone AF, dessinée dans le cadre de l'image. */
private fun areaGlyph(a: AfArea): Glyph = { c ->
    inset(0f, (size.height - size.width * 2f / 3f).coerceAtLeast(0f) / 2f) { drawArea(a, c.copy(alpha = 0.4f), c) }
}

private fun subjectGlyph(s: AfSubject?): Glyph = { c ->
    when (s) {
        AfSubject.PEOPLE -> { ring(c, 12f, 8f, 3.4f); drawArc(c, 180f, 180f, false, at(5f, 13.7f), Size(size.width * 14f / 24f, size.height * 13.6f / 24f), style = Stroke(sw())) }
        AfSubject.ANIMALS -> { dot(c, 6.6f, 10.4f, 1.8f); dot(c, 10.2f, 6.6f, 1.8f); dot(c, 14.6f, 6.6f, 1.8f); dot(c, 18.2f, 10.4f, 1.8f); dot(c, 12.4f, 15.6f, 4f) }
        AfSubject.BIRDS -> { seg(c, 2f, 10f, 8f, 8f); seg(c, 8f, 8f, 12f, 13f); seg(c, 12f, 13f, 16f, 8f); seg(c, 16f, 8f, 22f, 10f) }
        AfSubject.VEHICLES -> { frame(c, 3f, 10f, 18f, 6f); seg(c, 6f, 10f, 8f, 6f); seg(c, 8f, 6f, 16f, 6f); seg(c, 16f, 6f, 18f, 10f); dot(c, 7.5f, 17f, 2f); dot(c, 16.5f, 17f, 2f) }
        AfSubject.AIRPLANES -> { seg(c, 12f, 3f, 12f, 20f); seg(c, 3f, 14f, 12f, 9f); seg(c, 21f, 14f, 12f, 9f); seg(c, 8.5f, 21f, 12f, 18.5f); seg(c, 15.5f, 21f, 12f, 18.5f) }
        AfSubject.OFF -> { ring(c, 12f, 9f, 3.4f); seg(c, 4f, 4f, 20f, 20f) }
        else -> { brackets(c); seg(c, 12f, 8.5f, 12f, 15.5f); seg(c, 8.5f, 12f, 15.5f, 12f) }
    }
}

private val MfGlyph: Glyph = { c ->
    ring(c, 12f, 12f, 8.5f); seg(c, 8f, 12f, 16f, 12f)
    seg(c, 8f, 12f, 10f, 10f); seg(c, 8f, 12f, 10f, 14f); seg(c, 16f, 12f, 14f, 10f); seg(c, 16f, 12f, 14f, 14f)
}

private val SunGlyph: Glyph = { c ->
    ring(c, 12f, 12f, 3.6f)
    seg(c, 12f, 3f, 12f, 5.4f); seg(c, 12f, 18.6f, 12f, 21f); seg(c, 3f, 12f, 5.4f, 12f); seg(c, 18.6f, 12f, 21f, 12f)
    seg(c, 5.6f, 5.6f, 7.3f, 7.3f); seg(c, 16.7f, 16.7f, 18.4f, 18.4f); seg(c, 18.4f, 5.6f, 16.7f, 7.3f); seg(c, 7.3f, 16.7f, 5.6f, 18.4f)
}

/** Une vue, des vues empilées (rafale), une horloge (retardateur). */
private fun driveGlyph(d: Drive): Glyph = { c ->
    when {
        d == Drive.BURST -> { frame(c, 3f, 10f, 12f, 8.5f); seg(c, 6.5f, 7f, 18f, 7f); seg(c, 18f, 7f, 18f, 15f); seg(c, 9.5f, 4f, 21f, 4f); seg(c, 21f, 4f, 21f, 12f) }
        d.timer > 0 -> { ring(c, 12f, 13.5f, 7f); seg(c, 12f, 13.5f, 12f, 9.5f); seg(c, 10f, 3.5f, 14f, 3.5f) }
        else -> frame(c, 5f, 7f, 14f, 10f)
    }
}

private fun modeGlyph(video: Boolean): Glyph = { c ->
    if (video) { frame(c, 3f, 8f, 12f, 9f); seg(c, 15f, 11.5f, 21f, 8.5f); seg(c, 21f, 8.5f, 21f, 16.5f); seg(c, 21f, 16.5f, 15f, 13.5f) }
    else { frame(c, 3f, 7f, 18f, 12f); ring(c, 12f, 13f, 3.5f) }
}

private val HistoGlyph: Glyph = { c ->
    seg(c, 3f, 20f, 21f, 20f); seg(c, 6f, 20f, 6f, 13f); seg(c, 9.5f, 20f, 9.5f, 9f); seg(c, 13f, 20f, 13f, 15f); seg(c, 16.5f, 20f, 16.5f, 6f); seg(c, 20f, 20f, 20f, 12f)
}

private val PeakGlyph: Glyph = { c ->
    seg(c, 3f, 19f, 9.5f, 6f); seg(c, 9.5f, 6f, 13.5f, 14f); seg(c, 13.5f, 14f, 15.5f, 10.5f); seg(c, 15.5f, 10.5f, 21f, 19f); seg(c, 3f, 19f, 21f, 19f)
}

private val ZebraGlyph: Glyph = { c ->
    frame(c, 3f, 5f, 18f, 14f); seg(c, 6f, 19f, 16f, 5f); seg(c, 11f, 19f, 21f, 6.5f); seg(c, 3f, 16f, 10.5f, 5f)
}

private val FalseColorGlyph: Glyph = { c ->
    frame(c.copy(alpha = c.alpha * 0.9f), 3f, 5f, 6f, 14f, fill = true); frame(c.copy(alpha = c.alpha * 0.55f), 9f, 5f, 6f, 14f, fill = true)
    frame(c.copy(alpha = c.alpha * 0.25f), 15f, 5f, 6f, 14f, fill = true)
}

private val LutGlyph: Glyph = { c ->
    frame(c, 4f, 4f, 16f, 16f); seg(c, 4f, 20f, 10f, 16f); seg(c, 10f, 16f, 14f, 8f); seg(c, 14f, 8f, 20f, 4f)
}
