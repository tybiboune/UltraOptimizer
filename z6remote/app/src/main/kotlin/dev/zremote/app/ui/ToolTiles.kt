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
import dev.zremote.camera.BracketPlan
import dev.zremote.camera.FocusDirection
import dev.zremote.camera.FocusStackPlan
import dev.zremote.camera.IntervalPlan
import java.util.Locale

// Crans des sous-réglages des séquences
private val INTERVALS = listOf(1, 2, 3, 4, 5, 6, 8, 10, 15, 20, 30, 45, 60, 90, 120, 180, 300, 600)
private val COUNTS = listOf(0, 10, 20, 30, 50, 75, 100, 150, 200, 300, 400, 500, 750, 1000, 1500, 2000, 3000, 5000)
private val DELAYS = listOf(0, 3, 5, 10, 20, 30, 60, 120, 300, 600, 1200, 1800, 3600)
private val BULBS = listOf(0, 1, 2, 4, 8, 15, 30, 60, 120, 240)
private val LONGS = listOf(1, 2, 4, 8, 15, 20, 30, 45, 60, 90, 120, 180, 240, 300, 480, 600, 900, 1200, 1800)
private val EV_STEPS = listOf(1.0 / 3, 2.0 / 3, 1.0, 2.0, 3.0)
private val STACK_FRAMES = listOf(5, 10, 15, 20, 25, 30, 40, 50, 75, 100, 150, 200)
private val STACK_STEPS = listOf(10, 25, 50, 75, 100, 150, 200, 300, 500)
private val STACK_SETTLE = listOf(0, 100, 200, 300, 500, 750, 1000, 2000)

/** Sous-réglage à une borne sur une liste de [values] : le cran choisi est rendu par [onPick]. */
private fun <T> scale(key: String, label: String, values: List<T>, current: T, text: (T) -> String, hint: String? = null, onPick: (T) -> Unit) =
    MenuSub(key, label, hint, values.map(text), listOf(values.indexOf(current).coerceAtLeast(0)), listOf(values.indices.toSet()), listOf(label), true) { _, i ->
        onPick(values[i])
    }

private fun seconds(s: Int) = if (s < 60) "$s s" else if (s % 60 == 0) "${s / 60} min" else "${s / 60} min ${s % 60}"
private fun ev(e: Double) = when (e) { 1.0 / 3 -> "⅓"; 2.0 / 3 -> "⅔"; else -> String.format(Locale.ROOT, "%.0f", e) }

/**
 * Séquences, en tuiles du menu rapide : réglées par crans (sous-réglages) et lancées par l'action de départ, sans
 * quitter la visée. Les mêmes tuiles composent la page Outils. Retardateur, timelapse pour tous ; bracketing et pose
 * longue en mode Avancé ; empilement de mises au point en Pro. [onStarted] : après un lancement.
 */
@Composable
internal fun toolTiles(ui: CameraUi, actions: CameraActions, onStarted: () -> Unit): List<MenuTile> {
    val advanced = ui.level.advanced
    val pro = ui.level == UiLevel.PRO
    val on = ui.connected
    val canStart = on && !ui.sequenceRunning
    val tiles = mutableListOf<MenuTile>()
    val none = stringResource(R.string.tool_none)

    // Retardateur : un départ par durée
    tiles += MenuTile("self", "exp", stringResource(R.string.self_timer), null, glyph = driveGlyph(Drive.TIMER_5), enabled = on, cycle = false,
        options = listOf(2, 5, 10).map { s -> MenuOption("$s s", enabled = canStart, glyph = driveGlyph(Drive.TIMER_5)) { actions.startSelfTimer(s); onStarted() } })

    // Timelapse
    var interval by rememberSaveable { mutableIntStateOf(5) }
    var count by rememberSaveable { mutableIntStateOf(100) }
    var delay by rememberSaveable { mutableIntStateOf(0) }
    var bulb by rememberSaveable { mutableIntStateOf(0) }
    val plan = IntervalPlan(interval * 1000L, count, delay * 1000L, (bulb * 1000L).takeIf { advanced && it > 0 })
    val error = plan.validate()
    val duration = plan.durationMs?.let { stringResource(R.string.timelapse_duration, formatDuration(it), String.format(Locale.ROOT, "%.1f", plan.count / 25.0)) }
        ?: stringResource(R.string.timelapse_unlimited)
    tiles += MenuTile("tl", "exp", stringResource(R.string.menu_timelapse), seconds(interval), glyph = TimelapseGlyph, enabled = on, cycle = false,
        title = stringResource(R.string.timelapse), hint = error ?: duration,
        subs = listOfNotNull(
            scale("tl_interval", stringResource(R.string.tool_interval), INTERVALS, interval, ::seconds) { interval = it },
            scale("tl_count", stringResource(R.string.shots), COUNTS, count, { if (it == 0) "∞" else "$it" }) { count = it },
            scale("tl_delay", stringResource(R.string.tool_delay), DELAYS, delay, { if (it == 0) none else seconds(it) }) { delay = it },
            if (advanced) scale("tl_bulb", stringResource(R.string.tool_bulb), BULBS, bulb, { if (it == 0) none else seconds(it) }) { bulb = it } else null,
        ),
        start = MenuOption(stringResource(R.string.timelapse_start), enabled = canStart && error == null) { actions.startInterval(plan); onStarted() })

    if (advanced) {
        // Bracketing
        var frames by rememberSaveable { mutableIntStateOf(3) }
        var step by rememberSaveable { mutableDoubleStateOf(1.0) }
        tiles += MenuTile("brk", "exp", stringResource(R.string.menu_bracket), "$frames × ${ev(step)}", glyph = BracketGlyph, enabled = on, cycle = false,
            title = stringResource(R.string.bracketing), hint = stringResource(R.string.bracketing_help),
            options = listOf(3, 5, 7, 9).map { n -> MenuOption("$n", n == frames) { frames = n } },
            subs = listOf(scale("brk_step", stringResource(R.string.ev_step), EV_STEPS, step, ::ev) { step = it }),
            start = MenuOption(pluralStringResource(R.plurals.bracketing_start, frames, frames), enabled = canStart) { actions.startBracket(BracketPlan(frames, step)); onStarted() })

        // Pose longue
        var long by rememberSaveable { mutableIntStateOf(60) }
        tiles += MenuTile("long", "exp", stringResource(R.string.menu_long), seconds(long), glyph = LongGlyph, enabled = on, cycle = false,
            title = stringResource(R.string.long_exposure), hint = stringResource(R.string.long_exposure_help),
            subs = listOf(scale("long_s", stringResource(R.string.tool_duration), LONGS, long, ::seconds) { long = it }),
            start = MenuOption(stringResource(R.string.expose), enabled = canStart) { actions.startLongExposure(long); onStarted() })
    }

    if (pro) {
        // Empilement de mises au point
        var frames by rememberSaveable { mutableIntStateOf(20) }
        var step by rememberSaveable { mutableIntStateOf(150) }
        var settle by rememberSaveable { mutableIntStateOf(300) }
        var far by rememberSaveable { mutableStateOf(true) }
        val stack = FocusStackPlan(frames, step, if (far) FocusDirection.TOWARD_INFINITY else FocusDirection.TOWARD_NEAR, settle.toLong())
        val stackError = stack.validate()
        tiles += MenuTile("shift", "af", stringResource(R.string.menu_stack), "$frames", glyph = ShiftGlyph, enabled = on, cycle = false, minor = true,
            title = stringResource(R.string.focus_stack), hint = stackError ?: pluralStringResource(R.plurals.focus_stack_help, frames, frames),
            options = listOf(
                MenuOption(stringResource(R.string.toward_infinity), far) { far = true },
                MenuOption(stringResource(R.string.toward_near), !far) { far = false },
            ),
            subs = listOf(
                scale("stack_frames", stringResource(R.string.shots), STACK_FRAMES, frames, { "$it" }) { frames = it },
                scale("stack_step", stringResource(R.string.motor_step), STACK_STEPS, step, { "$it" }) { step = it },
                scale("stack_settle", stringResource(R.string.tool_pause), STACK_SETTLE, settle, { if (it == 0) none else String.format(Locale.ROOT, "%.1f s", it / 1000.0) }) { settle = it },
            ),
            start = MenuOption(stringResource(R.string.focus_stack_start), enabled = canStart && stackError == null) { actions.startFocusStack(stack); onStarted() })
    }
    return tiles
}
