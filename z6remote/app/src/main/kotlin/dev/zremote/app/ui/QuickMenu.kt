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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Path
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
import dev.zremote.camera.CameraSettings
import dev.zremote.camera.Focus
import dev.zremote.camera.PeakingLevel
import dev.zremote.camera.PropFormat
import dev.zremote.camera.Scenes
import dev.zremote.camera.allowedValues
import dev.zremote.ptp.NikonProp
import dev.zremote.ptp.Prop
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import dev.zremote.camera.CameraSetting
import dev.zremote.camera.SubSetting
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.PtpValue
import kotlin.math.roundToInt

/** Pictogramme dessiné : montre ce que fait le réglage, à la couleur demandée. */
internal typealias Glyph = DrawScope.(Color) -> Unit

/** Ce que fait le déclencheur : une vue, une rafale, ou un départ différé. */
internal enum class Drive(val timer: Int = 0) { SINGLE, BURST, TIMER_3(3), TIMER_5(5), TIMER_10(10), TIMER_20(20) }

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
    val options: List<MenuOption> = emptyList(), val cycle: Boolean = true,
    /** Réglage fin : n'encombre pas la page des favoris. */
    val minor: Boolean = false,
    /** Troisième niveau : ce qui précise la valeur choisie (plage de l'ISO auto, correction flash, température…). */
    val subs: List<MenuSub> = emptyList(),
    /** Action de départ, sous les choix (lancer un timelapse, un bracketing…). */
    val start: MenuOption? = null,
    /** Action d'essai, à côté de [start] (déclencheur automatique : « Essayer »). */
    val trial: MenuOption? = null,
    /** Intitulé complet, dans le détail (la tuile garde [label], court). */
    val title: String? = null,
    val action: (() -> Unit)? = null,
)

/**
 * Sous-réglage d'une tuile, sur une échelle de crans ([stops], dans l'ordre) : une borne (valeur) ou deux (plage).
 * [thumbs] : cran de chaque borne ; [allowed] : crans permis pour chacune ; [names] : nom de chaque borne
 * (actions d'accessibilité) ; [onSet] : borne, cran choisi — envoyé au lâcher.
 */
internal class MenuSub(
    val key: String, val label: String, val hint: String?, val stops: List<String>, val thumbs: List<Int>,
    val allowed: List<Set<Int>>, val names: List<String>, val enabled: Boolean, val onSet: (thumb: Int, stop: Int) -> Unit,
)

private val DEFAULT_FAVS = listOf("servo", "area", "subject", "af_on", "meter", "drive", "wb", "qual", "loupe", "voice", "scenes", "tools")
private val PAGES = listOf("fav" to R.string.menu_fav, "af" to R.string.menu_focus, "exp" to R.string.menu_exposure, "img" to R.string.menu_image, "aid" to R.string.menu_aids)

/**
 * Contenu du menu rapide, filtré par le niveau d'interface :
 *  Simple — mode AF, AF immédiat, toucher, scènes, déclenchement, voix, grille, timelapse, bracketing, outils ;
 *  Avancé — + zone AF, détection, mise au point manuelle, réglages courants du boîtier (mesure, qualité, ISO auto…),
 *    balance des blancs, pose longue, empilement de mises au point, aides ;
 *  Pro — + réglages fins de l'autofocus, fausses couleurs, LUT, Photo · Vidéo.
 * Un réglage du boîtier n'a sa tuile que si le boîtier l'annonce ([CameraSettings]). Sous Pro, une tuile « Plus de
 * réglages » par page passe au niveau suivant : rien n'est hors d'atteinte depuis le menu.
 */
@Composable
internal fun menuTiles(
    ui: CameraUi, actions: CameraActions, video: Boolean, onVideo: (Boolean) -> Unit,
    drive: Drive, onDrive: (Drive) -> Unit, onTools: () -> Unit, onStarted: () -> Unit = {},
): List<MenuTile> {
    val props = ui.properties
    val advanced = ui.level.advanced
    val pro = ui.level == UiLevel.PRO
    val on = ui.connected
    val snap = Focus.snapshot(props)
    val off = stringResource(R.string.menu_off)
    val onLabel = stringResource(R.string.menu_on)
    val tiles = mutableListOf<MenuTile>()
    val h = ui.handling
    val rangeLabel = stringResource(R.string.menu_iso_range)
    val rangeHint = stringResource(R.string.menu_iso_range_hint)
    /** Sous-réglage à une borne : ses valeurs en crans. */
    fun single(sub: SubSetting, d: DevicePropDesc): MenuSub? {
        val values = CameraSettings.options(sub, d).takeIf { it.isNotEmpty() } ?: return null
        val label = sub.label.toString()
        return MenuSub(sub.key, label, sub.hint?.toString(), values.map(sub::label), listOf(values.indexOf(d.current).coerceAtLeast(0)),
            listOf(values.indices.toSet()), listOf(label), on && d.writable) { _, i -> actions.set(sub.code, values[i]) }
    }
    /** Deux sous-réglages qui bornent une sensibilité (ISO auto) : une plage, de l'un à l'autre, sur une échelle commune. */
    fun isoRange(lo: Pair<SubSetting, DevicePropDesc>, hi: Pair<SubSetting, DevicePropDesc>): MenuSub? {
        val loVals = CameraSettings.options(lo.first, lo.second).filter { lo.first.iso(it) != null }
        val hiVals = CameraSettings.options(hi.first, hi.second).filter { hi.first.iso(it) != null }
        if (loVals.isEmpty() || hiVals.isEmpty()) return null
        val stops = (loVals.map { lo.first.iso(it)!! } + hiVals.map { hi.first.iso(it)!! }).distinct().sorted()
        fun idx(sub: SubSetting, v: PtpValue) = sub.iso(v)?.let(stops::indexOf)?.takeIf { it >= 0 }
        return MenuSub("isoRange", rangeLabel, rangeHint, stops.map { it.toString() },
            listOf(idx(lo.first, lo.second.current) ?: 0, idx(hi.first, hi.second.current) ?: stops.lastIndex),
            listOf(loVals.mapNotNull { idx(lo.first, it) }.toSet(), hiVals.mapNotNull { idx(hi.first, it) }.toSet()),
            listOf(lo.first.label.toString(), hi.first.label.toString()),
            on && lo.second.writable && hi.second.writable) { t, i ->
            val (sub, vals) = if (t == 0) lo.first to loVals else hi.first to hiVals
            vals.firstOrNull { sub.iso(it) == stops[i] }?.let { actions.set(sub.code, it) }
        }
    }
    /** Troisième niveau d'un réglage : les sous-réglages que sa valeur appelle et que le boîtier annonce. */
    fun subsOf(s: CameraSetting, d: DevicePropDesc): List<MenuSub> {
        val present = s.subsFor(d.current).mapNotNull { sub -> props[sub.code]?.let { sub to it } }
        val bounds = present.filter { it.first.iso != null }.takeIf { it.size == 2 }
        val range = bounds?.let { isoRange(it[0], it[1]) }
        return listOfNotNull(range) + present.filter { range == null || it !in bounds.orEmpty() }.mapNotNull { (sub, sd) -> single(sub, sd) }
    }
    /** Tuiles des réglages du boîtier rangés sur [page]. */
    fun settings(page: String) = CameraSettings.ALL.filter { it.page == page && if (it.fine) pro else advanced }.mapNotNull { s ->
        val d = props[s.code] ?: return@mapNotNull null
        val subs = subsOf(s, d)
        // Une plage se lit d'un coup d'œil sur la tuile (ISO auto : 100–6400)
        val range = subs.firstOrNull { it.thumbs.size == 2 }?.let { r -> r.thumbs.joinToString("–") { r.stops[it] } }
        MenuTile(s.key, page, s.label.toString(), range ?: s.label(d.current), glyph = settingGlyph(s.key), enabled = on && d.writable,
            hint = s.hint?.toString(), minor = s.fine, subs = subs,
            options = CameraSettings.options(s, d).map { v ->
                MenuOption(s.label(v), v == d.current, hint = s.choice(v)?.hint?.toString()) { actions.set(s.code, v) }
            })
    }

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
    val areaCode = Focus.areaCode(props)
    val areaDesc = areaCode?.let { props[it] }
    if (advanced && areaCode != null && areaDesc != null) {
        val hints = AfArea.entries.associateWith { stringResource(areaHint(it)) }
        tiles += MenuTile("area", "af", stringResource(R.string.menu_af_area), snap.area?.let(Focus::areaLabel), glyph = areaGlyph(snap.area ?: AfArea.SINGLE),
            enabled = on && areaDesc.writable,
            options = Focus.areaOptions(areaCode, areaDesc).map { a ->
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
    val touchLabels = mapOf(
        TouchMode.FOCUS to (stringResource(R.string.touch_focus) to stringResource(R.string.touch_focus_hint)),
        TouchMode.FOCUS_SHOT to (stringResource(R.string.touch_focus_shot) to stringResource(R.string.touch_focus_shot_hint)),
        TouchMode.OFF to (off to stringResource(R.string.touch_off_hint)),
    )
    tiles += MenuTile("touch", "af", stringResource(R.string.menu_touch), touchLabels.getValue(h.touch).first, glyph = touchGlyph(h.touch),
        active = h.touch == TouchMode.FOCUS_SHOT,
        options = TouchMode.entries.map { t ->
            MenuOption(touchLabels.getValue(t).first, t == h.touch, hint = touchLabels.getValue(t).second, glyph = touchGlyph(t)) { actions.setHandling(h.copy(touch = t)) }
        })
    tiles += settings("af")
    val tools = toolTiles(ui, actions, onStarted).associateBy { it.key }
    tools["shift"]?.let { tiles += it }

    // Exposition
    // Réglages prêts (bloc 10.5) : scènes intégrées puis préréglages enregistrés
    tiles += MenuTile("scenes", "exp", stringResource(R.string.ready_settings), null, vector = ZIcons.SceneAuto, enabled = on, cycle = false,
        options = Scenes.all.map { s -> MenuOption(s.name, vector = ZIcons.scene(s.id)) { actions.applyScene(s) } } +
            ui.presets.map { p -> MenuOption(p.name, glyph = PresetGlyph) { actions.applyPreset(p) } })
    tiles += settings("exp")
    val timer = stringResource(R.string.self_timer)
    val driveLabels = mapOf(
        Drive.SINGLE to stringResource(R.string.menu_drive_single), Drive.BURST to stringResource(R.string.seq_burst),
        Drive.TIMER_3 to "$timer 3 s", Drive.TIMER_5 to "$timer 5 s", Drive.TIMER_10 to "$timer 10 s", Drive.TIMER_20 to "$timer 20 s",
    )
    tiles += MenuTile("drive", "exp", stringResource(R.string.menu_drive), driveLabels[drive], glyph = driveGlyph(drive), active = drive != Drive.SINGLE,
        hint = stringResource(R.string.menu_drive_hint),
        options = Drive.entries.map { d -> MenuOption(driveLabels.getValue(d), d == drive, glyph = driveGlyph(d)) { onDrive(d) } })
    val voiceLabels = mapOf(
        VoiceMode.OFF to (off to null),
        VoiceMode.ON to (onLabel to stringResource(R.string.voice_on_hint)),
        VoiceMode.SELFIE to (stringResource(R.string.voice_selfie) to stringResource(R.string.voice_selfie_hint)),
    )
    tiles += MenuTile("voice", "exp", stringResource(R.string.menu_voice), voiceLabels.getValue(h.voice).first, glyph = voiceGlyph(h.voice),
        active = h.voice != VoiceMode.OFF, hint = stringResource(R.string.voice_hint),
        options = VoiceMode.entries.map { v ->
            MenuOption(voiceLabels.getValue(v).first, v == h.voice, hint = voiceLabels.getValue(v).second, glyph = voiceGlyph(v)) { actions.setHandling(h.copy(voice = v)) }
        })
    // Séquences : réglées et lancées ici même, comme dans la page Outils
    listOf("tl", "brk", "long").forEach { k -> tools[k]?.let { tiles += it } }
    tiles += MenuTile("tools", "exp", stringResource(R.string.tools), null, vector = ZIcons.Tools, hint = stringResource(R.string.menu_tools_hint), action = onTools)

    // Image
    val wb = props[Prop.WHITE_BALANCE]
    val wbValues = wb?.allowedValues()
    if (advanced && wb != null && !wbValues.isNullOrEmpty()) {
        tiles += MenuTile("wb", "img", stringResource(R.string.menu_wb), PropFormat.compact(wb.code, wb.current), glyph = SunGlyph,
            enabled = on && wb.writable,
            subs = listOfNotNull(props[CameraSettings.WB_KELVIN.code]?.takeIf { (wb.current as? PtpValue.Num)?.value == CameraSettings.WB_KELVIN_VALUE }
                ?.let { single(CameraSettings.WB_KELVIN, it) }),
            options = wbValues.map { v -> MenuOption(PropFormat.format(wb.code, v), v == wb.current) { actions.set(wb.code, v) } })
    }
    tiles += settings("img")
    if (pro) {
        val photo = stringResource(R.string.mode_photo)
        val film = stringResource(R.string.mode_video)
        tiles += MenuTile("mode", "img", "$photo · $film", if (video) film else photo, glyph = modeGlyph(video), active = video,
            options = listOf(
                MenuOption(photo, !video, glyph = modeGlyph(false)) { onVideo(false) },
                MenuOption(film, video, glyph = modeGlyph(true)) { onVideo(true) },
            ))
    }

    // Aides visuelles
    val gridLabels = mapOf(GridKind.OFF to off, GridKind.THIRDS to stringResource(R.string.grid_thirds), GridKind.FOUR to "4 × 4",
        GridKind.DIAGONALS to stringResource(R.string.grid_diagonals))
    tiles += MenuTile("grid", "aid", stringResource(R.string.menu_grid), gridLabels.getValue(h.grid), glyph = gridGlyph(if (h.grid == GridKind.OFF) GridKind.THIRDS else h.grid),
        active = h.grid != GridKind.OFF,
        options = GridKind.entries.map { g -> MenuOption(gridLabels.getValue(g), g == h.grid, glyph = gridGlyph(g)) { actions.setHandling(h.copy(grid = g)) } })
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
    // Niveau Simple ou Avancé : une tuile par page mène aux réglages masqués (zone AF, suivi 3D, réglages fins…)
    if (!pro) {
        val next = if (advanced) UiLevel.PRO else UiLevel.ADVANCED
        val more = stringResource(R.string.menu_more)
        val hint = stringResource(if (advanced) R.string.menu_more_hint_pro else R.string.menu_more_hint_advanced)
        val nextLabel = stringResource(next.label)
        listOf("af", "exp", "img").forEach { page ->
            tiles += MenuTile("more_$page", page, more, nextLabel, vector = ZIcons.ChevronRight, hint = hint) { actions.setLevel(next) }
        }
    }
    return tiles
}

/**
 * Menu rapide : pages (favoris, mise au point, exposition, image, aides), grille de tuiles, puis les choix illustrés de
 * la tuile touchée et une ligne d'explication. Appui long sur une tuile : l'épingle dans les favoris ou l'en retire ;
 * [favorites] est le choix retenu d'une séance à l'autre (null : favoris par défaut), [onFavorites] l'enregistre.
 * [docked] : installé à demeure dans la zone libre (fond noir), il montre les favoris puis les réglages courants, et
 * les choix se déplient sous la rangée de la tuile touchée ; sinon posé sur l'image, en voile, ancré en bas : les
 * tuiles restent sous le pouce, les choix se déplient au-dessus.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun QuickMenu(
    tiles: List<MenuTile>, columns: Int, docked: Boolean, modifier: Modifier = Modifier,
    favorites: List<String>? = null, onFavorites: (List<String>) -> Unit = {},
) {
    var page by rememberSaveable { mutableStateOf("fav") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var favs by rememberSaveable { mutableStateOf(favorites ?: DEFAULT_FAVS) }
    val haptic = LocalHapticFeedback.current
    val byKey = tiles.associateBy { it.key }
    val pinned = favs.mapNotNull { byKey[it] }
    val pages = PAGES.filter { (id, _) -> id == "fav" || tiles.any { it.page == id } }
    val shown = when (page) {
        "fav" -> if (docked) pinned + tiles.filter { it.key !in favs && !it.minor } else pinned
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
                    // Largeur selon la longueur du nom : cinq pages tiennent sans rien tronquer
                    Modifier.weight(if (id == "fav") 4f else name.length.coerceAtLeast(6).toFloat()).height(30.dp).clip(shape).background(veil)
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
    val detail: @Composable () -> Unit = {
        if (current != null) TileDetail(current, columns, if (docked) veil else Color.Black.copy(alpha = 0.6f))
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
                                        onFavorites(favs)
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
                // À demeure : les choix se déplient sous la rangée de la tuile touchée, à portée de vue
                if (docked && row.any { it.key == selected }) detail()
            }
        }
    }
    Column(modifier.testTag("menu"), verticalArrangement = gap) {
        if (docked) { tabs(); grid() } else { detail(); grid(); tabs() }
    }
}

/**
 * Détail d'une tuile : intitulé, valeur et aide ; choix ; sous-réglages (troisième niveau) ; action de départ.
 * Le même dans le menu rapide et dans la page Outils.
 */
@Composable
internal fun TileDetail(t: MenuTile, columns: Int, veil: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(5.dp)
    val gap = Arrangement.spacedBy(5.dp)
    Column(modifier.animateContentSize(spring(stiffness = 600f)), verticalArrangement = gap) {
        val hint = t.options.firstOrNull { it.selected }?.hint ?: t.hint
        // En-tête : pictogramme du mode (ambre, dans sa pastille), nom, valeur, aide
        Row(Modifier.fillMaxWidth().clip(shape).background(veil).padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (t.glyph != null || t.vector != null) Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)).background(Amber.copy(alpha = if (t.active) 0.3f else 0.14f)).testTag("tile-icon-${t.key}"),
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(t.glyph, t.vector, Amber, 24.dp) }
            Text(
                buildString { append(t.title ?: t.label); t.value?.let { append(" · $it") }; hint?.let { append(" — $it") } },
                Modifier.weight(1f),
                style = CapsLabel.copy(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp), color = Color.White.copy(alpha = 0.9f),
            )
        }
        t.options.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                row.forEach { o -> OptionCell(o, t.enabled, veil, shape) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        // Troisième niveau : ce qui précise la valeur choisie
        t.subs.forEach { sub -> key(sub.key) { SubScale(sub, veil, shape) } }
        t.start?.let { o ->
            val trial = t.trial
            if (trial == null) StartCell(o, t.enabled, veil, shape)
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                Box(Modifier.weight(1f)) { StartCell(trial, t.enabled, veil, shape, quiet = true) }
                Box(Modifier.weight(2f)) { StartCell(o, t.enabled, veil, shape) }
            }
        }
    }
}

/** Action de départ : pleine largeur, ambre quand elle est possible. */
@Composable
internal fun StartCell(o: MenuOption, tileEnabled: Boolean, veil: Color, shape: RoundedCornerShape, quiet: Boolean = false) {
    val usable = o.enabled && tileEnabled
    val lit = usable && !quiet
    Box(
        Modifier.fillMaxWidth().height(46.dp).clip(shape).background(if (lit) Amber else veil)
            .then(if (quiet && usable) Modifier.border(1.dp, Amber, shape) else Modifier)
            .clickable(enabled = usable, role = Role.Button, onClick = o.run).alpha(if (usable) 1f else 0.45f),
        contentAlignment = Alignment.Center,
    ) {
        Text(o.label, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (lit) Color.Black else Color.White,
            style = CapsLabel.copy(fontSize = 13.sp, lineHeight = 15.sp, letterSpacing = 0.02.sp))
    }
}

@Composable
internal fun RowScope.OptionCell(o: MenuOption, tileEnabled: Boolean, veil: Color, shape: RoundedCornerShape) {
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

/**
 * Échelle d'un sous-réglage : trait fin, un cran par valeur, une borne (valeur) ou deux (plage, segment ambre entre
 * elles). Toucher ou glisser déplace la borne la plus proche, cran par cran (vibration) ; la valeur part au lâcher.
 * Les deux bornes d'une plage ne se croisent pas. Accessibilité : cran suivant / précédent pour chaque borne.
 */
/**
 * Geste d'un curseur posé dans une liste qui défile : l'appui seul ne change rien. Un glissement d'abord horizontal
 * règle (le curseur suit le doigt) ; un toucher bref place la valeur ; un glissement d'abord vertical est laissé au
 * défilement, sans toucher au réglage. [onStart] reçoit l'abscisse de l'appui quand le geste est retenu, [onMove]
 * chaque abscisse, [onEnd] la fin.
 */
internal suspend fun PointerInputScope.slideGesture(onStart: (Float) -> Unit = {}, onMove: (Float) -> Unit, onEnd: () -> Unit = {}) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val slop = viewConfiguration.touchSlop
    var moved = Offset.Zero
    while (true) {
        val e = awaitPointerEvent()
        val ch = e.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
        if (!ch.pressed) {
            // Toucher bref (sans défilement) : la valeur sous le doigt
            if (ch.isConsumed) return@awaitEachGesture
            ch.consume(); onStart(down.position.x); onMove(ch.position.x); onEnd()
            return@awaitEachGesture
        }
        if (ch.isConsumed || e.changes.count { it.pressed } > 1) return@awaitEachGesture      // défilement ou pincement
        moved += ch.positionChange()
        if (kotlin.math.abs(moved.y) > slop && kotlin.math.abs(moved.y) >= kotlin.math.abs(moved.x)) return@awaitEachGesture
        if (kotlin.math.abs(moved.x) > slop) { ch.consume(); onStart(down.position.x); onMove(ch.position.x); break }
    }
    while (true) {
        val e = awaitPointerEvent()
        val ch = e.changes.firstOrNull { it.id == down.id } ?: break
        if (!ch.pressed) { ch.consume(); break }
        onMove(ch.position.x); ch.consume()
    }
    onEnd()
}

@Composable
internal fun SubScale(sub: MenuSub, veil: Color, shape: RoundedCornerShape) {
    var preview by remember(sub.key, sub.thumbs) { mutableStateOf(sub.thumbs) }
    val latest by rememberUpdatedState(sub)
    val haptic = LocalHapticFeedback.current
    val n = sub.stops.size
    val value = preview.joinToString(" – ") { sub.stops.getOrElse(it) { "?" } }
    /** Cran permis le plus proche de [raw] pour la borne [t], sans croiser l'autre. */
    fun nearest(t: Int, raw: Int, at: List<Int>): Int {
        val ok = latest.allowed.getOrElse(t) { emptySet() }.filter { c -> at.size < 2 || (if (t == 0) c <= at[1] else c >= at[0]) }
        return ok.minByOrNull { kotlin.math.abs(it - raw) } ?: at[t]
    }
    fun step(t: Int, delta: Int): Boolean {
        val ok = latest.allowed.getOrElse(t) { emptySet() }.filter { c -> preview.size < 2 || (if (t == 0) c <= preview[1] else c >= preview[0]) }.sorted()
        val to = if (delta > 0) ok.firstOrNull { it > preview[t] } else ok.lastOrNull { it < preview[t] }
        if (to == null || !latest.enabled) return false
        preview = preview.toMutableList().also { it[t] = to }
        latest.onSet(t, to)
        return true
    }
    val actions = sub.names.flatMapIndexed { t, name ->
        listOf(
            CustomAccessibilityAction(stringResource(R.string.sub_next, name)) { step(t, +1) },
            CustomAccessibilityAction(stringResource(R.string.sub_prev, name)) { step(t, -1) },
        )
    }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(veil).padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = "${sub.label} : $value"; customActions = actions }
            .alpha(if (sub.enabled) 1f else 0.4f),
    ) {
        Text(
            buildString { append(sub.label); append(" · "); append(value); sub.hint?.let { append(" — $it") } },
            Modifier.clearAndSetSemantics {}, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = CapsLabel.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp), color = Color.White.copy(alpha = 0.85f),
        )
        Canvas(
            Modifier.fillMaxWidth().height(30.dp).testTag("scale_${sub.key}").pointerInput(sub.key, n, sub.enabled) {
                if (!sub.enabled || n == 0) return@pointerInput
                val pad = 9.dp.toPx()
                fun xOf(i: Int) = pad + (size.width - 2 * pad) * (if (n > 1) i / (n - 1f) else 0.5f)
                fun stopAt(x: Float) = (((x - pad) / (size.width - 2 * pad).coerceAtLeast(1f)) * (n - 1)).roundToInt().coerceIn(0, n - 1)
                var t = 0
                fun place(x: Float) {
                    val to = nearest(t, stopAt(x), preview)
                    if (to != preview[t]) { preview = preview.toMutableList().also { it[t] = to }; haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
                }
                slideGesture(
                    onStart = { x ->
                        // La borne la plus proche du doigt ; à égalité, celle vers laquelle on va
                        val start = preview
                        t = if (start.size < 2) 0 else if (kotlin.math.abs(x - xOf(start[0])) < kotlin.math.abs(x - xOf(start[1])) ||
                            (start[0] == start[1] && x < xOf(start[0]))) 0 else 1
                    },
                    onMove = ::place,
                    onEnd = { if (preview[t] != latest.thumbs.getOrNull(t)) latest.onSet(t, preview[t]) },
                )
            },
        ) {
            val pad = 9.dp.toPx()
            val y = size.height / 2
            val stroke = 2.dp.toPx()
            fun xOf(i: Int) = pad + (size.width - 2 * pad) * (if (n > 1) i / (n - 1f) else 0.5f)
            drawLine(Color.White.copy(alpha = 0.22f), Offset(pad, y), Offset(size.width - pad, y), stroke, cap = StrokeCap.Round)
            if (n in 2..80) {
                val any = sub.allowed.flatten().toSet()
                for (i in 0 until n) {
                    val h = (if (i == 0 || i == n - 1) 5 else 3).dp.toPx()
                    drawLine(Color.White.copy(alpha = if (i in any) 0.45f else 0.15f), Offset(xOf(i), y - h - 3.dp.toPx()), Offset(xOf(i), y - 3.dp.toPx()), 1.dp.toPx())
                }
            }
            if (preview.size == 2) drawLine(Amber, Offset(xOf(preview[0]), y), Offset(xOf(preview[1]), y), stroke * 1.5f, cap = StrokeCap.Round)
            preview.forEach { i ->
                drawCircle(Amber, 7.dp.toPx(), Offset(xOf(i), y))
                drawCircle(Color.Black.copy(alpha = 0.55f), 2.5.dp.toPx(), Offset(xOf(i), y))
            }
        }
    }
}

@Composable
internal fun GlyphIcon(glyph: Glyph?, vector: ImageVector?, tint: Color, size: Dp) {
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
internal fun driveGlyph(d: Drive): Glyph = { c ->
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

private fun DrawScope.arc(c: Color, start: Float, sweep: Float, x: Float, y: Float, w: Float, h: Float, fill: Boolean = false) =
    drawArc(c, start, sweep, fill, at(x, y), Size(size.width * w / 24f, size.height * h / 24f), style = if (fill) Fill else Stroke(sw()))

/** Grille de composition : cadre seul (arrêt), tiers, 4 × 4, diagonales. */
private fun gridGlyph(g: GridKind): Glyph = { c ->
    frame(c, 3f, 5f, 18f, 14f)
    when (g) {
        GridKind.OFF -> Unit
        GridKind.THIRDS -> { seg(c, 9f, 5f, 9f, 19f); seg(c, 15f, 5f, 15f, 19f); seg(c, 3f, 9.7f, 21f, 9.7f); seg(c, 3f, 14.3f, 21f, 14.3f) }
        GridKind.FOUR -> {
            seg(c, 7.5f, 5f, 7.5f, 19f); seg(c, 12f, 5f, 12f, 19f); seg(c, 16.5f, 5f, 16.5f, 19f)
            seg(c, 3f, 8.5f, 21f, 8.5f); seg(c, 3f, 12f, 21f, 12f); seg(c, 3f, 15.5f, 21f, 15.5f)
        }
        GridKind.DIAGONALS -> { seg(c, 3f, 5f, 21f, 19f); seg(c, 21f, 5f, 3f, 19f) }
    }
}

/** Toucher : un point et son onde ; avec photo, un cadre autour ; barré à l'arrêt. */
private fun touchGlyph(t: TouchMode): Glyph = { c ->
    dot(c, 12f, 12f, 2.4f); ring(c, 12f, 12f, 5.5f)
    when (t) {
        TouchMode.FOCUS -> ring(c.copy(alpha = c.alpha * 0.45f), 12f, 12f, 9f)
        TouchMode.FOCUS_SHOT -> frame(c, 2.5f, 4f, 19f, 16f)
        TouchMode.OFF -> seg(c, 4f, 4f, 20f, 20f)
    }
}

/** Micro ; avec un chiffre d'horloge pour le départ différé (selfie). */
private fun voiceGlyph(v: VoiceMode): Glyph = { c ->
    drawRoundRect(c, at(9.5f, 3.5f), Size(size.width * 5f / 24f, size.height * 10f / 24f),
        androidx.compose.ui.geometry.CornerRadius(size.minDimension * 2.5f / 24f), style = Stroke(sw()))
    arc(c, 0f, 180f, 6f, 6.5f, 12f, 10f); seg(c, 12f, 16.5f, 12f, 20f); seg(c, 9f, 20f, 15f, 20f)
    when (v) {
        VoiceMode.OFF -> seg(c, 4f, 4f, 20f, 20f)
        VoiceMode.SELFIE -> { ring(c, 19f, 6f, 3.2f); seg(c, 19f, 6f, 19f, 4.3f) }
        VoiceMode.ON -> Unit
    }
}

internal val BracketGlyph: Glyph = { c ->
    frame(c.copy(alpha = c.alpha * 0.3f), 3f, 8f, 5f, 8f, fill = true); frame(c.copy(alpha = c.alpha * 0.6f), 9.5f, 8f, 5f, 8f, fill = true)
    frame(c, 16f, 8f, 5f, 8f, fill = true)
}

/** Trois curseurs réglés : un préréglage enregistré (réglages prêts). */
internal val PresetGlyph: Glyph = { c ->
    seg(c, 4f, 7f, 20f, 7f); seg(c, 4f, 12f, 20f, 12f); seg(c, 4f, 17f, 20f, 17f)
    dot(c, 8f, 7f, 2f); dot(c, 15f, 12f, 2f); dot(c, 10f, 17f, 2f)
}

/** Plans de netteté empilés en perspective, du proche (pâle) au plan net du moment (plein) : empilement de mise au point. */
internal val ShiftGlyph: Glyph = { c ->
    fun plane(y: Float, k: Color) { seg(k, 3f, y + 4f, 9f, y); seg(k, 9f, y, 21f, y); seg(k, 21f, y, 15f, y + 4f); seg(k, 15f, y + 4f, 3f, y + 4f) }
    plane(15.5f, c.copy(alpha = c.alpha * 0.35f)); plane(10f, c.copy(alpha = c.alpha * 0.6f)); plane(4.5f, c)
}

/** Cadran et aiguille, vues espacées dessous : prises à intervalle régulier. */
internal val TimelapseGlyph: Glyph = { c ->
    ring(c, 12f, 10f, 6.5f); seg(c, 12f, 10f, 12f, 6.5f); seg(c, 12f, 10f, 14.5f, 11.5f)
    dot(c, 5f, 20f, 1.3f); dot(c, 9.7f, 20f, 1.3f); dot(c, 14.3f, 20f, 1.3f); dot(c, 19f, 20f, 1.3f)
}

/** Croissant de lune et étoiles : pose longue de nuit. */
internal val LongGlyph: Glyph = { c ->
    arc(c, 40f, 260f, 4f, 4f, 15f, 15f); dot(c, 17.5f, 6f, 1.1f); dot(c, 20f, 10.5f, 0.9f); seg(c, 11.5f, 11.5f, 11.5f, 8f); seg(c, 11.5f, 11.5f, 14f, 13f)
}

/** Œil grand ouvert, une étincelle au coin : le téléphone guette et déclenche seul (déclencheur automatique). */
internal val AutoGlyph: Glyph = { c ->
    arc(c, 198f, 144f, 2f, 6.5f, 20f, 15f); arc(c, 18f, 144f, 2f, 3.5f, 20f, 15f)
    ring(c, 12f, 11f, 3.4f); dot(c, 12f, 11f, 1.3f)
    seg(c, 19.5f, 1.8f, 19.5f, 4.6f); seg(c, 18.1f, 3.2f, 20.9f, 3.2f)
}

/** Éclair (le déclencheur sur un éclair d'orage). */
internal val BoltGlyph: Glyph = { c ->
    seg(c, 14f, 2.5f, 7f, 13f); seg(c, 7f, 13f, 12.5f, 13f); seg(c, 12.5f, 13f, 10f, 21.5f); seg(c, 10f, 21.5f, 17f, 10.5f); seg(c, 17f, 10.5f, 11.5f, 10.5f); seg(c, 11.5f, 10.5f, 14f, 2.5f)
}

/** Balle et traînée de vitesse : ce qui bouge. */
internal val MotionGlyph: Glyph = { c ->
    ring(c, 16f, 12f, 4.6f)
    seg(c, 3.5f, 8.5f, 9.5f, 8.5f); seg(c, 1.8f, 12f, 9f, 12f); seg(c.copy(alpha = c.alpha * 0.6f), 3.5f, 15.5f, 9.5f, 15.5f)
}

/** Haut-parleur et ondes : un bruit. */
internal val SoundGlyph: Glyph = { c ->
    seg(c, 3.5f, 9.5f, 7f, 9.5f); seg(c, 3.5f, 9.5f, 3.5f, 14.5f); seg(c, 3.5f, 14.5f, 7f, 14.5f)
    seg(c, 7f, 9.5f, 12f, 5f); seg(c, 12f, 5f, 12f, 19f); seg(c, 12f, 19f, 7f, 14.5f)
    arc(c, -50f, 100f, 10.5f, 8f, 8f, 8f); arc(c.copy(alpha = c.alpha * 0.6f), -50f, 100f, 8f, 4.5f, 15f, 15f)
}

/** Visage qui sourit, yeux ouverts. */
internal val FaceGlyph: Glyph = { c ->
    ring(c, 12f, 12f, 9f); dot(c, 8.8f, 9.6f, 1.3f); dot(c, 15.2f, 9.6f, 1.3f)
    arc(c, 25f, 130f, 7.5f, 8.5f, 9f, 8f)
}

/** Main levée, doigts écartés : un geste. */
internal val GestureGlyph: Glyph = { c ->
    seg(c, 8.4f, 12f, 8.4f, 5.5f); seg(c, 11.2f, 11f, 11.2f, 3.2f); seg(c, 14f, 11f, 14f, 3.8f); seg(c, 16.8f, 12f, 16.8f, 6.5f)
    seg(c, 8.4f, 12f, 8.4f, 16f); seg(c, 16.8f, 12f, 16.8f, 16f); arc(c, 0f, 180f, 8.4f, 11.5f, 8.4f, 9.5f)
    seg(c, 8.4f, 16f, 4.5f, 11.5f)
}

/** [n] vues du bracketing, de la plus sombre à la plus claire. */
internal fun bracketCountGlyph(n: Int): Glyph = { c ->
    val w = 18f / n
    for (i in 0 until n) frame(c.copy(alpha = c.alpha * (0.22f + 0.78f * i / (n - 1).coerceAtLeast(1))), 3f + i * w + w * 0.15f, 7f, w * 0.7f, 10f, fill = true)
}

/** Montagne au loin : mise au point vers l'infini. */
internal val FarGlyph: Glyph = { c ->
    seg(c, 2.5f, 19f, 9f, 8f); seg(c, 9f, 8f, 13f, 14f); seg(c, 11f, 11f, 15f, 5.5f); seg(c, 15f, 5.5f, 21.5f, 19f); seg(c, 2.5f, 19f, 21.5f, 19f)
}

/** Fleur (macro) : mise au point vers le proche. */
internal val NearGlyph: Glyph = { c ->
    arc(c, 0f, 180f, 7f, 3f, 10f, 10f); seg(c, 7f, 8f, 9.5f, 4f); seg(c, 9.5f, 4f, 12f, 7f); seg(c, 12f, 7f, 14.5f, 4f); seg(c, 14.5f, 4f, 17f, 8f)
    seg(c, 12f, 13f, 12f, 21f); arc(c, 90f, 90f, 12f, 12.5f, 7f, 7f); arc(c, 0f, 90f, 5f, 12.5f, 7f, 7f)
}

/** Trait de lumière qui boucle (plus pâle d'où il vient) et la lampe qui le trace, rayonnante : pinceau lumineux. */
internal val LightPaintGlyph: Glyph = { c ->
    fun p(x: Float, y: Float) = at(x, y)
    val trail = Path().apply {
        moveTo(p(2.5f, 20.5f).x, p(2.5f, 20.5f).y)
        cubicTo(p(9f, 21f).x, p(9f, 21f).y, p(13.5f, 9f).x, p(13.5f, 9f).y, p(9f, 8.5f).x, p(9f, 8.5f).y)
        cubicTo(p(4.5f, 8f).x, p(4.5f, 8f).y, p(7f, 16.5f).x, p(7f, 16.5f).y, p(16f, 9f).x, p(16f, 9f).y)
    }
    drawPath(trail, c.copy(alpha = c.alpha * 0.75f), style = Stroke(sw(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    dot(c, 18f, 7f, 2.3f)
    seg(c, 18f, 1.6f, 18f, 2.8f); seg(c, 23f, 7f, 21.8f, 7f); seg(c, 21.6f, 3.4f, 20.8f, 4.2f); seg(c, 21.6f, 10.6f, 20.8f, 9.8f)
}

/** Vagues lissées : pose longue simulée (filtre ND virtuel). */
internal val NdGlyph: Glyph = { c ->
    frame(c, 3f, 4f, 18f, 16f)
    seg(c, 5f, 10f, 19f, 10f); seg(c.copy(alpha = c.alpha * 0.6f), 5f, 13.5f, 19f, 13.5f); seg(c.copy(alpha = c.alpha * 0.35f), 5f, 17f, 19f, 17f)
}

/** Deux disques superposés : double exposition. */
internal val DexpGlyph: Glyph = { c -> ring(c, 9f, 12f, 6f); ring(c.copy(alpha = c.alpha * 0.6f), 15f, 12f, 6f) }

/** Soleil à l'horizon : timelapse jour → nuit, calendrier du soleil. */
internal val DuskGlyph: Glyph = { c ->
    arc(c, 180f, 180f, 6f, 9f, 12f, 12f); seg(c, 3f, 15f, 21f, 15f); seg(c.copy(alpha = c.alpha * 0.5f), 6f, 19f, 18f, 19f)
    seg(c, 12f, 4f, 12f, 6f); seg(c, 5f, 8f, 6.4f, 9.4f); seg(c, 19f, 8f, 17.6f, 9.4f)
}

/** Pictogramme d'un réglage du boîtier ([dev.zremote.camera.CameraSettings]), par sa clé. */
private fun settingGlyph(key: String): Glyph = { c ->
    when (key) {
        "loupe" -> { ring(c, 10f, 10f, 6f); seg(c, 14.5f, 14.5f, 20f, 20f) }
        "act" -> { ring(c, 12f, 12f, 8f); dot(c, 12f, 12f, 3f) }
        "prioC", "prioS" -> { brackets(c); seg(c, 8.5f, 12f, 11f, 14.5f); seg(c, 11f, 14.5f, 15.5f, 9.5f) }
        "lock", "lockz" -> { frame(c, 6f, 11f, 12f, 9f); seg(c, 9f, 11f, 9f, 8f); seg(c, 9f, 8f, 12f, 5.5f); seg(c, 12f, 5.5f, 15f, 8f); seg(c, 15f, 8f, 15f, 11f) }
        "motion" -> { seg(c, 3f, 16f, 8f, 9f); seg(c, 8f, 9f, 13f, 15f); seg(c, 13f, 15f, 20f, 7f); seg(c, 20f, 7f, 16.5f, 7.5f); seg(c, 20f, 7f, 19.5f, 10.5f) }
        "low" -> { arc(c, 60f, 240f, 4.5f, 4.5f, 15f, 15f); dot(c, 17f, 7f, 1f); dot(c, 19.5f, 11f, 0.8f) }
        "lamp" -> { ring(c, 12f, 10f, 5f); seg(c, 10f, 17f, 14f, 17f); seg(c, 10.5f, 19.5f, 13.5f, 19.5f); seg(c, 12f, 2f, 12f, 3.2f); seg(c, 4.5f, 10f, 5.7f, 10f); seg(c, 18.3f, 10f, 19.5f, 10f) }
        "vspeed" -> { arc(c, 180f, 180f, 4f, 7f, 16f, 16f); seg(c, 12f, 15f, 16.5f, 9.5f) }
        "vsens" -> { brackets(c); seg(c, 8f, 12f, 16f, 12f); seg(c, 8f, 12f, 10f, 10f); seg(c, 8f, 12f, 10f, 14f); seg(c, 16f, 12f, 14f, 10f); seg(c, 16f, 12f, 14f, 14f) }
        "meter" -> { frame(c, 3f, 6f, 18f, 12f); ring(c, 12f, 12f, 3.2f); dot(c, 12f, 12f, 1.1f) }
        "cdrive" -> { frame(c, 4f, 8f, 13f, 9f); seg(c, 8f, 5f, 20f, 5f); seg(c, 20f, 5f, 20f, 13f) }
        "isoA" -> { frame(c, 3f, 6f, 18f, 12f); seg(c, 9f, 15.5f, 12f, 8.5f); seg(c, 12f, 8.5f, 15f, 15.5f); seg(c, 10.2f, 13f, 13.8f, 13f) }
        "adl" -> {
            ring(c, 12f, 12f, 5f); arc(c, -90f, 180f, 7f, 7f, 10f, 10f, fill = true)
            seg(c, 12f, 2.5f, 12f, 4.5f); seg(c, 12f, 19.5f, 12f, 21.5f); seg(c, 2.5f, 12f, 4.5f, 12f); seg(c, 19.5f, 12f, 21.5f, 12f)
        }
        "flash" -> { seg(c, 13.5f, 3f, 7f, 13f); seg(c, 7f, 13f, 12f, 13f); seg(c, 12f, 13f, 10.5f, 21f); seg(c, 10.5f, 21f, 17f, 10.5f); seg(c, 17f, 10.5f, 12.5f, 10.5f); seg(c, 12.5f, 10.5f, 13.5f, 3f) }
        "qual" -> { frame(c, 4f, 4f, 16f, 16f); seg(c, 12f, 4f, 12f, 20f); seg(c, 4f, 12f, 20f, 12f); seg(c, 16f, 12f, 16f, 20f); seg(c, 12f, 16f, 20f, 16f) }
        "pc" -> { ring(c, 9f, 9.5f, 4.5f); ring(c, 15f, 9.5f, 4.5f); ring(c, 12f, 14.5f, 4.5f) }
        "crop" -> { frame(c.copy(alpha = c.alpha * 0.45f), 3f, 5f, 18f, 14f); frame(c, 7f, 8f, 10f, 8f) }
        "vr" -> { frame(c, 7f, 7f, 10f, 10f); seg(c, 3.5f, 8f, 2.5f, 12f); seg(c, 2.5f, 12f, 3.5f, 16f); seg(c, 20.5f, 8f, 21.5f, 12f); seg(c, 21.5f, 12f, 20.5f, 16f) }
        "silent" -> {
            seg(c, 4f, 10f, 8f, 10f); seg(c, 8f, 10f, 12f, 6f); seg(c, 12f, 6f, 12f, 18f); seg(c, 12f, 18f, 8f, 14f); seg(c, 8f, 14f, 4f, 14f); seg(c, 4f, 14f, 4f, 10f)
            seg(c, 15f, 9f, 20f, 15f); seg(c, 20f, 9f, 15f, 15f)
        }
        else -> brackets(c)
    }
}
