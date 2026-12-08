package dev.zremote.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.zremote.app.R
import dev.zremote.camera.BracketBase
import dev.zremote.camera.BracketPlan
import dev.zremote.camera.BracketSetup
import dev.zremote.camera.LongExposure
import dev.zremote.camera.SimulatedLong
import dev.zremote.camera.PropFormat
import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import dev.zremote.camera.FocusDirection
import dev.zremote.camera.FocusStackPlan
import dev.zremote.camera.IntervalPlan
import dev.zremote.camera.Gesture
import dev.zremote.camera.PeopleRule
import dev.zremote.camera.TriggerKind
import dev.zremote.camera.SunDay
import dev.zremote.camera.TimelapseSetup
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import java.util.Locale

// Crans des sous-réglages des séquences
private val STACK_FRAMES = listOf(5, 10, 15, 20, 25, 30, 40, 50, 75, 100, 150, 200)
private val STACK_STEPS = listOf(10, 25, 50, 75, 100, 150, 200, 300, 500)
private val STACK_SETTLE = listOf(0, 100, 200, 300, 500, 750, 1000, 2000)
/** Départs possibles d'un timelapse : maintenant, ou un moment du soleil (le prochain). */
private val START_MOMENTS: List<Pair<Int, (SunDay) -> java.time.ZonedDateTime?>> = listOf(
    R.string.start_now to { _ -> null },
    R.string.start_golden to { d -> d.goldenEveningStart },
    R.string.start_sunset to { d -> d.sunset },
    R.string.start_blue to { d -> d.blueEveningStart },
    R.string.start_dawn to { d -> d.blueMorningStart },
)
private val COOLDOWNS = listOf(0, 500, 1000, 2000, 3000, 5000, 10_000, 30_000, 60_000)
private val AUTO_MAX = listOf(1, 5, 10, 25, 50, 100, 250, 0)
private val AUTO_COUNTDOWNS = listOf(0, 2, 3, 5, 10)
/** Vues par détection (bloc 7.4). */
private val AUTO_PER_HIT = listOf(1, 3, 5)

/** Sous-réglage à une borne sur une liste de [values] : le cran choisi est rendu par [onPick]. */
/** Exposition multiple : nombre de vues (bloc 6.3). */
private val DEXP_TOTALS = listOf(2, 3, 4, 5, 6)

private fun <T> scale(key: String, label: String, values: List<T>, current: T, text: (T) -> String, hint: String? = null, onPick: (T) -> Unit) =
    MenuSub(key, label, hint, values.map(text), listOf(values.indexOf(current).coerceAtLeast(0)), listOf(values.indices.toSet()), listOf(label), true) { _, i ->
        onPick(values[i])
    }

private fun seconds(s: Int) = if (s < 60) "$s s" else if (s % 60 == 0) "${s / 60} min" else "${s / 60} min ${s % 60}"

/** Intervalle de timelapse : « 14.4 s » sous 10 s ou non entier, sinon comme [seconds]. */
private fun intervalText(s: Double) = if (kotlin.math.abs(s - kotlin.math.round(s)) < 1e-6) seconds(kotlin.math.round(s).toInt()) else String.format(Locale.ROOT, "%.1f s", s)

/** Durée d'événement : « 30 min », « 2 h ». */
private fun minutes(m: Int) = if (m < 60) "$m min" else if (m % 60 == 0) "${m / 60} h" else "${m / 60} h ${m % 60}"
private fun ev(e: Double) = BracketSetup.ev(e).removePrefix("+")

/** Dynamique supposée quand la visée n'est pas mesurée (coupée) : 3 vues à 1 IL. */
private const val UNMEASURED_EV = 12.0

/** Réglage actuel du boîtier, point de départ du bracketing (bloc 3.3). */
private fun bracketBase(ui: CameraUi): BracketBase {
    val p = ui.properties
    val manual = (p[Prop.EXPOSURE_PROGRAM_MODE]?.current as? PtpValue.Num)?.value == 1L
    val shutter = ui.shutterCode?.let { c -> p[c]?.current?.let { PropFormat.physical(c, it) } }
    val comp = p[Prop.EXPOSURE_BIAS_COMPENSATION]?.current?.let { PropFormat.physical(Prop.EXPOSURE_BIAS_COMPENSATION, it) } ?: 0.0
    return BracketBase(manual, shutter, comp)
}

/**
 * Séquences, en tuiles du menu rapide : réglées par crans (sous-réglages) et lancées par l'action de départ, sans
 * quitter la visée. Les mêmes tuiles composent la page Outils. Retardateur, timelapse, bracketing, double exposition et
 * pinceau lumineux pour tous ; pose longue et empilement de mises au point dès le mode Avancé. [onStarted] : après un lancement.
 */
/** Saisie libre de la durée de pose (bloc 4.5) : « min:s », ou des minutes. [onDone] : durée (s), null si annulé. */
@Composable
private fun FreeDurationDialog(initial: String, onDone: (Int?) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val parsed = LongExposure.parse(text)
    val bad = stringResource(R.string.long_free_bad)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { androidx.compose.material3.Text(stringResource(R.string.long_free_title)) },
        text = {
            androidx.compose.material3.OutlinedTextField(text, { text = it }, singleLine = true, isError = parsed == null,
                label = { androidx.compose.material3.Text(stringResource(R.string.long_free_hint)) },
                supportingText = { androidx.compose.material3.Text(parsed?.let { LongExposure.text(it) } ?: bad) })
        },
        confirmButton = { androidx.compose.material3.TextButton({ onDone(parsed) }, enabled = parsed != null) { androidx.compose.material3.Text(stringResource(R.string.ok)) } },
        dismissButton = { androidx.compose.material3.TextButton({ onDone(null) }) { androidx.compose.material3.Text(stringResource(R.string.cancel_action)) } },
    )
}

@Composable
internal fun toolTiles(ui: CameraUi, actions: CameraActions, onStarted: () -> Unit): List<MenuTile> {
    val advanced = ui.level.advanced
    val on = ui.connected
    val canStart = on && !ui.sequenceRunning
    val tiles = mutableListOf<MenuTile>()
    val none = stringResource(R.string.tool_none)

    // Retardateur (bloc 1) : délai, nombre de vues, départ
    var timerDelay by rememberSaveable { mutableIntStateOf(dev.zremote.camera.SelfTimer.DEFAULT_DELAY) }
    var timerShots by rememberSaveable { mutableIntStateOf(dev.zremote.camera.SelfTimer.DEFAULT_SHOTS) }
    tiles += MenuTile("self", "exp", stringResource(R.string.self_timer), seconds(timerDelay), glyph = driveGlyph(Drive.TIMER_5), enabled = on, cycle = false,
        hint = stringResource(R.string.timer_hint),
        subs = listOf(
            scale("self_delay", stringResource(R.string.timer_delay), dev.zremote.camera.SelfTimer.DELAYS, timerDelay, ::seconds) { timerDelay = it },
            scale("self_shots", stringResource(R.string.shots), dev.zremote.camera.SelfTimer.SHOTS, timerShots, { "$it" }) { timerShots = it },
        ),
        start = MenuOption(stringResource(R.string.timer_start), enabled = canStart) { actions.startSelfTimer(timerDelay, timerShots); onStarted() })

    // Timelapse (bloc 2) : réglé par durées (événement, vidéo, cadence), intervalle ajustable à la main ; exposition
    // fixe ou qui suit la lumière à tous les niveaux ; départ à un moment du soleil en Avancé
    var event by rememberSaveable { mutableIntStateOf(60) }
    var video by rememberSaveable { mutableIntStateOf(10) }
    var fps by rememberSaveable { mutableIntStateOf(25) }
    var manual by rememberSaveable { mutableStateOf<Double?>(null) }
    var dayNight by rememberSaveable { mutableStateOf(false) }
    var startChoice by rememberSaveable { mutableIntStateOf(0) }
    val startAt = if (advanced) startChoice else 0
    val setup = TimelapseSetup(event, video, fps, manual)
    val sky by actions.sky.collectAsState()
    LaunchedEffect(Unit) { actions.loadSky(false) }
    // Départ à un moment du soleil : délai calculé au lancement, d'après le calendrier du lieu
    val moment = START_MOMENTS[startAt.coerceIn(START_MOMENTS.indices)]
    val startMs = if (startAt == 0) null else sky?.next(System.currentTimeMillis(), moment.second)
    val plan = setup.plan(startMs?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) } ?: 0)
    val error = plan.validate() ?: when {
        startAt == 0 -> null
        sky == null -> stringResource(R.string.start_locating)
        startMs == null -> stringResource(R.string.start_none)
        else -> null
    }
    val clock = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    fun hm(t: java.time.ZonedDateTime?) = t?.format(clock) ?: "—"
    val every = intervalText(setup.intervalS)
    val summary = setup.videoLengthS?.let { v -> stringResource(R.string.tl_summary, every, setup.count, String.format(Locale.ROOT, "%.1f", v), fps) }
        ?: stringResource(R.string.tl_summary_endless, every)
    val skyLine = sky?.let { s ->
        // Le soir qui vient : aujourd'hui, ou demain une fois l'heure bleue passée
        val now = System.currentTimeMillis()
        val eve = if ((s.today.blueEveningEnd ?: s.today.sunset)?.toInstant()?.toEpochMilli()?.let { it > now } == true) s.today else s.tomorrow
        val dawn = if (s.today.sunrise?.toInstant()?.toEpochMilli()?.let { it > now } == true) s.today else s.tomorrow
        stringResource(R.string.sky_line, hm(eve.goldenEveningStart), hm(eve.sunset), hm(eve.blueEveningStart), hm(eve.blueEveningEnd), hm(dawn.sunrise),
            (s.moon.lit * 100).roundToInt(), stringResource(if (s.moon.waxing) R.string.moon_waxing else R.string.moon_waning))
    }
    val startNote = startMs?.let { stringResource(R.string.start_at_time, java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(clock)) } ?: ""
    val moments = START_MOMENTS.map { stringResource(it.first) }
    val untilStop = stringResource(R.string.tl_until_stop)
    val fixed = stringResource(R.string.tl_fixed)
    val follow = stringResource(R.string.tl_follow)
    val fpsUnit = stringResource(R.string.fps_unit)
    val intervals = (TimelapseSetup.INTERVALS.map { it.toDouble() } + setup.intervalS).distinct().sorted()
    tiles += MenuTile("tl", "exp", stringResource(R.string.menu_timelapse), every, glyph = if (dayNight) DuskGlyph else TimelapseGlyph, enabled = on, cycle = false,
        title = stringResource(R.string.timelapse),
        hint = (error ?: (summary + startNote)) + (if (manual != null && event > 0) "\n" + stringResource(R.string.tl_manual) else "") +
            (if (dayNight) "\n" + stringResource(R.string.tl_daynight_help) else "") + (if (advanced) skyLine?.let { "\n$it" } ?: "" else ""),
        subs = listOfNotNull(
            scale("tl_event", stringResource(R.string.tl_event), TimelapseSetup.EVENTS, event, { if (it == 0) untilStop else minutes(it) }) { event = it; manual = null },
            if (event > 0) scale("tl_video", stringResource(R.string.tl_video), TimelapseSetup.VIDEOS, video, ::seconds) { video = it; manual = null } else null,
            scale("tl_interval", stringResource(R.string.tool_interval), intervals, setup.intervalS, ::intervalText) { manual = it },
            if (event > 0) scale("tl_fps", stringResource(R.string.tl_fps), TimelapseSetup.FPS, fps, { "$it $fpsUnit" }) { fps = it } else null,
            scale("tl_daynight", stringResource(R.string.tl_expo), listOf(false, true), dayNight, { if (it) follow else fixed }) { dayNight = it },
            if (advanced) scale("tl_start", stringResource(R.string.tl_start_at), START_MOMENTS.indices.toList(), startAt, { moments[it] }) {
                startChoice = it; if (it != 0) actions.loadSky(true)
            } else null,
        ),
        start = MenuOption(stringResource(R.string.timelapse_start), enabled = canStart && error == null) {
            // Délai recalculé à l'instant du départ
            val at = if (startAt == 0) null else sky?.next(System.currentTimeMillis(), moment.second)
            actions.startInterval(if (at != null) plan.copy(startDelayMs = (at - System.currentTimeMillis()).coerceAtLeast(0)) else plan, dayNight, fps)
            onStarted()
        })

    run {
        // Bracketing (HDR, bloc 3) : à tous les niveaux. HDR auto par défaut, vues et écart d'après la dynamique mesurée
        // sur la visée (3.4) ; manuel possible, combinaisons impossibles grisées d'après le réglage actuel, avec la raison (3.3)
        var auto by rememberSaveable { mutableStateOf(true) }
        var frames by rememberSaveable { mutableIntStateOf(3) }
        var step by rememberSaveable { mutableDoubleStateOf(1.0) }
        var hdr by rememberSaveable { mutableStateOf(true) }
        var deghost by rememberSaveable { mutableStateOf(true) }
        val base = bracketBase(ui)
        val sceneEv = ui.sceneEv
        val picked = BracketSetup.autoPick(sceneEv ?: UNMEASURED_EV, base)
        val plan = if (auto) picked else BracketSetup.fit(BracketPlan(frames, step), base)
        val phone = stringResource(R.string.hdr_phone)
        val autoLabel = stringResource(R.string.brk_auto)
        val manualLabel = stringResource(R.string.brk_manual)
        val centre = stringResource(R.string.brk_ghost_centre)
        val ignore = stringResource(R.string.brk_ghost_ignore)
        val crossed = if (auto) null else (BracketSetup.FRAMES.map { BracketSetup.invalid(it, plan.stepEv, base) } +
            BracketSetup.STEPS.map { BracketSetup.invalid(plan.frames, it, base) }).firstOrNull { it != null }
        val bulb = base.manual && (base.shutterS ?: 0.0) * Math.pow(2.0, BracketSetup.half(plan.frames, plan.stepEv)) > BracketSetup.BULB_OVER_S
        val lines = listOfNotNull(
            stringResource(R.string.bracketing_help),
            if (!auto) null else if (sceneEv != null) stringResource(R.string.brk_measured, TimelapseSetup.secs(sceneEv), plan.frames, ev(plan.stepEv))
                else stringResource(R.string.brk_unmeasured, plan.frames, ev(plan.stepEv)),
            stringResource(R.string.brk_limited).takeIf { auto && BracketSetup.limited(sceneEv ?: UNMEASURED_EV, base) },
            crossed?.let { stringResource(R.string.brk_crossed, it) },
            stringResource(R.string.brk_covers, TimelapseSetup.secs(BracketSetup.coveredEv(plan))),
            stringResource(R.string.brk_bulb).takeIf { bulb },
            if (hdr) stringResource(R.string.bracketing_hdr_help) + " " + stringResource(R.string.brk_natural) else null,
        )
        val value = "${plan.frames} × ${ev(plan.stepEv)}"
        tiles += MenuTile("brk", "exp", stringResource(R.string.menu_bracket), if (auto) "$autoLabel · $value" else value, glyph = BracketGlyph, enabled = on, cycle = false,
            title = stringResource(R.string.bracketing),
            hint = lines.joinToString("\n"),
            // Un nombre de vues choisi passe en manuel, à l'écart conseillé
            options = listOf(3, 5, 7, 9).map { n ->
                MenuOption("$n", !auto && n == plan.frames, enabled = BracketSetup.invalid(n, plan.stepEv, base) == null, glyph = bracketCountGlyph(n)) {
                    if (auto) step = plan.stepEv
                    auto = false; frames = n
                }
            },
            subs = listOfNotNull(
                scale("brk_mode", stringResource(R.string.brk_mode), listOf(true, false), auto, { if (it) autoLabel else manualLabel }) {
                    if (!it && auto) { frames = plan.frames; step = plan.stepEv }
                    auto = it
                },
                if (auto) null else MenuSub("brk_step", stringResource(R.string.ev_step), null, BracketSetup.STEPS.map(::ev),
                    listOf(BracketSetup.STEPS.indexOfFirst { kotlin.math.abs(it - plan.stepEv) < 1e-6 }.coerceAtLeast(0)),
                    listOf(BracketSetup.STEPS.indices.filter { BracketSetup.invalid(plan.frames, BracketSetup.STEPS[it], base) == null }.toSet()),
                    listOf(stringResource(R.string.ev_step)), true) { _, i -> frames = plan.frames; step = BracketSetup.STEPS[i] },
                scale("brk_hdr", stringResource(R.string.hdr_merge), listOf(true, false), hdr, { if (it) phone else none }) { hdr = it },
                if (hdr) scale("brk_ghost", stringResource(R.string.brk_ghost), listOf(true, false), deghost, { if (it) centre else ignore }) { deghost = it } else null,
            ),
            start = MenuOption(pluralStringResource(R.plurals.bracketing_start, plan.frames, plan.frames), enabled = canStart) { actions.startBracket(plan, hdr, deghost); onStarted() })
    }

    if (advanced) {

        // Pose longue (bloc 4) : une pose (crans jusqu'à 1 h, saisie libre, calcul filtre ND) ou pose cumulée
        var cumulative by rememberSaveable { mutableStateOf(false) }
        var long by rememberSaveable { mutableIntStateOf(60) }
        var ndStops by rememberSaveable { mutableIntStateOf(0) }   // IL du filtre vissé, 0 : aucun
        var cumTotal by rememberSaveable { mutableIntStateOf(1800) }
        var cumSub by rememberSaveable { mutableIntStateOf(30) }
        var askFree by remember { mutableStateOf(false) }
        val measured = ui.shutterCode?.let { c -> ui.properties[c]?.current?.let { PropFormat.physical(c, it) } }
        val nrOn = (ui.properties[dev.zremote.camera.CapabilityProbe.LONG_EXPOSURE_NR]?.current as? PtpValue.Num)?.value?.let { it != 0L } ?: false
        val oneLabel = stringResource(R.string.long_one)
        val cumLabel = stringResource(R.string.long_cum)
        val ndName = { st: Int -> if (st == 0) none else LongExposure.NDS.first { it.first == st }.second }
        val kindSub = scale("long_kind", stringResource(R.string.long_kind), listOf(false, true), cumulative, { if (it) cumLabel else oneLabel }) { cumulative = it }
        val count = LongExposure.cumulativeCount(cumTotal, cumSub)
        val hint = if (cumulative) stringResource(R.string.long_cum_help, count, cumSub)
            else listOfNotNull(
                stringResource(R.string.long_one_help),
                if (ndStops == 0) null else if (measured != null) stringResource(R.string.long_nd_res, PropFormat.shutter(measured), ndName(ndStops), LongExposure.text(long))
                    else stringResource(R.string.long_nd_unread),
                stringResource(R.string.long_nr_help).takeIf { nrOn },
                ui.isoTest?.let { t -> stringResource(R.string.long_iso_head, t.iso, LongExposure.text(t.seconds.toInt().coerceAtLeast(1)), dev.zremote.camera.IsoTest.verdict(t.errEv)) },
            ).joinToString("\n")
        val isoRows = ui.isoTest?.rows.orEmpty()
        val rowLabels = isoRows.map { (iso, s) -> stringResource(R.string.iso_row, iso, LongExposure.text(s)) }
        tiles += MenuTile("long", "exp", stringResource(R.string.menu_long), if (cumulative) "Σ " + LongExposure.text(cumTotal) else LongExposure.text(long),
            glyph = LongGlyph, enabled = on, cycle = false, title = stringResource(R.string.long_exposure), hint = hint,
            // Saisie libre, test haute ISO de nuit, puis le tableau du dernier test : une ISO choisie règle ISO et durée
            options = if (cumulative) emptyList() else listOf(
                MenuOption(stringResource(R.string.long_free)) { askFree = true },
                MenuOption(stringResource(R.string.long_iso_test), enabled = canStart) { actions.startIsoTest(); onStarted() },
            ) + isoRows.mapIndexed { i, (iso, s) -> MenuOption(rowLabels[i], selected = long == s) { long = s; ndStops = 0; actions.useIsoTest(iso, s) } },
            subs = if (cumulative) listOf(kindSub,
                scale("cum_total", stringResource(R.string.cum_total), LongExposure.CUM_TOTALS, cumTotal, LongExposure::text) { cumTotal = it },
                scale("cum_sub", stringResource(R.string.cum_sub), LongExposure.CUM_SUBS, cumSub, { "$it s" }) { cumSub = it },
            ) else listOf(kindSub,
                scale("long_s", stringResource(R.string.tool_duration), (LongExposure.DURATIONS + long).distinct().sorted(), long, LongExposure::text) { long = it; ndStops = 0 },
                scale("long_nd", stringResource(R.string.long_nd), listOf(0) + LongExposure.NDS.map { it.first }, ndStops, ndName) { st ->
                    ndStops = st
                    if (st > 0 && measured != null) long = LongExposure.whole(LongExposure.withNd(measured, st))
                },
            ),
            start = MenuOption(stringResource(R.string.expose), enabled = canStart) {
                if (cumulative) actions.startCumulative(cumTotal, cumSub) else actions.startLongExposure(long)
                onStarted()
            })
        if (askFree) FreeDurationDialog(LongExposure.clock(long.toLong())) { s -> if (s != null) { long = s; ndStops = 0 }; askFree = false }

        // Pose longue simulée (bloc 5) : réglée par l'effet voulu, vues fusionnées sur le téléphone (moyenne ou médiane)
        var effect by rememberSaveable { mutableIntStateOf(10) }
        var median by rememberSaveable { mutableStateOf(false) }
        val sim = SimulatedLong.plan(effect, ui.properties)
        val smooth = stringResource(R.string.sim_smooth); val erase = stringResource(R.string.sim_erase)
        val simHint = listOfNotNull(
            stringResource(R.string.sim_help),
            sim.shutterS?.let { s -> stringResource(R.string.sim_plan, sim.frames, PropFormat.shutter(s), sim.iso ?: 0,
                sim.fNumber?.let { f -> PropFormat.format(dev.zremote.ptp.Prop.F_NUMBER, PtpValue.Num(kotlin.math.round(f * 100).toLong())) } ?: "–") }
                ?: stringResource(R.string.sim_unread, sim.frames),
            sim.nd?.let { stringResource(R.string.sim_nd, it, sim.ndStops) },
            if (median) stringResource(R.string.sim_erase_help, SimulatedLong.MEDIAN_FRAMES) else stringResource(R.string.sim_smooth_help),
        ).joinToString("\n")
        tiles += MenuTile("nd", "exp", stringResource(R.string.menu_nd), LongExposure.text(effect), glyph = NdGlyph, enabled = on, cycle = false,
            title = stringResource(R.string.nd_title), hint = simHint,
            subs = listOf(
                scale("sim_effect", stringResource(R.string.sim_effect), SimulatedLong.EFFECTS, effect, LongExposure::text) { effect = it },
                scale("sim_render", stringResource(R.string.sim_render), listOf(false, true), median, { if (it) erase else smooth }) { median = it },
            ),
            start = MenuOption(stringResource(R.string.nd_start), enabled = canStart) { actions.startSimulatedLong(effect, median); onStarted() })
    }

    run {
        // Exposition multiple (tous niveaux, bloc 0.12, 6.4) : nombre de vues choisi au départ (bloc 6.3) ; première vue
        // prise par l'utilisateur (visée ouverte), ou choisie (galerie de l'appli, photos du téléphone) ; mélange en direct
        // sur la visée, puis chaque vue suivante (déclencheur de l'appli ou du boîtier)
        val active = ui.dexp != null
        var dexpTotal by rememberSaveable { mutableIntStateOf(2) }
        tiles += MenuTile("dexp", "exp", stringResource(R.string.menu_dexp), if (active) "●" else "×$dexpTotal", glyph = DexpGlyph, enabled = on, cycle = false, active = active,
            title = stringResource(R.string.dexp_title), hint = stringResource(R.string.dexp_help),
            options = if (active) listOf(MenuOption(stringResource(R.string.dexp_cancel)) { actions.cancelDoubleExposure() })
                else listOf(
                    MenuOption(stringResource(R.string.dexp_pick_gallery), enabled = canStart) { actions.pickDoubleExposure(phone = false, total = dexpTotal); onStarted() },
                    MenuOption(stringResource(R.string.dexp_pick_phone), enabled = canStart) { actions.pickDoubleExposure(phone = true, total = dexpTotal); onStarted() },
                ),
            subs = if (active) emptyList() else listOf(scale("dexp_total", stringResource(R.string.shots), DEXP_TOTALS, dexpTotal, { "$it" }) { dexpTotal = it }),
            start = MenuOption(stringResource(R.string.dexp_start), enabled = canStart && !active) { actions.startDoubleExposure(null, dexpTotal); onStarted() })
    }

    if (advanced) {
        // Déclencheur automatique : mouvement, éclair, son ; visages (sourire, yeux ouverts) et geste, reconnus sur le téléphone
        var kind by rememberSaveable { mutableStateOf(TriggerKind.MOTION) }
        var sens by rememberSaveable { mutableIntStateOf(3) }
        var cool by rememberSaveable { mutableIntStateOf(1000) }
        var max by rememberSaveable { mutableIntStateOf(10) }
        var wait by rememberSaveable { mutableIntStateOf(2) }          // 0 sourire, 1 yeux ouverts, 2 les deux
        var everyone by rememberSaveable { mutableStateOf(true) }
        var gesture by rememberSaveable { mutableStateOf(Gesture.HAND_UP) }
        var countdown by rememberSaveable { mutableIntStateOf(3) }
        var perHit by rememberSaveable { mutableIntStateOf(1) }
        var night by rememberSaveable { mutableIntStateOf(0) }           // éclair de nuit : poses de 1 à 4 s (0 : visée)
        val nightOn = kind == TriggerKind.LIGHTNING && night > 0
        val nightOff = stringResource(R.string.auto_night_off)
        val kinds = listOf(TriggerKind.MOTION to R.string.trigger_motion, TriggerKind.LIGHTNING to R.string.trigger_lightning, TriggerKind.SOUND to R.string.trigger_sound,
            TriggerKind.FACE to R.string.trigger_face, TriggerKind.GESTURE to R.string.trigger_gesture)
            .map { (k, r) -> k to stringResource(r) }
        val help = stringResource(when (kind) {
            TriggerKind.MOTION -> R.string.auto_help_motion; TriggerKind.LIGHTNING -> R.string.auto_help_lightning; TriggerKind.SOUND -> R.string.auto_help_sound
            TriggerKind.FACE -> R.string.auto_help_face; TriggerKind.GESTURE -> R.string.auto_help_gesture
        }).let { if (nightOn) pluralStringResource(R.plurals.auto_help_night, night, night) else it } + " " + stringResource(R.string.auto_help_power)
        val waits = listOf(stringResource(R.string.auto_wait_smile), stringResource(R.string.auto_wait_eyes), stringResource(R.string.auto_wait_both))
        val whoAll = stringResource(R.string.auto_faces_all); val whoOne = stringResource(R.string.auto_faces_one)
        val gestures = mapOf(Gesture.HAND_UP to stringResource(R.string.gesture_up), Gesture.BOTH_HANDS_UP to stringResource(R.string.gesture_both),
            Gesture.HANDS_JOINED to stringResource(R.string.gesture_joined), Gesture.V_SIGN to stringResource(R.string.gesture_v),
            Gesture.OK_SIGN to stringResource(R.string.gesture_ok), Gesture.HEART to stringResource(R.string.gesture_heart))
        val people = PeopleRule(smile = wait != 1, eyes = wait != 0, everyone = everyone, gesture = gesture, countdownMs = countdown * 1000L)
        val specific = when (kind) {
            TriggerKind.FACE -> listOf(
                scale("auto_wait", stringResource(R.string.auto_wait), listOf(0, 1, 2), wait, { waits[it] }) { wait = it },
                scale("auto_who", stringResource(R.string.auto_faces), listOf(true, false), everyone, { if (it) whoAll else whoOne }) { everyone = it },
            )
            TriggerKind.GESTURE -> listOf(
                scale("auto_gesture", stringResource(R.string.auto_gesture), Gesture.entries, gesture, { gestures.getValue(it) }) { gesture = it },
                scale("auto_countdown", stringResource(R.string.auto_countdown), AUTO_COUNTDOWNS, countdown, { if (it == 0) none else "$it s" }) { countdown = it },
            )
            // Mouvement, éclair, son : seuil réglé sur la jauge, pendant la surveillance (bloc 7.2) ; éclair de nuit : poses enchaînées (7.6)
            else -> listOfNotNull(
                if (kind == TriggerKind.LIGHTNING) scale("auto_night", stringResource(R.string.auto_night), listOf(0) + dev.zremote.camera.NightFlash.FRAMES_S, night,
                    { if (it == 0) nightOff else "$it s" }) { night = it } else null,
                if (nightOn) null else scale("auto_per_hit", stringResource(R.string.auto_per_hit), AUTO_PER_HIT, perHit, { "$it" }) { perHit = it },
            )
        }
        tiles += MenuTile("auto", "exp", stringResource(R.string.menu_auto), kinds.first { it.first == kind }.second, glyph = AutoGlyph, enabled = on, cycle = false,
            title = stringResource(R.string.auto_title), hint = help,
            options = kinds.map { (k, label) -> MenuOption(label, k == kind, glyph = triggerGlyph(k)) { kind = k } },
            subs = specific + listOfNotNull(
                if (kind.gauge) null else scale("auto_sens", stringResource(R.string.sensitivity), (1..5).toList(), sens, { "$it" }) { sens = it },
                if (nightOn) null else scale("auto_cool", stringResource(R.string.cooldown), COOLDOWNS, cool, { if (it == 0) none else String.format(Locale.ROOT, if (it < 1000) "%.1f s" else "%.0f s", it / 1000.0) }) { cool = it },
                scale("auto_max", stringResource(R.string.auto_max), AUTO_MAX, max, { if (it == 0) "∞" else "$it" }) { max = it },
            ),
            start = MenuOption(stringResource(R.string.auto_start), enabled = canStart) { actions.startAutoTrigger(kind, sens, cool.toLong(), max, people, perHit, nightS = if (nightOn) night else 0); onStarted() },
            // Essai (bloc 7.3) : détections montrées sans photo, zone et seuil à régler
            trial = if (nightOn) null else MenuOption(stringResource(R.string.auto_try), enabled = canStart) { actions.startAutoTrigger(kind, sens, cool.toLong(), max, people, perHit, test = true); onStarted() })
    }

    run {
        // Pinceau lumineux synchronisé (tous niveaux, bloc 0.12) : dessin sur la visée figée, puis pose B guidée
        tiles += MenuTile("lp", "exp", stringResource(R.string.menu_lp), null, glyph = LightPaintGlyph, enabled = on, cycle = false,
            title = stringResource(R.string.lp_title), hint = stringResource(R.string.lp_help),
            start = MenuOption(stringResource(R.string.lp_open), enabled = canStart) { actions.openLightPainting(); onStarted() })
    }

    if (advanced) {
        // Empilement de mises au point
        var frames by rememberSaveable { mutableIntStateOf(20) }
        var step by rememberSaveable { mutableIntStateOf(150) }
        var settle by rememberSaveable { mutableIntStateOf(300) }
        var far by rememberSaveable { mutableStateOf(true) }
        // Points A et B (bloc 9.1) : plage posée sur la visée, écart mesuré (9.2) ou choisi
        var range by rememberSaveable { mutableStateOf(true) }
        var gap by rememberSaveable { mutableIntStateOf(0) }
        val stack = FocusStackPlan(frames, step, if (far) FocusDirection.TOWARD_INFINITY else FocusDirection.TOWARD_NEAR, settle.toLong())
        val stackError = if (range) null else stack.validate()
        val autoGap = stringResource(R.string.stack_gap_auto)
        val settleScale = scale("stack_settle", stringResource(R.string.tool_pause), STACK_SETTLE, settle, { if (it == 0) none else String.format(Locale.ROOT, "%.1f s", it / 1000.0) }) { settle = it }
        tiles += MenuTile("shift", "af", stringResource(R.string.menu_stack), if (range) "A–B" else "$frames", glyph = ShiftGlyph, enabled = on, cycle = false,
            title = stringResource(R.string.focus_stack),
            hint = stackError ?: if (range) stringResource(if (gap == 0) R.string.stack_range_help_auto else R.string.stack_range_help)
                else pluralStringResource(R.plurals.focus_stack_help, frames, frames),
            options = listOf(
                MenuOption(stringResource(R.string.stack_range), range, glyph = ShiftGlyph) { range = true },
                MenuOption(stringResource(R.string.toward_infinity), !range && far, glyph = FarGlyph) { range = false; far = true },
                MenuOption(stringResource(R.string.toward_near), !range && !far, glyph = NearGlyph) { range = false; far = false },
            ),
            subs = if (range) listOf(
                scale("stack_gap", stringResource(R.string.stack_gap), listOf(0) + STACK_STEPS, gap, { if (it == 0) autoGap else "$it" }) { gap = it },
                settleScale,
            ) else listOf(
                scale("stack_frames", stringResource(R.string.shots), STACK_FRAMES, frames, { "$it" }) { frames = it },
                scale("stack_step", stringResource(R.string.motor_step), STACK_STEPS, step, { "$it" }) { step = it },
                settleScale,
            ),
            start = if (range) MenuOption(stringResource(R.string.stack_range_open), enabled = canStart) { actions.openStackRange(gap, settle); onStarted() }
                else MenuOption(stringResource(R.string.focus_stack_start), enabled = canStart && stackError == null) { actions.startFocusStack(stack); onStarted() })
    }
    return tiles
}

/** Pictogramme de chaque déclencheur automatique. */
private fun triggerGlyph(k: TriggerKind): Glyph = when (k) {
    TriggerKind.MOTION -> MotionGlyph
    TriggerKind.LIGHTNING -> BoltGlyph
    TriggerKind.SOUND -> SoundGlyph
    TriggerKind.FACE -> FaceGlyph
    TriggerKind.GESTURE -> GestureGlyph
}
