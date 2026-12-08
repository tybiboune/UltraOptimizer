package dev.zremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.ChangeKind
import dev.zremote.camera.SettingChange

/** Réglages que l'on peut chercher : clé, intitulé, préparation avant le relevé, changement à faire sur le boîtier. */
private data class FinderTarget(val key: String, val title: Int, val prep: Int, val change: Int)

private val TARGETS = listOf(
    FinderTarget("prerelease", R.string.finder_t_prerelease, R.string.finder_p_prerelease, R.string.finder_c_prerelease),
    FinderTarget("selftimer", R.string.finder_t_selftimer, R.string.finder_p_selftimer, R.string.finder_c_selftimer),
    FinderTarget("raw12", R.string.finder_t_raw12, R.string.finder_p_raw12, R.string.finder_c_raw12),
    FinderTarget("focusshift", R.string.finder_t_focusshift, R.string.finder_p_focusshift, R.string.finder_c_focusshift),
    FinderTarget("other", R.string.finder_t_other, R.string.finder_p_other, R.string.finder_c_other),
)

/**
 * Recherche guidée d'un réglage par comparaison : 1) préparer le boîtier et le relever, 2) changer UN réglage à la main
 * sur le boîtier, 3) relever de nouveau : les réglages qui ont bougé sont les candidats ; confirmation possible en
 * remettant le réglage comme avant. Chaque étape dit quoi faire sur le boîtier ; l'appli n'y écrit rien.
 */
@Composable
fun FinderContent(f: FinderUi, actions: CameraActions) {
    val target = TARGETS.firstOrNull { it.key == f.target }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("finder"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (f.step) {
            FinderStep.PICK -> {
                ZNote(stringResource(R.string.finder_intro))
                ZSection(stringResource(R.string.finder_pick)) {
                    TARGETS.forEach { t -> ZButton(stringResource(t.title), { actions.finderPick(t.key) }, Modifier.fillMaxWidth().testTag("finder-${t.key}")) }
                }
                ZButton(stringResource(R.string.finder_close), { actions.openFinder(false) }, Modifier.fillMaxWidth(), quiet = true)
            }
            FinderStep.BEFORE -> {
                StepTitle(R.string.finder_step1, target)
                if (f.round == 1 && target != null) Instruction("1", stringResource(target.prep))
                Instruction(if (f.round == 1) "2" else "1", stringResource(R.string.finder_read_wait))
                if (f.total > 0) Progress(f)
                else ZButton(stringResource(R.string.finder_before), actions::finderBefore, Modifier.fillMaxWidth().testTag("finder-before"), primary = true)
                if (f.failed) ZNote(stringResource(R.string.finder_failed), error = true)
            }
            FinderStep.CHANGE -> {
                StepTitle(R.string.finder_step2, target)
                if (f.round == 1 && target != null) Instruction("1", stringResource(target.change))
                else Instruction("1", stringResource(R.string.finder_back_c))
                ZNote(stringResource(R.string.finder_rules), warn = true)
                ZNote(stringResource(R.string.finder_done_hint))
                ZButton(stringResource(R.string.finder_done), actions::finderAfter, Modifier.fillMaxWidth().testTag("finder-after"), primary = true)
            }
            FinderStep.AFTER -> {
                StepTitle(R.string.finder_step3, target)
                ZNote(stringResource(R.string.finder_read_wait))
                Progress(f)
            }
            FinderStep.RESULT -> FinderResult(f, target, actions)
        }
    }
}

@Composable
private fun StepTitle(step: Int, target: FinderTarget?) {
    Text(stringResource(step), style = MaterialTheme.typography.titleSmall, color = Amber)
    target?.let { Text(stringResource(it.title), style = MaterialTheme.typography.titleMedium, color = Color.White) }
}

/** Consigne numérotée, lisible d'un coup d'œil. */
@Composable
private fun Instruction(n: String, text: String) =
    Row(Modifier.fillMaxWidth().clip(ZShape).background(ZVeil).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(n, Modifier.widthIn(min = 18.dp), style = MaterialTheme.typography.titleSmall, color = Amber)
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Color.White)
    }

@Composable
private fun Progress(f: FinderUi) {
    val pct = if (f.total > 0) f.done * 100 / f.total else 0
    Text(stringResource(R.string.finder_reading, pct), Modifier.testTag("finder-progress"), style = MaterialTheme.typography.bodyMedium, color = Color.White)
    LinearProgressIndicator(progress = { if (f.total > 0) f.done.toFloat() / f.total else 0f }, Modifier.fillMaxWidth(), color = Amber, trackColor = ZVeil)
}

@Composable
private fun FinderResult(f: FinderUi, target: FinderTarget?, actions: CameraActions) {
    StepTitle(R.string.finder_step3, target)
    val shown = if (f.round == 2) f.confirmed else f.changes
    when {
        f.round == 2 && f.confirmed.isEmpty() -> ZNote(stringResource(R.string.finder_not_confirmed), warn = true, modifier = Modifier.testTag("finder-none"))
        f.round == 1 && f.changes.isEmpty() -> ZNote(stringResource(R.string.finder_none), warn = true, modifier = Modifier.testTag("finder-none"))
        f.round == 2 -> ZNote(stringResource(R.string.finder_confirmed), modifier = Modifier.testTag("finder-confirmed"))
        else -> {
            ZNote(stringResource(R.string.finder_found, f.changes.size), modifier = Modifier.testTag("finder-found"))
            if (f.changes.size > 8) ZNote(stringResource(R.string.finder_many), warn = true)
        }
    }
    shown.take(12).forEach { ChangeRow(it) }
    if (shown.size > 12) ZNote("+ ${shown.size - 12}")
    if (f.noisy > 0) ZNote(stringResource(R.string.finder_noisy, f.noisy))
    if (f.round == 1 && f.changes.isNotEmpty()) ZButton(stringResource(R.string.finder_confirm), actions::finderConfirm, Modifier.fillMaxWidth().testTag("finder-confirm"))
    ZButtons {
        ZButton(stringResource(R.string.finder_again), actions::finderRestart, Modifier.weight(1f).testTag("finder-again"))
        ZButton(stringResource(R.string.finder_share), actions::shareDiagnostic, Modifier.weight(1f).testTag("finder-share"), primary = true)
    }
    ZButton(stringResource(R.string.finder_close), { actions.openFinder(false) }, Modifier.fillMaxWidth(), quiet = true)
}

@Composable
private fun ChangeRow(c: SettingChange) {
    val line = when (c.kind) {
        ChangeKind.CHANGED -> "${c.before} → ${c.after}"
        ChangeKind.APPEARED -> stringResource(R.string.finder_change_new) + " : " + c.after
        ChangeKind.DISAPPEARED -> stringResource(R.string.finder_change_gone) + " : " + c.before
    }
    Column(Modifier.fillMaxWidth().clip(ZShape).background(ZVeil).padding(10.dp).testTag("finder-row-${c.hex}"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(c.hex, style = MaterialTheme.typography.titleSmall, color = Amber)
            Text(c.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text(stringResource(if (c.writable) R.string.finder_rw else R.string.finder_ro), style = MaterialTheme.typography.labelSmall,
                color = if (c.writable) OkGreen else Color.White.copy(alpha = 0.5f))
        }
        Text(line,
            style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
        if (c.allowed.isNotEmpty()) Text(c.allowed, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.45f), maxLines = 2)
    }
}
